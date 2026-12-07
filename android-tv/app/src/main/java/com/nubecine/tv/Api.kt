package com.nubecine.tv

import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/** Habla con el servidor (la misma API que usa la web). La sesión es la cookie "sid", compartida con los reproductores. */
object Api {
    var base: String = ""
    private val pool = Executors.newFixedThreadPool(4)
    private val main = Handler(Looper.getMainLooper())

    class HttpError(val code: Int, msg: String, val body: JSONObject? = null) : Exception(msg)

    fun cookie(): String? = try { CookieManager.getInstance().getCookie(base) } catch (_: Exception) { null }

    fun request(method: String, path: String, body: JSONObject? = null): String {
        val c = URL(base + path).openConnection() as HttpURLConnection
        c.requestMethod = method
        c.connectTimeout = 15000
        c.readTimeout = 30000
        c.instanceFollowRedirects = false
        c.setRequestProperty("Accept", "application/json")
        c.setRequestProperty("User-Agent", "NubeCineApp/${BuildConfig.VERSION_NAME} (Android ${android.os.Build.VERSION.RELEASE}; ${android.os.Build.MODEL})")
        cookie()?.let { c.setRequestProperty("Cookie", it) }
        if (body != null) {
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(body.toString().toByteArray()) }
        }
        val code = c.responseCode
        for ((k, v) in c.headerFields) {
            if (k != null && k.equals("Set-Cookie", true)) v.forEach { CookieManager.getInstance().setCookie(base, it) }
        }
        val stream = if (code in 200..299) c.inputStream else c.errorStream
        val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
        c.disconnect()
        if (code !in 200..299) {
            val json = try { JSONObject(text) } catch (_: Exception) { null }
            val msg = json?.optString("error").orEmpty().ifBlank { "Error $code" }
            throw HttpError(code, msg, json)
        }
        try { CookieManager.getInstance().flush() } catch (_: Exception) {}
        return text
    }

    fun getJson(path: String) = JSONObject(request("GET", path))
    fun postJson(path: String, body: JSONObject? = JSONObject()) = JSONObject(request("POST", path, body).ifBlank { "{}" })

    /** Trabajo en segundo plano y resultado en la pantalla */
    fun <T> run(work: () -> T, done: (T) -> Unit, fail: (Exception) -> Unit = {}) {
        pool.execute {
            try { val r = work(); main.post { done(r) } } catch (e: Exception) { main.post { fail(e) } }
        }
    }

    /** Dirección completa de una imagen (las de TMDB al tamaño justo) */
    fun img(url: String?, backdrop: Boolean = false): String? {
        if (url.isNullOrBlank()) return null
        val u = if (url.startsWith("/")) base + url else url
        if (!u.contains("image.tmdb.org/t/p/")) return u
        return u.replace(Regex("/t/p/(w\\d+|original)/"), if (backdrop) "/t/p/w1280/" else "/t/p/w342/")
    }
}

/** Una ficha del catálogo (película, serie o saga) */
data class Title(
    val id: String, val type: String, val section: String, val name: String, val year: String,
    val overview: String, val poster: String?, val backdrop: String?, val added: String,
    val saga: Boolean, val seasonCount: Int, val genres: List<String>, val rating: String,
    // Solo en "Seguir viendo"
    val fileId: String? = null, val season: Int = 0, val episode: Int = 0, val t: Double = 0.0, val d: Double = 0.0,
) {
    val isSeries get() = type == "series"
    companion object {
        fun of(o: JSONObject): Title {
            val g = o.optJSONArray("genres") ?: JSONArray()
            val genres = (0 until g.length()).map { g.optString(it) }.filter { it.isNotBlank() }
            return Title(
                id = o.optString("id"), type = o.optString("type"), section = o.optString("section"),
                name = o.optString("title"), year = o.opt("year")?.takeIf { it != JSONObject.NULL }?.toString().orEmpty(),
                overview = o.optString("overview"), poster = o.optString("poster").takeIf { it.isNotBlank() && it != "null" },
                backdrop = o.optString("backdrop").takeIf { it.isNotBlank() && it != "null" },
                added = o.opt("addedAt")?.toString().orEmpty(), saga = o.optBoolean("saga"),
                seasonCount = o.optInt("seasonCount"), genres = genres,
                rating = o.opt("rating")?.takeIf { it != JSONObject.NULL }?.toString().orEmpty(),
                fileId = o.optString("fileId").takeIf { it.isNotBlank() && it != "null" },
                season = o.optInt("season"), episode = o.optInt("episode"), t = o.optDouble("t", 0.0), d = o.optDouble("d", 0.0),
            )
        }
        fun list(a: JSONArray?): List<Title> = if (a == null) emptyList() else (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(::of) }
    }
}

/** Catálogo cargado (se comparte entre pantallas) */
object Catalog {
    var items: List<Title> = emptyList()
    var cont: List<Title> = emptyList()
    var mylist: List<Title> = emptyList()
    var sections: List<String> = emptyList()
    var loadedAt = 0L

    fun load() {
        val c = Api.getJson("/api/catalog")
        items = Title.list(c.optJSONArray("items"))
        cont = Title.list(c.optJSONArray("continue"))
        mylist = Title.list(c.optJSONArray("mylist"))
        val s = c.optJSONArray("sections")
        sections = if (s == null) emptyList() else (0 until s.length()).mapNotNull { i -> s.optJSONObject(i)?.optString("id") ?: s.optString(i) }.filter { it.isNotBlank() }
        if (sections.isEmpty()) sections = items.map { it.section }.distinct()
        loadedAt = System.currentTimeMillis()
    }

    fun newest(list: List<Title>) = list.sortedByDescending { it.added }
}
