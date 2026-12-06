package com.fuelpriceth.app.work

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.fuelpriceth.app.R
import com.fuelpriceth.app.data.Catalog
import com.fuelpriceth.app.data.Format
import com.fuelpriceth.app.data.PriceData
import com.fuelpriceth.app.data.Repository
import com.fuelpriceth.app.data.StationStore
import com.fuelpriceth.app.ui.MainActivity
import java.util.concurrent.TimeUnit

/** ดึงราคาใหม่ทุกชั่วโมง และแจ้งเตือนเมื่อมีประกาศราคาพรุ่งนี้ */
class RefreshWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result = try {
        val data = Repository(applicationContext).refresh()
        Notifier.maybeNotify(applicationContext, data)
        // รายชื่อปั๊มอัปเดตสัปดาห์ละครั้ง ดาวน์โหลดใหม่เมื่อของในเครื่องเก่ากว่า 7 วัน
        StationStore.refreshIfStale(applicationContext)
        Result.success()
    } catch (_: Exception) {
        // ยังมีข้อมูลเก่าในเครื่อง ลองใหม่รอบหน้า
        if (runAttemptCount < 2) Result.retry() else Result.failure()
    }

    companion object {
        private const val PERIODIC = "price-refresh"
        private const val NOW = "price-refresh-now"

        fun schedule(context: Context) {
            val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
            val req = PeriodicWorkRequestBuilder<RefreshWorker>(1, TimeUnit.HOURS)
                .setConstraints(constraints)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, req)
        }

        fun runNow(context: Context) {
            val req = OneTimeWorkRequestBuilder<RefreshWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(NOW, ExistingWorkPolicy.REPLACE, req)
        }
    }
}

object Settings {
    private fun prefs(c: Context) = c.getSharedPreferences("settings", Context.MODE_PRIVATE)
    fun notifyEnabled(c: Context) = prefs(c).getBoolean("notify", true)
    fun setNotifyEnabled(c: Context, on: Boolean) = prefs(c).edit().putBoolean("notify", on).apply()
    fun lastNotified(c: Context) = prefs(c).getString("last_notified", null)
    fun setLastNotified(c: Context, key: String) = prefs(c).edit().putString("last_notified", key).apply()

    private fun list(c: Context, key: String) =
        prefs(c).getString(key, "").orEmpty().split(',').filter { it.isNotBlank() }
    private fun setList(c: Context, key: String, v: Collection<String>) =
        prefs(c).edit().putString(key, v.joinToString(",")).apply()

    /** ชนิดน้ำมันที่เลือกให้แสดงในหน้าราคา (ว่าง = ทั้งหมด) */
    fun grades(c: Context) = list(c, "show_grades")
    fun setGrades(c: Context, v: Collection<String>) = setList(c, "show_grades", v)

    /** ยี่ห้อที่เลือกตอนหาปั๊ม (ว่าง = ทุกยี่ห้อ) */
    fun stationBrands(c: Context) = list(c, "station_brands")
    fun setStationBrands(c: Context, v: Collection<String>) = setList(c, "station_brands", v)

    /** ประเภทที่เลือกตอนหาปั๊ม FUEL/LPG/NGV/EV (ว่าง = ทั้งหมด) ครั้งแรกเลือกน้ำมันไว้ */
    fun stationKinds(c: Context) =
        if (prefs(c).contains("station_kinds")) list(c, "station_kinds") else listOf("FUEL")
    fun setStationKinds(c: Context, v: Collection<String>) = setList(c, "station_kinds", v)

    fun radiusKm(c: Context) = prefs(c).getInt("radius_km", 5)
    fun setRadiusKm(c: Context, km: Int) = prefs(c).edit().putInt("radius_km", km).apply()
}

object Notifier {
    private const val CHANNEL = "tomorrow-price"

    fun ensureChannel(context: Context) {
        val ch = NotificationChannel(CHANNEL, context.getString(R.string.n_channel), NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = context.getString(R.string.n_channel_desc)
        }
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
    }

    /** ข้อความสรุปการเปลี่ยนแปลง เช่น "ดีเซล ▼ 0.30 · แก๊สโซฮอล์ 95 ▲ 0.40" */
    fun changeText(context: Context, data: PriceData): String? {
        val t = data.tomorrow ?: return null
        if (!t.hasChange) return null
        val changed = t.changes.filter { kotlin.math.abs(it.diff) > 0.001 }
        if (changed.isEmpty()) return null
        // รวมเกรดที่ขยับเท่ากัน
        return changed.groupBy { it.diff }.entries.joinToString(" · ") { (diff, cs) ->
            cs.joinToString(", ") { Catalog.gradeName(context, it.grade) } + " " + Format.diff(context, diff)
        }
    }

    fun maybeNotify(context: Context, data: PriceData) {
        if (!Settings.notifyEnabled(context)) return
        val text = changeText(context, data) ?: return
        val t = data.tomorrow ?: return
        val key = (t.announcedAt ?: "") + "|" + text
        if (Settings.lastNotified(context) == key) return

        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return

        ensureChannel(context)
        val up = t.changes.any { it.diff > 0.001 }
        val down = t.changes.any { it.diff < -0.001 }
        val title = when {
            up && !down -> context.getString(R.string.n_up)
            down && !up -> context.getString(R.string.n_down)
            else -> context.getString(R.string.n_mixed)
        }
        val open = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text + "\n" + context.getString(R.string.n_effective)))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(1, n)
            Settings.setLastNotified(context, key)
        } catch (_: SecurityException) {
        }
    }
}
