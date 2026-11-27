package com.basira.assistant

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.Executors

/** Tells the user where they are: street, area and nearby named places (OpenStreetMap data). */
object PlaceInfo {
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    private val arTypes = mapOf(
        "restaurant" to "مطعم", "cafe" to "مقهى", "pharmacy" to "صيدلية", "bank" to "بنك",
        "mosque" to "مسجد", "hospital" to "مستشفى", "clinic" to "عيادة", "school" to "مدرسة",
        "supermarket" to "سوبرماركت", "bakery" to "مخبزة", "fuel" to "محطة وقود", "atm" to "صراف آلي",
        "bus_stop" to "موقف حافلة", "park" to "حديقة", "hotel" to "فندق", "post_office" to "مكتب بريد",
        "fast_food" to "وجبات سريعة", "convenience" to "بقالة", "clothes" to "محل ملابس"
    )

    private fun isArabic() = Locale.getDefault().language == "ar"
    private fun sep() = if (isArabic()) "، " else ", "

    private fun typeName(kind: String): String {
        val readable = kind.replace('_', ' ')
        return if (isArabic()) (arTypes[kind] ?: readable) else readable
    }

    /** Calls onText on the main thread with a sentence describing the current place. */
    fun describe(ctx: Context, onText: (String) -> Unit) {
        val app = ctx.applicationContext
        LocationHelper.getLocation(ctx) { loc ->
            if (loc == null) {
                onText(app.getString(R.string.where_unknown))
            } else {
                io.execute {
                    val text = try {
                        build(app, loc.latitude, loc.longitude)
                    } catch (e: Exception) {
                        app.getString(R.string.where_error)
                    }
                    main.post { onText(text) }
                }
            }
        }
    }

    private fun build(ctx: Context, lat: Double, lon: Double): String {
        val parts = mutableListOf<String>()
        val place = try {
            reverse(lat, lon)
        } catch (e: Exception) {
            ""
        }
        if (place.isNotEmpty()) parts.add(ctx.getString(R.string.where_street, place))
        val near = nearby(lat, lon)
        if (near.isNotEmpty()) parts.add(ctx.getString(R.string.where_nearby, near.joinToString(sep())))
        if (parts.isEmpty()) return ctx.getString(R.string.where_error)
        return parts.joinToString(" ")
    }

    private fun reverse(lat: Double, lon: Double): String {
        val url = "https://nominatim.openstreetmap.org/reverse?format=jsonv2&zoom=18&addressdetails=1&lat=$lat&lon=$lon"
        val json = JSONObject(httpGet(url, 12000))
        val a = json.optJSONObject("address")
        if (a != null) {
            val road = a.optString("road")
            val area = listOf("neighbourhood", "suburb", "quarter", "city_district")
                .map { a.optString(it) }.firstOrNull { it.isNotEmpty() }.orEmpty()
            val city = listOf("city", "town", "village", "municipality")
                .map { a.optString(it) }.firstOrNull { it.isNotEmpty() }.orEmpty()
            val joined = listOf(road, area, city).filter { it.isNotEmpty() }.joinToString(sep())
            if (joined.isNotEmpty()) return joined
        }
        return json.optString("display_name")
    }

    private fun nearby(lat: Double, lon: Double): List<String> = try {
        val q = "[out:json][timeout:10];nwr(around:150,$lat,$lon)[name];out tags 40;"
        val body = httpGet("https://overpass-api.de/api/interpreter?data=" + URLEncoder.encode(q, "UTF-8"), 15000)
        val els = JSONObject(body).getJSONArray("elements")
        val out = LinkedHashSet<String>()
        for (i in 0 until els.length()) {
            val tags = els.getJSONObject(i).optJSONObject("tags") ?: continue
            val name = tags.optString("name")
            if (name.isEmpty()) continue
            val kind = listOf("amenity", "shop", "tourism", "leisure", "public_transport")
                .map { tags.optString(it) }.firstOrNull { it.isNotEmpty() } ?: continue
            out.add(typeName(kind) + " " + name)
            if (out.size >= 6) break
        }
        out.toList()
    } catch (e: Exception) {
        emptyList()
    }

    private fun httpGet(url: String, timeout: Int): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = timeout
            c.readTimeout = timeout
            c.setRequestProperty("User-Agent", "Basira/1.1 (Android accessibility app)")
            c.setRequestProperty("Accept-Language", Locale.getDefault().toLanguageTag())
            if (c.responseCode !in 200..299) throw IOException("HTTP " + c.responseCode)
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }
}
