package com.fuelpriceth.app.data

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.coroutines.resume
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** ปั๊มน้ำมันหนึ่งแห่งจาก OpenStreetMap */
data class Station(
    val name: String,
    val brandId: String?,
    val lat: Double,
    val lon: Double,
    val distanceM: Double,
)

/**
 * หาปั๊มน้ำมันใกล้ตัวจาก OpenStreetMap (Overpass API) ใช้ฟรี ไม่ต้องมี API key
 * ข้อมูลมาจากอาสาสมัคร จึงอาจไม่ครบทุกปั๊ม
 */
object StationFinder {
    private val ENDPOINTS = listOf(
        "https://overpass-api.de/api/interpreter",
        "https://overpass.kumi.systems/api/interpreter",
    )

    private val BRAND_PATTERNS = listOf(
        "ptt" to Regex("""\bptt\b|ปตท|pttor|ptt station""", RegexOption.IGNORE_CASE),
        "bcp" to Regex("""bangchak|บางจาก""", RegexOption.IGNORE_CASE),
        "shell" to Regex("""shell|เชลล์|เชล""", RegexOption.IGNORE_CASE),
        "caltex" to Regex("""caltex|คาลเท็กซ์|คาลเทกซ์""", RegexOption.IGNORE_CASE),
        "susco" to Regex("""susco|ซัสโก้""", RegexOption.IGNORE_CASE),
        "pt" to Regex("""^pt\b|\bpt station|\bptg\b|พีที""", RegexOption.IGNORE_CASE),
    )

    fun brandOf(tags: JSONObject): String? {
        // brand ก่อน แล้วค่อยดูชื่อ/ผู้ให้บริการ
        val fields = listOf("brand", "brand:en", "brand:th", "name", "name:en", "name:th", "operator")
        for (f in fields) {
            val v = tags.optString(f).trim()
            if (v.isEmpty()) continue
            BRAND_PATTERNS.firstOrNull { it.second.containsMatchIn(v) }?.let { return it.first }
        }
        return null
    }

    suspend fun nearby(lat: Double, lon: Double, radiusM: Int): List<Station> = withContext(Dispatchers.IO) {
        val q = """[out:json][timeout:25];nwr["amenity"="fuel"](around:$radiusM,$lat,$lon);out center tags;"""
        var last: Exception? = null
        for (ep in ENDPOINTS) {
            try {
                return@withContext parse(fetch(ep, q), lat, lon)
            } catch (e: Exception) {
                last = e
            }
        }
        throw last ?: IllegalStateException("no endpoint")
    }

    private fun fetch(endpoint: String, query: String): String {
        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 15_000
            readTimeout = 30_000
            setRequestProperty("User-Agent", "FuelPriceTH-Android/1.0")
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        }
        try {
            conn.outputStream.use { it.write(("data=" + URLEncoder.encode(query, "UTF-8")).toByteArray()) }
            if (conn.responseCode != 200) error("HTTP ${conn.responseCode}")
            return conn.inputStream.bufferedReader(Charsets.UTF_8).readText()
        } finally {
            conn.disconnect()
        }
    }

    private fun parse(text: String, lat: Double, lon: Double): List<Station> {
        val arr = JSONObject(text).getJSONArray("elements")
        val out = ArrayList<Station>(arr.length())
        for (i in 0 until arr.length()) {
            val e = arr.getJSONObject(i)
            val tags = e.optJSONObject("tags") ?: JSONObject()
            val c = e.optJSONObject("center")
            val sLat = if (e.has("lat")) e.getDouble("lat") else c?.optDouble("lat") ?: continue
            val sLon = if (e.has("lon")) e.getDouble("lon") else c?.optDouble("lon") ?: continue
            val name = listOf("name:th", "name", "brand", "name:en").map { tags.optString(it) }.firstOrNull { it.isNotBlank() } ?: ""
            out += Station(name, brandOf(tags), sLat, sLon, distance(lat, lon, sLat, sLon))
        }
        return out.sortedBy { it.distanceM }
    }

    fun distance(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6_371_000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2) * sin(dLon / 2)
        return 2 * r * atan2(sqrt(a), sqrt(1 - a))
    }
}

object LocationHelper {
    /** ตำแหน่งปัจจุบัน (ต้องได้สิทธิ์ตำแหน่งก่อน) หรือ null ถ้าหาไม่ได้ */
    @SuppressLint("MissingPermission")
    suspend fun current(context: Context): Location? {
        val lm = context.getSystemService(LocationManager::class.java) ?: return null
        val providers = listOf(LocationManager.FUSED_PROVIDER, LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            .filter { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) }
        if (Build.VERSION.SDK_INT >= 30) {
            for (p in providers) {
                val loc = withTimeoutOrNull(12_000) {
                    suspendCancellableCoroutine<Location?> { cont ->
                        lm.getCurrentLocation(p, null, context.mainExecutor) { cont.resume(it) }
                    }
                }
                if (loc != null) return loc
            }
        }
        return providers.mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }.maxByOrNull { it.time }
    }
}
