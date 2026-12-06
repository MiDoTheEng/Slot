package com.midotheeng.slot

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Battery plan: exactly one alarm is ever set — for the next slot. When it fires we post the
 * notifications, then set the next one. Nothing runs in between.
 */
object Reminders {
    private const val CHANNEL = "slots"
    private val zone get() = ZoneId.systemDefault()

    private fun alarmIntent(ctx: Context) = PendingIntent.getBroadcast(
        ctx, 0, Intent(ctx, AlarmReceiver::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    fun reschedule(ctx: Context) {
        Store.load(ctx)
        val am = ctx.getSystemService(AlarmManager::class.java)
        val pi = alarmIntent(ctx)
        am.cancel(pi)
        val now = System.currentTimeMillis()
        // Never remind about slots that were already in the past when you set them up.
        Store.lastCheck = if (Store.lastCheck > now + 60_000) now else maxOf(Store.lastCheck, now)
        val from = LocalDateTime.ofInstant(Instant.ofEpochMilli(Store.lastCheck), zone)
        val next = Store.nextAfter(from) ?: return
        val exact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
        if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi)
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi)
    }

    fun ensureChannel(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Posting reminders", NotificationManager.IMPORTANCE_HIGH)
                    .apply { description = "Reminds you when it's time to post a Short" }
            )
        }
    }

    fun notifId(o: Occurrence) = o.key.hashCode()

    fun notify(ctx: Context, o: Occurrence) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        ensureChannel(ctx)
        val id = notifId(o)
        val open = PendingIntent.getActivity(
            ctx, 1, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val doneIntent = Intent(ctx, DoneReceiver::class.java)
            .putExtra("slot", o.slot.id).putExtra("date", o.date.toString())
        val donePi = PendingIntent.getBroadcast(
            ctx, id, doneIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val time = o.slot.time.format(DateTimeFormatter.ofPattern("h:mm a", Locale.US))
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_fg)
            .setColor(o.channel.color)
            .setContentTitle("Post a Short · ${o.channel.name}")
            .setContentText("$time slot — tap Done once it's up")
            .setContentIntent(open)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .addAction(0, "✓ Done", donePi)
            .build()
        NotificationManagerCompat.from(ctx).notify(id, n)
    }
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        Store.load(ctx)
        val zone = ZoneId.systemDefault()
        val now = System.currentTimeMillis()
        // Look back at most 6 hours so a phone that was off doesn't flood you.
        val from = maxOf(Store.lastCheck, now - 6 * 3_600_000L)
        val to = now + 30_000
        Store.occurrencesBetween(
            LocalDateTime.ofInstant(Instant.ofEpochMilli(from), zone),
            LocalDateTime.ofInstant(Instant.ofEpochMilli(to), zone)
        ).filterNot { Store.isDone(it) }.forEach { Reminders.notify(ctx, it) }
        Store.lastCheck = to
        Reminders.reschedule(ctx)
    }
}

class DoneReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        Store.load(ctx)
        val slotId = intent.getLongExtra("slot", -1)
        val date = LocalDate.parse(intent.getStringExtra("date") ?: return)
        Store.setDone(slotId, date, true)
        NotificationManagerCompat.from(ctx).cancel("$slotId|$date".hashCode())
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        Store.load(ctx)
        // After a reboot or clock change, don't replay old slots: start counting from now.
        Store.lastCheck = System.currentTimeMillis()
        Reminders.reschedule(ctx)
    }
}
