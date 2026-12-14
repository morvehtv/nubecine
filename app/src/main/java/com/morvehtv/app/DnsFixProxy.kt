package com.morvehtv.app

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * Proxy local (127.0.0.1) que usa solo el WebView para los dominios de MorvehTV.
 *
 * Problema que resuelve: tras cambiar el dominio de proveedor, algunos DNS
 * (operador, Google…) siguen devolviendo la IP antigua, cuyo certificado no es
 * el de morvehtv.es → error SSL "código 2" y pantalla sin contenido.
 *
 * Qué hace:
 *  1. Reúne IPs candidatas del dominio desde varios DNS: Quad9 y AdGuard
 *     (DNS sobre HTTPS, que el operador no puede interceptar) y el DNS del sistema.
 *  2. Para HTTPS, prueba cada IP con una conexión TLS y se queda con la primera
 *     cuyo certificado SÍ corresponde al dominio. Las IPs antiguas se descartan solas.
 *  3. Hace de túnel (CONNECT): el cifrado sigue siendo de extremo a extremo
 *     entre el WebView y tu servidor; el proxy no ve ni modifica el contenido.
 */
object DnsFixProxy {

    private const val TAG_TIMEOUT_MS = 8000
    private const val CACHE_MS = 10 * 60 * 1000L

    /** Servidores DNS sobre HTTPS (sin Cloudflare ni Google). */
    internal val DOH_SERVERS = listOf(
        "https://dns.quad9.net/dns-query",
        "https://unfiltered.adguard-dns.com/dns-query",
        "https://dns.mullvad.net/dns-query",
        "https://doh.dns.sb/dns-query"
    )

    private val isAndroid = System.getProperty("java.vendor")?.contains("Android", ignoreCase = true) == true

    private data class CacheEntry(val address: InetAddress, val expiresAt: Long)

    private val cache = ConcurrentHashMap<String, CacheEntry>()
    private val pool = Executors.newCachedThreadPool()

    @Volatile private var serverSocket: ServerSocket? = null

    /** Arranca el proxy (una sola vez por proceso) y devuelve su puerto. */
    @Synchronized
    fun start(): Int {
        serverSocket?.let { if (!it.isClosed) return it.localPort }
        val server = ServerSocket(0, 64, InetAddress.getByName("127.0.0.1"))
        serverSocket = server
        pool.execute {
            while (!server.isClosed) {
                try {
                    val client = server.accept()
                    pool.execute { handleClient(client) }
                } catch (e: Exception) {
                    if (server.isClosed) break
                }
            }
        }
        return server.localPort
    }

    // ---------------------------------------------------------------------
    // Gestión de cada conexión del WebView
    // ---------------------------------------------------------------------

