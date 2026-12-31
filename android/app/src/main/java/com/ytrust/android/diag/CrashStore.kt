package com.ytrust.android.diag

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import com.ytrust.android.BuildConfig
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/** One crash, as it is shown and copied from Settings. */
data class CrashReport(
    val timeMs: Long,
    val whenText: String,
    val version: String,
    val device: String,
    val thread: String,
    val stack: String,
) {
    /** The whole thing, as he would paste it into a message. */
    fun text(): String = buildString {
        appendLine("MeroTube crash at $whenText")
        appendLine("Version: $version")
        appendLine("Device: $device")
        appendLine("Thread: $thread")
        appendLine()
        appendLine(stack)
    }
}

/**
 * Keeps the last few crashes on the phone so he can read one and copy it. Nothing is sent
 * anywhere: the report is written to this app's own storage and stays there until he clears it.
 *
 * Installed before anything else in Application.onCreate, so a crash during startup is caught too.
 */
object CrashStore {
    private const val PREFS = "merotube_crashes"
    private const val KEY = "reports"
    private const val MAX_REPORTS = 5

    @Volatile
    private var installed = false

    fun install(context: Context) {
        if (installed) return
        installed = true
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { record(app, thread, error) }
            previous?.uncaughtException(thread, error)
        }
    }

    fun reports(context: Context): List<CrashReport> {
        val raw = prefs(context).getString(KEY, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                CrashReport(
                    timeMs = item.optLong("time"),
                    whenText = item.optString("whenText"),
                    version = item.optString("version"),
                    device = item.optString("device"),
                    thread = item.optString("thread"),
                    stack = item.optString("stack"),
                )
            }
        }.getOrDefault(emptyList())
    }

    fun clear(context: Context) {
        prefs(context).edit().remove(KEY).commit()
    }

    fun copy(context: Context, report: CrashReport) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText("MeroTube crash", report.text()))
    }

    private fun record(context: Context, thread: Thread, error: Throwable) {
        val stack = runCatching {
            val writer = StringWriter()
            error.printStackTrace(PrintWriter(writer))
            writer.toString().take(16_000)
        }.getOrDefault(error.toString())
        val now = System.currentTimeMillis()
        val report = JSONObject().apply {
            put("time", now)
            put("whenText", formatTime(now))
            put("version", "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            put(
                "device",
                "${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} " +
                    "(API ${Build.VERSION.SDK_INT})",
            )
            put("thread", thread.name)
            put("stack", stack)
        }
        val existing = reports(context).map { existingReport ->
            JSONObject().apply {
                put("time", existingReport.timeMs)
                put("whenText", existingReport.whenText)
                put("version", existingReport.version)
                put("device", existingReport.device)
                put("thread", existingReport.thread)
                put("stack", existingReport.stack)
            }
        }
        val all = ArrayList<JSONObject>(existing.size + 1)
        all.add(report)
        all.addAll(existing.take(MAX_REPORTS - 1))
        // commit, not apply: the process is about to die and this must be on disk first.
        prefs(context).edit().putString(KEY, JSONArray(all).toString()).commit()
    }

    private fun formatTime(timeMs: Long): String =
        SimpleDateFormat("d MMM yyyy, HH:mm", Locale.getDefault()).format(Date(timeMs))

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
