package com.ichi.game

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat

/**
 * Keeps the host's process running while its table is open to other phones. Without it, Android freezes the app seconds
 * after the host switches to another one, and every guest loses the connection. The table itself lives in [AppModel].
 */
class TableService : Service() {
  override fun onBind(intent: Intent?) = null

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    getSystemService(NotificationManager::class.java)
      .createNotificationChannel(NotificationChannel(CHANNEL, "Open table", NotificationManager.IMPORTANCE_LOW))
    val back = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
    val note = NotificationCompat.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_table).setContentTitle("Your table is open")
      .setContentText("Tap to return to the game").setContentIntent(back).setOngoing(true).build()
    try {
      ServiceCompat.startForeground(this, 1, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
    } catch (e: RuntimeException) { // refused if the app has just left the screen; the game still works while it's open
      Log.w("IchiLan", "Can't keep the table open in the background", e)
      stopSelf()
    }
    return START_NOT_STICKY
  }

  /** Swiping the app away closes the table. */
  override fun onTaskRemoved(rootIntent: Intent?) = stopSelf()

  companion object {
    private const val CHANNEL = "table"

    fun start(context: Context) {
      // Not startForegroundService: that crashes the app if the table closes before the service is up.
      try { context.startService(Intent(context, TableService::class.java)) } catch (_: IllegalStateException) {}
    }

    fun stop(context: Context) { context.stopService(Intent(context, TableService::class.java)) }
  }
}