    private fun handleClient(client: Socket) {
        var upstream: Socket? = null
        try {
            client.soTimeout = 0
            val input = client.getInputStream()
            val output = client.getOutputStream()

            val headerBytes = readHeaders(input) ?: return client.close()
            val headerText = String(headerBytes, Charsets.ISO_8859_1)
            val requestLine = headerText.substringBefore("\r\n")
            val parts = requestLine.split(" ")
            if (parts.size < 3) return client.close()
            val method = parts[0]
            val target = parts[1]

            if (method.equals("CONNECT", ignoreCase = true)) {
                // Túnel HTTPS / WSS
                val host = target.substringBeforeLast(":").trim('[', ']')
                val port = target.substringAfterLast(":").toIntOrNull() ?: 443
                upstream = connectVerified(host, port)
                output.write("HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray(Charsets.ISO_8859_1))
                output.flush()
                pipe(client, upstream)
            } else {
                // HTTP plano (poco habitual): se reescribe a forma relativa y se reenvía
                val url = URL(target)
                val port = if (url.port != -1) url.port else 80
                upstream = connectPlain(url.host, port)
                val path = (url.file.ifEmpty { "/" })
                val rest = headerText.substringAfter("\r\n")
                    .lines()
                    .filterNot { it.startsWith("Proxy-Connection:", true) || it.startsWith("Connection:", true) }
                    .joinToString("\r\n")
                    .trimEnd('\r', '\n')
                val newHeaders = "$method $path ${parts[2]}\r\n$rest\r\nConnection: close\r\n\r\n"
                upstream.getOutputStream().apply {
                    write(newHeaders.toByteArray(Charsets.ISO_8859_1))
                    flush()
                }
                pipe(client, upstream)
            }
        } catch (e: Exception) {
            try {
                client.getOutputStream().write("HTTP/1.1 502 Bad Gateway\r\nConnection: close\r\n\r\n".toByteArray())
            } catch (_: Exception) {
            }
            closeQuietly(client)
            closeQuietly(upstream)
        }
    }

    private fun readHeaders(input: InputStream): ByteArray? {
        val buffer = ByteArrayOutputStream()
        var matched = 0
        val end = byteArrayOf('\r'.code.toByte(), '\n'.code.toByte(), '\r'.code.toByte(), '\n'.code.toByte())
        while (buffer.size() < 64 * 1024) {
            val b = input.read()
            if (b == -1) return null
            buffer.write(b)
            matched = if (b.toByte() == end[matched]) matched + 1 else if (b.toByte() == end[0]) 1 else 0
            if (matched == 4) return buffer.toByteArray()
        }
        return null
    }

    private fun pipe(a: Socket, b: Socket) {
        pool.execute { copy(a.getInputStream(), b.getOutputStream(), a, b) }
        copy(b.getInputStream(), a.getOutputStream(), a, b)
    }

    private fun copy(from: InputStream, to: OutputStream, a: Socket, b: Socket) {
        val buf = ByteArray(16 * 1024)
        try {
            while (true) {
                val n = from.read(buf)
                if (n == -1) break
                to.write(buf, 0, n)
                to.flush()
            }
        } catch (_: Exception) {
        } finally {
            closeQuietly(a)
            closeQuietly(b)
        }
    }

    private fun closeQuietly(s: Socket?) {
        try {
            s?.close()
        } catch (_: Exception) {
        }
    }

    // ---------------------------------------------------------------------
    // Conexión al servidor correcto
    // ---------------------------------------------------------------------

    private fun connectPlain(host: String, port: Int): Socket {
        val addresses = candidates(host)
        var last: Exception? = null
        for (addr in addresses) {
            try {
                return Socket().apply { connect(InetSocketAddress(addr, port), TAG_TIMEOUT_MS) }
            } catch (e: Exception) {
                last = e
            }
        }
        throw last ?: IllegalStateException("Sin direcciones para $host")
    }

    /**
     * Para el puerto 443 elige una IP cuyo certificado sea válido para [host].
     * Devuelve un socket TCP sin cifrar hacia esa IP (el WebView hace su propio TLS).
     */
    private fun connectVerified(host: String, port: Int): Socket {
        val key = "$host:$port"
        cache[key]?.let { entry ->
            if (entry.expiresAt > System.currentTimeMillis()) {
                try {
                    return Socket().apply { connect(InetSocketAddress(entry.address, port), TAG_TIMEOUT_MS) }
                } catch (_: Exception) {
                    cache.remove(key)
                }
            } else {
                cache.remove(key)
            }
        }

        val addresses = candidates(host)
        if (port != 443) {
            for (addr in addresses) {
                try {
                    return Socket().apply { connect(InetSocketAddress(addr, port), TAG_TIMEOUT_MS) }
                } catch (_: Exception) {
                }
            }
            throw IllegalStateException("No se pudo conectar con $host")
        }

        for (addr in addresses) {
            if (certificateMatches(addr, host, port)) {
                cache[key] = CacheEntry(addr, System.currentTimeMillis() + CACHE_MS)
                return Socket().apply { connect(InetSocketAddress(addr, port), TAG_TIMEOUT_MS) }
            }
        }
        // Ninguna IP verificada: se usa la primera y el WebView mostrará el error real.
        val first = addresses.firstOrNull() ?: throw IllegalStateException("Sin direcciones para $host")
        return Socket().apply { connect(InetSocketAddress(first, port), TAG_TIMEOUT_MS) }
    }

    /** Hace un saludo TLS de prueba contra [addr] y comprueba el certificado de [host]. */
    internal fun certificateMatches(addr: InetAddress, host: String, port: Int): Boolean {
        var plain: Socket? = null
        var tls: SSLSocket? = null
        return try {
            plain = Socket().apply {
                connect(InetSocketAddress(addr, port), TAG_TIMEOUT_MS)
                soTimeout = TAG_TIMEOUT_MS
            }
            val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
            tls = factory.createSocket(plain, host, port, true) as SSLSocket
            // Comprobación del nombre del certificado durante el propio saludo TLS
            tls.sslParameters = tls.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
            tls.startHandshake()
            // En Android se verifica además con el verificador del sistema
            if (isAndroid) HttpsURLConnection.getDefaultHostnameVerifier().verify(host, tls.session) else true
        } catch (_: Exception) {
            false
        } finally {
            try {
                tls?.close()
            } catch (_: Exception) {
            }
            closeQuietly(plain)
        }
    }

    /** IPs candidatas: primero las de DNS sobre HTTPS y después las del sistema. */
    internal fun candidates(host: String): List<InetAddress> {
        val result = LinkedHashSet<InetAddress>()
        for (server in DOH_SERVERS) {
            try {
                result.addAll(dohLookup(server, host))
            } catch (_: Exception) {
            }
        }
        try {
            result.addAll(InetAddress.getAllByName(host).toList())
        } catch (_: Exception) {
        }
        return result.toList()
    }

    // ---------------------------------------------------------------------
    // DNS sobre HTTPS (RFC 8484, formato binario)
    // ---------------------------------------------------------------------

    internal fun dohLookup(server: String, host: String): List<InetAddress> {
        val query = buildQuery(host)
        val conn = URL(server).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = TAG_TIMEOUT_MS
            conn.readTimeout = TAG_TIMEOUT_MS
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/dns-message")
            conn.setRequestProperty("Accept", "application/dns-message")
            conn.outputStream.use { it.write(query) }
            if (conn.responseCode != 200) throw IllegalStateException("HTTP ${conn.responseCode}")
            val body = conn.inputStream.use { it.readBytes() }
            return parseAnswers(body)
        } finally {
            conn.disconnect()
        }
    }

