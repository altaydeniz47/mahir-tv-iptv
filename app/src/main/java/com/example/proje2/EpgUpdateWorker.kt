package com.example.proje2

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

// Uygulama kapalıyken bile sistem tarafından çalıştırılan EPG güncelleme görevi.
class EpgUpdateWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        return try {
            // Sistem görevi planlanan saatten biraz erken çalıştırabilir; %85 tolerans veriyoruz.
            NotificationCenterManager.updateDueEpgPanels(applicationContext, false, 0.85)
            Result.success()
        } catch (_: Exception) {
            // Hata olsa bile bir sonraki periyotta tekrar denenecek
            Result.success()
        }
    }
}

object EpgUpdateScheduler {
    private const val UNIQUE_NAME = "epg_auto_update"
    private const val PREFS = "IPTV_Prefs"
    private const val KEY_SCHEDULED_INDEX = "epg_worker_scheduled_index"

    // Ayardaki EPG aralığına göre arka plan görevini planlar.
    // Aralık değişmediyse mevcut planı korur, değiştiyse yenisiyle değiştirir.
    fun schedule(context: Context) {
        try {
            val appCtx = context.applicationContext
            val prefs = appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val idx = prefs.getInt("epg_update_interval_index", 0)
            val lastScheduled = prefs.getInt(KEY_SCHEDULED_INDEX, -1)

            val intervalMs = NotificationCenterManager.getEpgIntervalMs(appCtx)
            val request = PeriodicWorkRequestBuilder<EpgUpdateWorker>(intervalMs, TimeUnit.MILLISECONDS)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build()
                )
                .build()

            val policy = if (lastScheduled == idx) ExistingPeriodicWorkPolicy.KEEP else ExistingPeriodicWorkPolicy.UPDATE
            WorkManager.getInstance(appCtx).enqueueUniquePeriodicWork(UNIQUE_NAME, policy, request)
            prefs.edit().putInt(KEY_SCHEDULED_INDEX, idx).apply()
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }
}

// Uygulama kapalıyken bile pil dostu şekilde (ağ bağlı + pil düşük değilken) çalışan Panel güncelleme görevi.
class PanelUpdateWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        return try {
            // Sistem görevi planlanan saatten biraz erken çalıştırabilir; %85 tolerans veriyoruz.
            NotificationCenterManager.updateDuePanelsInBackground(applicationContext, isStartupCheck = false, dueFactor = 0.85)
            Result.success()
        } catch (_: Exception) {
            Result.success()
        }
    }
}

object PanelUpdateScheduler {
    private const val UNIQUE_NAME = "panel_auto_update"
    private const val PREFS = "IPTV_Prefs"
    private const val KEY_SCHEDULED_INTERVAL_MS = "panel_worker_scheduled_interval_ms"

    // Panellerin seçili sıklığına göre (6 saat / 12 saat / Günlük / Haftalık / 15 Günlük) arka plan görevini planlar.
    // Hiçbir panel arka plan güncellemesi kullanmıyorsa mevcut görevi iptal eder (sıfır pil tüketimi).
    fun schedule(context: Context) {
        val appCtx = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val prefs = appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                val shortestIntervalMs = NotificationCenterManager.getShortestBackgroundPanelIntervalMs(appCtx)
                val wm = WorkManager.getInstance(appCtx)

                if (shortestIntervalMs <= 0L) {
                    wm.cancelUniqueWork(UNIQUE_NAME)
                    prefs.edit().remove(KEY_SCHEDULED_INTERVAL_MS).apply()
                    return@launch
                }

                val lastScheduledMs = prefs.getLong(KEY_SCHEDULED_INTERVAL_MS, -1L)
                val request = PeriodicWorkRequestBuilder<PanelUpdateWorker>(shortestIntervalMs, TimeUnit.MILLISECONDS)
                    .setConstraints(
                        Constraints.Builder()
                            .setRequiredNetworkType(NetworkType.CONNECTED)
                            .setRequiresBatteryNotLow(true)
                            .build()
                    )
                    .build()

                val policy = if (lastScheduledMs == shortestIntervalMs) {
                    ExistingPeriodicWorkPolicy.KEEP
                } else {
                    ExistingPeriodicWorkPolicy.UPDATE
                }
                wm.enqueueUniquePeriodicWork(UNIQUE_NAME, policy, request)
                prefs.edit().putLong(KEY_SCHEDULED_INTERVAL_MS, shortestIntervalMs).apply()
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }
}
