package org.purplei2p.i2pd.service

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.os.Process
import android.util.Log
import androidx.core.content.edit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.system.exitProcess

/**
 * Brings the router back after a crash of the main process.
 *
 * The system does not restart the services of a process that went through its crash dialog, so the router
 * would stay off. While the router is wanted, the process ends without the dialog: that is an ordinary
 * process death, [RouterService] is sticky and starts the router again, or after too many crashes
 * ([isExhausted]) only shows a notification. Crashes without the router, and those that go on after the
 * service gave up, are left to the system.
 */
object CrashRecovery {
    private val handling = AtomicBoolean(false)

    /** For the main process only, the :router process has a handler of its own. */
    @SuppressLint("DefaultUncaughtExceptionDelegation") // delegates unless it recovers
    internal fun install(context: Context) {
        val system = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            // Another thread is already ending the process
            if (handling.getAndSet(true)) return@setDefaultUncaughtExceptionHandler
            val recover = try {
                RouterController.isWanted(context) && record(context, thread, error)
            } catch (e: Throwable) {
                false
            }
            if (recover || system == null) {
                Log.e(TAG, "Uncaught exception in thread ${thread.name}, restarting", error)
                Process.killProcess(Process.myPid())
                exitProcess(10)
            }
            system.uncaughtException(thread, error)
        }
    }

    /** Saves the crash; false if the app crashes even with the router given up. Written at once: the process ends next. */
    @SuppressLint("ApplySharedPref")
    private fun record(context: Context, thread: Thread, error: Throwable): Boolean {
        val prefs = prefs(context)
        val now = System.currentTimeMillis()
        val times = recent(times(prefs), now) + now
        prefs.edit(commit = true) {
            putString(KEY_TIMES, times.joinToString(","))
            putString(KEY_REPORT, "${thread.name}: ${Log.getStackTraceString(error).ifEmpty { error.toString() }}".take(REPORT_LENGTH))
        }
        return times.size <= LIMIT
    }

    /** True after too many crashes lately: the router must not be started without the user. */
    fun isExhausted(context: Context): Boolean = isExhausted(times(prefs(context)), System.currentTimeMillis())

    internal fun isExhausted(times: List<Long>, now: Long): Boolean = recent(times, now).size >= LIMIT

    private fun times(prefs: SharedPreferences): List<Long> =
        prefs.getString(KEY_TIMES, "").orEmpty().split(',').mapNotNull { it.toLongOrNull() }

    /** Crashes of the last [WINDOW_MS]; times from the future (the clock was set back) do not count. */
    internal fun recent(times: List<Long>, now: Long): List<Long> = times.filter { it <= now && now - it < WINDOW_MS }

    /** Stack trace of the last crash with the router on, until [dismiss]. */
    fun report(context: Context): String? = prefs(context).getString(KEY_REPORT, null)

    fun dismiss(context: Context) {
        prefs(context).edit { remove(KEY_REPORT) }
        RouterNotifications(context).cancelCrash()
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences("crashes", Context.MODE_PRIVATE)

    private const val TAG = "i2pd-crash"
    private const val KEY_TIMES = "times"
    private const val KEY_REPORT = "report"
    private const val REPORT_LENGTH = 8000

    /** After this many crashes within the window the router is not started again. */
    internal const val LIMIT = 3
    internal const val WINDOW_MS = 10 * 60 * 1000L
}
