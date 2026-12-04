package com.fuelpriceth.app.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** ดาวน์โหลดราคาจาก GitHub แล้วเก็บสำเนาไว้ในเครื่อง ให้ widget อ่านได้แม้ไม่มีเน็ต */
class Repository(context: Context) {
    private val app = context.applicationContext
    private val cacheFile = File(app.filesDir, "prices.json")

    fun cached(): PriceData? = try {
        if (cacheFile.exists()) PriceData.parse(cacheFile.readText()) else null
    } catch (_: Exception) {
        null
    }

    /** ดึงข้อมูลใหม่ คืนค่าข้อมูลใหม่ หรือโยน exception ถ้าดึงไม่ได้ */
    suspend fun refresh(): PriceData = withContext(Dispatchers.IO) {
        val conn = (URL(DATA_URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 20_000
            setRequestProperty("Cache-Control", "no-cache")
        }
        try {
            if (conn.responseCode != 200) error("HTTP ${conn.responseCode}")
            val text = conn.inputStream.bufferedReader(Charsets.UTF_8).readText()
            val data = PriceData.parse(text) // ตรวจว่าอ่านได้ก่อนเขียนทับ
            val tmp = File(app.filesDir, "prices.json.tmp")
            tmp.writeText(text)
            tmp.renameTo(cacheFile)
            data
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        const val DATA_URL = "https://raw.githubusercontent.com/lonelyfox1/fuel-price-th/main/data/prices.json"
    }
}

object Format {
    private val TH = Locale.forLanguageTag("th-TH")
    private val MONTHS = listOf("ม.ค.", "ก.พ.", "มี.ค.", "เม.ย.", "พ.ค.", "มิ.ย.", "ก.ค.", "ส.ค.", "ก.ย.", "ต.ค.", "พ.ย.", "ธ.ค.")

    fun price(p: Double): String = String.format(Locale.US, "%.2f", p)

    fun diff(d: Double): String = when {
        d > 0.001 -> "▲ " + String.format(Locale.US, "%.2f", d)
        d < -0.001 -> "▼ " + String.format(Locale.US, "%.2f", -d)
        else -> "คงที่"
    }

    /** "2026-12-04T21:30:30+07:00" -> "4 ธ.ค. 21:30" */
    fun updated(iso: String): String = try {
        val t = OffsetDateTime.parse(iso)
        "${t.dayOfMonth} ${MONTHS[t.monthValue - 1]} " + t.format(DateTimeFormatter.ofPattern("HH:mm", TH))
    } catch (_: Exception) {
        iso
    }

    fun time(iso: String): String = try {
        OffsetDateTime.parse(iso).format(DateTimeFormatter.ofPattern("HH:mm"))
    } catch (_: Exception) {
        ""
    }

    /** "2026-12-03" -> "3 ธ.ค. 69" */
    fun date(isoDate: String?): String {
        if (isoDate == null || isoDate.length < 10) return ""
        val y = isoDate.substring(0, 4).toIntOrNull() ?: return isoDate
        val m = isoDate.substring(5, 7).toIntOrNull() ?: return isoDate
        val d = isoDate.substring(8, 10).toIntOrNull() ?: return isoDate
        return "$d ${MONTHS[m - 1]} ${(y + 543) % 100}"
    }

    fun shortDate(iso: String): String = try {
        val t = OffsetDateTime.parse(iso)
        "${t.dayOfMonth} ${MONTHS[t.monthValue - 1]}"
    } catch (_: Exception) {
        ""
    }
}
