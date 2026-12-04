package com.fuelpriceth.app.data

import android.content.Context
import com.fuelpriceth.app.R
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
    private fun months(c: Context): Array<String> = c.resources.getStringArray(R.array.months_short)

    fun price(p: Double): String = String.format(Locale.US, "%.2f", p)

    fun diff(c: Context, d: Double): String = when {
        d > 0.001 -> c.getString(R.string.diff_up, String.format(Locale.US, "%.2f", d))
        d < -0.001 -> c.getString(R.string.diff_down, String.format(Locale.US, "%.2f", -d))
        else -> c.getString(R.string.diff_same)
    }

    /** "2026-12-04T21:30:30+07:00" -> "4 ธ.ค. 21:30" / "4 Dec 21:30" */
    fun updated(c: Context, iso: String): String = try {
        val t = OffsetDateTime.parse(iso)
        "${t.dayOfMonth} ${months(c)[t.monthValue - 1]} " + t.format(DateTimeFormatter.ofPattern("HH:mm"))
    } catch (_: Exception) {
        iso
    }

    fun time(iso: String): String = try {
        OffsetDateTime.parse(iso).format(DateTimeFormatter.ofPattern("HH:mm"))
    } catch (_: Exception) {
        ""
    }

    /** "2026-12-03" -> "3 ธ.ค. 69" / "3 Dec 2026" */
    fun date(c: Context, isoDate: String?): String {
        if (isoDate == null || isoDate.length < 10) return ""
        val y = isoDate.substring(0, 4).toIntOrNull() ?: return isoDate
        val m = isoDate.substring(5, 7).toIntOrNull() ?: return isoDate
        val d = isoDate.substring(8, 10).toIntOrNull() ?: return isoDate
        val year = if (c.resources.getBoolean(R.bool.buddhist_year)) "%02d".format((y + 543) % 100) else y.toString()
        return "$d ${months(c)[m - 1]} $year"
    }

    fun shortDate(c: Context, iso: String): String = try {
        val t = OffsetDateTime.parse(iso)
        "${t.dayOfMonth} ${months(c)[t.monthValue - 1]}"
    } catch (_: Exception) {
        ""
    }
}
