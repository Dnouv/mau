package dev.mau.assistant.schedule

import dev.mau.assistant.core.Brand

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dev.mau.assistant.MauApp
import dev.mau.assistant.control.Notifications
import dev.mau.assistant.control.TaskRunner
import dev.mau.assistant.core.Db
import dev.mau.assistant.core.Schedule
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Background & scheduled tasks on WorkManager (survives reboots, respects Doze).
 * kinds: once (at a time), daily / weekdays (at HH:MM, re-armed after each run), interval (>= 15 min).
 */
object Scheduler {
    private fun work(id: Long) = "sched-$id"

    fun createFromTool(ctx: Context, db: Db, a: JSONObject): String {
        val kind0 = a.getString("kind")
        val kind = if (kind0 == "daily" && a.optBoolean("weekdays_only")) "weekdays" else kind0
        val tod = a.optString("time_of_day").takeIf { Regex("\\d{1,2}:\\d{2}").matches(it) }
        val at = when {
            a.has("in_minutes") -> System.currentTimeMillis() + a.getInt("in_minutes") * 60_000L
            a.optString("at").isNotBlank() -> runCatching { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).parse(a.getString("at"))!!.time }.getOrNull()
            else -> null
        }
        val every = if (kind == "interval") a.optInt("every_minutes", 60).coerceAtLeast(15) else null
        if (kind == "once" && at == null) return "Error: once needs in_minutes or at 'YYYY-MM-DD HH:MM'."
        if ((kind == "daily" || kind == "weekdays") && tod == null) return "Error: daily needs time_of_day 'HH:MM'."
        val id = db.addSchedule(a.getString("title"), a.getString("task"), kind, tod, at, every)
        enqueue(ctx, db.schedule(id)!!)
        return "Scheduled #$id: ${describe(db.schedule(id)!!)}. The user can see, pause or delete it in the Schedules tab."
    }

    fun describe(s: Schedule): String = when (s.kind) {
        "once" -> "once at ${s.atMillis?.let { SimpleDateFormat("EEE d MMM HH:mm", Locale.getDefault()).format(it) }}"
        "daily" -> "every day at ${s.timeOfDay}"
        "weekdays" -> "weekdays at ${s.timeOfDay}"
        else -> "every ${s.everyMinutes} min"
    } + " - ${s.title}"

    fun enqueue(ctx: Context, s: Schedule) {
        val wm = WorkManager.getInstance(ctx)
        if (!s.enabled) { wm.cancelUniqueWork(work(s.id)); return }
        val data = workDataOf("id" to s.id)
        when (s.kind) {
            "interval" -> wm.enqueueUniquePeriodicWork(work(s.id), ExistingPeriodicWorkPolicy.UPDATE,
                PeriodicWorkRequestBuilder<TaskWorker>(s.everyMinutes!!.toLong(), TimeUnit.MINUTES)
                    .setInitialDelay(s.everyMinutes.toLong(), TimeUnit.MINUTES).setInputData(data).build())
            else -> {
                val delay = (nextRun(s) ?: return) - System.currentTimeMillis()
                wm.enqueueUniqueWork(work(s.id), ExistingWorkPolicy.REPLACE,
                    OneTimeWorkRequestBuilder<TaskWorker>().setInitialDelay(delay.coerceAtLeast(0), TimeUnit.MILLISECONDS).setInputData(data).build())
            }
        }
    }

    fun nextRun(s: Schedule, from: Long = System.currentTimeMillis()): Long? = when (s.kind) {
        "once" -> s.atMillis?.takeIf { it > from - 60_000 }
        "daily", "weekdays" -> {
            val (h, m) = s.timeOfDay!!.split(":").map { it.toInt() }
            val c = Calendar.getInstance().apply { timeInMillis = from; set(Calendar.HOUR_OF_DAY, h); set(Calendar.MINUTE, m); set(Calendar.SECOND, 0) }
            if (c.timeInMillis <= from) c.add(Calendar.DAY_OF_YEAR, 1)
            if (s.kind == "weekdays") while (c.get(Calendar.DAY_OF_WEEK) in setOf(Calendar.SATURDAY, Calendar.SUNDAY)) c.add(Calendar.DAY_OF_YEAR, 1)
            c.timeInMillis
        }
        else -> null
    }

    fun setEnabled(ctx: Context, db: Db, id: Long, on: Boolean) {
        db.setScheduleEnabled(id, on); db.schedule(id)?.let { enqueue(ctx, it) }
    }

    fun cancel(ctx: Context, db: Db, id: Long) {
        WorkManager.getInstance(ctx).cancelUniqueWork(work(id)); db.deleteSchedule(id)
    }
}

class TaskWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val app = MauApp.get(applicationContext)
        val s = app.db.schedule(inputData.getLong("id", -1)) ?: return Result.success()
        if (!s.enabled) return Result.success()
        app.db.markScheduleRan(s.id)
        val r = TaskRunner.execute(applicationContext, s.task, "schedule:${s.id}")
        if (r == null) Notifications.result(applicationContext, "⏰ ${s.title}", "Couldn't run now (paused, locked or setup missing). Open ${Brand.name} to run it.", (5000 + s.id).toInt())
        when (s.kind) {
            "daily", "weekdays" -> Scheduler.enqueue(applicationContext, s)                 // re-arm next occurrence
            "once" -> app.db.setScheduleEnabled(s.id, false)
        }
        return Result.success()
    }
}
