package com.nubecine.tv

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.UiModeManager
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/**
 * App de NubeCine (Android TV, Google TV y móvil): es la web dentro de la app, con el bloqueador de anuncios.
 * Abre la web del servidor a pantalla completa; la web ya está preparada para el mando
 * (flechas, OK, Atrás, Play/Pausa, Avance/Retroceso).
 */
class MainActivity : Activity() {


    private var web: WebView? = null
    private var root: FrameLayout? = null
    // Pantalla completa de un reproductor de otro servicio (iframe) y su aviso para cerrarla
    private var customView: View? = null
    private var customCallback: WebChromeClient.CustomViewCallback? = null
    // La web avisa cuando está abierto un reproductor de otro servicio: el OK del mando "toca" el centro
    @Volatile private var iframeMode = false
    // Momento en que se abrió el reproductor: los primeros segundos OK solo da Play (no pausa mientras arranca)
    @Volatile private var iframeSince = 0L
    private var scripts = false
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private val AUTO = Any()
    private val isTv by lazy {
        (getSystemService(UI_MODE_SERVICE) as UiModeManager).currentModeType == Configuration.UI_MODE_TYPE_TELEVISION ||
            packageManager.hasSystemFeature("android.software.leanback") ||
            packageManager.hasSystemFeature("amazon.hardware.fire_tv")
    }
    private val prefs by lazy { getSharedPreferences("nubecine", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        App.prefs(this).getString("crash", null)?.let { c ->
            App.prefs(this).edit().remove("crash").apply()
            AlertDialog.Builder(this).setTitle("La app se cerró por un error").setMessage(c).setPositiveButton("Vale", null).show()
        }
        AdBlock.init(this) // bloqueador de anuncios (lista que se renueva sola cada semana)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (isTv) requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        window.decorView.setBackgroundColor(Color.parseColor("#141414"))

        // La dirección antigua por IP pasa a la nueva con HTTPS (cine.morvehtv.com)
        if (prefs.getString("url", "")?.contains("94.143.140.93") == true) prefs.edit().remove("url").apply()
        setVideoMode(false) // pantalla completa desde que se abre
        val saved = prefs.getString("url", null)
        val url = saved ?: BuildConfig.SERVER_URL.takeIf { it.isNotBlank() }
        if (url == null) askForServer() else openWeb(url)
    }

    private val updater by lazy { Updater(this) }

    // Mientras la app está abierta, busca actualizaciones cada 15 minutos
    private val updateHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val periodicUpdate = object : Runnable {
        override fun run() {
            updater.checkInBackground()
            updateHandler.postDelayed(this, 15 * 60 * 1000L)
        }
    }

    // ---------- Primera configuración: dirección del servidor ----------
    private fun askForServer(current: String = "") {
        val input = EditText(this).apply {
            hint = "https://tu-dominio.com"
            setText(current)
            setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
        AlertDialog.Builder(this)
            .setTitle("Dirección del servidor")
            .setMessage("Escribe la dirección de tu web (la misma que abres en el navegador).")
            .setView(input)
            .setCancelable(false)
            .setPositiveButton("Conectar") { _, _ ->
                var u = input.text.toString().trim().trimEnd('/')
                if (u.isEmpty()) { askForServer(); return@setPositiveButton }
                if (!u.startsWith("http://") && !u.startsWith("https://")) u = "https://$u"
                prefs.edit().putString("url", u).apply()
                openWeb(u)
            }
            .setNegativeButton("Salir") { _, _ -> finish() }
            .show()
        input.requestFocus()
    }

    // ---------- WebView ----------
    @SuppressLint("SetJavaScriptEnabled")
    private fun openWeb(url: String) {
        val home = Uri.parse(url)
        val view = WebView(this)
        web = view
        val frame = FrameLayout(this)
        frame.addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        root = frame
        setContentView(frame)

        view.setBackgroundColor(Color.parseColor("#141414"))
        view.isFocusable = true
        view.isFocusableInTouchMode = true
        view.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        // El reproductor tiene prioridad: Android no lo frena aunque haya poca memoria
        if (android.os.Build.VERSION.SDK_INT >= 26) view.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)

        with(view.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            // Fluidez: se pinta por adelantado y la caché del navegador se aprovecha al máximo
            cacheMode = android.webkit.WebSettings.LOAD_DEFAULT
            if (android.os.Build.VERSION.SDK_INT >= 23) offscreenPreRaster = true
            loadWithOverviewMode = true
            useWideViewPort = true
            userAgentString = "$userAgentString NubeCineApp/1.0" + (if (isTv) " Android TV" else "")
        }
        CookieManager.getInstance().setAcceptCookie(true)
        // Los reproductores de otros servicios (iframe) necesitan sus cookies para funcionar
        CookieManager.getInstance().setAcceptThirdPartyCookies(view, true)

        // Puente JS: la web detecta window.NubeTV y activa el modo TV
        view.addJavascriptInterface(Bridge(), "NubeTV")
        view.addJavascriptInterface(object {
            @JavascriptInterface fun tap() = runOnUiThread { tapCenter() }
            @JavascriptInterface fun log(m: String) {}
            @JavascriptInterface fun time(t: Double, d: Double) {}
            @JavascriptInterface fun ended() {}
        }, "NubePlayer")

        // Dentro de los reproductores de otros servicios (iframes): su barra de arriba a la izquierda
        // (idioma, servidores, pantalla completa…) se esconde sola a los 4 s sin tocar nada.
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            try {
                WebViewCompat.addDocumentStartJavaScript(view, HIDE_BAR_JS, setOf("*"))
                WebViewCompat.addDocumentStartJavaScript(view, CONTROL_JS, setOf("*"))
                scripts = true
            } catch (_: Exception) {}
        }

        view.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, req: WebResourceRequest): Boolean {
                // Solo se navega dentro del propio servidor: la publicidad no puede llevarse la app a otra web
                return req.isForMainFrame && req.url.host != home.host
            }

