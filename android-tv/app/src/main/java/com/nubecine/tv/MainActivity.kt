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
 * App de NubeCine para Android TV y Fire TV.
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
    private val isTv by lazy {
        (getSystemService(UI_MODE_SERVICE) as UiModeManager).currentModeType == Configuration.UI_MODE_TYPE_TELEVISION ||
            packageManager.hasSystemFeature("android.software.leanback") ||
            packageManager.hasSystemFeature("amazon.hardware.fire_tv")
    }
    private val prefs by lazy { getSharedPreferences("nubecine", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AdBlock.init(this) // bloqueador de anuncios (lista que se renueva sola cada semana)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (isTv) requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        window.decorView.setBackgroundColor(Color.parseColor("#0A0C10"))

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

        view.setBackgroundColor(Color.parseColor("#0A0C10"))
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

        // Dentro de los reproductores de otros servicios (iframes): su barra de arriba a la izquierda
        // (idioma, servidores, pantalla completa…) se esconde sola a los 4 s sin tocar nada.
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            try { WebViewCompat.addDocumentStartJavaScript(view, HIDE_BAR_JS, setOf("*")) } catch (_: Exception) {}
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
        @JavascriptInterface fun setVip(on: Boolean) = AdBlock.setVip(this@MainActivity, on)
        /** Hay un reproductor de otro servicio (iframe) en pantalla. */
        @JavascriptInterface
        fun iframeMode(on: Boolean) { iframeMode = on }
    }

    // ---------- Modo vídeo: horizontal y sin barras del sistema ----------
    private fun setVideoMode(on: Boolean) {
        if (!isTv) {
            requestedOrientation = if (on) android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            else android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
        // La app va siempre a pantalla completa (sin barras del sistema); "on/off" solo cambia la orientación del móvil
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            window.insetsController?.let {
                val bars = android.view.WindowInsets.Type.statusBars() or android.view.WindowInsets.Type.navigationBars()
                if (true) {
                    it.hide(bars)
                    it.systemBarsBehavior = android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                } else it.show(bars)
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = if (true) (View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_STABLE) else 0
        }
    }

    // ---------- Botón Atrás del mando ----------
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
                    if (event.action == KeyEvent.ACTION_UP) tapCenter()
                    return true
                }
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
        web?.destroy()
        super.onDestroy()
    }
}

