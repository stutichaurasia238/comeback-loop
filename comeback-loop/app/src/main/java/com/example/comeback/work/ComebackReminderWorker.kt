package com.example.comeback.work

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ListenableWorker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import com.example.comeback.MainActivity
import com.example.comeback.data.RoutineStateDao
import com.example.comeback.domain.ShrinkSource

class ComebackReminderWorker(
    context: Context,
    params: WorkerParameters,
    private val dao: RoutineStateDao,
    private val clockMillis: () -> Long = { System.currentTimeMillis() },
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val state = dao.get() ?: return Result.success()
        val now = clockMillis()
        if (!shouldSendReminder(now, state.lastCompletedAt, state.lastReminderSentAt)) {
            return Result.success()
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(
                applicationContext,
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return Result.success()
        }

        val text = if (state.shrinkSource == ShrinkSource.MEDICAL_BYPASS.name) {
            state.goalText
        } else {
            "Want the 2-minute version today?"
        }
        postReminder(text)
        // Stamp only after the notification has been posted.
        dao.stampReminder(now)
        return Result.success()
    }

    private fun postReminder(text: String) {
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Quiet reminders", NotificationManager.IMPORTANCE_LOW),
        )
        val openApp = Intent(applicationContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            applicationContext,
            0,
            openApp,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle("Comeback Loop")
            .setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()
        manager.notify(NOTIFICATION_ID, notification)
    }

    companion object {
        const val CHANNEL_ID = "comeback_quiet_channel"
        const val NOTIFICATION_ID = 4801
        const val UNIQUE_WORK_NAME = "comeback_reminder_check"

        private const val HOUR_MS = 3_600_000L

        fun shouldSendReminder(
            nowMillis: Long,
            lastCompletedAtMillis: Long?,
            lastReminderSentAtMillis: Long?,
        ): Boolean {
            if (lastCompletedAtMillis == null) return false
            if (nowMillis - lastCompletedAtMillis < 48L * HOUR_MS) return false
            if (lastReminderSentAtMillis != null &&
                lastReminderSentAtMillis >= lastCompletedAtMillis &&
                nowMillis - lastReminderSentAtMillis < 72L * HOUR_MS
            ) {
                return false
            }
            return true
        }
    }
}

class ComebackWorkerFactory(
    private val dao: RoutineStateDao,
    private val clockMillis: () -> Long = { System.currentTimeMillis() },
) : WorkerFactory() {
    override fun createWorker(
        appContext: Context,
        workerClassName: String,
        workerParameters: WorkerParameters,
    ): ListenableWorker? =
        if (workerClassName == ComebackReminderWorker::class.java.name) {
            ComebackReminderWorker(appContext, workerParameters, dao, clockMillis)
        } else {
            null
        }
}
