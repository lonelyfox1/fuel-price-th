package com.fuelpriceth.app.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.cos

/**
 * รายชื่อปั๊มทั้งประเทศ (data/stations.json สร้างจาก OpenStreetMap สัปดาห์ละครั้ง)
 * ดาวน์โหลดเก็บไว้ในเครื่อง แล้วค้นหาในเครื่องได้ทันที ไม่ต้องรอเซิร์ฟเวอร์
 */
object StationStore {
    const val URL_STATIONS = "https://raw.githubusercontent.com/lonelyfox1/fuel-price-th/main/data/stations.json"
    private const val MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000

    private val lock = Mutex()
    @Volatile private var memory: List<Station>? = null

    private fun file(c: Context) = File(c.applicationContext.filesDir, "stations.json")

    fun hasFile(c: Context) = file(c).exists()

    /** ไม่มีไฟล์ หรือไฟล์เก่ากว่า 7 วัน */
    fun isStale(c: Context): Boolean {
        val f = file(c)
        return !f.exists() || System.currentTimeMillis() - f.lastModified() > MAX_AGE_MS
    }

    /** รายชื่อในหน่วยความจำ หรืออ่านจากไฟล์ในเครื่อง (null ถ้ายังไม่เคยดาวน์โหลด) */
    suspend fun get(c: Context): List<Station>? = memory ?: lock.withLock {
        memory ?: withContext(Dispatchers.IO) {
            val f = file(c)
            if (!f.exists()) return@withContext null
            runCatching { parse(f.readText()) }.getOrNull()?.also { memory = it }
        }
    }

    /** ดาวน์โหลดรายชื่อล่าสุดมาเก็บในเครื่อง */
    suspend fun download(c: Context): List<Station> = withContext(Dispatchers.IO) {
        val conn = (URL(URL_STATIONS).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 60_000
            setRequestProperty("Cache-Control", "no-cache")
        }
        val text = try {
            if (conn.responseCode != 200) error("HTTP ${conn.responseCode}")
            conn.inputStream.bufferedReader(Charsets.UTF_8).readText()
        } finally {
            conn.disconnect()
        }
        val list = parse(text) // ตรวจว่าอ่านได้ก่อนเขียนทับ
        val tmp = File(c.applicationContext.filesDir, "stations.json.tmp")
        tmp.writeText(text)
        tmp.renameTo(file(c))
        memory = list
        list
    }

    /** ดาวน์โหลดใหม่ถ้าไฟล์เก่า ใช้ตอนเบื้องหลัง ไม่โยน exception */
    suspend fun refreshIfStale(c: Context) {
        if (isStale(c)) runCatching { download(c) }
    }

    private fun parse(text: String): List<Station> {
        val arr = JSONObject(text).getJSONArray("stations")
        val out = ArrayList<Station>(arr.length())
        for (i in 0 until arr.length()) {
            val r = arr.getJSONArray(i)
            val kinds = r.optString(4).mapNotNull {
                when (it) {
                    'F' -> Kind.FUEL
                    'L' -> Kind.LPG
                    'N' -> Kind.NGV
                    'E' -> Kind.EV
                    else -> null
                }
            }.toSet().ifEmpty { setOf(Kind.FUEL) }
            out += Station(
                name = r.optString(2),
                brandId = r.optString(3).ifEmpty { null },
                lat = r.getDouble(0),
                lon = r.getDouble(1),
                distanceM = 0.0,
                kinds = kinds,
                evInfo = r.optString(5).ifEmpty { null },
            )
        }
        return out
    }

    /** ที่อยู่ในรัศมี เรียงจากใกล้ไปไกล */
    fun nearby(all: List<Station>, lat: Double, lon: Double, radiusM: Int): List<Station> {
        // ตัดด้วยกรอบสี่เหลี่ยมก่อน แล้วค่อยคำนวณระยะจริง
        val dLat = radiusM / 111_000.0
        val dLon = radiusM / (111_000.0 * cos(Math.toRadians(lat)).coerceAtLeast(0.01))
        return all.asSequence()
            .filter { kotlin.math.abs(it.lat - lat) <= dLat && kotlin.math.abs(it.lon - lon) <= dLon }
            .map { it.copy(distanceM = StationFinder.distance(lat, lon, it.lat, it.lon)) }
            .filter { it.distanceM <= radiusM }
            .sortedBy { it.distanceM }
            .toList()
    }
}
