package com.morvehtv.app

import android.annotation.SuppressLint
import android.app.UiModeManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isVisible
import androidx.core.content.ContextCompat
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.google.android.material.button.MaterialButton
import com.google.android.material.progressindicator.LinearProgressIndicator
import kotlin.math.max

class MainActivity : AppCompatActivity() {

    companion object {
        private const val HOME_URL = "https://morvehtv.es/"

        /** Dominios (y todos sus subdominios) que se abren dentro de la app. */
        private val INTERNAL_DOMAINS = listOf("morvehtv.es", "morvehtv.com")

        /** Esquemas que el WebView debe gestionar siempre él mismo. */
        private val WEBVIEW_SCHEMES = setOf("about", "javascript", "data", "blob", "file")

        private val BACKGROUND_COLOR = Color.parseColor("#0A0A0A")

        /**
         * Navegación con cruceta (D-pad) para Android TV.
         * - Hace enfocables los elementos clicables que no lo son (divs/tarjetas con
         *   onclick, role="button", cursor:pointer…).
         * - Mueve el foco con las flechas al elemento más cercano en esa dirección
         *   y lo centra en pantalla (funciona también en carruseles horizontales).
         * - OK/Enter hace clic en el elemento enfocado.
         * - Si la web ya gestiona las flechas por su cuenta (preventDefault), no interfiere.
         * Ojo: este String no puede contener el símbolo de dólar (plantillas de Kotlin).
         */
        private val TV_NAVIGATION_JS = """
            (function () {
              if (window.__morvehTv) return;
              window.__morvehTv = true;

              var SEL = 'a[href],button,input,select,textarea,summary,video[controls],[tabindex],[data-tvfocus]';
              var CLICKABLE = '[onclick],[role="button"],[role="link"],[role="tab"],[role="menuitem"],[role="option"],[data-href],[data-url]';

              var style = document.createElement('style');
              style.textContent =
                ':focus{outline:3px solid #E50914 !important;outline-offset:2px !important;}' +
                '[data-tvfocus]:focus{transform:scale(1.04);transition:transform .12s ease;position:relative;z-index:2;}';
              (document.head || document.documentElement).appendChild(style);

              function isNative(el) {
                var t = el.tagName;
                return (t === 'A' && el.hasAttribute('href')) || t === 'BUTTON' || t === 'INPUT' ||
                       t === 'SELECT' || t === 'TEXTAREA' || t === 'SUMMARY';
              }

              function tag() {
                var nodes = document.querySelectorAll(CLICKABLE + ',div,li,span,article,figure,img,section');
                var max = Math.min(nodes.length, 4000);
                for (var i = 0; i < max; i++) {
                  var el = nodes[i];
                  if (el.hasAttribute('tabindex') || el.hasAttribute('data-tvfocus') || isNative(el)) continue;
                  var parent = el.parentElement;
                  if (parent && parent.closest('a[href],button,[data-tvfocus]')) continue;
                  var clickable = el.matches(CLICKABLE);
                  if (!clickable) {
                    try { clickable = getComputedStyle(el).cursor === 'pointer'; } catch (e) {}
                  }
                  if (clickable) {
                    el.setAttribute('tabindex', '0');
                    el.setAttribute('data-tvfocus', '1');
                  }
                }
              }

              function visible(el) {
                var r = el.getBoundingClientRect();
                if (r.width < 4 || r.height < 4) return false;
                var s = getComputedStyle(el);
                return s.visibility !== 'hidden' && s.display !== 'none' && parseFloat(s.opacity) > 0.05;
              }

              function candidates() {
                return Array.prototype.filter.call(document.querySelectorAll(SEL), function (el) {
                  return !el.disabled && el.tabIndex >= 0 && visible(el);
                });
              }

              function focusEl(el) {
                try { el.focus({ preventScroll: true }); } catch (e) { el.focus(); }
                try { el.scrollIntoView({ block: 'center', inline: 'center', behavior: 'smooth' }); }
                catch (e) { el.scrollIntoView(); }
              }

              function move(dir) {
                var list = candidates();
                var cur = document.activeElement;
                if (!cur || cur === document.body || cur === document.documentElement || list.indexOf(cur) < 0) {
                  var vh = window.innerHeight;
                  for (var i = 0; i < list.length; i++) {
                    var rr = list[i].getBoundingClientRect();
                    if (rr.bottom > 0 && rr.top < vh) { focusEl(list[i]); return true; }
                  }
                  return false;
                }
                var a = cur.getBoundingClientRect();
                var ax = a.left + a.width / 2, ay = a.top + a.height / 2;
                var best = null, bestScore = Infinity;
                list.forEach(function (el) {
                  if (el === cur || cur.contains(el) || el.contains(cur)) return;
                  var b = el.getBoundingClientRect();
                  var dx = (b.left + b.width / 2) - ax, dy = (b.top + b.height / 2) - ay;
                  var main, cross;
                  if (dir === 'right') { if (dx <= 4) return; main = dx; cross = Math.abs(dy); }
                  else if (dir === 'left') { if (dx >= -4) return; main = -dx; cross = Math.abs(dy); }
                  else if (dir === 'down') { if (dy <= 4) return; main = dy; cross = Math.abs(dx); }
                  else { if (dy >= -4) return; main = -dy; cross = Math.abs(dx); }
                  if (dir === 'left' || dir === 'right') {
                    if (b.bottom > a.top && b.top < a.bottom) cross = 0;
                  } else {
                    if (b.right > a.left && b.left < a.right) cross = 0;
                  }
                  var score = main + cross * 3;
                  if (score < bestScore) { bestScore = score; best = el; }
                });
                if (best) { focusEl(best); return true; }
                return false;
              }

              document.addEventListener('keydown', function (e) {
                if (e.defaultPrevented) return;
                var t = document.activeElement;
                var tn = t ? t.tagName : '';
                var typing = (tn === 'INPUT' && ['button','submit','checkbox','radio','range','reset','image'].indexOf((t.type || '').toLowerCase()) < 0) ||
                             tn === 'TEXTAREA' || tn === 'SELECT' || (t && t.isContentEditable);
                var k = e.key;
                var dir = k === 'ArrowRight' ? 'right' : k === 'ArrowLeft' ? 'left' :
                          k === 'ArrowDown' ? 'down' : k === 'ArrowUp' ? 'up' : null;
                if (dir) {
                  if (typing && (dir === 'left' || dir === 'right')) return;
                  if (tn === 'VIDEO' && (dir === 'left' || dir === 'right')) return;
                  if (move(dir)) { e.preventDefault(); e.stopPropagation(); }
                  return;
                }
                if ((k === 'Enter' || k === ' ') && t && t.hasAttribute && t.hasAttribute('data-tvfocus')) {
                  e.preventDefault();
                  t.click();
                }
              }, false);

              var timer = null;
              new MutationObserver(function () {
                clearTimeout(timer);
                timer = setTimeout(tag, 400);
              }).observe(document.documentElement, { childList: true, subtree: true });

              tag();
            })();
        """.trimIndent()

        /**
         * Arreglo de la pantalla negra.
         * El tema de la web (hello-movieengine) oculta todo el contenido con
         * opacity:0 (#page, filas .hme-reveal, tarjetas, slider) y depende de
         * animaciones y de requestAnimationFrame/IntersectionObserver para
         * mostrarlo. Dentro de un WebView (sobre todo en TV Box) eso puede no
         * ejecutarse y la página se queda en negro. Este script quita la clase
         * que activa esas animaciones y fuerza que todo sea visible.
         * Sin símbolo de dólar (plantillas de Kotlin).
         */
        private val APP_FIX_JS = """
            (function () {
              var CSS =
                'html,body{background:#0A0A0A !important;}' +
                '#page{opacity:1 !important;transition:none !important;}' +
                '.hme-reveal{opacity:1 !important;transform:none !important;transition:none !important;}' +
                '.movie-engine-items-grid>.movie-engine-movie-card{opacity:1 !important;animation:none !important;}';
              function addStyle() {
                if (document.getElementById('morveh-app-fix')) return;
                var s = document.createElement('style');
                s.id = 'morveh-app-fix';
                s.textContent = CSS;
                (document.head || document.documentElement).appendChild(s);
              }
              function fix() {
                var d = document.documentElement;
                if (!d) return;
                d.classList.remove('hello-movieengine-motion-on');
                d.classList.add('hmestyle-ready');
                addStyle();
              }
              fix();
              if (!window.__morvehFix) {
                window.__morvehFix = true;
                document.addEventListener('DOMContentLoaded', fix);
                window.addEventListener('load', fix);
                try {
                  new MutationObserver(function () {
                    if (document.documentElement.classList.contains('hello-movieengine-motion-on')) fix();
                  }).observe(document.documentElement, { attributes: true, attributeFilter: ['class'] });
                } catch (e) {}
              }
            })();
        """.trimIndent()

        /** Detecta si la página terminó sin mostrar nada (sirve para diagnosticar). */
        private const val BLANK_CHECK_JS =
            "(function(){var b=document.body;if(!b)return 'empty';" +
            "var t=(b.innerText||'').trim().length;" +
            "var m=document.querySelectorAll('img,video,iframe,canvas').length;" +
            "return (t===0&&m===0)?'empty':'ok';})();"

        /** Play/Pausa del mando sobre el primer vídeo de la página. */
        private const val MEDIA_TOGGLE_JS =
            "(function(){var v=document.querySelector('video');if(v){if(v.paused){v.play();}else{v.pause();}}})();"
    }