private const val HIDE_BAR_JS = """
(function(){
  if (window.top === window) return;
  var CLS = '__nbhide', t = null, hidden = [];
  function addCss(){
    if (document.getElementById('__nbcss') || !document.head) return;
    var s = document.createElement('style'); s.id = '__nbcss';
    s.textContent = '.' + CLS + '{opacity:0!important;pointer-events:none!important;transition:opacity .4s!important}';
    document.head.appendChild(s);
  }
  function okBox(el, W, H){
    if (!el || el === document.body || el === document.documentElement) return false;
    if (el.tagName === 'VIDEO' || el.tagName === 'IFRAME' || el.tagName === 'CANVAS') return false;
    var r = el.getBoundingClientRect();
    if (r.width < 8 || r.height < 8) return false;
    if (r.top > H * 0.25 || r.height > H * 0.3) return false;
    if (el.querySelector('video,iframe,canvas')) return false;
    return true;
  }
  function targets(full){
    var W = innerWidth, H = innerHeight, out = [];
    if (!document.body || W < 200) return out;
    // Lo que hay arriba a la izquierda (y a lo largo de la franja superior): se sube hasta el bloque más grande que siga siendo "barra"
    var pts = [[0.03,0.06],[0.08,0.06],[0.15,0.06],[0.22,0.06],[0.3,0.06],[0.05,0.1],[0.12,0.1],[0.5,0.05],[0.9,0.06]];
    for (var i = 0; i < pts.length; i++) {
      var el = document.elementFromPoint(W * pts[i][0], H * pts[i][1]);
      if (!okBox(el, W, H)) continue;
      while (el.parentElement && okBox(el.parentElement, W, H)) el = el.parentElement;
      var dup = false;
      for (var j = 0; j < out.length; j++) if (out[j] === el || out[j].contains(el)) { dup = true; break; }
      if (!dup) out.push(el);
    }
    if (!full) return out;
    var all = document.body.getElementsByTagName('*');
    if (all.length > 4000) return out;
    for (var k = 0; k < all.length; k++) {
      var e = all[k], cs = getComputedStyle(e);
      if (cs.position !== 'absolute' && cs.position !== 'fixed') continue;
      if (!okBox(e, W, H)) continue;
      var r = e.getBoundingClientRect();
      if (r.left > W * 0.5) continue;
      var inside = false;
      for (var m = 0; m < out.length; m++) if (out[m].contains(e)) { inside = true; break; }
      if (!inside) out.push(e);
    }
    return out;
  }
  function show(){
    for (var i = 0; i < hidden.length; i++) hidden[i].classList.remove(CLS);
    hidden = [];
    clearTimeout(t);
    t = setTimeout(function(){ addCss(); hidden = targets(true); for (var i = 0; i < hidden.length; i++) hidden[i].classList.add(CLS); }, 4000);
  }
  ['keydown','mousemove','pointerdown','touchstart','focusin'].forEach(function(e){ addEventListener(e, show, true); });
  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', show); else show();
  // Por si el reproductor vuelve a pintar la barra: se repasa cada 3 s mientras esté escondida
  setInterval(function(){ if (hidden.length && !document.hidden) { var n = targets(false); for (var i = 0; i < n.length; i++) if (hidden.indexOf(n[i]) < 0) { n[i].classList.add(CLS); hidden.push(n[i]); } } }, 3000);
})();
(function(){
  // Avisos de "¿Continuar viendo?" de los reproductores (Nuupload y similares): con el mando,
  // OK pulsa el botón marcado (por defecto Continuar) e Izquierda/Derecha cambian entre los dos.
  if (window.top === window) return;
  var sel = 0;
  function btns(){
    var out = [], all = document.getElementsByTagName('button');
    for (var i = 0; i < all.length; i++) {
      var b = all[i], t = (b.textContent || '').trim();
      if (t.length > 30 || !/continuar|reanudar|resume|desde el inicio|empezar de cero|desde el principio|start over/i.test(t)) continue;
      var r = b.getBoundingClientRect();
      if (r.width > 0 && r.height > 0) out.push(b);
    }
    out.sort(function(a, b){ return /continuar|reanudar|resume/i.test(a.textContent) ? -1 : /continuar|reanudar|resume/i.test(b.textContent) ? 1 : 0; });
    return out;
  }
  function mark(list){
    for (var i = 0; i < list.length; i++) list[i].style.outline = i === sel ? '3px solid #fff' : '';
    if (list[sel]) try { list[sel].focus({ preventScroll: true }); } catch (e) {}
  }
  function press(list){ var b = list[sel] || list[0]; sel = 0; if (b) b.click(); }
  addEventListener('keydown', function(e){
    var list = btns(); if (list.length < 2) return;
    if (e.key === 'ArrowLeft' || e.key === 'ArrowRight' || e.key === 'ArrowUp' || e.key === 'ArrowDown') { sel = sel ? 0 : 1; mark(list); e.preventDefault(); e.stopPropagation(); }
    else if (e.key === 'Enter' || e.key === ' ') { press(list); e.preventDefault(); e.stopPropagation(); }
  }, true);
  // El OK del mando llega como un toque en el centro de la pantalla: si no cae justo en un botón, se pulsa el marcado
  addEventListener('click', function(e){
    var list = btns(); if (list.length < 2) return;
    for (var i = 0; i < list.length; i++) if (list[i].contains(e.target)) return;
    e.preventDefault(); e.stopPropagation(); press(list);
  }, true);
  setInterval(function(){ if (document.hidden || innerWidth < 300) return; var list = btns(); if (list.length >= 2) mark(list); }, 2000);
})();
"""
