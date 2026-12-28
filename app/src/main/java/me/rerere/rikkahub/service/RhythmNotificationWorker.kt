package me.rerere.rikkahub.service

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first
import me.rerere.rikkahub.ACTION_RHYTHM_TASKS
import me.rerere.rikkahub.R
import me.rerere.rikkahub.RikkaHubApp
import me.rerere.rikkahub.RouteActivity
import me.rerere.rikkahub.data.kaithub.KaitHubAccountApi
import me.rerere.rikkahub.data.kaithub.KaitHubHttpException
import me.rerere.rikkahub.data.kaithub.KaitHubSessionRepository
import me.rerere.rikkahub.utils.NotificationUtil
import org.koin.core.context.GlobalContext

private const val CHANNEL = "rhythm_results"

internal fun subscribeToRhythmResults(context: Context) {
    val request = PeriodicWorkRequestBuilder<RhythmNotificationWorker>(15L, TimeUnit.MINUTES)
        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
        .build()
    WorkManager.getInstance(context).enqueueUniquePeriodicWork("rhythm_results", ExistingPeriodicWorkPolicy.KEEP, request)
}

class RhythmNotificationWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    @SuppressLint("MissingPermission")
    override suspend fun doWork(): Result {
        val app = applicationContext as RikkaHubApp
        app.accountReady.first { it }
        val notifications = NotificationManagerCompat.from(app)
        if (!notifications.areNotificationsEnabled() ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !NotificationUtil.hasNotificationPermission(app))
        ) return Result.success()

        val sessions = GlobalContext.get().get<KaitHubSessionRepository>()
        val uid = sessions.profile.value?.account?.userId ?: return Result.success()
        val session = sessions.sessionFor(uid) ?: return Result.success()
        val api = GlobalContext.get().get<KaitHubAccountApi>()
        val prefs = app.getSharedPreferences("kaithub_rhythm_notifications", Context.MODE_PRIVATE)
        val cursor = prefs.getLong(uid, 0)
        val events = try {
            api.rhythmEvents(session, cursor).events
        } catch (error: KaitHubHttpException) {
            return if (error.status in 400..499) Result.success() else Result.retry()
        } catch (_: IOException) {
            return Result.retry()
        }
        if (events.isEmpty() || sessions.sessionFor(uid) !== session) return Result.success()

        val channel = NotificationChannelCompat.Builder(CHANNEL, NotificationManagerCompat.IMPORTANCE_DEFAULT)
            .setName(app.getString(R.string.kaithub_nav_rhythm))
            .build()
        notifications.createNotificationChannel(channel)
        val intent = Intent(app, RouteActivity::class.java).setAction(ACTION_RHYTHM_TASKS)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val open = PendingIntent.getActivity(app, 0, intent, PendingIntent.FLAG_IMMUTABLE)
        val latest = events.last()
        val content = when {
            events.size > 1 -> app.getString(R.string.kaithub_rhythm_notification_multiple, events.size)
            latest.status == "ready" -> app.getString(R.string.kaithub_rhythm_ready)
            latest.status in setOf("images_unavailable", "model_unavailable", "search_unavailable") ->
                app.getString(R.string.kaithub_moxy_attention)
            else -> app.getString(R.string.kaithub_rhythm_check_result)
        }
        val notification = NotificationCompat.Builder(app, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_moxy)
            .setContentTitle(app.getString(R.string.kaithub_nav_rhythm))
            .setContentText(content)
            .setAutoCancel(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(open)
            .build()
        notifications.notify(uid.hashCode(), notification)
        prefs.edit().putLong(uid, latest.id).apply()
        return Result.success()
    }
}