    private fun buildQuery(host: String): ByteArray {
        val out = ByteArrayOutputStream()
        // Cabecera: ID=0, RD=1, 1 pregunta
        out.write(byteArrayOf(0, 0, 1, 0, 0, 1, 0, 0, 0, 0, 0, 0))
        for (label in host.trimEnd('.').split('.')) {
            val bytes = label.toByteArray(Charsets.US_ASCII)
            out.write(bytes.size)
            out.write(bytes)
        }
        out.write(0)
        out.write(byteArrayOf(0, 1, 0, 1)) // tipo A, clase IN
        return out.toByteArray()
    }

    private fun parseAnswers(msg: ByteArray): List<InetAddress> {
        val data = DataInputStream(msg.inputStream())
        data.skipBytes(4)
        val qd = data.readUnsignedShort()
        val an = data.readUnsignedShort()
        data.skipBytes(4)
        var pos = 12
        repeat(qd) {
            pos = skipName(msg, pos)
            pos += 4
        }
        val list = mutableListOf<InetAddress>()
        repeat(an) {
            pos = skipName(msg, pos)
            val type = ((msg[pos].toInt() and 0xFF) shl 8) or (msg[pos + 1].toInt() and 0xFF)
            val rdLength = ((msg[pos + 8].toInt() and 0xFF) shl 8) or (msg[pos + 9].toInt() and 0xFF)
            pos += 10
            if (type == 1 && rdLength == 4) {
                list.add(InetAddress.getByAddress(msg.copyOfRange(pos, pos + 4)))
            }
            pos += rdLength
        }
        return list
    }

    private fun skipName(msg: ByteArray, start: Int): Int {
        var pos = start
        while (true) {
            val len = msg[pos].toInt() and 0xFF
            if (len == 0) return pos + 1
            if (len and 0xC0 == 0xC0) return pos + 2
            pos += len + 1
        }
    }
}