    // Vistas
    private lateinit var contentContainer: FrameLayout
    private lateinit var fullscreenContainer: FrameLayout
    private lateinit var webView: WebView
    private lateinit var progressBar: LinearProgressIndicator
    private lateinit var errorView: View
    private lateinit var retryButton: MaterialButton
    private lateinit var errorMessage: TextView

    // Estado de pantalla completa
    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null
    private var originalOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    private var originalCutoutMode = 0

    // Estado de carga / error
    private var mainFrameError = false
    private var failedUrl: String? = null

    /** true si el motor del WebView se ha caído y la pantalla se está recreando. */
    private var webViewGone = false

    /** true en Android TV, Google TV y TV Box (sin pantalla táctil). */
    private var isTv = false

    private val insetsController: WindowInsetsControllerCompat
        get() = WindowCompat.getInsetsController(window, window.decorView)

    // ---------------------------------------------------------------------
    // Ciclo de vida
    // ---------------------------------------------------------------------

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Barras del sistema oscuras (#0A0A0A) con iconos claros.
        // En Android 15 (targetSdk 35) el edge-to-edge es obligatorio, así que
        // el color real lo aporta el fondo del layout que queda detrás.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(BACKGROUND_COLOR),
            navigationBarStyle = SystemBarStyle.dark(BACKGROUND_COLOR)
        )
        window.setBackgroundDrawableResource(R.color.morveh_background)

