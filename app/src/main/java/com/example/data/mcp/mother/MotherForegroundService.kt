package com.example.data.mcp.mother

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Play-compliant Foreground Service (foregroundServiceType="specialUse") keeping user-initiated
 * Mother AI automation visible with ongoing Pause/Resume & Stop-All notification controls.
 *
 * Does NOT claim immortality across OS force-stop or device reboot; relies on persisted session state
 * for transparent recovery.
 */
class MotherForegroundService : Service() {

  override fun onCreate() {
    super.onCreate()
    ensureNotificationChannel()
    _isRunningFlow.value = true
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    when (intent?.action) {
      ACTION_PAUSE -> {
        externalControlListener?.onNotificationPauseRequested()
        val msg = intent.getStringExtra(EXTRA_STATUS_TEXT) ?: "Mother AI interaction paused by user."
        promoteForegroundNotification(statusTitle = "Mother AI Paused", statusBody = msg, isPaused = true)
        return START_NOT_STICKY
      }
      ACTION_RESUME -> {
        externalControlListener?.onNotificationResumeRequested()
        val msg = intent.getStringExtra(EXTRA_STATUS_TEXT) ?: "Mother AI interaction active."
        promoteForegroundNotification(statusTitle = "Mother AI Active", statusBody = msg, isPaused = false)
        return START_NOT_STICKY
      }
      ACTION_STOP_ALL -> {
        externalControlListener?.onNotificationStopRequested()
        stopSelfCleanly()
        return START_NOT_STICKY
      }
      else -> {
        val statusTitle = intent?.getStringExtra(EXTRA_STATUS_TITLE) ?: "Mother AI Active"
        val statusBody =
          intent?.getStringExtra(EXTRA_STATUS_TEXT)
            ?: "Visible AI pointer session active. Tap Pause or Stop All anytime."
        val isPaused = intent?.getBooleanExtra(EXTRA_IS_PAUSED, false) ?: false
        promoteForegroundNotification(statusTitle, statusBody, isPaused)
        return START_NOT_STICKY
      }
    }
  }

  private fun promoteForegroundNotification(
    statusTitle: String,
    statusBody: String,
    isPaused: Boolean,
  ) {
    val notification = buildNotification(statusTitle, statusBody, isPaused)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
      startForeground(
        NOTIFICATION_ID,
        notification,
        ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
      )
    } else {
      startForeground(NOTIFICATION_ID, notification)
    }
    _isRunningFlow.value = true
  }

  private fun stopSelfCleanly() {
    _isRunningFlow.value = false
    runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
    stopSelf()
  }

  override fun onDestroy() {
    _isRunningFlow.value = false
    super.onDestroy()
  }

  override fun onBind(intent: Intent?): IBinder? = null

  private fun ensureNotificationChannel() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val mgr = getSystemService(NotificationManager::class.java) ?: return
      if (mgr.getNotificationChannel(CHANNEL_ID) == null) {
        val channel =
          NotificationChannel(
            CHANNEL_ID,
            "Mother AI Interaction",
            NotificationManager.IMPORTANCE_LOW,
          ).apply {
            description = "Visible status notification while Mother AI agents interact with Oasis."
            setShowBadge(false)
          }
        mgr.createNotificationChannel(channel)
      }
    }
  }

  private fun buildNotification(
    title: String,
    body: String,
    isPaused: Boolean,
  ): Notification {
    val openAppIntent =
      PendingIntent.getActivity(
        this,
        100,
        Intent(this, MainActivity::class.java).apply {
          flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        },
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

    val toggleIntent =
      PendingIntent.getService(
        this,
        101,
        Intent(this, MotherForegroundService::class.java).apply {
          action = if (isPaused) ACTION_RESUME else ACTION_PAUSE
        },
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

    val stopIntent =
      PendingIntent.getService(
        this,
        102,
        Intent(this, MotherForegroundService::class.java).apply {
          action = ACTION_STOP_ALL
        },
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

    return NotificationCompat.Builder(this, CHANNEL_ID)
      .setSmallIcon(R.mipmap.ic_launcher)
      .setContentTitle(title)
      .setContentText(body)
      .setStyle(NotificationCompat.BigTextStyle().bigText(body))
      .setOngoing(true)
      .setOnlyAlertOnce(true)
      .setContentIntent(openAppIntent)
      .addAction(
        android.R.drawable.ic_media_pause,
        if (isPaused) "Resume" else "Pause",
        toggleIntent,
      )
      .addAction(
        android.R.drawable.ic_menu_close_clear_cancel,
        "Stop All",
        stopIntent,
      )
      .build()
  }

  interface ControlListener {
    fun onNotificationPauseRequested()
    fun onNotificationResumeRequested()
    fun onNotificationStopRequested()
  }

  companion object {
    const val CHANNEL_ID = "mother_active_channel"
    const val NOTIFICATION_ID = 21_001

    const val ACTION_START_OR_UPDATE = "com.example.mother.ACTION_START_OR_UPDATE"
    const val ACTION_PAUSE = "com.example.mother.ACTION_PAUSE"
    const val ACTION_RESUME = "com.example.mother.ACTION_RESUME"
    const val ACTION_STOP_ALL = "com.example.mother.ACTION_STOP_ALL"

    const val EXTRA_STATUS_TITLE = "extra_status_title"
    const val EXTRA_STATUS_TEXT = "extra_status_text"
    const val EXTRA_IS_PAUSED = "extra_is_paused"

    private val _isRunningFlow = MutableStateFlow(false)
    val isRunningFlow: StateFlow<Boolean> = _isRunningFlow.asStateFlow()

    @Volatile var externalControlListener: ControlListener? = null

    fun startOrUpdate(
      context: Context,
      title: String,
      body: String,
      isPaused: Boolean,
    ): Boolean =
      runCatching {
        val intent =
          Intent(context, MotherForegroundService::class.java).apply {
            action = ACTION_START_OR_UPDATE
            putExtra(EXTRA_STATUS_TITLE, title)
            putExtra(EXTRA_STATUS_TEXT, body)
            putExtra(EXTRA_IS_PAUSED, isPaused)
          }
        ContextCompat.startForegroundService(context, intent)
        true
      }.getOrDefault(false)

    fun stop(context: Context) {
      runCatching {
        context.stopService(Intent(context, MotherForegroundService::class.java))
      }
      _isRunningFlow.value = false
    }
  }
}
