package com.nubecine.tv

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import org.json.JSONObject

/**
 * Reproductor de la app. Pide al servidor los reproductores del vídeo y abre el elegido
 * (en castellano si lo hay) a pantalla completa. Encima, una barra propia que se esconde sola:
 * título, Siguiente y la lista de servidores.
 */
class PlayerActivity : Activity() {
    private lateinit var root: FrameLayout
    private var web: WebView? = null
    private lateinit var topBar: LinearLayout
    private lateinit var bottomBar: HorizontalScrollView
    private lateinit var servers: LinearLayout
    private lateinit var titleView: TextView
    private lateinit var subView: TextView
    private var vipBtn: TextView? = null
    private var nextBtn: TextView? = null
    private var customView: View? = null
    private var customCallback: WebChromeClient.CustomViewCallback? = null
    private val handler = Handler(Looper.getMainLooper())
    private val hideBars = Runnable { setBars(false) }
    private var barsOn = true
    private var players: List<Pair<String, String>> = emptyList()
    private var pick = 0
    private var nextFile: String? = null
    private var scripts = false
    // Reproductor propio (ExoPlayer) para enlaces directos
    private var exo: ExoPlayer? = null
    private var pv: PlayerView? = null
    private var resumeAt = 0L
    private val saveProgress = object : Runnable {
        override fun run() {
            val p = exo ?: return
            if (p.duration > 0 && p.currentPosition > 5000) {
                val body = JSONObject().put("fileId", fileId).put("t", p.currentPosition / 1000.0).put("d", p.duration / 1000.0)
                Api.run({ Api.postJson("/api/progress", body) }, {})
            }
            handler.postDelayed(this, 15000)
        }
    }
    private val fileId by lazy { intent.getStringExtra("fileId").orEmpty() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        App.immersive(this)
        if (!App.isTv(this)) requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        setContentView(root)
        buildBars()
        titleView.text = "Cargando…"
        Api.run({ Api.getJson("/api/play/$fileId") }, ::start) { e ->
            Toast.makeText(this, "No se pudo abrir: ${e.message}", Toast.LENGTH_LONG).show(); finish()
        }
    }

    private fun d(v: Number) = Ui.dp(this, v)

