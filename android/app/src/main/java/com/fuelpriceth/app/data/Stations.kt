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

/** สิ่งที่สถานที่นั้นมีให้ */
enum class Kind { FUEL, LPG, NGV, EV }

/** ปั๊ม/จุดชาร์จหนึ่งแห่งจาก OpenStreetMap */
data class Station(
    val name: String,
    val brandId: String?,
    val lat: Double,
    val lon: Double,
    val distanceM: Double,
    val kinds: Set<Kind>,
    /** EV: หัวชาร์จ/กำลังไฟ เช่น "CCS2 · Type 2 · 120 kW" ถ้ามีข้อมูล */
    val evInfo: String? = null,
)

/**
 * หาปั๊มน้ำมัน / LPG / NGV / จุดชาร์จ EV ใกล้ตัวจาก OpenStreetMap (Overpass API) ใช้ฟรี ไม่ต้องมี API key
 * ข้อมูลมาจากอาสาสมัคร จึงอาจไม่ครบทุกแห่ง
 */
object StationFinder {
    private val ENDPOINTS = listOf(
        "https://overpass-api.de/api/interpreter",
        "https://overpass.kumi.systems/api/interpreter",
    )

    private val BRAND_PATTERNS = listOf(
        "ptt" to Regex("""\bptt\b|ปตท|pttor|ptt station""", RegexOption.IGNORE_CASE),
        "bcp" to Regex("""bangchak|banchak|บางจาก|evolt|\besso\b|เอสโซ่""", RegexOption.IGNORE_CASE),
        "shell" to Regex("""shell|เชลล์|เชล""", RegexOption.IGNORE_CASE),
        "caltex" to Regex("""caltex|คาลเท็กซ์|คาลเทกซ์""", RegexOption.IGNORE_CASE),
        "susco" to Regex("""susco|ซัสโก้""", RegexOption.IGNORE_CASE),
        "pt" to Regex("""^pt\b|\bpt station|\bptg\b|พีที""", RegexOption.IGNORE_CASE),
    )

    // "แก๊ส" แต่ไม่ใช่ "แก๊สโซฮอล์"
    private val LPG_NAME = Regex("""\blpg\b|autogas|auto gas|แอลพีจี|แก๊ส(?!โซ)|ก๊าซหุงต้ม|unique gas|ยูนิค|siam ?gas|สยามแก๊ส|\bwp\b|world ?gas|เวิลด์แก๊ส""", RegexOption.IGNORE_CASE)
    private val NGV_NAME = Regex("""\bngv\b|\bcng\b|เอ็นจีวี""", RegexOption.IGNORE_CASE)
    private val GAS_ONLY_NAME = Regex("""autogas|auto gas|ออโต้แก๊ส|\bngv\b|\blpg\b""", RegexOption.IGNORE_CASE)
    private val NON_LIQUID = setOf("lpg", "cng", "ngv", "lng", "electricity", "adblue", "h2", "hydrogen", "biogas")

    private val SOCKETS = listOf(
        "type2_combo" to "CCS2", "chademo" to "CHAdeMO", "type2" to "Type 2", "type2_cable" to "Type 2",
        "type1_combo" to "CCS1", "type1" to "Type 1", "gb_t" to "GB/T", "gb_t_dc" to "GB/T DC", "tesla_supercharger" to "Tesla",
    )
    private val KW = Regex("""(\d+(?:\.\d+)?)\s*(kw|kva)?""", RegexOption.IGNORE_CASE)

    fun brandOf(tags: JSONObject): String? {
        // brand ก่อน แล้วค่อยดูชื่อ/ผู้ให้บริการ
        val fields = listOf("brand", "brand:en", "brand:th", "name", "name:en", "name:th", "operator", "network")
        for (f in fields) {
            val v = tags.optString(f).trim()
            if (v.isEmpty()) continue
            BRAND_PATTERNS.firstOrNull { it.second.containsMatchIn(v) }?.let { return it.first }
        }
        return null
    }

    private fun yes(tags: JSONObject, key: String) = tags.optString(key).lowercase().let { it == "yes" || it.toIntOrNull()?.let { n -> n > 0 } == true }

    private fun names(tags: JSONObject) =
        listOf("name", "name:th", "name:en", "brand", "operator").joinToString(" ") { tags.optString(it) }

