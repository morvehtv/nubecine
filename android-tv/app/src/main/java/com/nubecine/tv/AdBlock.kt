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
        "acscdn.com", "pictunoctette.com", "adforcast.com", "zimpolo.com", "smockeddesmoid.qpon", "gettermutchesspins.cyou", "c2eqhi2xgrtyubzvvpw6b4w.cfd", "crittereasilyhangover.com", "displayvertising.com", "adsco.re", "llvpn.com", "usrpubtrck.com", "rapidadexchange.com", "chaldeedaws.com", "zymicweanie.com", "pigyardocrea.cyou",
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
        "an.yandex.ru", "mc.yandex.ru", "adfox.ru", "bngpt.com", "whos.amung.us",
        // Vistos en los reproductores que usas (UnLimPlay, Byse, Lulustream)
        "bashirian.biz", "21wiz.com", "servetraff.com", "adtrafficquality.google", "adsco.re",
        "crittereasilyhangover.com", "llvpn.com", "displayvertising.com", "luugy.com", "region1.google-analytics.com",
    )
    // Dominios de publicidad "desechables" (cambian cada pocos días): terminaciones típicas
    private val adTlds = setOf("cfd", "qpon", "cyou", "sbs", "bond", "autos", "beauty", "boats", "hair", "makeup", "quest")
    // Direcciones típicas de anuncios de vídeo y ventanas emergentes
    private val adPath = Regex("(/pop(under)?[\\w.-]*\\.js|/dnsads|/vast[/?._-]|/vmap[/?._-]|ovpaid|preroll|prebid|adsbygoogle|/ads?\\.js|/adserver|/afallback)", RegexOption.IGNORE_CASE)
    private val media = Regex("\\.(m3u8|mp4|m4s|ts|mkv|webm|vtt|srt|key)(\\?|$)", RegexOption.IGNORE_CASE)
    @Volatile private var hosts: Set<String> = builtIn
    /** Modo VIP: con él activado se bloquea toda la publicidad (se guarda en el aparato) */
    @Volatile var vip = true
    private const val LIST_URL = "https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts"
    private const val WEEK = 7L * 24 * 3600 * 1000

    fun init(ctx: Context) {
        vip = true // VIP siempre activado: nunca se muestra publicidad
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

    /** Dominios que ya han servido vídeo (m3u8, mp4, ts…): nunca se bloquean, para que el vídeo no se corte */
    private val mediaDomains = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())
    @Suppress("unused") private val scriptOrPage = Regex("(\\.(js|mjs|html?|php|aspx?)$|^/?$)", RegexOption.IGNORE_CASE)

    /** ¿Es de publicidad? (por el dominio, por un dominio desechable o por la dirección) */
    fun isAd(url: android.net.Uri, keepHost: String?, accept: String? = null): Boolean {
        if (!vip) return false
        val host = (url.host ?: return false).lowercase()
        if (keepHost != null && (host == keepHost || host.endsWith(".$keepHost"))) return false
        // Nuestros dominios (NubeCine y el reproductor PlayerStream de morvehtv.com): nunca se bloquean
        if (host == "morvehtv.com" || host.endsWith(".morvehtv.com")) return false
        // 1) Servidores de publicidad conocidos (lista + los nuestros): siempre fuera, también sus vídeos de anuncio
        if (listed(host)) return true
        val full = url.toString()
        val parts = host.split('.')
        val reg = if (parts.size >= 2) parts[parts.size - 2] + "." + parts.last() else host
        val path = url.path ?: ""
        if (adPath.containsMatchIn(full)) return true
        // 2) El vídeo nunca se toca, y el dominio que lo sirve queda permitido
        if (media.containsMatchIn(path)) { mediaDomains.add(reg); return false }
        if (reg in mediaDomains) return false
        // 3) Dominios desechables (terminaciones raras o nombres aleatorios con números): publicidad.
        // Los del vídeo ya están permitidos arriba (incluidos los que aparecen dentro de las listas m3u8).
        if (parts.size >= 2) {
            if (parts.last() in adTlds) return true
            val name = parts[parts.size - 2]
            if (name.length >= 12 && name.count { it.isDigit() } >= 3 && name.any { it.isLetter() }) return true
        }
        return false
    }

    /** Lista de reproducción (m3u8): los dominios de sus trozos de vídeo quedan permitidos */
    fun allowFromPlaylist(text: String, base: String) {
        for (line in text.lineSequence()) {
            val l = line.trim()
            if (l.isEmpty() || (l.startsWith("#") && !l.contains("URI="))) continue
            val u = if (l.startsWith("#")) Regex("URI=\"([^\"]+)\"").find(l)?.groupValues?.get(1) ?: continue else l
            val host = try { android.net.Uri.parse(java.net.URL(java.net.URL(base), u).toString()).host } catch (_: Exception) { null } ?: continue
            val parts = host.lowercase().split('.')
            if (parts.size >= 2) mediaDomains.add(parts[parts.size - 2] + "." + parts.last())
        }
    }

    private fun listed(host: String): Boolean {
        val set = hosts
        var h = host
        while (true) {
            if (set.contains(h)) return true
            val i = h.indexOf('.')
            if (i < 0 || h.indexOf('.', i + 1) < 0) return false
            h = h.substring(i + 1)
        }
    }

    fun setVip(ctx: Context, on: Boolean) {
        vip = true // no se puede desactivar
    }

    /** Respuesta vacía para lo bloqueado */
    fun empty(): WebResourceResponse = WebResourceResponse("text/plain", "utf-8", 204, "Bloqueado", emptyMap(), ByteArrayInputStream(ByteArray(0)))
}
