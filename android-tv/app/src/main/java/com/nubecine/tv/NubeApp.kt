package com.nubecine.tv

import android.app.Application
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Se arranca antes que cualquier pantalla: si la app se cierra por un error, lo guarda y lo manda al servidor */
class NubeApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { th, e ->
            try {
                val sw = java.io.StringWriter(); e.printStackTrace(java.io.PrintWriter(sw))
                val text = "v${BuildConfig.VERSION_NAME} · Android ${android.os.Build.VERSION.RELEASE} (${android.os.Build.VERSION.SDK_INT}) · ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}\n" + sw.toString().take(3500)
                App.prefs(this).edit().putString("crash", text).commit()
                send(text)
            } catch (_: Throwable) {}
            prev?.uncaughtException(th, e)
        }
        // Un error guardado de la vez anterior (por si no se pudo mandar)
        App.prefs(this).getString("crash", null)?.let { Thread { send(it) }.start() }
    }

    private fun send(text: String) {
        val base = (App.prefs(this).getString("url", null) ?: BuildConfig.SERVER_URL).trimEnd('/')
        if (base.isBlank()) return
        val t = Thread {
            try {
                val c = URL("$base/api/app-log").openConnection() as HttpURLConnection
                c.requestMethod = "POST"; c.connectTimeout = 4000; c.readTimeout = 4000; c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.setRequestProperty("User-Agent", "NubeCineApp/${BuildConfig.VERSION_NAME}")
                c.outputStream.use { it.write(JSONObject().put("text", text).toString().toByteArray()) }
                c.responseCode; c.disconnect()
            } catch (_: Throwable) {}
        }
        t.start(); t.join(5000)
    }
}
