package com.nubecine.tv

import android.content.Context
import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Bloqueador de anuncios de la app: no deja cargar nada de los servidores de publicidad
 * (ni dentro de los reproductores de otros servicios). Usa una lista pública de dominios de
 * publicidad (StevenBlack/hosts) que se descarga y se renueva sola cada semana, más una lista
 * propia que funciona desde el primer momento.
 */
object AdBlock {
    // Lista básica (redes de publicidad, ventanas emergentes y anuncios de vídeo)
    private val builtIn = setOf(
        "doubleclick.net", "googlesyndication.com", "googleadservices.com", "adservice.google.com",
        "pagead2.googlesyndication.com", "imasdk.googleapis.com", "2mdn.net", "googletagservices.com",
        "googletagmanager.com", "google-analytics.com", "adnxs.com", "adsrvr.org", "rubiconproject.com",
        "pubmatic.com", "openx.net", "criteo.com", "criteo.net", "taboola.com", "outbrain.com", "mgid.com",
        "popads.net", "popcash.net", "propellerads.com", "propellerclick.com", "onclickads.net", "onclkds.com",
        "adsterra.com", "adsterratech.com", "highperformanceformat.com", "profitablecpmrate.com",
        "exoclick.com", "exosrv.com", "juicyads.com", "trafficjunky.net", "hilltopads.net", "hilltopads.com",
        "adcash.com", "clickadu.com", "admaven.com", "ad-maven.com", "monetag.com", "a-ads.com",
        "adskeeper.co.uk", "adskeeper.com", "realsrv.com", "tsyndicate.com", "yllix.com", "popmyads.com",
        "clickaine.com", "richpush.co", "pushame.com", "evadav.com", "galaksion.com", "zeropark.com",
        "ad.plus", "aclib.net", "acscdn.com", "bidgear.com", "adspyglass.com", "dtscout.com", "dtscdn.com",
        "s0.2mdn.net", "amazon-adsystem.com", "moatads.com", "scorecardresearch.com", "quantserve.com",
        "yandex.ru/ads", "an.yandex.ru", "mc.yandex.ru", "adfox.ru", "bngpt.com", "whos.amung.us",
    )
    @Volatile private var hosts: Set<String> = builtIn
    /** Modo VIP: con él activado se bloquea toda la publicidad (se guarda en el aparato) */
    @Volatile var vip = true
    private const val LIST_URL = "https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts"
    private const val WEEK = 7L * 24 * 3600 * 1000

    fun init(ctx: Context) {
        vip = ctx.getSharedPreferences("nubecine", Context.MODE_PRIVATE).getBoolean("vip", true)
        val file = File(ctx.filesDir, "adhosts.txt")
        Thread {
            try {
                if (file.exists()) hosts = parse(file.readText()) + builtIn
                if (!file.exists() || System.currentTimeMillis() - file.lastModified() > WEEK) {
                    val c = URL(LIST_URL).openConnection() as HttpURLConnection
                    c.connectTimeout = 15000; c.readTimeout = 30000
                    val text = c.inputStream.bufferedReader().use { it.readText() }
                    val parsed = parse(text)
                    if (parsed.size > 1000) { file.writeText(text); hosts = parsed + builtIn }
                }
            } catch (_: Exception) { /* sin conexión: se usa la lista guardada o la básica */ }
        }.start()
    }

    private fun parse(text: String): Set<String> {
        val out = HashSet<String>(200_000)
        for (line in text.lineSequence()) {
            val l = line.substringBefore('#').trim()
            if (l.isEmpty()) continue
            val parts = l.split(Regex("\\s+"))
            val h = if (parts.size >= 2) parts[1] else parts[0]
            if (h.contains('.') && h != "localhost" && h != "0.0.0.0") out.add(h.lowercase())
        }
        return out
    }

    /** ¿Es de publicidad? (el dominio o cualquiera de sus dominios padre está en la lista) */
    fun isAd(host: String?, keepHost: String?): Boolean {
        if (!vip) return false
        var h = (host ?: return false).lowercase()
        if (keepHost != null && (h == keepHost || h.endsWith(".$keepHost"))) return false
        val set = hosts
        while (true) {
            if (set.contains(h)) return true
            val i = h.indexOf('.')
            if (i < 0 || h.indexOf('.', i + 1) < 0) return false
            h = h.substring(i + 1)
        }
    }

    fun setVip(ctx: Context, on: Boolean) {
        vip = on
        ctx.getSharedPreferences("nubecine", Context.MODE_PRIVATE).edit().putBoolean("vip", on).apply()
    }

    /** Respuesta vacía para lo bloqueado */
    fun empty(): WebResourceResponse = WebResourceResponse("text/plain", "utf-8", 204, "Bloqueado", emptyMap(), ByteArrayInputStream(ByteArray(0)))
}
