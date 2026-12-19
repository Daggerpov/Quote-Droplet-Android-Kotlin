package com.danielagapov.quotedroplet.notifications

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.danielagapov.quotedroplet.MainActivity
import com.danielagapov.quotedroplet.R
import com.danielagapov.quotedroplet.appContainer
import com.danielagapov.quotedroplet.data.FeedbackNotificationContent
import java.util.concurrent.TimeUnit

/**
 * The "your feedback was resolved" notification and the background check that finds out about it.
 * It posts straight away (no alarm), so it never touches the daily quote alarm.
 */
object FeedbackNotifications {
    private const val NOTIFICATION_ID = 4203
    private const val OPEN_REQUEST_CODE = 4204
    private const val PERIODIC_WORK = "feedback-status-check"
    private const val CHECK_EVERY_HOURS = 12L

    /** Posts the notification; tapping it opens "Your feedback". */
    @SuppressLint("MissingPermission") // checked with areNotificationsEnabled()
    fun post(context: Context, content: FeedbackNotificationContent) {
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return
        val tap = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(MainActivity.EXTRA_OPEN_FEEDBACK, true)
            .putExtra(MainActivity.EXTRA_FEEDBACK_ID, content.feedbackId)
        val open = PendingIntent.getActivity(
            context,
            OPEN_REQUEST_CODE,
            tap,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        // Same channel as the quote notifications, which is also where the system's notification permission applies
        val notification = NotificationCompat.Builder(context, QuoteNotifications.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_droplet)
            .setColor(0xFF1E88E5.toInt())
            .setContentTitle(content.title)
            .setContentText(content.body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(content.body))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try {
            manager.notify(NOTIFICATION_ID, notification)
        } catch (e: SecurityException) {
            return
        }
    }

    /** Every ~12 hours (with a network) while there is feedback to follow. Safe to call repeatedly. */
    fun ensureScheduled(context: Context) {
        if (context.appContainer.feedbackStore.all().isEmpty()) return
        val request = PeriodicWorkRequestBuilder<FeedbackCheckWorker>(CHECK_EVERY_HOURS, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            // The app itself checks whenever it opens, so the first background run can wait a full period
            .setInitialDelay(CHECK_EVERY_HOURS, TimeUnit.HOURS)
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(PERIODIC_WORK, ExistingPeriodicWorkPolicy.KEEP, request)
    }
}

/** Asks the backend whether any stored feedback was resolved since the last check. */
class FeedbackCheckWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        applicationContext.appContainer.feedbackHistory.refresh(notify = true)
        // Unreachable servers are simply tried again at the next run
        return Result.success()
    }
}