            // Bloqueador de anuncios: lo que venga de servidores de publicidad no se carga
            // (también dentro de los reproductores de otros servicios)
            override fun shouldInterceptRequest(v: WebView, req: WebResourceRequest): WebResourceResponse? {
                val accept = req.requestHeaders?.entries?.firstOrNull { it.key.equals("Accept", true) }?.value
                return if (AdBlock.isAd(req.url, home.host, accept)) AdBlock.empty() else null
            }

            override fun onReceivedError(v: WebView, req: WebResourceRequest, err: WebResourceError) {
                if (req.isForMainFrame) showConnectionError(url)
            }
        }
        view.webChromeClient = object : WebChromeClient() {
            // Botón de pantalla completa del reproductor (también los de otros servicios)
            override fun onShowCustomView(v: View, callback: CustomViewCallback) {
                if (customView != null) { callback.onCustomViewHidden(); return }
                customView = v; customCallback = callback
                root?.addView(v, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                web?.visibility = View.INVISIBLE
                setVideoMode(true)
                v.requestFocus()
            }
            override fun onHideCustomView() {
                val v = customView ?: return
                root?.removeView(v)
                customView = null; customCallback = null
                web?.visibility = View.VISIBLE
                web?.requestFocus()
            }
            // Ventanas emergentes de publicidad: no se abren
            override fun onCreateWindow(v: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: android.os.Message): Boolean = false
        }
        view.requestFocus()
        view.loadUrl(url)
    }

    private fun showConnectionError(url: String) {
        if (isFinishing) return
        AlertDialog.Builder(this)
            .setTitle("No se puede conectar")
            .setMessage("No se ha podido abrir $url.\nComprueba la conexión a Internet y que el servidor esté encendido.")
            .setCancelable(false)
            .setPositiveButton("Reintentar") { _, _ -> web?.loadUrl(url) }
            .setNeutralButton("Cambiar servidor") { _, _ -> changeServer() }
            .setNegativeButton("Salir") { _, _ -> finish() }
            .show()
    }

    private fun changeServer() {
        val current = prefs.getString("url", "") ?: ""
        prefs.edit().remove("url").apply()
        web?.destroy()
        web = null
        setContentView(View(this))
        askForServer(current)
    }

    inner class Bridge {
        @JavascriptInterface fun exit() = runOnUiThread { finish() }
        @JavascriptInterface fun changeServer() = runOnUiThread { this@MainActivity.changeServer() }
        @JavascriptInterface fun version(): String = BuildConfig.VERSION_NAME
        @JavascriptInterface fun isTV(): Boolean = isTv
        /** El reproductor web pide pantalla completa (y horizontal en el móvil) al empezar un vídeo. */
        @JavascriptInterface
        fun fullscreen(on: Boolean) = runOnUiThread { setVideoMode(on) }
        /** Modo VIP (bloqueador de anuncios) */
        @JavascriptInterface fun isVip(): Boolean = AdBlock.vip
        @JavascriptInterface fun setVip(on: Boolean) {} // VIP siempre activado
        /** Hay un reproductor de otro servicio (iframe) en pantalla. */
        @JavascriptInterface
        fun iframeMode(on: Boolean) {
            iframeMode = on
            runOnUiThread {
                handler.removeCallbacksAndMessages(AUTO)
                if (on) { iframeSince = SystemClock.uptimeMillis(); setVideoMode(true); scheduleAutoPlay() }
            }
        }
    }

    // ---------- Modo vídeo: horizontal y sin barras del sistema ----------
    private fun setVideoMode(on: Boolean) {
        if (!isTv) {
            requestedOrientation = if (on) android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            else android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
        App.immersive(this)
    }

    // ---------- Botón Atrás del mando ----------
    /** Play/Pausa o avanzar/retroceder en el vídeo del reproductor (si no se encuentra el vídeo, se toca el centro) */
    private fun control(cmd: String) {
        val w = web
        if (w == null || !scripts) { if (cmd == "__nb_toggle" || cmd == "__nb_play") tapCenter(); return }
        w.evaluateJavascript("(function(){var f=document.querySelector('#ip-frame iframe');if(!f)return '0';window.__nbDone=false;try{f.contentWindow.postMessage('$cmd','*')}catch(e){}return '1'})()") { r ->
            if (r != "\"1\"") { if (cmd == "__nb_toggle") tapCenter(); return@evaluateJavascript }
            if (cmd == "__nb_toggle" || cmd == "__nb_play") handler.postDelayed({
                w.evaluateJavascript("window.__nbDone ? '1' : '0'") { d -> if (d != "\"1\"") tapCenter() }
            }, 450)
        }
    }

    /** Al abrir el reproductor: se pulsa Play solo (Ajustes de la app no hacen falta) */
    private fun scheduleAutoPlay() {
        listOf(3500L, 7000L, 11000L).forEachIndexed { n, ms ->
            handler.postAtTime({
                if (!iframeMode) return@postAtTime
                if (n == 0) control("__nb_play")
                else web?.evaluateJavascript("(function(){var f=document.querySelector('#ip-frame iframe');if(f)try{f.contentWindow.postMessage('__nb_play','*')}catch(e){}})()", null)
            }, AUTO, android.os.SystemClock.uptimeMillis() + ms)
        }
    }

    // "Toque" en el centro de la pantalla: pulsa el botón ▶ de los reproductores de otros servicios
    private fun tapCenter() {
        val target: View = customView ?: web ?: return
        val x = target.width / 2f; val y = target.height / 2f
        val t = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, x, y, 0)
        val up = MotionEvent.obtain(t, t + 60, MotionEvent.ACTION_UP, x, y, 0)
        target.dispatchTouchEvent(down); target.dispatchTouchEvent(up)
        down.recycle(); up.recycle()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // Atrás con un vídeo a pantalla completa: se sale de la pantalla completa
        if (event.keyCode == KeyEvent.KEYCODE_BACK && customView != null) {
            if (event.action == KeyEvent.ACTION_UP) customCallback?.onCustomViewHidden()
            return true
        }
        // Con un reproductor de otro servicio: OK / Play-Pausa tocan su botón ▶, Siguiente pasa de episodio
        if (iframeMode || customView != null) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                    if (event.action == KeyEvent.ACTION_UP) {
                        val starting = SystemClock.uptimeMillis() - iframeSince < 15000
                        control(if (starting || event.keyCode == KeyEvent.KEYCODE_MEDIA_PLAY) "__nb_play" else "__nb_toggle")
                    }
                    return true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { if (event.action == KeyEvent.ACTION_UP) control("__nb_seek:10"); return true }
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> { if (event.action == KeyEvent.ACTION_UP) control("__nb_seek:-10"); return true }
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_INFO -> {
                    if (event.action == KeyEvent.ACTION_UP) web?.evaluateJavascript("window.showPlayerBar && window.showPlayerBar(true)", null)
                    return true
                }
                KeyEvent.KEYCODE_MEDIA_NEXT -> {
                    if (event.action == KeyEvent.ACTION_UP) web?.evaluateJavascript("document.querySelector('#ip-next') && document.querySelector('#ip-next').click()", null)
                    return true
                }
            }
        }
        val view = web
        if (event.keyCode == KeyEvent.KEYCODE_BACK && view != null) {
            if (event.action == KeyEvent.ACTION_UP) {
                // La web decide: cerrar reproductor, volver atrás... Si devuelve false, salimos.
                view.evaluateJavascript("(window.handleBack && window.handleBack()) ? '1' : '0'") { r ->
                    if (r != "\"1\"") finish()
                }
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) setVideoMode(customView != null)
    }

    override fun onPause() {
        super.onPause()
        updateHandler.removeCallbacks(periodicUpdate)
        CookieManager.getInstance().flush()
        web?.onPause()
    }

    override fun onResume() {
        super.onResume()
        web?.onResume()
        updateHandler.removeCallbacks(periodicUpdate)
        periodicUpdate.run() // busca y descarga actualizaciones de la app
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        web?.destroy()
        super.onDestroy()
    }
}
