package com.nubecine.tv

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject

/** Ficha de una película o serie: portada, sinopsis, Reproducir, Mi lista y episodios */
class DetailActivity : Activity() {
    private lateinit var content: LinearLayout
    private lateinit var episodes: LinearLayout
    private lateinit var seasonsRow: LinearLayout
    private var data: JSONObject? = null
    private val titleId by lazy { intent.getStringExtra("titleId").orEmpty() }

    private fun d(v: Number) = Ui.dp(this, v)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        App.immersive(this)
        val root = FrameLayout(this).apply { setBackgroundColor(Ui.BG) }
        val bg = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        root.addView(bg, FrameLayout.LayoutParams(-1, -1))
        root.addView(View(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(0xF2050608.toInt(), 0xB3050608.toInt(), 0x33050608))
        }, FrameLayout.LayoutParams(-1, -1))
        root.addView(View(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(0xFF050608.toInt(), 0x00050608))
        }, FrameLayout.LayoutParams(-1, -1))
        val scroll = ScrollView(this).apply { isFillViewport = true; isVerticalScrollBarEnabled = false }
        content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(d(56), d(48), d(56), d(48)) }
        scroll.addView(content)
        root.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        content.addView(Ui.text(this, "Cargando…", 18f, Ui.MUTED))
        val t = Catalog.items.firstOrNull { it.id == titleId }
        Img.load(bg, Api.img(t?.backdrop ?: t?.poster, true), resources.displayMetrics.widthPixels)
        load()
    }

    private fun load() {
        Api.run({ Api.getJson("/api/title/$titleId") }, { draw(it) }) {
            Toast.makeText(this, "No se pudo cargar: ${it.message}", Toast.LENGTH_LONG).show(); finish()
        }
    }

    private fun play(fileId: String) = startActivity(Intent(this, PlayerActivity::class.java).putExtra("fileId", fileId))

    private fun draw(o: JSONObject) {
        data = o
        content.removeAllViews()
        val t = Title.of(o)
        val wide = resources.displayMetrics.widthPixels
        content.addView(Ui.text(this, t.name.uppercase(), 38f, Color.WHITE, true).apply { setShadowLayer(16f, 0f, 4f, Color.BLACK) },
            LinearLayout.LayoutParams((wide * 0.7).toInt(), -2))
        val meta = listOfNotNull(
            t.year.takeIf { it.isNotBlank() },
            if (t.isSeries) (if (t.saga) "Saga" else "${t.seasonCount} temporada" + (if (t.seasonCount == 1) "" else "s")) else "Película",
            t.genres.take(3).joinToString(", ").takeIf { it.isNotBlank() },
            t.rating.takeIf { it.isNotBlank() && it != "0" }?.let { "★ $it" },
        ).joinToString("  ·  ")
        content.addView(Ui.text(this, meta, 16f, 0xFFC9D0DC.toInt()), Ui.llp(-2, -2, 0, d(8)))
        if (t.overview.isNotBlank()) content.addView(Ui.text(this, t.overview, 16f, 0xFFDDE2EA.toInt()).apply {
            maxLines = 5; ellipsize = android.text.TextUtils.TruncateAt.END; setLineSpacing(0f, 1.25f)
        }, LinearLayout.LayoutParams((wide * 0.55).toInt().coerceAtLeast(d(300)), -2).apply { topMargin = d(16) })

        val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val target = playTarget(o)
        val first = Ui.button(this, "▶  ${target.second}", true) { target.first?.let(::play) ?: Toast.makeText(this, "Aún no tiene reproductor", Toast.LENGTH_SHORT).show() }
        buttons.addView(first)
        var inList = o.optBoolean("inList")
        lateinit var listBtn: TextView
        listBtn = Ui.button(this, if (inList) "✓  En mi lista" else "+  Mi lista") {
            Api.run({ Api.postJson("/api/mylist/$titleId") }, { r ->
                inList = r.optBoolean("inList"); listBtn.text = if (inList) "✓  En mi lista" else "+  Mi lista"
                Catalog.loadedAt = 0 // se recarga al volver al inicio
            })
        }
        buttons.addView(listBtn, Ui.llp(-2, -2, d(12)))
        content.addView(buttons, Ui.llp(-2, -2, 0, d(26)))
        first.requestFocus()
        // Desde «Reproducir» de la portada: se abre el vídeo directamente
        if (intent.getBooleanExtra("autoplay", false)) { intent.removeExtra("autoplay"); target.first?.let(::play) }

        val seasons = o.optJSONArray("seasons")
        if (seasons != null && seasons.length() > 0) {
            seasonsRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            if (seasons.length() > 1) {
                content.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(seasonsRow) }, Ui.llp(-1, -2, 0, d(36)))
            }
            episodes = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            content.addView(episodes, Ui.llp(-1, -2, 0, d(18)))
            val current = target.third
            var startIdx = 0
            for (i in 0 until seasons.length()) {
                val s = seasons.getJSONObject(i)
                val n = s.optInt("season")
                if (n == current) startIdx = i
                seasonsRow.addView(Ui.button(this, if (o.optBoolean("saga")) "Películas" else "Temporada $n") { showSeason(s) }, Ui.llp(-2, -2, 0, 0, d(10)))
            }
            showSeason(seasons.getJSONObject(startIdx))
        }
    }

    /** Qué se reproduce con el botón principal: (fileId, texto, temporada) */
    private fun playTarget(o: JSONObject): Triple<String?, String, Int> {
        if (o.optString("type") != "series") {
            val p = o.optJSONObject("progress")
            val started = p != null && p.optDouble("t") > 30 && p.optDouble("d") > 0 && p.optDouble("t") / p.optDouble("d") < 0.93
            return Triple(o.optString("fileId").takeIf { it.isNotBlank() && it != "null" }, if (started) "Continuar" else "Reproducir", 0)
        }
        val saga = o.optBoolean("saga")
        val cont = Catalog.cont.firstOrNull { it.id == titleId && it.fileId != null }
        val seasons = o.optJSONArray("seasons")
        if (cont != null) return Triple(cont.fileId, if (saga) "Continuar" else "Continuar T${cont.season}:E${cont.episode}", cont.season)
        val s0 = seasons?.optJSONObject(0)
        val e0 = s0?.optJSONArray("episodes")?.optJSONObject(0)
        return Triple(e0?.optString("fileId"), if (saga) "Ver" else "Ver T${s0?.optInt("season") ?: 1}:E${e0?.optInt("episode") ?: 1}", s0?.optInt("season") ?: 1)
    }

    private fun showSeason(s: JSONObject) {
        episodes.removeAllViews()
        val eps = s.optJSONArray("episodes") ?: return
        val saga = data?.optBoolean("saga") == true
        for (i in 0 until eps.length()) {
            val e = eps.getJSONObject(i)
            val fid = e.optString("fileId")
            val p = e.optJSONObject("progress")
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                isFocusable = true; isClickable = true
                setPadding(d(18), d(14), d(18), d(14))
                background = Ui.focusBg(this@DetailActivity, 0x14FFFFFF, 0x33FFFFFF, 10)
                setOnClickListener { play(fid) }
            }
            row.addView(Ui.text(this, "${e.optInt("episode")}", 22f, Ui.MUTED, true).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(d(48), -2))
            // Imagen del capítulo (TMDB)
            val still = e.optString("still").takeIf { it.startsWith("http") }
            if (still != null) {
                val iv = android.widget.ImageView(this).apply {
                    scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                    background = Ui.rect(0x22FFFFFF, d(6).toFloat()); clipToOutline = true
                }
                Img.load(iv, still, d(160))
                row.addView(iv, LinearLayout.LayoutParams(d(160), d(90)).apply { leftMargin = d(8) })
            }
            val name = e.optString("name").takeIf { it.isNotBlank() && it != "null" } ?: if (saga) "Película ${e.optInt("episode")}" else "Episodio ${e.optInt("episode")}"
            val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            col.addView(Ui.text(this, name, 17f, Color.WHITE, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
            val info = listOfNotNull(
                if (saga) null else "T${e.optInt("season")} · E${e.optInt("episode")}",
                e.optInt("runtime").takeIf { it > 0 }?.let { "$it min" },
                e.optString("airDate").takeIf { it.length >= 10 }?.let { it.substring(8, 10).trimStart('0') + "/" + it.substring(5, 7) + "/" + it.substring(0, 4) },
            ).joinToString(" · ")
            if (info.isNotBlank()) col.addView(Ui.text(this, info, 13f, Ui.MUTED), Ui.llp(-1, -2, 0, d(2)))
            e.optString("overview").takeIf { it.isNotBlank() && it != "null" }?.let {
                col.addView(Ui.text(this, it, 13f, 0xFFB8BFCA.toInt()).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }, Ui.llp(-1, -2, 0, d(4)))
            }
            row.addView(col, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = d(14) })
            if (p != null && p.optDouble("t") > 0) row.addView(Ui.text(this, "visto", 13f, Ui.ACCENT, true), Ui.llp(-2, -2, d(12)))
            row.addView(Ui.text(this, "▶", 18f, Color.WHITE), Ui.llp(-2, -2, d(16)))
            episodes.addView(row, Ui.llp(-1, -2, 0, 0, 0, d(8)))
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) App.immersive(this)
    }
}