    private fun buildBars() {
        topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(d(24), d(18), d(24), d(28))
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xE6000000.toInt(), 0x00000000))
        }
        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(d(18), 0, d(18), 0) }
        titleView = Ui.text(this, "", 20f, Color.WHITE, true).apply { maxLines = 1 }
        subView = Ui.text(this, "", 14f, Ui.MUTED).apply { maxLines = 1 }
        titles.addView(titleView); titles.addView(subView)
        topBar.addView(titles, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(topBar, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))

        servers = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(d(24), d(28), d(24), d(18)) }
        bottomBar = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            isFocusable = false // solo sus botones se pueden marcar (si no, el mando se quedaba "atrapado" aquí)
            background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(0xE6000000.toInt(), 0x00000000))
            addView(servers)
        }
        root.addView(bottomBar, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
    }

    private fun vipLabel() = if (AdBlock.vip) "👑 VIP" else "VIP: no"

    private fun start(info: JSONObject) {
        val title = info.optString("title")
        titleView.text = title
        subView.text = when {
            info.optBoolean("saga") -> "Película ${info.optInt("episode")}"
            info.optString("type") == "series" -> "T${info.optInt("season")} · E${info.optInt("episode")}" +
                info.optString("episodeName").takeIf { it.isNotBlank() && it != "null" }?.let { " — $it" }.orEmpty()
            else -> ""
        }
        val arr = info.optJSONArray("players")
        players = if (arr == null) emptyList() else (0 until arr.length()).mapNotNull {
            val o = arr.optJSONObject(it) ?: return@mapNotNull null
            o.optString("name") to o.optString("url")
        }.filter { it.second.startsWith("http") }.flatMap { p ->
            // StreamTube: un botón por idioma (se cambia con el mando sin entrar en su menú)
            if (!p.second.contains("streamtube", true)) listOf(p)
            else listOf("ESP" to "Castellano", "LAT" to "Latino", "SUB" to "Subtitulado").map { (code, label) ->
                "$label · StreamTube" to Uri.parse(p.second).buildUpon().clearQuery().apply {
                    val src = Uri.parse(p.second)
                    for (k in src.queryParameterNames) if (k != "lang") appendQueryParameter(k, src.getQueryParameter(k))
                    appendQueryParameter("lang", code)
                }.build().toString()
            }
        }
        if (players.isEmpty()) {
            titleView.text = title
            subView.text = "Este título aún no tiene servidores. Añádelos en el Admin de la web."
            Toast.makeText(this, "«$title» aún no tiene servidores", Toast.LENGTH_LONG).show()
            return
        }
        // Siempre se empieza por un servidor en castellano (nunca «Latino»)
        val cast = Regex("castellano|espa[ñn]ol|españa|\\bes\\b|\\bcast\\b|\\besp\\b", RegexOption.IGNORE_CASE)
        val notCast = Regex("latin|\\blat\\b|mx|sub", RegexOption.IGNORE_CASE)
        pick = players.indexOfFirst { cast.containsMatchIn(it.first + " " + it.second) && !notCast.containsMatchIn(it.first) }.coerceAtLeast(0)
        if (players.none { cast.containsMatchIn(it.first + " " + it.second) }) {
            val last = App.prefs(this).getString("playerHost", null)
            players.indexOfFirst { it.first == last }.takeIf { it >= 0 }?.let { pick = it }
        }
        servers.removeAllViews()
        if (players.size > 1) players.forEachIndexed { i, p ->
            servers.addView(Ui.button(this, p.first.ifBlank { "Servidor ${i + 1}" }) { load(i); showBars(false) }, Ui.llp(-2, -2, 0, 0, d(10)))
        }
        info.optJSONObject("progress")?.let { p ->
            val t = p.optDouble("t"); val d = p.optDouble("d")
            if (t > 30 && (d <= 0 || t / d < 0.93)) resumeAt = (t * 1000).toLong()
        }
        val next = info.optJSONObject("next")
        nextFile = next?.optString("fileId")?.takeIf { it.isNotBlank() }
        if (nextFile != null) {
            nextBtn = Ui.button(this, "Siguiente ›") { playNext() }
            topBar.addView(nextBtn, Ui.llp(-2, -2, d(10)))
        }
        // Se apunta como "visto" para Seguir viendo (el vídeo de otro servicio no informa del minuto)
        if (info.optString("type") == "series") Api.run({ Api.postJson("/api/progress", JSONObject().put("fileId", fileId).put("t", 1).put("d", 100)) }, {})
        load(pick)
        showBars(false)
    }

    private fun playNext() {
        val n = nextFile ?: return
        startActivity(Intent(this, PlayerActivity::class.java).putExtra("fileId", n))
        finish()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWeb() {
        val view = WebView(this)
        web = view
        root.addView(view, 0, FrameLayout.LayoutParams(-1, -1))
        view.setBackgroundColor(Color.BLACK)
        view.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        if (android.os.Build.VERSION.SDK_INT >= 26) view.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
        with(view.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            if (android.os.Build.VERSION.SDK_INT >= 23) offscreenPreRaster = true
            userAgentString = "$userAgentString NubeCineApp/1.0" + (if (App.isTv(this@PlayerActivity)) " Android TV" else "")
        }
        android.webkit.CookieManager.getInstance().setAcceptThirdPartyCookies(view, true)
        view.addJavascriptInterface(object {
            @android.webkit.JavascriptInterface fun tap() = runOnUiThread { tapCenter() }
            @android.webkit.JavascriptInterface fun log(m: String) = diag("js: $m")
            // StreamTube avisa del minuto y del final del vídeo
            @android.webkit.JavascriptInterface fun time(t: Double, d: Double) = runOnUiThread { onTime(t, d) }
            @android.webkit.JavascriptInterface fun ended() = runOnUiThread { if (nextFile != null) playNext() }
        }, "NubePlayer")
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            try {
                WebViewCompat.addDocumentStartJavaScript(view, HIDE_BAR_JS, setOf("*"))
                WebViewCompat.addDocumentStartJavaScript(view, CONTROL_JS, setOf("*"))
                scripts = true
            } catch (_: Exception) {}
        }
        val home = Uri.parse(Api.base).host
        view.webViewClient = object : WebViewClient() {
            // La publicidad no puede llevarse el reproductor a otra página
            override fun shouldOverrideUrlLoading(v: WebView, req: WebResourceRequest): Boolean = req.isForMainFrame
            override fun shouldInterceptRequest(v: WebView, req: WebResourceRequest): WebResourceResponse? {
                val accept = req.requestHeaders?.entries?.firstOrNull { it.key.equals("Accept", true) }?.value
                if (AdBlock.isAd(req.url, home, accept)) return AdBlock.empty()
                // Listas m3u8: se leen para dejar pasar los trozos de vídeo aunque vengan de dominios raros
                if (AdBlock.vip && req.method == "GET" && (req.url.path ?: "").endsWith(".m3u8", true)) return playlist(req)
                return null
            }
        }
        view.webChromeClient = object : WebChromeClient() {
            override fun onShowCustomView(v: View, callback: CustomViewCallback) {
                if (customView != null) { callback.onCustomViewHidden(); return }
                customView = v; customCallback = callback
                root.addView(v, 1, FrameLayout.LayoutParams(-1, -1))
            }
            override fun onHideCustomView() {
                val v = customView ?: return
                root.removeView(v); customView = null; customCallback = null
            }
            // Ventanas emergentes de publicidad: no se abren
            override fun onCreateWindow(v: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: android.os.Message): Boolean = false
        }
    }

    private var lastSave = 0L
    private fun onTime(t: Double, d: Double) {
        if (d <= 0 || System.currentTimeMillis() - lastSave < 15000) return
        lastSave = System.currentTimeMillis()
        val body = JSONObject().put("fileId", fileId).put("t", t).put("d", d)
        Api.run({ Api.postJson("/api/progress", body) }, {})
    }

    private fun markServer(i: Int) {
        players.getOrNull(i)?.let { App.prefs(this).edit().putString("playerHost", it.first).apply() }
        for (k in 0 until servers.childCount) (servers.getChildAt(k) as? TextView)?.let { it.alpha = if (k == i) 1f else 0.6f }
    }

    // ---------- Reproductor propio (ExoPlayer) ----------
    private fun playDirect(url: String) {
        web?.let { it.loadUrl("about:blank"); it.visibility = View.GONE }
        val player = exo ?: ExoPlayer.Builder(this).setSeekBackIncrementMs(10_000).setSeekForwardIncrementMs(10_000).build().also { p ->
            exo = p
            val v = PlayerView(this).apply {
                this.player = p
                useController = true
                controllerShowTimeoutMs = 4000
                setShowNextButton(false); setShowPreviousButton(false)
                setBackgroundColor(Color.BLACK)
                keepScreenOn = true
            }
            pv = v
            root.addView(v, 0, FrameLayout.LayoutParams(-1, -1))
            p.addListener(object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) {
                    Toast.makeText(this@PlayerActivity, "No se puede reproducir el vídeo: ${error.errorCodeName}", Toast.LENGTH_LONG).show()
                    if (players.size > 1) { showBars(true) }
                }
                override fun onPlaybackStateChanged(state: Int) {
                    if (state == Player.STATE_ENDED && nextFile != null) playNext()
                }
            })
        }
        val item = MediaItem.Builder().setUri(url).apply {
            if (url.lowercase().contains(".m3u8")) setMimeType(MimeTypes.APPLICATION_M3U8)
        }.build()
        player.setMediaItem(item, resumeAt)
        resumeAt = 0
        player.prepare()
        player.playWhenReady = true
        handler.removeCallbacks(saveProgress); handler.postDelayed(saveProgress, 15000)
    }

    private fun stopExo() {
        handler.removeCallbacks(saveProgress)
        exo?.release(); exo = null
        pv?.let { root.removeView(it) }; pv = null
        web?.visibility = View.VISIBLE
    }

    /** Descarga una lista m3u8 en nombre del reproductor, apunta sus dominios y se la entrega tal cual */
    private fun playlist(req: WebResourceRequest): WebResourceResponse? = try {
        val url = req.url.toString()
        val c = java.net.URL(url).openConnection() as java.net.HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 20000
        req.requestHeaders?.forEach { (k, v) -> if (!k.equals("Accept-Encoding", true) && !k.equals("Range", true)) c.setRequestProperty(k, v) }
        android.webkit.CookieManager.getInstance().getCookie(url)?.let { c.setRequestProperty("Cookie", it) }
        val code = c.responseCode
        if (code != 200) { c.disconnect(); null } else {
            val text = c.inputStream.bufferedReader().use { it.readText() }
            c.disconnect()
            AdBlock.allowFromPlaylist(text, url)
            val origin = req.requestHeaders?.entries?.firstOrNull { it.key.equals("Origin", true) }?.value ?: "*"
            WebResourceResponse("application/vnd.apple.mpegurl", "utf-8", 200, "OK",
                mapOf("Access-Control-Allow-Origin" to origin, "Access-Control-Allow-Credentials" to "true", "Cache-Control" to "no-cache"),
                java.io.ByteArrayInputStream(text.toByteArray()))
        }
    } catch (_: Exception) { null }

    // Vídeos de Cloudflare Stream: se reproducen con el reproductor propio (ExoPlayer) usando su lista HLS
    private val cfStream = Regex("^/([0-9a-f]{32})(/.*)?$", RegexOption.IGNORE_CASE)
    private fun directUrl(u: String): String? {
        val uri = Uri.parse(u); val host = uri.host ?: return null
        if (!host.endsWith(".cloudflarestream.com") && !host.endsWith("videodelivery.net")) return null
        val uid = cfStream.find(uri.path ?: "")?.groupValues?.get(1) ?: return null
        val h = if (host.endsWith("videodelivery.net")) "videodelivery.net" else host
        return "https://$h/$uid/manifest/video.m3u8"
    }

    private fun load(i: Int) {
        val p = players.getOrNull(i) ?: return
        pick = i
        directUrl(p.second)?.let { playDirect(it); markServer(i); return }
        stopExo()
        if (web == null) createWeb()
        markServer(i)
        val src = p.second.replace("\"", "%22")
        val html = """<!DOCTYPE html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<style>html,body{margin:0;height:100%;background:#000;overflow:hidden}iframe{position:fixed;inset:0;width:100%;height:100%;border:0}</style></head>
<body><iframe src="$src" allow="autoplay; fullscreen; picture-in-picture; encrypted-media" allowfullscreen referrerpolicy="origin"></iframe>
<script>addEventListener('message',function(e){var d=e.data;try{if(d&&d.type==='mm:time'&&window.NubePlayer)NubePlayer.time(+d.currentTime||0,+d.duration||0);else if(d==='mm:ended'&&window.NubePlayer)NubePlayer.ended();}catch(x){}});</script></body></html>"""
        // Se carga "desde" la web del servidor, para que los reproductores vean la misma procedencia que en la web
        web?.loadDataWithBaseURL(Api.base + "/", html, "text/html", "utf-8", null)
        loadedAt = SystemClock.uptimeMillis()
        handler.removeCallbacksAndMessages(AUTO); scheduleAutoPlay()
    }

    // ---------- Barra propia (se esconde sola a los 5 s) ----------
    private fun setBars(on: Boolean) {
        barsOn = on
        for (v in listOf(topBar, bottomBar)) v.animate().alpha(if (on) 1f else 0f).setDuration(250).start()
        topBar.visibility = View.VISIBLE; bottomBar.visibility = View.VISIBLE
        if (!on) {
            handler.postDelayed({ if (!barsOn) { topBar.visibility = View.INVISIBLE; bottomBar.visibility = View.INVISIBLE; web?.requestFocus() } }, 260)
        }
    }

    private fun showBars(focus: Boolean) {
        setBars(true)
        if (focus) (servers.getChildAt(pick) ?: topBar.getChildAt(0))?.requestFocus()
        handler.removeCallbacks(hideBars)
        handler.postDelayed(hideBars, 5000)
    }

    /** Play/Pausa o avanzar/retroceder en el vídeo del reproductor (si no se puede, se toca el centro) */
    private var loadedAt = 0L
    private fun control(cmd0: String) {
        // Los primeros 15 s el vídeo aún está arrancando solo: OK solo puede darle a Play, nunca pausarlo
        val cmd = if (cmd0 == "__nb_toggle" && SystemClock.uptimeMillis() - loadedAt < 15000) "__nb_play" else cmd0
        exo?.let { p ->
            when {
                cmd0 == "__nb_toggle" -> p.playWhenReady = !p.playWhenReady
                cmd0 == "__nb_play" -> p.playWhenReady = true
                cmd0.startsWith("__nb_seek:-") -> p.seekBack()
                cmd0.startsWith("__nb_seek:") -> p.seekForward()
            }
            pv?.showController(); return
        }
        val w = web
        if (w == null || !scripts) { if (cmd == "__nb_toggle") tapCenter(); return }
        w.evaluateJavascript("window.__nbAct ? (window.__nbAct('$cmd'), '1') : '0'") { r ->
            diag("control $cmd -> $r")
            if (r != "\"1\"" && cmd == "__nb_toggle") tapCenter()
        }
    }

    /** Reproducción automática: al abrir un servidor, la app pulsa Play sola (Ajustes → Reproducción automática) */
    private val autoTries = listOf(3500L, 7000L, 11000L)
    private fun scheduleAutoPlay() {
        if (!App.prefs(this).getBoolean("autoplay", true) || exo != null) return
        autoTries.forEachIndexed { n, ms ->
            handler.postAtTime({
                val w = web ?: return@postAtTime
                if (exo != null) return@postAtTime
                // El primer intento puede "tocar" el ▶ grande; los siguientes solo arrancan el vídeo si está parado
                val st = players.getOrNull(pick)?.second?.contains("streamtube", true) == true
                if (n == 0 && !st) control("__nb_play")
                else if (scripts) w.evaluateJavascript("window.__nbTry && window.__nbTry('__nb_play')", null)
                if (n == 0 && st && scripts) w.evaluateJavascript("window.__nbTry && window.__nbTry('__nb_play')", null)
            }, AUTO, SystemClock.uptimeMillis() + ms)
        }
    }

    /** "Toque" en el centro: pulsa el ▶ de los reproductores de otros servicios */
    private fun tapCenter() {
        val target: View = customView ?: web ?: return
        diag("tapCenter on ${target.javaClass.simpleName} ${target.width}x${target.height}")
        val x = target.width / 2f; val y = target.height / 2f
        val t = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, x, y, 0)
        val up = MotionEvent.obtain(t, t + 60, MotionEvent.ACTION_UP, x, y, 0)
        target.dispatchTouchEvent(down); target.dispatchTouchEvent(up)
        down.recycle(); up.recycle()
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.action == MotionEvent.ACTION_DOWN && !barsOn) showBars(false)
        else if (barsOn) { handler.removeCallbacks(hideBars); handler.postDelayed(hideBars, 5000) }
        return super.dispatchTouchEvent(ev)
    }

    // Diagnóstico temporal: las primeras teclas del mando se mandan al servidor para ver qué llega
    private var diagLeft = 40
    private fun diag(msg: String) {
        if (diagLeft-- <= 0) return
        val text = "DIAG v${BuildConfig.VERSION_NAME} ${android.os.Build.MODEL}: $msg"
        Api.run({ Api.postJson("/api/app-log", JSONObject().put("text", text)) }, {})
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val up = event.action == KeyEvent.ACTION_UP
        if (up) diag("key=${event.keyCode} (${KeyEvent.keyCodeToString(event.keyCode)}) bars=$barsOn inBars=${currentFocus is TextView && (topBar.hasFocus() || bottomBar.hasFocus())} scripts=$scripts custom=${customView != null} focus=${currentFocus?.javaClass?.simpleName}")
        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (up) {
                when {
                    customView != null -> customCallback?.onCustomViewHidden()
                    barsOn -> setBars(false)
                    else -> finish()
                }
            }
            return true
        }
        // Botones de reproducción del mando: siempre van al vídeo
        when (event.keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE -> { if (up) control("__nb_toggle"); return true }
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { if (up) control("__nb_seek:10"); return true }
            KeyEvent.KEYCODE_MEDIA_REWIND -> { if (up) control("__nb_seek:-10"); return true }
            KeyEvent.KEYCODE_MEDIA_NEXT -> { if (up) playNext(); return true }
        }
        if (barsOn) {
            val f = currentFocus
            val inBars = f is TextView && (topBar.hasFocus() || bottomBar.hasFocus())
            if (!inBars) {
                // Barra a la vista pero sin ningún botón marcado: OK es Play/Pausa y las flechas entran en la barra
                when (event.keyCode) {
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_SELECT -> {
                        if (up) { setBars(false); control("__nb_toggle") }; return true
                    }
                    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        if (up) showBars(true); return true
                    }
                }
            }
            // Con un botón de la barra marcado, el mando se mueve por ella
            handler.removeCallbacks(hideBars); handler.postDelayed(hideBars, 5000)
            return super.dispatchKeyEvent(event)
        }
        exo?.let { p ->
            // Reproductor propio: OK = Play/Pausa, ←/→ = 10 s, ↑/↓ = barra
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_SELECT -> {
                    if (up) { p.playWhenReady = !p.playWhenReady; pv?.showController() }; return true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> { if (up) { p.seekForward(); pv?.showController() }; return true }
                KeyEvent.KEYCODE_DPAD_LEFT -> { if (up) { p.seekBack(); pv?.showController() }; return true }
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_INFO -> { if (up) showBars(true); return true }
            }
        }
        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_SELECT -> {
                if (up) control("__nb_toggle"); return true
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> { if (up) control("__nb_seek:10"); return true }
            KeyEvent.KEYCODE_DPAD_LEFT -> { if (up) control("__nb_seek:-10"); return true }
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_INFO -> {
                if (up) showBars(true); return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) App.immersive(this)
    }

    override fun onPause() { super.onPause(); web?.onPause(); exo?.pause(); saveProgress.run(); handler.removeCallbacks(saveProgress) }
    override fun onResume() { super.onResume(); web?.onResume(); if (exo != null) { handler.removeCallbacks(saveProgress); handler.postDelayed(saveProgress, 15000) } }
    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        exo?.release(); exo = null
        web?.let { (it.parent as? ViewGroup)?.removeView(it); it.destroy() }
        super.onDestroy()
    }

    companion object { private val AUTO = Any() }
}
