package com.midotheeng.slot

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.RemoteViews
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread

/**
 * Subscriber counts from the YouTube Data API (channels.list = 1 quota unit per channel;
 * the free daily quota is 10,000). No background service: the app refreshes when you open it
 * or tap refresh, and the widget refreshes itself every few hours.
 */
object Subscribers {
    private const val API = "https://www.googleapis.com/youtube/v3/channels?part=statistics"

    /** Turns what you typed (@handle, a channel link, or a UC… id) into the API query part. */
    fun query(input: String): String? {
        var s = input.trim().substringBefore('?').trimEnd('/')
        if (s.isEmpty()) return null
        Regex("(UC[A-Za-z0-9_-]{22})").find(s)?.let { return "&id=" + it.value }
        if ("youtube.com/" in s || "youtu.be/" in s) {
            val at = Regex("/(@[^/]+)").find(s)?.groupValues?.get(1) ?: return null
            s = at
        }
        if (!s.startsWith("@")) s = "@$s"
        return "&forHandle=" + URLEncoder.encode(s, "UTF-8")
    }

    /** Blocking. Fetches every channel that has a handle. Returns an error message, or null if all went well. */
    fun fetchBlocking(ctx: Context): String? {
        Store.load(ctx)
        val key = Store.apiKey
        if (key.isBlank()) return "Add your YouTube API key first"
        val targets = Store.channels.filter { it.handle.isNotBlank() }
        if (targets.isEmpty()) return null
        val out = mutableMapOf<Long, Pair<Long, Boolean>>()
        var error: String? = null
        for (c in targets) {
            val q = query(c.handle) ?: run { error = "Couldn't read the handle for ${c.name}"; null } ?: continue
            try {
                val conn = URL("$API$q&key=${URLEncoder.encode(key, "UTF-8")}").openConnection() as HttpURLConnection
                conn.connectTimeout = 10_000; conn.readTimeout = 10_000
                val code = conn.responseCode
                val body = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.readText() ?: ""
                conn.disconnect()
                val json = JSONObject(body.ifBlank { "{}" })
                if (code !in 200..299) {
                    error = json.optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() } ?: "YouTube error $code"
                    if (code == 400 || code == 403) break // bad key / API not enabled: no point trying the rest
                    continue
                }
                val item = json.optJSONArray("items")?.optJSONObject(0)
                if (item == null) { error = "YouTube found no channel for ${c.name}"; continue }
                val st = item.getJSONObject("statistics")
                out[c.id] = (st.optString("subscriberCount", "0").toLongOrNull() ?: 0L) to st.optBoolean("hiddenSubscriberCount")
            } catch (e: Exception) {
                error = "No connection"
                break
            }
        }
        if (out.isNotEmpty()) {
            // Compose state is written on the main thread.
            val latch = CountDownLatch(1)
            Handler(Looper.getMainLooper()).post { Store.putSubs(out); latch.countDown() }
            latch.await()
        }
        SubsWidget.redraw(ctx)
        return error
    }

    fun format(n: Long): String = when {
        n >= 1_000_000 -> String.format(Locale.US, "%.2fM", n / 1_000_000.0).replace(".00M", "M")
        n >= 10_000 -> String.format(Locale.US, "%.1fK", n / 1_000.0).replace(".0K", "K")
        else -> String.format(Locale.US, "%,d", n)
    }

    fun delta(d: Long): String = if (d > 0) "+${format(d)}" else if (d < 0) "−${format(-d)}" else ""
}

class SubsWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        redraw(ctx) // show saved numbers right away
        val pending = goAsync()
        thread {
            try { Subscribers.fetchBlocking(ctx) } finally { pending.finish() }
        }
    }

    companion object {
        private val rows = intArrayOf(R.id.row0, R.id.row1, R.id.row2, R.id.row3)
        private val names = intArrayOf(R.id.name0, R.id.name1, R.id.name2, R.id.name3)
        private val counts = intArrayOf(R.id.count0, R.id.count1, R.id.count2, R.id.count3)
        private val deltas = intArrayOf(R.id.delta0, R.id.delta1, R.id.delta2, R.id.delta3)

        fun redraw(ctx: Context) {
            Store.load(ctx)
            val mgr = AppWidgetManager.getInstance(ctx)
            val ids = mgr.getAppWidgetIds(ComponentName(ctx, SubsWidget::class.java))
            if (ids.isEmpty()) return
            val v = RemoteViews(ctx.packageName, R.layout.widget_subs)
            val list = Store.channels.filter { it.handle.isNotBlank() }.take(4)
            for (i in 0 until 4) {
                val c = list.getOrNull(i)
                if (c == null) { v.setViewVisibility(rows[i], View.GONE); continue }
                v.setViewVisibility(rows[i], View.VISIBLE)
                v.setTextViewText(names[i], c.name)
                v.setTextColor(names[i], c.color)
                val s = Store.subs[c.id]
                v.setTextViewText(counts[i], when { s == null -> "—"; s.hidden -> "hidden"; else -> Subscribers.format(s.n) })
                v.setTextViewText(deltas[i], s?.let { Subscribers.delta(it.today) } ?: "")
            }
            v.setViewVisibility(R.id.empty, if (list.isEmpty()) View.VISIBLE else View.GONE)
            val open = PendingIntent.getActivity(
                ctx, 2, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            v.setOnClickPendingIntent(R.id.root, open)
            mgr.updateAppWidget(ids, v)
        }
    }
}
