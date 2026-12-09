package com.yemenchat.wasl

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat

object NotificationHelper {
    const val CHANNEL_MESSAGES = "wasl_messages_high"
    const val CHANNEL_CALLS = "wasl_calls_high"
    const val CHANNEL_SERVICE = "wasl_service_silent"
    const val SERVICE_NOTIF_ID = 1001
    private const val CALL_NOTIF_ID = 2001

    private var msgIdSeq = 3000
    private var ringPlayer: MediaPlayer? = null
    private var activeVibrator: Vibrator? = null

    fun ensureChannels(ctx: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val msgCh = NotificationChannel(
            CHANNEL_MESSAGES,
            "رسائل وَصْل الفورية",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "إشعارات علوية فورية للرسائل الجديدة"
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 220, 120, 220)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }

        val callCh = NotificationChannel(
            CHANNEL_CALLS,
            "مكالمات وَصْل الواردة",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "تنبيهات المكالمات الصوتية والمرئية الواردة"
            enableVibration(false) // Handled continuously by startCallRing
            setSound(null, null)   // Handled continuously by MediaPlayer ringtone
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }

        val svcCh = NotificationChannel(
            CHANNEL_SERVICE,
            "خدمة المزامنة بالخلفية",
            NotificationManager.IMPORTANCE_MIN
        ).apply {
            description = "تبقي الإشعارات نشطة حتى عند إغلاق التطبيق"
            setShowBadge(false)
        }

        nm.createNotificationChannel(msgCh)
        nm.createNotificationChannel(callCh)
        nm.createNotificationChannel(svcCh)
    }

    fun buildServiceNotification(ctx: Context): Notification {
        ensureChannels(ctx)
        val openIntent = PendingIntent.getActivity(
            ctx, 0,
            Intent(ctx, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(ctx, CHANNEL_SERVICE)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("وَصْل برو")
            .setContentText("جاهز لاستقبال الرسائل والمكالمات في الخلفية")
            .setContentIntent(openIntent)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setOngoing(true)
            .build()
    }

    fun showHeadsUpMessage(ctx: Context, title: String, body: String) {
        ensureChannels(ctx)
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val intent = Intent(ctx, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            ctx, msgIdSeq, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(ctx, CHANNEL_MESSAGES)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title.ifBlank { "رسالة جديدة" })
            .setContentText(body.ifBlank { "لديك رسالة جديدة" })
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()

        msgIdSeq = if (msgIdSeq > 9000) 3000 else msgIdSeq + 1
        nm.notify(msgIdSeq, notif)
    }

    @Synchronized
    fun startCallRing(ctx: Context, callerName: String, isVideo: Boolean) {
        stopCallRing(ctx)
        ensureChannels(ctx)

        // 1. Start looping system Ringtone
        try {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            if (uri != null) {
                ringPlayer = MediaPlayer().apply {
                    setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    setDataSource(ctx.applicationContext, uri)
                    isLooping = true
                    prepare()
                    start()
                }
            }
        } catch (_: Exception) {}

        // 2. Start continuous vibration pattern
        try {
            val vib = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                ctx.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            }
            activeVibrator = vib
            val pattern = longArrayOf(0, 700, 450, 700, 450)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vib.vibrate(VibrationEffect.createWaveform(pattern, 0))
            } else {
                @Suppress("DEPRECATION")
                vib.vibrate(pattern, 0)
            }
        } catch (_: Exception) {}

        // 3. Show High-Priority Full-Screen / Heads-Up Call Notification
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val intent = Intent(ctx, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("from_call_notif", true)
        }
        val pi = PendingIntent.getActivity(
            ctx, CALL_NOTIF_ID, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val callLabel = if (isVideo) "📹 مكالمة فيديو واردة" else "📞 مكالمة صوتية واردة"
        val notif = NotificationCompat.Builder(ctx, CHANNEL_CALLS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(callerName.ifBlank { "مكالمة واردة" })
            .setContentText(callLabel)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setOngoing(true)
            .setAutoCancel(false)
            .setContentIntent(pi)
            .setFullScreenIntent(pi, true)
            .build()
        nm.notify(CALL_NOTIF_ID, notif)
    }

    @Synchronized
    fun stopCallRing(ctx: Context) {
        try {
            ringPlayer?.let {
                if (it.isPlaying) it.stop()
                it.release()
            }
        } catch (_: Exception) {}
        ringPlayer = null

        try {
            activeVibrator?.cancel()
        } catch (_: Exception) {}
        activeVibrator = null

        try {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(CALL_NOTIF_ID)
        } catch (_: Exception) {}
    }
}
