package com.nubecine.tv

import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Tiempo real: la app escucha el mismo canal de avisos que la web (/api/events).
 * En cuanto el servidor detecta contenido nuevo o cambiado, avisa y la app recarga el catálogo.
 * Si se corta la conexión, vuelve a conectar sola.
 */
object Live {
    @Volatile private var running = false
    @Volatile private var gen = 0
    @Volatile private var conn: HttpURLConnection? = null
    private val main = Handler(Looper.getMainLooper())
    /** Última versión del catálogo que conoce la app */
    @Volatile var catalogVersion = -1

    /** onCatalog(versión, títulos nuevos) se llama en el hilo principal */
    fun start(onCatalog: (Int, List<String>) -> Unit) {
        if (running) return
        running = true
        val my = ++gen
        Thread {
            var wait = 2000L
            while (running && my == gen) {
                var c: HttpURLConnection? = null
                try {
                    c = URL(Api.base + "/api/events").openConnection() as HttpURLConnection
                    conn = c
                    c.connectTimeout = 15000
                    c.readTimeout = 60000 // el servidor manda una señal cada 25 s
                    c.setRequestProperty("Accept", "text/event-stream")
                    Api.cookie()?.let { c.setRequestProperty("Cookie", it) }
                    if (c.responseCode != 200) throw Exception("HTTP ${c.responseCode}")
                    wait = 2000L
                    var event = ""; val data = StringBuilder()
                    c.inputStream.bufferedReader().use { r ->
                        while (running && my == gen) {
                            val line = r.readLine() ?: break
                            when {
                                line.startsWith("event:") -> event = line.substring(6).trim()
                                line.startsWith("data:") -> data.append(line.substring(5).trim())
                                line.isEmpty() -> {
                                    if (data.isNotEmpty()) handle(event, data.toString(), onCatalog)
                                    event = ""; data.setLength(0)
                                }
                            }
                        }
                    }
                } catch (_: Exception) {
                } finally {
                    try { c?.disconnect() } catch (_: Exception) {}
                }
                if (!running || my != gen) break
                try { Thread.sleep(wait) } catch (_: InterruptedException) { break }
                wait = (wait * 2).coerceAtMost(30000L)
            }
        }.apply { isDaemon = true; name = "NubeLive" }.start()
    }

    private fun handle(event: String, data: String, onCatalog: (Int, List<String>) -> Unit) {
        val j = try { JSONObject(data) } catch (_: Exception) { return }
        when (event) {
            // Al conectar: si el catálogo cambió mientras la app estaba cerrada o en segundo plano, se recarga
            "hello" -> {
                val v = j.optInt("catalog", -1)
                if (v >= 0 && catalogVersion >= 0 && v != catalogVersion) main.post { onCatalog(v, emptyList()) }
                if (catalogVersion < 0) catalogVersion = v
            }
            "catalog" -> {
                val v = j.optInt("version", -1)
                val added = j.optJSONArray("added")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()
                main.post { onCatalog(v, added) }
            }
        }
    }

    fun stop() {
        running = false
        gen++
        val c = conn; conn = null
        if (c != null) Thread { try { c.disconnect() } catch (_: Exception) {} }.start()
    }
}
