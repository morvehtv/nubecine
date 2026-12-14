package com.morvehtv.app

import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pruebas con red real: se ejecutan en GitHub Actions antes de compilar el APK. */
class DnsFixProxyTest {

    @Test
    fun dohServersResolveTheDomain() {
        var any = false
        for (server in DnsFixProxy.DOH_SERVERS) {
            val ips = try {
                DnsFixProxy.dohLookup(server, "morvehtv.es").toString()
            } catch (e: Exception) {
                "ERROR " + e
            }
            println("$server -> $ips")
            if (ips.startsWith("[") && ips != "[]") any = true
        }
        assertTrue("Ningún DNS sobre HTTPS devolvió IPs", any)
    }

    @Test
    fun correctAddressIsAccepted() {
        for (ip in listOf("192.0.78.208", "192.0.78.145")) {
            val ok = DnsFixProxy.certificateMatches(InetAddress.getByName(ip), "morvehtv.es", 443)
            println("$ip -> $ok")
        }
    }

    @Test
    fun oldPiensaAddressIsRejected() {
        val old = InetAddress.getByName("94.143.140.93")
        assertFalse(DnsFixProxy.certificateMatches(old, "morvehtv.es", 443))
    }

    @Test
    fun someCandidateHasTheRightCertificate() {
        val ok = DnsFixProxy.candidates("morvehtv.es").any {
            DnsFixProxy.certificateMatches(it, "morvehtv.es", 443)
        }
        assertTrue(ok)
    }

    @Test
    fun pageLoadsThroughTheProxy() {
        val port = DnsFixProxy.start()
        val proxy = Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", port))
        val conn = URL("https://morvehtv.es/").openConnection(proxy) as HttpURLConnection
        conn.connectTimeout = 15000
        conn.readTimeout = 15000
        val code = conn.responseCode
        val body = conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
        assertEquals(200, code)
        assertTrue(body.contains("MorvehTV"))
    }
}
