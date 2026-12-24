package com.manualcam.messages

import android.app.Activity
import android.app.AlertDialog
import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.os.Build
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Starts the crash catcher before any screen opens. */
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashReport.install(this)
        Metro.load(this)
    }
}

/**
 * If the app crashes, the error is saved to a file; on the next launch the messages screen shows it
 * with Copy and Share, so a crash on any phone can be reported without a computer.
 */
object CrashReport {
    private const val FILE = "last_crash.txt"

    fun install(app: Application) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            try {
                val sw = StringWriter()
                e.printStackTrace(PrintWriter(sw))
                val version = try {
                    app.packageManager.getPackageInfo(app.packageName, 0).versionName
                } catch (_: Exception) { "?" }
                val text = buildString {
                    appendLine("Messages $version crash · ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())}")
                    appendLine("Phone: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE}) · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
                    appendLine("Chip: ${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}")
                    appendLine("Thread: ${thread.name}")
                    appendLine()
                    append(sw.toString())
                }
                File(app.filesDir, FILE).writeText(text)
            } catch (_: Throwable) {}
            previous?.uncaughtException(thread, e)
        }
    }

    fun showIfAny(activity: Activity) {
        val f = File(activity.filesDir, FILE)
        if (!f.exists()) return
        val text = try { f.readText() } catch (_: Exception) { return } finally { f.delete() }
        val body = TextView(activity).apply {
            this.text = text
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
            val p = (16 * resources.displayMetrics.density).toInt()
            setPadding(p, p / 2, p, 0)
        }
        val dialog = AlertDialog.Builder(activity)
            .setTitle("Messages stopped last time")
            .setView(ScrollView(activity).apply { addView(body) })
            .setPositiveButton("Share") { _, _ ->
                val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_SUBJECT, "Messages crash report")
                    .putExtra(Intent.EXTRA_TEXT, text)
                activity.startActivity(Intent.createChooser(send, "Share crash report"))
            }
            .setNeutralButton("Copy") { _, _ ->
                activity.getSystemService(ClipboardManager::class.java)
                    ?.setPrimaryClip(ClipData.newPlainText("Messages crash", text))
                Toast.makeText(activity, "Copied", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Close", null)
            .show()
        for (b in listOf(AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEUTRAL, AlertDialog.BUTTON_NEGATIVE))
            dialog.getButton(b)?.setTextColor(Metro.accent)
    }
}
