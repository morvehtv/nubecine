package com.nubecine.tv

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.util.LruCache
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/** Colores y piezas del diseño de la app (estilo TV, acento azul) */
object Ui {
    const val BG = 0xFF050608.toInt()
    const val BG2 = 0xFF0E1117.toInt()
    const val BG3 = 0xFF171B24.toInt()
    const val TEXT = 0xFFF2F4F8.toInt()
    const val MUTED = 0xFF9AA2B1.toInt()
    const val ACCENT = 0xFF2F80FF.toInt()

    fun dp(c: Context, v: Number): Int = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), c.resources.displayMetrics).toInt()

    fun rect(color: Int, radius: Float, stroke: Int = 0, strokeColor: Int = 0) = GradientDrawable().apply {
        setColor(color); cornerRadius = radius
        if (stroke > 0) setStroke(stroke, strokeColor)
    }

    /** Fondo que se marca en azul al tener el foco (mando) o al pulsarlo */
    fun focusBg(c: Context, normal: Int, focused: Int = normal, radius: Int = 10, ring: Boolean = true): StateListDrawable {
        val r = dp(c, radius).toFloat()
        val on = rect(focused, r, if (ring) dp(c, 3) else 0, ACCENT)
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), on)
            addState(intArrayOf(android.R.attr.state_pressed), on)
            addState(intArrayOf(), rect(normal, r))
        }
    }

    fun text(c: Context, s: CharSequence, size: Float = 16f, color: Int = TEXT, bold: Boolean = false) = TextView(c).apply {
        text = s; textSize = size; setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    /** Botón grande (Reproducir, Mi lista…). primary = blanco que pasa a azul con el foco */
    fun button(c: Context, label: String, primary: Boolean = false, onClick: () -> Unit) = TextView(c).apply {
        text = label; textSize = 17f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
        setPadding(dp(c, 22), dp(c, 12), dp(c, 22), dp(c, 12))
        isFocusable = true; isClickable = true
        val r = dp(c, 8).toFloat()
        background = StateListDrawable().apply {
            val on = rect(ACCENT, r)
            addState(intArrayOf(android.R.attr.state_focused), on)
            addState(intArrayOf(android.R.attr.state_pressed), on)
            addState(intArrayOf(), rect(if (primary) Color.WHITE else 0x33FFFFFF, r))
        }
        val normalColor = if (primary) Color.BLACK else TEXT
        setTextColor(normalColor)
        setOnFocusChangeListener { v, f -> (v as TextView).setTextColor(if (f) Color.WHITE else normalColor) }
        setOnClickListener { onClick() }
    }

    fun lp(w: Int, h: Int, l: Int = 0, t: Int = 0, r: Int = 0, b: Int = 0) =
        ViewGroup.MarginLayoutParams(w, h).apply { setMargins(l, t, r, b) }
    fun llp(w: Int, h: Int, l: Int = 0, t: Int = 0, r: Int = 0, b: Int = 0) =
        LinearLayout.LayoutParams(w, h).apply { setMargins(l, t, r, b) }

    /** Póster: imagen 2:3 con borde azul y zoom al recibir el foco */
    fun poster(c: Context, t: Title, width: Int, wide: Boolean = false, sub: String? = null, onFocus: ((View) -> Unit)? = null, onClick: () -> Unit): View {
        val box = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; isFocusable = true; isClickable = true }
        val h = if (wide) width * 9 / 16 else width * 3 / 2
        val frame = FrameLayout(c).apply { background = rect(BG3, dp(c, 6).toFloat()); clipToOutline = true; setPadding(dp(c, 3), dp(c, 3), dp(c, 3), dp(c, 3)) }
        val ph = text(c, t.name, 14f, TEXT, true).apply { gravity = Gravity.CENTER; setPadding(dp(c, 8), 0, dp(c, 8), 0) }
        frame.addView(ph, FrameLayout.LayoutParams(-1, -1))
        val img = ImageView(c).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        frame.addView(img, FrameLayout.LayoutParams(-1, -1))
        if (t.isSeries && !wide) frame.addView(text(c, if (t.saga) "SAGA" else "SERIE", 10f, Color.WHITE, true).apply {
            background = rect(ACCENT, dp(c, 4).toFloat()); setPadding(dp(c, 6), dp(c, 2), dp(c, 6), dp(c, 2))
        }, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply { setMargins(0, dp(c, 8), dp(c, 8), 0) })
        if (t.d > 0 && t.t > 0) frame.addView(View(c).apply { setBackgroundColor(ACCENT) },
            FrameLayout.LayoutParams((width * (t.t / t.d).coerceIn(0.03, 1.0)).toInt(), dp(c, 4), Gravity.BOTTOM))
        box.addView(frame, LinearLayout.LayoutParams(width, h))
        val label = text(c, t.name, 13f, 0xFFCFD5E1.toInt(), true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
        box.addView(label, LinearLayout.LayoutParams(width, -2).apply { topMargin = dp(c, 6) })
        if (!sub.isNullOrBlank()) box.addView(text(c, sub, 12f, MUTED).apply { maxLines = 1 }, LinearLayout.LayoutParams(width, -2))
        Img.load(img, Api.img(if (wide) (t.backdrop ?: t.poster) else t.poster, wide), width)
        box.setOnFocusChangeListener { v, f ->
            v.animate().scaleX(if (f) 1.08f else 1f).scaleY(if (f) 1.08f else 1f).setDuration(150).start()
            v.translationZ = if (f) 10f else 0f
            frame.background = if (f) rect(BG3, dp(c, 6).toFloat(), dp(c, 3), ACCENT) else rect(BG3, dp(c, 6).toFloat())
            label.setTextColor(if (f) Color.WHITE else 0xFFCFD5E1.toInt())
            if (f) onFocus?.invoke(v)
        }
        box.setOnClickListener { onClick() }
        return box
    }
}

/** Carga de imágenes con caché en memoria (sin librerías) */
object Img {
    private val cache = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 6).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val pool = Executors.newFixedThreadPool(4)

    fun load(view: ImageView, url: String?, width: Int) {
        view.tag = url
        view.setImageDrawable(null)
        if (url == null) return
        cache.get(url)?.let { view.setImageBitmap(it); return }
        pool.execute {
            val b = try { fetch(url, width) } catch (_: Exception) { null }
            if (b != null) {
                cache.put(url, b)
                view.post { if (view.tag == url) { view.alpha = 0f; view.setImageBitmap(b); view.animate().alpha(1f).setDuration(200).start() } }
            }
        }
    }

    private fun fetch(url: String, width: Int): Bitmap? {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 20000
        if (url.startsWith(Api.base)) Api.cookie()?.let { c.setRequestProperty("Cookie", it) }
        val bytes = c.inputStream.use { it.readBytes() }
        c.disconnect()
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        var s = 1
        while (width > 0 && o.outWidth / (s * 2) >= width) s *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = s; inPreferredConfig = Bitmap.Config.RGB_565 })
    }
}
