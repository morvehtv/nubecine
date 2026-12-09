package com.nubecine.tv

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.webkit.CookieManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import org.json.JSONObject
import java.text.Normalizer

/**
 * App nativa de NubeCine (Android TV, Fire TV y móvil).
 * Pide el catálogo al servidor y lo muestra con pantallas propias: Inicio, Categorías, Mi lista,
 * Buscar y Ajustes. Al reproducir abre el reproductor de la app (PlayerActivity).
 */
class MainActivity : Activity() {
    private lateinit var root: FrameLayout
    private lateinit var page: FrameLayout
    private var nav: LinearLayout? = null
    private val navItems = mutableListOf<Pair<String, LinearLayout>>()
    private var current = "home"
    private var tv = false
    private var side = false // menú lateral (tele / horizontal) o abajo (móvil)
    private val prefs by lazy { App.prefs(this) }
    private val handler = Handler(Looper.getMainLooper())

    private fun d(v: Number) = Ui.dp(this, v)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        App.prefs(this).getString("crash", null)?.let { c ->
            App.prefs(this).edit().remove("crash").apply()
            AlertDialog.Builder(this).setTitle("La app se cerró por un error").setMessage(c).setPositiveButton("Vale", null).show()
        }
        AdBlock.init(this) // bloqueador de anuncios (lista que se renueva sola cada semana)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        tv = App.isTv(this)
        if (tv) requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        App.immersive(this)
        window.decorView.setBackgroundColor(Ui.BG)
        // La dirección antigua por IP pasa a la nueva con HTTPS (cine.morvehtv.com)
        if (prefs.getString("url", "")?.contains("94.143.140.93") == true) prefs.edit().remove("url").apply()
        val url = prefs.getString("url", null) ?: BuildConfig.SERVER_URL.takeIf { it.isNotBlank() }
        if (url == null) askForServer() else connect(url)
    }

    // ---------- Actualizaciones de la app ----------
    private val updater by lazy { Updater(this) }
    private val periodicUpdate = object : Runnable {
        override fun run() { updater.checkInBackground(); handler.postDelayed(this, 15 * 60 * 1000L) }
    }

    // ---------- Servidor y sesión ----------
    private fun askForServer(current: String = "") {
        val input = EditText(this).apply {
            hint = "https://tu-dominio.com"; setText(current); setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
        AlertDialog.Builder(this)
            .setTitle("Dirección del servidor")
            .setMessage("Escribe la dirección de tu web (la misma que abres en el navegador).")
            .setView(input).setCancelable(false)
            .setPositiveButton("Conectar") { _, _ ->
                var u = input.text.toString().trim().trimEnd('/')
                if (u.isEmpty()) { askForServer(); return@setPositiveButton }
                if (!u.startsWith("http://") && !u.startsWith("https://")) u = "https://$u"
                prefs.edit().putString("url", u).apply()
                connect(u)
            }
            .setNegativeButton("Salir") { _, _ -> finish() }
            .show()
        input.requestFocus()
    }

    private fun connect(url: String) {
        Api.base = url.trimEnd('/')
        CookieManager.getInstance().setAcceptCookie(true)
        buildShell()
        loading("Conectando…")
        Api.run({ Api.getJson("/api/me") }, { loadCatalog { show("home") } }) { e ->
            if (e is Api.HttpError && e.code == 401) showLogin() else showError(e)
        }
    }

    private fun loadCatalog(then: () -> Unit) {
        Api.run({ Catalog.load() }, { then() }) { e ->
            if (e is Api.HttpError && e.code == 401) showLogin() else showError(e)
        }
    }

    private fun showError(e: Exception) {
        if (isFinishing) return
        AlertDialog.Builder(this)
            .setTitle("No se puede conectar")
            .setMessage("No se ha podido abrir ${Api.base}.\n${e.message ?: ""}\nComprueba la conexión a Internet.")
            .setCancelable(false)
            .setPositiveButton("Reintentar") { _, _ -> connect(Api.base) }
            .setNeutralButton("Cambiar servidor") { _, _ -> changeServer() }
            .setNegativeButton("Salir") { _, _ -> finish() }
            .show()
    }

    private fun changeServer() {
        val cur = prefs.getString("url", Api.base) ?: ""
        prefs.edit().remove("url").apply()
        setContentView(View(this))
        askForServer(cur)
    }

    // ---------- Estructura: menú + página ----------
    private fun buildShell() {
        side = tv || resources.displayMetrics.widthPixels > resources.displayMetrics.heightPixels
        root = FrameLayout(this).apply { setBackgroundColor(Ui.BG) }
        page = FrameLayout(this)
        // Tele: pestañas arriba y el contenido a toda pantalla por detrás. Móvil: pestañas abajo.
        root.addView(page, FrameLayout.LayoutParams(-1, -1).apply { if (!side) bottomMargin = d(64) })
        setContentView(root)
    }

    private fun buildNav() {
        if (nav != null) return
        navItems.clear()
        val items = if (side) listOf("home" to ("" to "Inicio"), "movies" to ("" to "Películas"), "series" to ("" to "Series"), "settings" to ("⚙" to ""))
        else listOf("home" to ("⌂" to "Inicio"), "settings" to ("⚙" to "Ajustes"))
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = if (side) Gravity.CENTER_VERTICAL else Gravity.CENTER
            if (side) setPadding(d(48), d(20), d(48), d(14)) else setPadding(d(12), d(6), d(12), d(6))
            background = if (side) GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xE6050608.toInt(), 0x00050608))
            else Ui.rect(0xF5050608.toInt(), 0f)
        }
        if (side) bar.addView(Ui.text(this, "NubeCine", 22f, Ui.ACCENT, true), Ui.llp(-2, -2, 0, 0, d(28)))
        for ((key, v) in items) {
            val item = LinearLayout(this).apply {
                orientation = if (side) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                isFocusable = true; isClickable = true
                if (side) setPadding(d(18), d(8), d(18), d(8)) else setPadding(d(8), d(6), d(8), d(6))
                background = Ui.focusBg(this@MainActivity, Color.TRANSPARENT, Color.WHITE, if (side) 22 else 10, ring = false)
            }
            val icon = Ui.text(this, v.first, if (side) 18f else 20f, Ui.MUTED, true).apply { gravity = Gravity.CENTER }
            val label = Ui.text(this, v.second, if (side) 17f else 11f, Ui.MUTED, true).apply { maxLines = 1 }
            item.addView(icon, LinearLayout.LayoutParams(-2, -2))
            item.addView(label, if (side && v.first.isNotEmpty() && v.second.isNotEmpty()) Ui.llp(-2, -2, d(6)) else Ui.llp(-2, -2))
            if (v.first.isEmpty()) icon.visibility = View.GONE
            if (v.second.isEmpty()) label.visibility = View.GONE
            item.setOnClickListener { show(key) }
            item.setOnFocusChangeListener { _, _ -> markNav() }
            navItems += key to item
            bar.addView(item, if (side) Ui.llp(-2, -2, 0, 0, d(6)) else LinearLayout.LayoutParams(0, -1, 1f))
            // En la tele, Ajustes va a la derecha del todo
            if (side && key == "series") bar.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        }
        nav = bar
        root.addView(bar, if (side) FrameLayout.LayoutParams(-1, -2, Gravity.TOP) else FrameLayout.LayoutParams(-1, d(64), Gravity.BOTTOM))
    }

    private var navOpen = false

    private fun markNav() {
        for ((key, item) in navItems) {
            val f = item.hasFocus(); val active = key == current || (key == "cats" && current == "section")
            val c = if (f) Color.BLACK else if (active) Color.WHITE else Ui.MUTED
            (item.getChildAt(0) as TextView).setTextColor(if (!f && active && !side) Ui.ACCENT else c)
            (item.getChildAt(1) as TextView).setTextColor(c)
            if (side && !f) item.background = if (active) Ui.rect(0x26FFFFFF, d(22).toFloat()) else Ui.focusBg(this, Color.TRANSPARENT, Color.WHITE, 22, ring = false)
            if (side && f) item.background = Ui.rect(Color.WHITE, d(22).toFloat())
        }
    }

    private fun loading(msg: String) {
        page.removeAllViews()
        page.addView(Ui.text(this, msg, 18f, Ui.MUTED).apply { gravity = Gravity.CENTER }, FrameLayout.LayoutParams(-1, -1))
    }

    private fun show(key: String, arg: String? = null) {
        buildNav()
        current = key
        markNav()
        page.removeAllViews()
        // En la tele, Inicio/Películas/Series van a toda pantalla (la portada queda detrás de las pestañas)
        if (side) (page.layoutParams as FrameLayout.LayoutParams).topMargin = if (key in listOf("movies", "series")) 0 else d(76)
        when (key) {
            "home" -> drawLibrary()
            "movies" -> drawHomeTv("movie")
            "series" -> drawHomeTv("series")
            "cats" -> drawSections()
            "section" -> drawGrid(arg ?: "", Catalog.newest(Catalog.items.filter { it.section == arg }))
            "mylist" -> drawGrid("Mi lista", Catalog.mylist, "Aún no has añadido nada a tu lista.")
            "search" -> drawSearch()
            "settings" -> drawSettings()
        }
    }

    private fun open(t: Title, autoplay: Boolean = false) {
        startActivity(Intent(this, DetailActivity::class.java).putExtra("titleId", t.id).putExtra("autoplay", autoplay))
    }
    private fun play(fileId: String) = startActivity(Intent(this, PlayerActivity::class.java).putExtra("fileId", fileId))

    // ---------- Inicio: portada grande y filas ----------
    private fun drawHome() {
        val scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false; isFillViewport = true }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 0, 0, d(48)) }
        scroll.addView(col)
        page.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        val all = Catalog.newest(Catalog.items)
        if (all.isEmpty()) { col.addView(Ui.text(this, "Todavía no hay títulos.", 18f, Ui.MUTED), Ui.llp(-2, -2, d(48), d(48))); return }

        val hero = all.firstOrNull { it.backdrop != null } ?: all.first()
        col.addView(heroView(hero))
        if (Catalog.cont.isNotEmpty()) addRow(col, "Seguir viendo", Catalog.cont, wide = true, sub = { t ->
            if (t.isSeries && !t.saga) "T${t.season}:E${t.episode}" else null }) { t -> t.fileId?.let(::play) ?: open(t) }
        if (Catalog.mylist.isNotEmpty()) addRow(col, "Mi lista", Catalog.mylist)
        addRow(col, "Novedades", all.take(20))
        for (s in Catalog.sections) {
            val list = Catalog.newest(Catalog.items.filter { it.section == s })
            if (list.isNotEmpty()) addRow(col, s, list.take(24), more = if (list.size > 24) s else null)
        }
        handler.post { col.findFocus() ?: col.getChildAt(0)?.findViewById<View>(HERO_PLAY)?.requestFocus() }
    }

    private fun heroView(t: Title): View {
        val h = (resources.displayMetrics.heightPixels * 0.66).toInt()
        val box = FrameLayout(this)
        val img = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        box.addView(img, FrameLayout.LayoutParams(-1, -1))
        Img.load(img, Api.img(t.backdrop ?: t.poster, true), resources.displayMetrics.widthPixels)
        box.addView(View(this).apply { background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(0xF2050608.toInt(), 0x8C050608.toInt(), 0x00050608)) }, FrameLayout.LayoutParams(-1, -1))
        box.addView(View(this).apply { background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(0xFF050608.toInt(), 0x00050608)) }, FrameLayout.LayoutParams(-1, h / 2, Gravity.BOTTOM))
        val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(d(48), 0, d(48), d(36)) }
        info.addView(Ui.text(this, "NOVEDAD", 13f, Ui.ACCENT, true).apply { letterSpacing = 0.2f })
        info.addView(Ui.text(this, t.name.uppercase(), if (side) 44f else 32f, Color.WHITE, true).apply { setShadowLayer(18f, 0f, 4f, Color.BLACK); maxLines = 2 },
            LinearLayout.LayoutParams((resources.displayMetrics.widthPixels * 0.65).toInt(), -2))
        val meta = listOfNotNull(t.year.takeIf { it.isNotBlank() }, if (t.isSeries) (if (t.saga) "Saga" else "Serie") else "Película",
            t.genres.take(2).joinToString(", ").takeIf { it.isNotBlank() }).joinToString("  ·  ")
        info.addView(Ui.text(this, meta, 15f, 0xFFC9D0DC.toInt()), Ui.llp(-2, -2, 0, d(6)))
        if (t.overview.isNotBlank()) info.addView(Ui.text(this, t.overview, 15f, 0xFFDDE2EA.toInt()).apply { maxLines = 3; ellipsize = android.text.TextUtils.TruncateAt.END },
            LinearLayout.LayoutParams((resources.displayMetrics.widthPixels * 0.5).toInt().coerceAtLeast(d(280)), -2).apply { topMargin = d(12) })
        val btns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        btns.addView(Ui.button(this, "▶  Reproducir", true) { open(t, autoplay = true) }.apply { id = HERO_PLAY })
        btns.addView(Ui.button(this, "ⓘ  Más información") { open(t) }, Ui.llp(-2, -2, d(12)))
        info.addView(btns, Ui.llp(-2, -2, 0, d(20)))
        box.addView(info, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        box.layoutParams = LinearLayout.LayoutParams(-1, h)
        return box
    }

    private fun cardWidth() = if (side) d(132) else ((resources.displayMetrics.widthPixels - d(48)) / 3.3).toInt()

    private fun addRow(col: LinearLayout, title: String, list: List<Title>, wide: Boolean = false, more: String? = null,
                       sub: (Title) -> String? = { null }, onCard: ((Title, View, View) -> Unit)? = null, click: ((Title) -> Unit)? = null) {
        val block = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; clipChildren = false; clipToPadding = false }
        block.addView(Ui.text(this, title, 16f, 0xFFE6E6E6.toInt(), true), Ui.llp(-2, -2, d(48), d(if (side) 10 else 22), 0, d(2)))
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(d(42), d(12), d(48), d(16)); clipChildren = false; clipToPadding = false }
        val w = if (wide) (cardWidth() * 1.75).toInt() else cardWidth()
        val hs = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; clipChildren = false; clipToPadding = false; isFocusable = false }
        for (t in list) row.addView(Ui.poster(this, t, w, wide, sub(t), onFocus = { v ->
            // La carátula marcada se queda a la izquierda (estilo Google TV)
            if (side) hs.smoothScrollTo((v.left - d(42)).coerceAtLeast(0), 0)
            onCard?.invoke(t, v, block)
        }) { (click ?: { x -> open(x) })(t) }, Ui.llp(-2, -2, d(6), 0, d(6)))
        if (more != null) row.addView(Ui.button(this, "Ver todo  ›") { show("section", more) }, Ui.llp(-2, -2, d(10), d(80)))
        hs.addView(row)
        block.addView(hs, LinearLayout.LayoutParams(-1, -2))
        col.addView(block, LinearLayout.LayoutParams(-1, -2))
    }

    // ---------- Inicio estilo biblioteca (igual que la web): mosaicos de categorías numerados,
    // Seguir viendo y "Lo último en…" de cada categoría ----------
    private fun drawLibrary() {
        val scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false; isFillViewport = true }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, d(10), 0, d(48)); clipChildren = false; clipToPadding = false }
        scroll.addView(col)
        page.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        val all = Catalog.newest(Catalog.items)
        if (all.isEmpty()) { col.addView(Ui.text(this, "Todavía no hay títulos.", 18f, Ui.MUTED), Ui.llp(-2, -2, d(48), d(24))); return }
        col.addView(Ui.text(this, "Mis contenidos", 16f, 0xFFE6E6E6.toInt(), true), Ui.llp(-2, -2, d(48), d(8), 0, d(10)))
        val cols = if (side) 5 else 2
        val gap = d(10)
        val tileW = (resources.displayMetrics.widthPixels - d(96) - gap * (cols - 1)) / cols
        val tileH = tileW * 9 / 16
        var line: LinearLayout? = null
        Catalog.sections.forEachIndexed { i, s ->
            if (i % cols == 0) { line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; clipChildren = false }; col.addView(line, Ui.llp(-1, -2, d(48), 0, d(48), gap)) }
            line?.addView(libTile(i, s, tileW, tileH), LinearLayout.LayoutParams(tileW, tileH).apply { if (i % cols != cols - 1) rightMargin = gap })
        }
        if (Catalog.cont.isNotEmpty()) addRow(col, "Continuar viendo", Catalog.cont, wide = true, sub = { t ->
            if (t.isSeries && !t.saga) "T${t.season}:E${t.episode}" else null }) { t -> t.fileId?.let(::play) ?: open(t) }
        if (Catalog.mylist.isNotEmpty()) addRow(col, "Mi lista", Catalog.mylist)
        Catalog.sections.forEachIndexed { i, s ->
            val list = all.filter { it.section == s }
            if (list.isNotEmpty()) addRow(col, "Lo último en ${"%02d".format(i)}. $s  ›", list.take(20), more = if (list.size > 20) s else null)
        }
        handler.post { (col.getChildAt(1) as? ViewGroup)?.getChildAt(0)?.requestFocus() }
    }

    private fun libTile(i: Int, s: String, w: Int, h: Int): View {
        val tile = FrameLayout(this).apply {
            isFocusable = true; isClickable = true; clipToOutline = true
            background = Ui.rect(0xFF0D0D0D.toInt(), d(4).toFloat(), d(2), 0xFF2F5F2A.toInt())
            setPadding(d(2), d(2), d(2), d(2))
            setOnClickListener { show("section", s) }
        }
        val pics = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END; setPadding(0, d(8), d(6), d(8)) }
        val ph = h - d(20); val pw = ph * 2 / 3
        Catalog.newest(Catalog.items.filter { it.section == s && it.poster != null }).take(3).forEach { t ->
            val iv = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; background = Ui.rect(Ui.BG3, d(3).toFloat()); clipToOutline = true }
            pics.addView(iv, LinearLayout.LayoutParams(pw, ph).apply { leftMargin = d(3) })
            Img.load(iv, Api.img(t.poster), pw)
        }
        tile.addView(pics, FrameLayout.LayoutParams(-1, -1))
        tile.addView(View(this).apply { background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(0xF7080808.toInt(), 0xD9080808.toInt(), 0x33080808, 0x1A080808)) }, FrameLayout.LayoutParams(-1, -1))
        tile.addView(Ui.text(this, s.uppercase(), if (side) 17f else 13f, Color.WHITE, true).apply { maxLines = 3; setShadowLayer(10f, 0f, 2f, Color.BLACK) },
            FrameLayout.LayoutParams((w * 0.55).toInt(), -2).apply { leftMargin = d(10); topMargin = d(8) })
        val num = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(d(8), d(3), d(8), d(5))
            background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(0xD9000000.toInt(), 0x00000000)) }
        num.addView(Ui.text(this, "%02d.".format(i), 12f, Color.WHITE, true).apply {
            background = Ui.rect(0x3852B54B, d(3).toFloat(), 1, 0x9952B54B.toInt()); setPadding(d(5), 0, d(5), 0) })
        num.addView(Ui.text(this, s, 11f, 0xFFCFCFCF.toInt(), true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }, Ui.llp(-2, -2, d(6)))
        tile.addView(num, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        tile.setOnFocusChangeListener { v, f ->
            v.background = Ui.rect(0xFF0D0D0D.toInt(), d(4).toFloat(), d(if (f) 3 else 2), if (f) Ui.ACCENT else 0xFF2F5F2A.toInt())
            v.animate().scaleX(if (f) 1.04f else 1f).scaleY(if (f) 1.04f else 1f).setDuration(150).start()
            v.translationZ = if (f) 10f else 0f
        }
        return tile
    }

    // ---------- Inicio en la tele (estilo Google TV): fondo y ficha del título marcado, filas debajo ----------
    private fun drawHomeTv(type: String?) {
        val all = Catalog.newest(Catalog.items.filter { type == null || it.type == type })
        val screenH = resources.displayMetrics.heightPixels
        val screenW = resources.displayMetrics.widthPixels
        val bg = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        page.addView(bg, FrameLayout.LayoutParams(-1, (screenH * 0.78).toInt(), Gravity.TOP or Gravity.END))
        page.addView(View(this).apply { background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(0xFF050608.toInt(), 0xD9050608.toInt(), 0x40050608, 0x00050608)) }, FrameLayout.LayoutParams(-1, -1))
        page.addView(View(this).apply { background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(0xFF050608.toInt(), 0xFF050608.toInt(), 0x00050608)) }, FrameLayout.LayoutParams(-1, (screenH * 0.62).toInt(), Gravity.BOTTOM))
        if (all.isEmpty()) {
            page.addView(Ui.text(this, "Todavía no hay títulos.", 18f, Ui.MUTED), FrameLayout.LayoutParams(-2, -2).apply { leftMargin = d(48); topMargin = d(110) }); return
        }
        // Ficha del título marcado
        val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val tTitle = Ui.text(this, "", 38f, Color.WHITE, true).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END; setShadowLayer(16f, 0f, 3f, Color.BLACK) }
        val tMeta = Ui.text(this, "", 15f, 0xFFC9D0DC.toInt())
        val tOver = Ui.text(this, "", 15f, 0xFFDDE2EA.toInt()).apply { maxLines = 3; ellipsize = android.text.TextUtils.TruncateAt.END; setLineSpacing(0f, 1.2f) }
        info.addView(tTitle, LinearLayout.LayoutParams((screenW * 0.55).toInt(), -2))
        info.addView(tMeta, Ui.llp(-2, -2, 0, d(6)))
        info.addView(tOver, LinearLayout.LayoutParams((screenW * 0.45).toInt(), -2).apply { topMargin = d(10) })
        page.addView(info, FrameLayout.LayoutParams(-2, -2).apply { leftMargin = d(48); topMargin = d(92) })
        var shown: Title? = null
        val showInfo = Runnable {
            val t = shown ?: return@Runnable
            tTitle.text = t.name
            tMeta.text = listOfNotNull(t.year.takeIf { it.isNotBlank() }, if (t.isSeries) (if (t.saga) "Saga" else "Serie") else "Película",
                t.genres.take(3).joinToString(", ").takeIf { it.isNotBlank() }, t.rating.takeIf { it.isNotBlank() && it != "0" }?.let { "★ $it" }).joinToString("  ·  ")
            tOver.text = t.overview
            Img.load(bg, Api.img(t.backdrop ?: t.poster, true), screenW)
        }
        fun pick(t: Title) { shown = t; handler.removeCallbacks(showInfo); handler.postDelayed(showInfo, 220) }
        pick(all.firstOrNull { it.backdrop != null } ?: all.first())

        // Filas en la mitad de abajo; la fila marcada sube arriba del todo
        val rowsH = (screenH * 0.5).toInt()
        val scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false; clipChildren = false; isFocusable = false }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 0, 0, rowsH); clipChildren = false; clipToPadding = false }
        scroll.addView(col)
        page.addView(scroll, FrameLayout.LayoutParams(-1, rowsH, Gravity.BOTTOM))
        val onCard: (Title, View, View) -> Unit = { t, _, block -> pick(t); scroll.smoothScrollTo(0, block.top) }
        if (type == null && Catalog.cont.isNotEmpty()) addRow(col, "Seguir viendo", Catalog.cont, wide = true, sub = { t ->
            if (t.isSeries && !t.saga) "T${t.season}:E${t.episode}" else null }, onCard = onCard) { t -> t.fileId?.let(::play) ?: open(t) }
        if (type == null && Catalog.mylist.isNotEmpty()) addRow(col, "Mi lista", Catalog.mylist, onCard = onCard)
        addRow(col, "Novedades", all.take(20), onCard = onCard)
        for (s in Catalog.sections) {
            val list = Catalog.newest(Catalog.items.filter { it.section == s && (type == null || it.type == type) })
            if (list.isNotEmpty()) addRow(col, s, list.take(24), more = if (list.size > 24) s else null, onCard = onCard)
        }
        handler.post { (col.getChildAt(0) as? ViewGroup)?.let { b -> ((b.getChildAt(1) as? ViewGroup)?.getChildAt(0) as? ViewGroup)?.getChildAt(0)?.requestFocus() } }
    }

    // ---------- Categorías ----------
    private fun drawSections() {
        val scroll = ScrollView(this)
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(d(48), d(40), d(48), d(40)) }
        scroll.addView(col)
        page.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        col.addView(Ui.text(this, "Categorías", 30f, Color.WHITE, true), Ui.llp(-2, -2, 0, 0, 0, d(20)))
        var line: LinearLayout? = null
        val per = if (side) 3 else 2
        Catalog.sections.forEachIndexed { i, s ->
            if (i % per == 0) { line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }; col.addView(line, Ui.llp(-1, -2, 0, 0, 0, d(12))) }
            val n = Catalog.items.count { it.section == s }
            val b = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; isFocusable = true; isClickable = true
                setPadding(d(22), d(20), d(22), d(20))
                background = Ui.focusBg(this@MainActivity, Ui.BG3, 0xFF1F2633.toInt(), 12)
                setOnClickListener { show("section", s) }
            }
            b.addView(Ui.text(this, s, 19f, Color.WHITE, true))
            b.addView(Ui.text(this, "$n título" + if (n == 1) "" else "s", 13f, Ui.MUTED), Ui.llp(-2, -2, 0, d(4)))
            line?.addView(b, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = d(12) })
        }
        handler.post { col.getChildAt(1)?.let { (it as? LinearLayout)?.getChildAt(0)?.requestFocus() } }
    }

    // ---------- Cuadrícula (una categoría, Mi lista, resultados de búsqueda) ----------
    private fun grid(list: List<Title>): RecyclerView {
        val w = cardWidth()
        val avail = resources.displayMetrics.widthPixels - d(80)
        val span = (avail / (w + d(14))).coerceAtLeast(2)
        val rv = RecyclerView(this).apply {
            layoutManager = GridLayoutManager(this@MainActivity, span)
            setPadding(d(40), d(8), d(40), d(40)); clipToPadding = false; clipChildren = false
            isFocusable = false; descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        }
        rv.adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun getItemCount() = list.size
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
                object : RecyclerView.ViewHolder(FrameLayout(this@MainActivity).apply {
                    layoutParams = RecyclerView.LayoutParams(-1, -2); setPadding(d(7), d(8), d(7), d(8)); clipChildren = false
                }) {}
            override fun onBindViewHolder(h: RecyclerView.ViewHolder, pos: Int) {
                val f = h.itemView as FrameLayout
                f.removeAllViews()
                val t = list[pos]
                f.addView(Ui.poster(this@MainActivity, t, w, false, t.year) { open(t) }, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL))
            }
        }
        return rv
    }

    private fun drawGrid(title: String, list: List<Title>, empty: String = "No hay títulos.") {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(Ui.text(this, title, 30f, Color.WHITE, true), Ui.llp(-2, -2, d(48), d(36), 0, d(10)))
        if (list.isEmpty()) col.addView(Ui.text(this, empty, 17f, Ui.MUTED), Ui.llp(-2, -2, d(48), d(10)))
        else {
            val rv = grid(list)
            col.addView(rv, LinearLayout.LayoutParams(-1, 0, 1f))
            rv.post { rv.getChildAt(0)?.let { (it as? ViewGroup)?.getChildAt(0)?.requestFocus() } }
        }
        page.addView(col, FrameLayout.LayoutParams(-1, -1))
    }

    // ---------- Buscar ----------
    private fun norm(s: String) = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")

    private fun drawSearch() {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(Ui.text(this, "Buscar", 30f, Color.WHITE, true), Ui.llp(-2, -2, d(48), d(36), 0, d(12)))
        val input = EditText(this).apply {
            hint = "Título de la película o serie…"; setHintTextColor(Ui.MUTED); setTextColor(Color.WHITE); textSize = 19f
            setSingleLine(); imeOptions = EditorInfo.IME_ACTION_SEARCH
            setPadding(d(18), d(14), d(18), d(14))
            background = Ui.focusBg(this@MainActivity, Ui.BG3, Ui.BG3, 10)
        }
        col.addView(input, Ui.llp(-1, -2, d(48), 0, d(48), d(12)))
        val results = FrameLayout(this)
        col.addView(results, LinearLayout.LayoutParams(-1, 0, 1f))
        page.addView(col, FrameLayout.LayoutParams(-1, -1))
        val run = Runnable {
            val q = norm(input.text.toString().trim())
            results.removeAllViews()
            if (q.length < 2) {
                results.addView(Ui.text(this, "Escribe al menos 2 letras.", 16f, Ui.MUTED), FrameLayout.LayoutParams(-2, -2).apply { leftMargin = d(48) })
                return@Runnable
            }
            val found = Catalog.items.filter { norm(it.name).contains(q) }.sortedBy { !norm(it.name).startsWith(q) }
            if (found.isEmpty()) results.addView(Ui.text(this, "Sin resultados.", 16f, Ui.MUTED), FrameLayout.LayoutParams(-2, -2).apply { leftMargin = d(48) })
            else results.addView(grid(found), FrameLayout.LayoutParams(-1, -1))
        }
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { handler.removeCallbacks(run); handler.postDelayed(run, 300) }
        })
        input.setOnEditorActionListener { _, _, _ -> handler.removeCallbacks(run); run.run(); results.requestFocus(); true }
        run.run()
        input.requestFocus()
    }

    // ---------- Ajustes ----------
    private fun drawSettings() {
        val scroll = ScrollView(this)
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(d(48), d(36), d(48), d(36)) }
        scroll.addView(col)
        page.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        col.addView(Ui.text(this, "Ajustes", 30f, Color.WHITE, true), Ui.llp(-2, -2, 0, 0, 0, d(20)))
        col.addView(Ui.text(this, "👑  Modo VIP siempre activado: sin publicidad ni ventanas emergentes en los reproductores.", 15f, Ui.TEXT, true), Ui.llp(-2, -2, 0, 0, 0, d(22)))
        lateinit var auto: TextView
        auto = Ui.button(this, autoText()) {
            App.prefs(this).edit().putBoolean("autoplay", !App.prefs(this).getBoolean("autoplay", true)).apply(); auto.text = autoText()
        }
        col.addView(auto, Ui.llp(-2, -2, 0, 0, 0, d(6)))
        col.addView(Ui.text(this, "Al abrir una película, la app pulsa Play sola en el reproductor del servidor.", 14f, Ui.MUTED), Ui.llp(-2, -2, 0, 0, 0, d(22)))
        col.addView(Ui.button(this, "↻  Actualizar catálogo") { loading("Actualizando…"); loadCatalog { show("home") } }, Ui.llp(-2, -2, 0, 0, 0, d(12)))
        col.addView(Ui.button(this, "Cambiar servidor") { changeServer() }, Ui.llp(-2, -2, 0, 0, 0, d(12)))
        col.addView(Ui.button(this, "Cerrar sesión") {
            Api.run({ try { Api.postJson("/api/logout") } catch (_: Exception) {} }, {
                CookieManager.getInstance().removeAllCookies(null); CookieManager.getInstance().flush(); showLogin()
            })
        }, Ui.llp(-2, -2, 0, 0, 0, d(12)))
        col.addView(Ui.button(this, "Salir de la app") { finish() }, Ui.llp(-2, -2, 0, 0, 0, d(24)))
        col.addView(Ui.text(this, "Versión ${BuildConfig.VERSION_NAME} · ${Api.base}", 13f, Ui.MUTED))
        col.getChildAt(2)?.requestFocus()
    }
    private fun autoText() = if (App.prefs(this).getBoolean("autoplay", true)) "▶  Reproducción automática: activada" else "Reproducción automática: desactivada"
    private fun vipText() = if (AdBlock.vip) "👑  Modo VIP: activado" else "Modo VIP: desactivado"

    // ---------- Inicio de sesión ----------
    private fun showLogin() {
        nav?.let { root.removeView(it) }; nav = null
        (page.layoutParams as FrameLayout.LayoutParams).apply { leftMargin = 0; topMargin = 0; bottomMargin = 0 }; page.requestLayout()
        page.removeAllViews()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(d(32), d(32), d(32), d(32))
            background = Ui.rect(Ui.BG2, d(16).toFloat(), 1, 0xFF222838.toInt())
        }
        box.addView(Ui.text(this, "NubeCine", 30f, Color.WHITE, true))
        box.addView(Ui.text(this, "Inicia sesión para ver el catálogo", 15f, Ui.MUTED), Ui.llp(-2, -2, 0, d(4), 0, d(20)))
        fun field(h: String, pass: Boolean = false) = EditText(this).apply {
            hint = h; setHintTextColor(Ui.MUTED); setTextColor(Color.WHITE); setSingleLine(); textSize = 17f
            inputType = if (pass) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_CLASS_TEXT
            setPadding(d(16), d(12), d(16), d(12)); background = Ui.focusBg(this@MainActivity, Ui.BG, Ui.BG, 8)
        }
        val user = field("Usuario"); val pass = field("Contraseña", true)
        val code = field("Código de verificación (2FA)").apply { visibility = View.GONE; inputType = InputType.TYPE_CLASS_NUMBER }
        val err = Ui.text(this, "", 14f, 0xFFFF6B6B.toInt())
        box.addView(user, Ui.llp(-1, -2, 0, 0, 0, d(10)))
        box.addView(pass, Ui.llp(-1, -2, 0, 0, 0, d(10)))
        box.addView(code, Ui.llp(-1, -2, 0, 0, 0, d(10)))
        box.addView(err, Ui.llp(-1, -2, 0, 0, 0, d(8)))
        val go = Ui.button(this, "Entrar", true) {
            err.text = ""
            val body = JSONObject().put("username", user.text.toString().trim()).put("password", pass.text.toString())
            if (code.visibility == View.VISIBLE) body.put("code", code.text.toString().trim())
            Api.run({ Api.postJson("/api/login", body) }, { buildShellAgain(); loading("Cargando…"); loadCatalog { show("home") } }) { e ->
                if (e is Api.HttpError && e.body?.optBoolean("need2fa") == true) { code.visibility = View.VISIBLE; code.requestFocus() }
                err.text = e.message ?: "No se pudo entrar"
            }
        }
        box.addView(go, Ui.llp(-1, -2))
        pass.setOnEditorActionListener { _, _, _ -> go.performClick(); true }
        val wrap = FrameLayout(this)
        wrap.addView(box, FrameLayout.LayoutParams(d(420).coerceAtMost(resources.displayMetrics.widthPixels - d(32)), -2, Gravity.CENTER))
        page.addView(ScrollView(this).apply { isFillViewport = true; addView(wrap) }, FrameLayout.LayoutParams(-1, -1))
        user.requestFocus()
    }

    private fun buildShellAgain() {
        (page.layoutParams as FrameLayout.LayoutParams).apply { if (!side) bottomMargin = d(64) }
        page.requestLayout()
    }

    // ---------- Mando y ciclo de vida ----------
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val bar = nav
        if (event.keyCode == KeyEvent.KEYCODE_BACK && bar != null) {
            if (event.action == KeyEvent.ACTION_UP) {
                when {
                    // Tele: Atrás primero sube a las pestañas (como en Google TV)
                    side && !bar.hasFocus() -> (navItems.firstOrNull { it.first == current || (current == "section" && it.first == "cats") }?.second ?: navItems.first().second).requestFocus()
                    current != "home" -> show("home")
                    else -> finish()
                }
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) App.immersive(this)
    }

    override fun onResume() {
        super.onResume()
        handler.removeCallbacks(periodicUpdate)
        periodicUpdate.run() // busca y descarga actualizaciones de la app
        // Al volver de una ficha o del reproductor: catálogo al día (Seguir viendo, Mi lista…)
        if (nav != null && System.currentTimeMillis() - Catalog.loadedAt > 30_000) {
            Api.run({ Catalog.load() }, { if (current in listOf("home", "movies", "series", "mylist")) show(current) })
        }
        // Tiempo real: en cuanto la web tiene contenido nuevo o cambiado, la app lo muestra
        Live.start { v, added -> liveRefresh(v, added) }
    }

    private fun liveRefresh(version: Int, added: List<String>) {
        Live.catalogVersion = version
        if (nav == null) return
        Api.run({ Catalog.load() }, {
            if (current in listOf("home", "movies", "series", "mylist")) show(current)
            if (added.isNotEmpty()) android.widget.Toast.makeText(this, "Nuevo: " + added.joinToString(", "), android.widget.Toast.LENGTH_LONG).show()
        })
    }

    override fun onPause() {
        super.onPause()
        Live.stop()
        handler.removeCallbacks(periodicUpdate)
        CookieManager.getInstance().flush()
    }

    companion object { private const val HERO_PLAY = 0x7f0a1001 }
}
