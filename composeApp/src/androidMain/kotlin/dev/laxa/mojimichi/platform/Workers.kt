package dev.laxa.mojimichi.platform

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
import androidx.glance.appwidget.updateAll
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.laxa.mojimichi.MainActivity
import dev.laxa.mojimichi.R
import dev.laxa.mojimichi.data.backup.BackupManager
import dev.laxa.mojimichi.data.user.SettingsRepository
import dev.laxa.mojimichi.data.user.StudyRepository
import dev.laxa.mojimichi.study.AppClock
import dev.laxa.mojimichi.ui.i18n.stringsFor
import dev.laxa.mojimichi.widget.ReviewWidget
import kotlinx.coroutines.flow.first
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.util.concurrent.TimeUnit

/** Schedules a one-off notification for when reviews become due. */
class WorkReminders(private val context: Context) : ReminderScheduler {
    override fun schedule(at: Long?) {
        val wm = WorkManager.getInstance(context)
        if (at == null) {
            wm.cancelUniqueWork(REMINDER)
        } else {
            val delay = (at - System.currentTimeMillis()).coerceAtLeast(0)
            wm.enqueueUniqueWork(
                REMINDER,
                ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<ReminderWorker>().setInitialDelay(delay, TimeUnit.MILLISECONDS).build(),
            )
        }
        wm.enqueueUniqueWork(WIDGET, ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<WidgetWorker>().build())
    }

    override fun cancel() = WorkManager.getInstance(context).cancelUniqueWork(REMINDER).let { }

    companion object {
        const val REMINDER = "review-reminder"
        const val WIDGET = "widget-refresh"
        const val BACKUP = "daily-backup"
        const val CHANNEL = "reviews"

        /** Daily snapshot (and folder backup when a folder is set), while idle on a charger. */
        fun scheduleDailyBackup(context: Context) {
            val request = PeriodicWorkRequestBuilder<BackupWorker>(1, TimeUnit.DAYS)
                .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build())
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(BACKUP, ExistingPeriodicWorkPolicy.KEEP, request)
        }

        fun createChannel(context: Context, name: String) {
            if (Build.VERSION.SDK_INT >= 26) {
                val channel = NotificationChannel(CHANNEL, name, NotificationManager.IMPORTANCE_DEFAULT)
                context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
            }
        }
    }
}

class ReminderWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params), KoinComponent {
    private val study: StudyRepository by inject()
    private val settings: SettingsRepository by inject()
    private val clock: AppClock by inject()

    override suspend fun doWork(): Result {
        val s = settings.current()
        if (!s.remindersEnabled || s.vacationStartedAt > 0) return Result.success()
        val due = study.dueCount(clock.now()).first()
        if (due > 0) notify(due.toInt(), s.appLang)
        ReviewWidget().updateAll(applicationContext)
        return Result.success()
    }

    private fun notify(due: Int, lang: dev.laxa.mojimichi.core.model.Lang) {
        val ctx = applicationContext
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val strings = stringsFor(lang)
        WorkReminders.createChannel(ctx, strings.reviews)
        val open = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(ctx, WorkReminders.CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("${strings.reviews}: $due")
            .setContentText(strings.startReviews)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(ctx).notify(1, notification)
    }
}

class WidgetWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        ReviewWidget().updateAll(applicationContext)
        return Result.success()
    }
}

class BackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params), KoinComponent {
    private val backup: BackupManager by inject()
    private val settings: SettingsRepository by inject()

    override suspend fun doWork(): Result = try {
        backup.snapshot()
        if (settings.current().backupFolderUri != null) backup.backupToFolder()
        Result.success()
    } catch (e: Exception) {
        Result.retry()
    }
}
