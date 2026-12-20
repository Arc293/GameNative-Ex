package app.gamenative.ex.clean

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.IBinder
import androidx.core.app.NotificationCompat
import app.gamenative.R
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest

class CleanDownloadForegroundService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observation: Job? = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(
                NotificationChannel(
                    CHANNEL,
                    "Clean file downloads",
                    NotificationManager.IMPORTANCE_LOW,
                )
            )
        startForeground(ID, notification("Preparing clean file downloads"))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (observation == null)
            observation =
                scope.launch {
                    CleanDownloads.get(this@CleanDownloadForegroundService).jobs.collectLatest {
                        jobs ->
                        val active =
                            jobs.filter {
                                it.status == CleanJobStatus.DOWNLOADING ||
                                    it.status == CleanJobStatus.QUEUED
                            }
                        if (active.isEmpty()) {
                            stopForeground(STOP_FOREGROUND_REMOVE)
                            stopSelf()
                        } else
                            getSystemService(NotificationManager::class.java)
                                .notify(ID, notification("${active.size} clean file download(s)"))
                    }
                }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        CleanDownloads.get(this).pauseForTimeout()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun notification(text: String) =
        NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("GameNative-Ex clean files")
            .setContentText(text)
            .setOngoing(true)
            .build()

    companion object {
        private const val CHANNEL = "clean-downloads"
        private const val ID = 7304
    }
}
