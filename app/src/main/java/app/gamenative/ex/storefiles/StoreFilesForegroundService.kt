package app.gamenative.ex.storefiles

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.IBinder
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest

class StoreFilesForegroundService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observer: Job? = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Game file downloads", NotificationManager.IMPORTANCE_LOW)
        )
        startForeground(ID, notification("Preparing game file download"))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (observer == null) observer = scope.launch {
            StoreFilesDownloads.get(this@StoreFilesForegroundService).jobs.collectLatest { jobs ->
                val count = jobs.count { it.active }
                if (count == 0) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                } else {
                    getSystemService(NotificationManager::class.java).notify(ID, notification("$count standalone download(s)"))
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        StoreFilesDownloads.get(this).pauseForTimeout()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onBind(intent: Intent?): IBinder? = null
    override fun onDestroy() { scope.cancel(); super.onDestroy() }

    private fun notification(text: String) = NotificationCompat.Builder(this, CHANNEL)
        .setSmallIcon(android.R.drawable.stat_sys_download)
        .setContentTitle("GameNative-Ex game files")
        .setContentText(text)
        .setOngoing(true)
        .build()

    companion object {
        private const val CHANNEL = "store-files-downloads"
        private const val ID = 7305
    }
}