    /** ปั๊ม (amenity=fuel) ขายอะไรบ้าง ดูจากแท็ก fuel:* ก่อน ถ้าไม่มีค่อยเดาจากชื่อ */
    fun fuelKinds(tags: JSONObject): Set<Kind> {
        val n = names(tags)
        val fuelKeys = tags.keys().asSequence().filter { it.startsWith("fuel:") }.toList()
        val kinds = mutableSetOf<Kind>()
        val lpgByName = LPG_NAME.containsMatchIn(n)
        val ngvByName = NGV_NAME.containsMatchIn(n)
        if (yes(tags, "fuel:lpg") || lpgByName) kinds += Kind.LPG
        if (yes(tags, "fuel:cng") || yes(tags, "fuel:ngv") || ngvByName) kinds += Kind.NGV
        if (yes(tags, "fuel:electricity")) kinds += Kind.EV
        val liquidTagged = fuelKeys.any { k -> k.removePrefix("fuel:") !in NON_LIQUID && yes(tags, k) }
        val anyTagged = fuelKeys.any { yes(tags, it) }
        val liquid = when {
            liquidTagged -> true
            // ปั๊ม 6 ยี่ห้อถือว่ามีน้ำมัน ยกเว้นชื่อบอกชัดว่าเป็นปั๊มแก๊ส (เช่น ปตท. ออโต้แก๊ส)
            brandOf(tags) != null -> !GAS_ONLY_NAME.containsMatchIn(n)
            anyTagged -> false // มีแท็ก fuel:* แต่ไม่มีน้ำมันเลย = ปั๊มแก๊สล้วน
            else -> !(lpgByName || ngvByName)
        }
        if (liquid) kinds += Kind.FUEL
        return kinds
    }

    /** หัวชาร์จและกำลังไฟสูงสุดของจุดชาร์จ */
    fun evInfo(tags: JSONObject): String? {
        val sockets = SOCKETS.filter { (k, _) -> tags.optString("socket:$k").let { it.isNotEmpty() && it != "no" && it != "0" } }
            .map { it.second }.distinct()
        val kw = tags.keys().asSequence()
            .filter { it.endsWith(":output") || it == "charging_station:output" || it == "output" }
            .mapNotNull { k ->
                KW.find(tags.optString(k))?.let { m ->
                    val v = m.groupValues[1].toDoubleOrNull() ?: return@let null
                    if (m.groupValues[2].isEmpty() && v > 1000) v / 1000 else v // บางที่ใส่เป็นวัตต์
                }
            }.maxOrNull()
        val parts = sockets + listOfNotNull(kw?.let { if (it % 1.0 == 0.0) "${it.toInt()} kW" else "$it kW" })
        return parts.joinToString(" · ").ifEmpty { null }
    }

    suspend fun nearby(lat: Double, lon: Double, radiusM: Int): List<Station> = withContext(Dispatchers.IO) {
        val a = "(around:$radiusM,$lat,$lon)"
        val q = """[out:json][timeout:40];(nwr["amenity"="fuel"]$a;nwr["amenity"="charging_station"]$a;);out center tags;"""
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
            readTimeout = 60_000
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
        val pumps = ArrayList<Station>()
        val chargers = ArrayList<Station>()
        for (i in 0 until arr.length()) {
            val e = arr.getJSONObject(i)
            val tags = e.optJSONObject("tags") ?: JSONObject()
            val c = e.optJSONObject("center")
            val sLat = if (e.has("lat")) e.getDouble("lat") else c?.optDouble("lat") ?: continue
            val sLon = if (e.has("lon")) e.getDouble("lon") else c?.optDouble("lon") ?: continue
            val name = listOf("name:th", "name", "brand", "name:en", "operator", "network")
                .map { tags.optString(it) }.firstOrNull { it.isNotBlank() } ?: ""
            val d = distance(lat, lon, sLat, sLon)
            if (tags.optString("amenity") == "charging_station") {
                chargers += Station(name, brandOf(tags), sLat, sLon, d, setOf(Kind.EV), evInfo(tags))
            } else {
                val kinds = fuelKinds(tags).ifEmpty { setOf(Kind.FUEL) }
                pumps += Station(name, brandOf(tags), sLat, sLon, d, kinds, if (Kind.EV in kinds) evInfo(tags) else null)
            }
        }
        // จุดชาร์จที่อยู่ในปั๊ม (ห่างไม่เกิน 80 ม.) รวมเป็นรายการเดียวกับปั๊ม แล้วติดป้าย EV ให้ปั๊มนั้น
        val out = ArrayList<Station>(pumps.size + chargers.size)
        val merged = pumps.toMutableList()
        for (ch in chargers) {
            val idx = merged.indices
                .filter { distance(ch.lat, ch.lon, merged[it].lat, merged[it].lon) <= 80 }
                .filter { ch.brandId == null || merged[it].brandId == null || ch.brandId == merged[it].brandId }
                .minByOrNull { distance(ch.lat, ch.lon, merged[it].lat, merged[it].lon) }
            if (idx != null) {
                val p = merged[idx]
                merged[idx] = p.copy(kinds = p.kinds + Kind.EV, evInfo = p.evInfo ?: ch.evInfo)
            } else {
                out += ch
            }
        }
        out += merged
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
        // ตำแหน่งล่าสุดที่มือถือรู้อยู่แล้ว ถ้ายังใหม่ (ไม่เกิน 2 นาที) ใช้ได้ทันทีไม่ต้องรอ GPS
        val recent = providers.mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .filter { android.os.SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos < 120_000_000_000L }
            .filter { !it.hasAccuracy() || it.accuracy <= 500f }
            .maxByOrNull { it.elapsedRealtimeNanos }
        if (recent != null) return recent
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
