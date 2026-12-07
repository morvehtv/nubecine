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
        val collapsed = d(84)
        root.addView(page, FrameLayout.LayoutParams(-1, -1).apply {
            if (side) leftMargin = collapsed else bottomMargin = d(64)
        })
        setContentView(root)
    }

    private fun buildNav() {
        if (nav != null) return
        navItems.clear()
        val items = listOf("home" to ("⌂" to "Inicio"), "cats" to ("▦" to "Categorías"), "mylist" to ("♥" to "Mi lista"),
            "search" to ("⌕" to "Buscar"), "settings" to ("⚙" to "Ajustes"))
        val bar = LinearLayout(this).apply {
            orientation = if (side) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            gravity = if (side) Gravity.CENTER_VERTICAL else Gravity.CENTER
            setPadding(d(12), d(20), d(12), d(20))
            background = if (side) GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(0xFA050608.toInt(), 0xE6050608.toInt()))
            else Ui.rect(0xF5050608.toInt(), 0f)
        }
        if (side) bar.addView(Ui.text(this, "N", 26f, Ui.ACCENT, true).apply { gravity = Gravity.CENTER },
            LinearLayout.LayoutParams(d(60), d(60)).apply { bottomMargin = d(30) })
        for ((key, v) in items) {
            val item = LinearLayout(this).apply {
                orientation = if (side) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
                gravity = if (side) Gravity.CENTER_VERTICAL else Gravity.CENTER
                isFocusable = true; isClickable = true
                setPadding(d(16), d(12), d(16), d(12))
                background = Ui.focusBg(this@MainActivity, Color.TRANSPARENT, Color.WHITE, 10, ring = false)
            }
            val icon = Ui.text(this, v.first, if (side) 24f else 20f, Ui.MUTED, true).apply { gravity = Gravity.CENTER }
            val label = Ui.text(this, v.second, if (side) 18f else 11f, Ui.MUTED, true).apply { maxLines = 1 }
            item.addView(icon, LinearLayout.LayoutParams(d(28), -2))
            item.addView(label, if (side) Ui.llp(-2, -2, d(18)) else Ui.llp(-2, -2))
            if (side) label.visibility = View.GONE
            item.setOnClickListener { show(key) }
            item.setOnFocusChangeListener { _, f ->
                val active = key == current
                icon.setTextColor(if (f) Color.BLACK else if (active) Color.WHITE else Ui.MUTED)
                label.setTextColor(if (f) Color.BLACK else if (active) Color.WHITE else Ui.MUTED)
                if (side) handler.post { expandNav(navItems.any { it.second.hasFocus() }) }
            }
            navItems += key to item
            bar.addView(item, if (side) Ui.llp(-1, -2, 0, d(4), 0, d(4)) else LinearLayout.LayoutParams(0, -1, 1f))
        }
        nav = bar
        root.addView(bar, if (side) FrameLayout.LayoutParams(d(84), -1, Gravity.START) else FrameLayout.LayoutParams(-1, d(64), Gravity.BOTTOM))
    }

    private var navOpen = false
    private fun expandNav(open: Boolean) {
        val bar = nav ?: return
        if (open == navOpen) return
        navOpen = open
        bar.layoutParams = (bar.layoutParams as FrameLayout.LayoutParams).apply { width = d(if (open) 250 else 84) }
        bar.elevation = if (open) d(16).toFloat() else 0f
        for ((_, item) in navItems) item.getChildAt(1).visibility = if (open) View.VISIBLE else View.GONE
    }

    private fun markNav() {
        for ((key, item) in navItems) {
            val c = if (key == current) Color.WHITE else Ui.MUTED
            (item.getChildAt(0) as TextView).setTextColor(if (item.hasFocus()) Color.BLACK else if (key == current) Ui.ACCENT else c)
            (item.getChildAt(1) as TextView).setTextColor(if (item.hasFocus()) Color.BLACK else c)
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
        when (key) {
            "home" -> drawHome()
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

    private fun cardWidth() = if (side) d(150) else ((resources.displayMetrics.widthPixels - d(48)) / 3.3).toInt()

    private fun addRow(col: LinearLayout, title: String, list: List<Title>, wide: Boolean = false, more: String? = null,
                       sub: (Title) -> String? = { null }, click: ((Title) -> Unit)? = null) {
        col.addView(Ui.text(this, title, 21f, Color.WHITE, true), Ui.llp(-2, -2, d(48), d(22), 0, d(4)))
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(d(44), d(10), d(44), d(14)); clipChildren = false; clipToPadding = false }
        val w = if (wide) (cardWidth() * 1.75).toInt() else cardWidth()
        for (t in list) row.addView(Ui.poster(this, t, w, wide, sub(t)) { (click ?: { x -> open(x) })(t) }, Ui.llp(-2, -2, d(6), 0, d(6)))
        if (more != null) row.addView(Ui.button(this, "Ver todo  ›") { show("section", more) }, Ui.llp(-2, -2, d(10), d(80)))
        val hs = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; clipChildren = false; clipToPadding = false; addView(row) }
        col.addView(hs, LinearLayout.LayoutParams(-1, -2))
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
        val avail = resources.displayMetrics.widthPixels - (if (side) d(84) else 0) - d(80)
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
        lateinit var vip: TextView
        vip = Ui.button(this, vipText()) { AdBlock.setVip(this, !AdBlock.vip); vip.text = vipText() }
        col.addView(vip, Ui.llp(-2, -2, 0, 0, 0, d(6)))
        col.addView(Ui.text(this, "El modo VIP bloquea la publicidad y las ventanas emergentes de los reproductores.", 14f, Ui.MUTED), Ui.llp(-2, -2, 0, 0, 0, d(22)))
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
        vip.requestFocus()
    }
    private fun autoText() = if (App.prefs(this).getBoolean("autoplay", true)) "▶  Reproducción automática: activada" else "Reproducción automática: desactivada"
    private fun vipText() = if (AdBlock.vip) "👑  Modo VIP: activado" else "Modo VIP: desactivado"

    // ---------- Inicio de sesión ----------
    private fun showLogin() {
        nav?.let { root.removeView(it) }; nav = null
        (page.layoutParams as FrameLayout.LayoutParams).apply { leftMargin = 0; bottomMargin = 0 }; page.requestLayout()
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
        (page.layoutParams as FrameLayout.LayoutParams).apply { if (side) leftMargin = d(84) else bottomMargin = d(64) }
        page.requestLayout()
    }

    // ---------- Mando y ciclo de vida ----------
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_BACK && nav != null) {
            if (event.action == KeyEvent.ACTION_UP) {
                when {
                    navOpen -> { expandNav(false); page.requestFocus(); page.findFocus() ?: show(current) }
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
            Api.run({ Catalog.load() }, { if (current == "home" || current == "mylist") show(current) })
        }
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(periodicUpdate)
        CookieManager.getInstance().flush()
    }

    companion object { private const val HERO_PLAY = 0x7f0a1001 }
}