        setContentView(R.layout.activity_main)

        isTv = detectTv()

        bindViews()
        applyWindowInsets()
        configureWebView()
        setupBackNavigation()

        retryButton.setOnClickListener { retry() }

        // Primero se activa el arreglo de DNS y después se carga la web directamente
        // (sin páginas HTML locales intermedias).
        setupDnsFix {
            if (isDestroyed) return@setupDnsFix
            if (savedInstanceState == null || webView.restoreState(savedInstanceState) == null) {
                webView.loadUrl(HOME_URL)
            }
        }
        webView.requestFocus()
    }

    /**
     * Hace que el WebView llegue a los dominios de MorvehTV a través de [DnsFixProxy],
     * que elige la IP con el certificado correcto aunque el DNS del operador
     * devuelva una dirección antigua. El resto de webs van por la conexión normal.
     */
    private fun setupDnsFix(onReady: () -> Unit) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
            onReady()
            return
        }
        try {
            val port = DnsFixProxy.start()
            val builder = ProxyConfig.Builder()
                .addProxyRule("127.0.0.1:$port")

            if (WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE_REVERSE_BYPASS)) {
                // Lista invertida: SOLO estos dominios pasan por el proxy.
                builder.setReverseBypassEnabled(true)
                INTERNAL_DOMAINS.forEach { domain ->
                    builder.addBypassRule(domain)
                    builder.addBypassRule("*.$domain")
                }
            }

            var done = false
            val finish = {
                if (!done) {
                    done = true
                    onReady()
                }
            }
            ProxyController.getInstance().setProxyOverride(
                builder.build(),
                ContextCompat.getMainExecutor(this)
            ) { finish() }
            // Por si el callback no llegara nunca, se carga igualmente a los 3 s.
            webView.postDelayed({ finish() }, 3000)
        } catch (e: Exception) {
            onReady()
        }
    }

    private fun detectTv(): Boolean {
        val uiModeManager = getSystemService(UiModeManager::class.java)
        val tvMode = uiModeManager?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
        val noTouch = !packageManager.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN)
        val leanback = packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
        return tvMode || noTouch || leanback
    }

    // ---------------------------------------------------------------------
    // Mando de TV (D-pad y teclas multimedia)
    // ---------------------------------------------------------------------

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (isTv && customView == null && webView.isVisible && !errorView.isVisible) {
            when (event.keyCode) {
                // El botón central de la cruceta se envía a la web como Enter,
                // para que active enlaces, botones y tarjetas enfocadas.
                KeyEvent.KEYCODE_DPAD_CENTER -> {
                    if (!webView.hasFocus()) webView.requestFocus()
                    val enter = KeyEvent(
                        event.downTime, event.eventTime, event.action,
                        KeyEvent.KEYCODE_ENTER, event.repeatCount, event.metaState,
                        event.deviceId, event.scanCode, event.flags, event.source
                    )
                    return webView.dispatchKeyEvent(enter)
                }

                // Si el foco se ha escapado del WebView, las flechas lo recuperan.
                KeyEvent.KEYCODE_DPAD_UP,
                KeyEvent.KEYCODE_DPAD_DOWN,
                KeyEvent.KEYCODE_DPAD_LEFT,
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if (!webView.hasFocus()) webView.requestFocus()
                }
            }
        }

        // Teclas Play/Pausa del mando
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                KeyEvent.KEYCODE_MEDIA_PLAY,
                KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                    webView.evaluateJavascript(MEDIA_TOGGLE_JS, null)
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (!webViewGone) webView.saveState(outState)
    }

    override fun onResume() {
        super.onResume()
        if (webViewGone) return
        webView.onResume()
        webView.resumeTimers()
    }

    override fun onPause() {
        // Guarda las cookies en disco para que la sesión siga iniciada.
        CookieManager.getInstance().flush()
        if (webViewGone) {
            super.onPause()
            return
        }
        webView.onPause()
        webView.pauseTimers()
        super.onPause()
    }

    override fun onDestroy() {
        if (customView != null) hideCustomView()
        if (webViewGone) {
            super.onDestroy()
            return
        }
        webView.apply {
            stopLoading()
            (parent as? ViewGroup)?.removeView(this)
            removeAllViews()
            destroy()
        }
        super.onDestroy()
    }

    // ---------------------------------------------------------------------
    // Inicialización
    // ---------------------------------------------------------------------

    private fun bindViews() {
        contentContainer = findViewById(R.id.contentContainer)
        fullscreenContainer = findViewById(R.id.fullscreenContainer)
        webView = findViewById(R.id.webView)
        progressBar = findViewById(R.id.progressBar)
        errorView = findViewById(R.id.errorView)
        retryButton = findViewById(R.id.retryButton)
        errorMessage = findViewById(R.id.errorMessage)
    }

    /** Aplica el padding de barras del sistema, notch y teclado al contenido. */
    private fun applyWindowInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(contentContainer) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            view.setPadding(bars.left, bars.top, bars.right, max(bars.bottom, ime.bottom))
            WindowInsetsCompat.CONSUMED
        }
    }

    @Suppress("DEPRECATION")
    @SuppressLint("SetJavaScriptEnabled")
    private fun configureWebView() {
        webView.setBackgroundColor(BACKGROUND_COLOR)
        webView.overScrollMode = View.OVER_SCROLL_NEVER

        // Necesario para que el mando de TV pueda enfocar y manejar el WebView
        webView.isFocusable = true
        webView.isFocusableInTouchMode = true

        webView.settings.apply {
            // JavaScript, almacenamiento DOM/base de datos y caché estándar
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            cacheMode = WebSettings.LOAD_DEFAULT

            // Contenido mixto y reproducción automática de vídeo/audio
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            mediaPlaybackRequiresUserGesture = false

            // Diseño responsive
            useWideViewPort = true
            loadWithOverviewMode = true
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false

            // target="_blank" y window.open se cargan en el mismo WebView
            // (y pasan por shouldOverrideUrlLoading); bloquea pop-ups automáticos.
            setSupportMultipleWindows(false)
            javaScriptCanOpenWindowsAutomatically = false

            // Seguridad: sin acceso a ficheros locales
            allowFileAccess = false
            allowContentAccess = false

            // User-Agent de navegador móvil limpio
            userAgentString = buildCleanUserAgent()
        }

        // Cookies persistentes (incluidas las de terceros para iframes / login)
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(webView, true)
        }

        webView.webViewClient = MorvehWebViewClient()
        webView.webChromeClient = MorvehChromeClient()

        // El arreglo de la pantalla negra se inyecta antes de que la web pinte nada
        // (si el WebView del dispositivo lo permite; si no, se aplica al cargar).
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            try {
                WebViewCompat.addDocumentStartJavaScript(
                    webView,
                    APP_FIX_JS,
                    setOf("https://morvehtv.es", "https://*.morvehtv.es", "https://morvehtv.com", "https://*.morvehtv.com")
                )
            } catch (e: Exception) {
                // Se aplicará en onPageCommitVisible / onPageFinished
            }
        }
    }

    /**
     * Parte del User-Agent por defecto del WebView y elimina las marcas que lo
     * identifican como WebView:
     *  - "; wv"           → marca explícita de WebView
     *  - " Version/4.0"   → token típico de WebView que algunos reproductores también detectan
     * Resultado: "Mozilla/5.0 (Linux; Android 14; Pixel 7) AppleWebKit/537.36
     *             (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
     */
    private fun buildCleanUserAgent(): String {
        val defaultUa = WebSettings.getDefaultUserAgent(this)
        return defaultUa
            .replace("; wv", "")
            .replace(Regex(" Version/[\\d.]+"), "")
            .replace(Regex("\\s{2,}"), " ")
            .trim()
    }

    // ---------------------------------------------------------------------
    // Botón Atrás
    // ---------------------------------------------------------------------

    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    // 1) Si hay un vídeo a pantalla completa, salir de ella
                    customView != null -> hideCustomView()

                    // 2) Si hay historial en el WebView, retroceder
                    webView.canGoBack() -> {
                        if (errorView.isVisible) showContent()
                        webView.goBack()
                    }

                    // 3) Sin historial: comportamiento por defecto (cerrar la app)
                    else -> {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                        isEnabled = true
                    }
                }
            }
        })
    }

    // ---------------------------------------------------------------------
    // Navegación y dominios
    // ---------------------------------------------------------------------

    private fun isInternalHost(uri: Uri): Boolean {
        val host = uri.host?.lowercase() ?: return false
        return INTERNAL_DOMAINS.any { domain -> host == domain || host.endsWith(".$domain") }
    }

    /** @return true si la URL se gestiona fuera del WebView. */
    private fun handleNavigation(uri: Uri): Boolean {
        val scheme = uri.scheme?.lowercase() ?: return false
        return when {
            scheme == "http" || scheme == "https" -> {
                if (isInternalHost(uri)) {
                    false // se queda dentro del WebView
                } else {
                    openExternally(uri)
                    true
                }
            }
            scheme == "intent" -> {
                handleIntentScheme(uri.toString())
                true
            }
            scheme in WEBVIEW_SCHEMES -> false
            else -> {
                // mailto:, tel:, whatsapp:, market:, etc.
                openExternally(uri)
                true
            }
        }
    }

    private fun openExternally(uri: Uri) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, "No hay ninguna aplicación para abrir este enlace", Toast.LENGTH_SHORT).show()
        }
    }

    /** Gestiona enlaces "intent://" (p. ej. abrir apps) con su URL de respaldo. */
    private fun handleIntentScheme(url: String) {
        try {
            val intent = Intent.parseUri(url, Intent.URI_INTENT_SCHEME).apply {
                addCategory(Intent.CATEGORY_BROWSABLE)
                component = null
                selector = null
            }
            try {
                startActivity(intent)
            } catch (e: ActivityNotFoundException) {
                val fallback = intent.getStringExtra("browser_fallback_url")
                if (!fallback.isNullOrBlank()) {
                    val fallbackUri = Uri.parse(fallback)
                    if (isInternalHost(fallbackUri)) webView.loadUrl(fallback) else openExternally(fallbackUri)
                }
            }
        } catch (e: Exception) {
            // URI mal formada: se ignora
        }
    }

    // ---------------------------------------------------------------------
    // Estados de carga / error
    // ---------------------------------------------------------------------

    private fun showError(detail: String? = null) {
        errorMessage.text = buildString {
            append("No se ha podido cargar MorvehTV.\nComprueba tu conexión a internet e inténtalo de nuevo.")
            if (!detail.isNullOrBlank()) append("\n\n").append(detail)
            append("\n\nWebView ").append(webViewVersion())
        }
        progressBar.isVisible = false
        webView.visibility = View.INVISIBLE
        errorView.isVisible = true
        // En TV, el botón Reintentar queda enfocado para pulsarlo con OK
        retryButton.requestFocus()
    }

    private fun showContent() {
        errorView.isVisible = false
        webView.visibility = View.VISIBLE
        if (!webView.hasFocus()) webView.requestFocus()
    }

    private fun retry() {
        if (!isOnline()) {
            Toast.makeText(this, "Sigues sin conexión a internet", Toast.LENGTH_SHORT).show()
            return
        }
        errorView.isVisible = false
        progressBar.setProgressCompat(0, false)
        progressBar.isVisible = true

        val url = failedUrl?.takeIf { it.startsWith("http") }
            ?: webView.url?.takeIf { it.startsWith("http") }
            ?: HOME_URL
        webView.loadUrl(url)
    }

    private fun sslErrorText(code: Int): String = when (code) {
        SslError.SSL_NOTYETVALID, SslError.SSL_EXPIRED, SslError.SSL_DATE_INVALID ->
            "Error de certificado SSL (código $code): la fecha u hora del dispositivo no es correcta. " +
                "Activa \"Fecha y hora automáticas\" en Ajustes → Sistema → Fecha y hora."
        SslError.SSL_IDMISMATCH ->
            "Error de certificado SSL (código $code): la conexión llega a un servidor que no es el de MorvehTV. " +
                "Suele pasar cuando el DNS de la red tiene una dirección antigua del dominio."
        SslError.SSL_UNTRUSTED ->
            "Error de certificado SSL (código $code): el dispositivo no reconoce el certificado de la web."
        else -> "Error de certificado SSL (código $code)."
    }

    private fun webViewVersion(): String {
        return try {
            WebViewCompat.getCurrentWebViewPackage(this)?.versionName ?: "desconocido"
        } catch (e: Exception) {
            "desconocido"
        }
    }

    private fun applyPageFix(view: WebView) {
        val host = view.url?.let { Uri.parse(it) }
        if (host != null && isInternalHost(host)) {
            view.evaluateJavascript(APP_FIX_JS, null)
        }
    }

    private fun isOnline(): Boolean {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    // ---------------------------------------------------------------------
    // Pantalla completa de vídeo HTML5
    // ---------------------------------------------------------------------

    private fun showCustomView(view: View, callback: WebChromeClient.CustomViewCallback) {
        if (customView != null) {
            callback.onCustomViewHidden()
            return
        }
        customView = view
        customViewCallback = callback
        originalOrientation = requestedOrientation

        fullscreenContainer.addView(
            view,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        fullscreenContainer.isVisible = true
        contentContainer.isVisible = false

        // El vídeo a pantalla completa recibe el foco para los controles del mando
        view.isFocusable = true
        view.requestFocus()

        enterImmersiveMode()
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    }

    private fun hideCustomView() {
        val view = customView ?: return

        exitImmersiveMode()

        fullscreenContainer.removeView(view)
        fullscreenContainer.isVisible = false
        contentContainer.isVisible = true
        webView.requestFocus()

        customView = null
        customViewCallback?.onCustomViewHidden()
        customViewCallback = null

        requestedOrientation = originalOrientation
    }

    private fun enterImmersiveMode() {
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        // Usar también la zona del notch para el vídeo
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            originalCutoutMode = window.attributes.layoutInDisplayCutoutMode
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        insetsController.apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    private fun exitImmersiveMode() {
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = originalCutoutMode
            }
        }

        insetsController.show(WindowInsetsCompat.Type.systemBars())
    }

    // ---------------------------------------------------------------------
    // WebViewClient
    // ---------------------------------------------------------------------

    private inner class MorvehWebViewClient : WebViewClient() {

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            // Las navegaciones dentro de iframes (reproductores, etc.) nunca se sacan de la app.
            if (!request.isForMainFrame) return false
            return handleNavigation(request.url)
        }

        override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
            super.onPageStarted(view, url, favicon)
            mainFrameError = false
            progressBar.isVisible = true
        }

        override fun onPageCommitVisible(view: WebView, url: String?) {
            super.onPageCommitVisible(view, url)
            applyPageFix(view)
        }

        override fun onPageFinished(view: WebView, url: String?) {
            super.onPageFinished(view, url)
            progressBar.isVisible = false
            if (!mainFrameError) {
                failedUrl = null
                showContent()
                applyPageFix(view)
                if (isTv) view.evaluateJavascript(TV_NAVIGATION_JS, null)

                // Diagnóstico: si a los 8 s la página sigue vacía, se avisa con detalles.
                val loadedUrl = url
                view.postDelayed({
                    if (isDestroyed || mainFrameError || view.url != loadedUrl) return@postDelayed
                    view.evaluateJavascript(BLANK_CHECK_JS) { result ->
                        if (result?.contains("empty") == true && view.url == loadedUrl) {
                            failedUrl = loadedUrl
                            showError("La página se ha cargado pero no muestra contenido.")
                        }
                    }
                }, 8000)
            }
            CookieManager.getInstance().flush()
        }

        override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
            // Nunca se ignora un certificado inválido: se cancela y se informa.
            // Sin esto, el WebView se queda en negro sin avisar (típico en TV Box antiguos).
            handler.cancel()
            if (error.url == null || Uri.parse(error.url).host == Uri.parse(view.url ?: HOME_URL).host) {
                mainFrameError = true
                failedUrl = error.url ?: HOME_URL
                showError(sslErrorText(error.primaryError))
            }
        }

        override fun onReceivedHttpError(
            view: WebView,
            request: WebResourceRequest,
            errorResponse: WebResourceResponse
        ) {
            super.onReceivedHttpError(view, request, errorResponse)
            if (request.isForMainFrame && errorResponse.statusCode >= 500) {
                mainFrameError = true
                failedUrl = request.url.toString()
                showError("El servidor respondió con error ${errorResponse.statusCode}.")
            }
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            // El motor del WebView se ha cerrado (falta de memoria en TV Box): se reinicia la pantalla
            // en vez de dejarla en negro o cerrar la app.
            webViewGone = true
            (view.parent as? ViewGroup)?.removeView(view)
            view.destroy()
            recreate()
            return true
        }

        override fun onReceivedError(
            view: WebView,
            request: WebResourceRequest,
            error: WebResourceError
        ) {
            super.onReceivedError(view, request, error)
            // Solo errores de la página principal (no de imágenes, anuncios, etc.)
            if (request.isForMainFrame) {
                mainFrameError = true
                failedUrl = request.url.toString()
                showError("Error ${error.errorCode}: ${error.description}")
            }
        }
    }

    // ---------------------------------------------------------------------
    // WebChromeClient
    // ---------------------------------------------------------------------

    private inner class MorvehChromeClient : WebChromeClient() {

        override fun onProgressChanged(view: WebView, newProgress: Int) {
            super.onProgressChanged(view, newProgress)
            if (newProgress < 100) {
                if (!progressBar.isVisible && !errorView.isVisible) progressBar.isVisible = true
                progressBar.setProgressCompat(newProgress, true)
            } else {
                progressBar.setProgressCompat(100, true)
                progressBar.isVisible = false
            }
        }

        override fun onShowCustomView(view: View, callback: CustomViewCallback) {
            showCustomView(view, callback)
        }

        override fun onHideCustomView() {
            hideCustomView()
        }

        /** Evita el icono gris de "play" que el WebView pinta antes de cargar un <video>. */
        override fun getDefaultVideoPoster(): Bitmap {
            return Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        }
    }
}
