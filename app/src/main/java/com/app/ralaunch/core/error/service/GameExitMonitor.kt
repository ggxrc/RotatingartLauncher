package com.app.ralaunch.core.error.service

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.os.Process
import com.app.ralaunch.R
import com.app.ralaunch.core.error.model.GameCrashReport
import com.app.ralaunch.core.logging.AppLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Detects a game process (`:game`) that died without reporting anything.
 *
 * A managed failure is reported by `GamePresenter` (non-zero exit code) and a Java crash by
 * `ErrorHandler`, but a native abort (e.g. CoreCLR `libc++abi: terminating` -> SIGABRT) kills the
 * whole `:game` process, so nothing in that process can show an error. Instead:
 *
 *  1. the game process writes a small session marker when it starts ([markSessionStarted]) and removes
 *     it when it finishes cleanly or has already reported its own failure ([markSessionFinished]);
 *  2. the launcher process calls [consumeAbnormalExit] when it comes back to the foreground. A marker
 *     left behind by a dead game process means it did not exit cleanly; the Fishnet crash log written
 *     by that process (or the system's [ApplicationExitInfo]) says why.
 *
 * A game can also fail fatally and still exit with code 0 (Everest/Celeste logs its own fatal error and
 * quits cleanly). That case has no crash signal at all, so [SilentFailureEvidence] looks at what the
 * session printed: [inspectCleanExit] when the process is still around to report it, otherwise
 * [consumeAbnormalExit] reads the dead process' console output from logcat.
 */
class GameExitMonitor(context: Context) {

    companion object {
        private const val TAG = "GameExitMonitor"
        private const val SESSION_FILE_NAME = "game_session.json"
        private const val CRASH_LOG_DIR_NAME = "crash_logs"
        private const val GAME_PROCESS_SUFFIX = ":game"
        private const val MAX_REPORT_CHARS = 60_000
        private const val EXIT_INFO_RETRIES = 3
        private const val EXIT_INFO_RETRY_DELAY_MS = 300L
        private const val CRASH_LOG_CLOCK_SKEW_MS = 2_000L
        private const val CONSOLE_TAG = "DOTNET"
        private const val MAX_CONSOLE_LINES = 4_000
        private const val CONSOLE_READ_TIMEOUT_SECONDS = 5L
        private const val ERROR_LOG_MAX_BYTES = 64 * 1024
        private val ERROR_LOG_NAMES = listOf("errorLog.txt", "error_log.txt")
    }

    private val appContext: Context = context.applicationContext
    private val sessionFile: File get() = File(appContext.filesDir, SESSION_FILE_NAME)
    private val crashLogDir: File get() = File(appContext.filesDir, CRASH_LOG_DIR_NAME)

    private val consuming = AtomicBoolean(false)

    private data class Session(val pid: Int, val startedAtMs: Long, val gameStorageId: String?)

    private data class Cause(
        val exitCode: String,
        val message: String,
        val nativeSection: String?,
        val logcatSection: String?,
        val occurredAtMs: Long
    )

    // ==================== Game process side ====================

    /** Call from the `:game` process as early as possible. */
    fun markSessionStarted(gameStorageId: String?) {
        runCatching {
            val json = JSONObject()
                .put("pid", Process.myPid())
                .put("startedAtMs", System.currentTimeMillis())
                .put("gameStorageId", gameStorageId ?: JSONObject.NULL)
            val target = sessionFile
            val temp = File(target.parentFile, "$SESSION_FILE_NAME.tmp")
            temp.writeText(json.toString(), Charsets.UTF_8)
            if (!temp.renameTo(target)) {
                target.writeText(json.toString(), Charsets.UTF_8)
                temp.delete()
            }
        }.onFailure { AppLog.w(TAG, "Failed to write game session marker", it) }
    }

    /**
     * Call from the `:game` process once it exits cleanly or has already reported its own failure.
     * Only removes the marker owned by the calling process.
     */
    fun markSessionFinished() {
        runCatching {
            val session = readSession() ?: return
            if (session.pid == Process.myPid()) sessionFile.delete()
        }.onFailure { AppLog.w(TAG, "Failed to clear game session marker", it) }
    }

    /**
     * Call from the `:game` process when the managed entry point returned exit code 0. Returns a crash
     * report when this session's output shows it failed fatally anyway (see [SilentFailureEvidence]),
     * otherwise null. Blocking (reads logcat): call it off the UI thread.
     */
    fun inspectCleanExit(context: Context): GameCrashReport? {
        return try {
            val session = readSession()?.takeIf { it.pid == Process.myPid() } ?: return null
            val cause = buildCauseFromCleanExit(session, System.currentTimeMillis()) ?: return null
            AppLog.w(TAG, "Game exited with code 0 after a fatal failure: ${cause.message}")
            buildReport(context, session, cause)
        } catch (e: Exception) {
            AppLog.w(TAG, "Failed to inspect a clean game exit", e)
            null
        }
    }

    // ==================== Launcher process side ====================

    /**
     * Returns a crash report when the previous game process died abnormally and has not been
     * reported yet, otherwise null. The marker is only removed once the report is built, so a
     * cancelled call is retried on the next resume.
     *
     * @param context used for localized labels (an Activity context follows the app language).
     */
    suspend fun consumeAbnormalExit(context: Context): GameCrashReport? {
        if (!consuming.compareAndSet(false, true)) return null
        try {
            return withContext(Dispatchers.IO) { detectAbnormalExit(context) }
        } finally {
            consuming.set(false)
        }
    }

    private suspend fun detectAbnormalExit(context: Context): GameCrashReport? {
        val session = readSession() ?: return null

        val crashLog = findCrashLog(session)
        if (crashLog == null && isGameProcessAlive(session.pid)) return null // still running

        val exitInfo = if (crashLog == null) fetchExitInfo(session) else null
        val crashCause = crashLog?.let { buildCauseFromCrashLog(context, it) }
            ?: exitInfo?.let { buildCauseFromExitInfo(it) }
        val cause = crashCause?.let { withGameErrorLog(it, session) }
            ?: if (exitInfo == null || isSelfExitWithCodeZero(exitInfo)) {
                // No crash indication: the game quit "cleanly", maybe right after a fatal error of its own.
                buildCauseFromCleanExit(session, exitInfo?.timestamp)
            } else {
                null
            }

        // Done with the marker whatever the outcome: either reported below or a benign exit
        // (user closed the app, system reclaimed memory, ...) that must not be reported later.
        sessionFile.delete()

        if (cause == null) {
            AppLog.i(TAG, "Game process ${session.pid} is gone without a crash indication; nothing to report")
            return null
        }
        AppLog.w(TAG, "Game process ${session.pid} exited abnormally: ${cause.exitCode} (${cause.message})")
        return buildReport(context, session, cause)
    }

    // ---------------------------------------------------------------- session marker

    private fun readSession(): Session? {
        val file = sessionFile
        if (!file.isFile) return null
        return try {
            val json = JSONObject(file.readText(Charsets.UTF_8))
            Session(
                pid = json.getInt("pid"),
                startedAtMs = json.getLong("startedAtMs"),
                gameStorageId = json.optString("gameStorageId").takeIf { it.isNotEmpty() && it != "null" }
            )
        } catch (e: Exception) {
            AppLog.w(TAG, "Discarding unreadable game session marker", e)
            file.delete()
            null
        }
    }

    private fun isGameProcessAlive(pid: Int): Boolean {
        val gameProcessName = appContext.packageName + GAME_PROCESS_SUFFIX
        val am = appContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return false
        return am.runningAppProcesses?.any { it.pid == pid && it.processName == gameProcessName } == true
    }

    // ---------------------------------------------------------------- Fishnet crash log

    private class CrashLog(val file: File, val parsed: NativeCrashLogParser.ParsedCrashLog)

    private fun findCrashLog(session: Session): File? {
        val candidates = crashLogDir.listFiles { f ->
            f.isFile && f.name.endsWith(".log") &&
                (f.name.startsWith("native_") || f.name.startsWith("java_")) &&
                f.lastModified() >= session.startedAtMs - CRASH_LOG_CLOCK_SKEW_MS
        }?.sortedByDescending { it.lastModified() } ?: return null

        val gameProcessName = appContext.packageName + GAME_PROCESS_SUFFIX
        return candidates.firstOrNull { file ->
            runCatching {
                val (cmdline, pid) = file.bufferedReader(Charsets.UTF_8).use {
                    NativeCrashLogParser.readOwner(it.lineSequence())
                }
                if (pid != null) pid == session.pid else cmdline == gameProcessName
            }.getOrDefault(false)
        }
    }

    private fun buildCauseFromCrashLog(context: Context, file: File): Cause? = runCatching {
        val parsed = file.bufferedReader(Charsets.UTF_8).use { NativeCrashLogParser.parse(it.lineSequence()) }
        val nativeSection = buildString {
            append(file.name).append('\n')
            parsed.signalLine?.let { append(it).append('\n') }
            parsed.abortMessage?.let { append("Abort message: ").append(it).append('\n') }
            append(parsed.backtrace)
        }
        Cause(
            exitCode = parsed.signalLabel ?: "?",
            message = parsed.reason,
            nativeSection = nativeSection,
            logcatSection = parsed.logcatTail.takeIf { it.isNotEmpty() },
            occurredAtMs = file.lastModified()
        )
    }.onFailure { AppLog.w(TAG, "Failed to parse crash log ${file.name}", it) }.getOrNull()

    // ---------------------------------------------------------------- ApplicationExitInfo

    /** The system's record of how the game process ended (Android 11+), or null when unavailable. */
    private suspend fun fetchExitInfo(session: Session): ApplicationExitInfo? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val am = appContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return null

        var info: ApplicationExitInfo? = null
        repeat(EXIT_INFO_RETRIES) { attempt ->
            if (info == null) {
                info = runCatching {
                    am.getHistoricalProcessExitReasons(appContext.packageName, session.pid, 1).firstOrNull()
                }.getOrNull()
                // The system records the exit asynchronously; give it a moment right after the death.
                if (info == null && attempt < EXIT_INFO_RETRIES - 1) delay(EXIT_INFO_RETRY_DELAY_MS)
            }
        }
        return info?.takeIf { it.processName?.endsWith(GAME_PROCESS_SUFFIX) == true }
    }

    /** `exit(0)` / `System.exit(0)` from the game itself: no crash, but not necessarily a healthy run. */
    private fun isSelfExitWithCodeZero(exit: ApplicationExitInfo): Boolean =
        exit.reason == ApplicationExitInfo.REASON_EXIT_SELF && exit.status == 0

    /** Crash-like exits the system recorded when no Fishnet log exists. */
    private fun buildCauseFromExitInfo(exit: ApplicationExitInfo): Cause? {
        val abnormal = when (exit.reason) {
            ApplicationExitInfo.REASON_CRASH,
            ApplicationExitInfo.REASON_CRASH_NATIVE,
            ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> true
            ApplicationExitInfo.REASON_EXIT_SELF -> exit.status != 0
            else -> false
        }
        if (!abnormal) return null

        val reasonName = when (exit.reason) {
            ApplicationExitInfo.REASON_CRASH -> "CRASH"
            ApplicationExitInfo.REASON_CRASH_NATIVE -> "CRASH_NATIVE"
            ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "INITIALIZATION_FAILURE"
            else -> "EXIT_SELF"
        }
        return Cause(
            exitCode = "${exit.status} ($reasonName)",
            message = exit.description?.takeIf { it.isNotBlank() } ?: reasonName,
            nativeSection = null,
            logcatSection = null,
            occurredAtMs = exit.timestamp
        )
    }

    // ---------------------------------------------------------------- clean exit after a fatal failure

    /**
     * The game ended with exit code 0 (or the system did not say how it ended). Looks for the game's own
     * record of a fatal failure; see [SilentFailureEvidence]. Null when the run looks healthy.
     *
     * @param endedAtMs when the process ended, or null when unknown.
     */
    private fun buildCauseFromCleanExit(session: Session, endedAtMs: Long?): Cause? {
        val lifetimeMs = endedAtMs?.minus(session.startedAtMs)?.takeIf { it >= 0 }
        val errorLog = findFreshErrorLogEntry(session)
        val console = SilentFailureEvidence.scanConsole(readConsoleLines(session.pid), lifetimeMs)
        val primary = errorLog ?: console ?: return null

        val excerpt = listOfNotNull(errorLog, console)
            .filter { it === primary || it.excerpt != primary.excerpt }
            .joinToString("\n\n") { it.excerpt }
        return Cause(
            exitCode = "0",
            message = primary.summary,
            nativeSection = null,
            logcatSection = excerpt,
            occurredAtMs = endedAtMs ?: System.currentTimeMillis()
        )
    }

    /**
     * A crash often hides the real error: Everest's own fatal-error handler can fail while reporting
     * (`ErrorLog.Open` throws on Android) and that secondary exception is what the process aborts with.
     * The game's error log names the first failure of the session, so add it to the report.
     */
    private fun withGameErrorLog(cause: Cause, session: Session): Cause {
        val entry = findFreshErrorLogEntry(session) ?: return cause
        return cause.copy(
            message = if (cause.message.contains(entry.summary)) cause.message else "${cause.message}\n${entry.summary}",
            logcatSection = listOfNotNull("errorLog.txt:\n${entry.excerpt}", cause.logcatSection).joinToString("\n\n")
        )
    }

    /** Entries of a Monocle error log (`errorLog.txt`) that the game wrote during this session. */
    private fun findFreshErrorLogEntry(session: Session): SilentFailureEvidence.Finding? {
        val directories = listOfNotNull(appContext.filesDir, appContext.getExternalFilesDir(null))
        for (directory in directories) {
            for (name in ERROR_LOG_NAMES) {
                val file = File(directory, name)
                if (!file.isFile || file.lastModified() < session.startedAtMs - CRASH_LOG_CLOCK_SKEW_MS) continue
                val text = runCatching {
                    file.inputStream().use { input ->
                        val buffer = ByteArray(ERROR_LOG_MAX_BYTES)
                        val read = input.read(buffer).coerceAtLeast(0)
                        String(buffer, 0, read, Charsets.UTF_8)
                    }
                }.getOrNull() ?: continue
                SilentFailureEvidence.freshMonocleErrorLog(text, session.startedAtMs)?.let { return it }
            }
        }
        return null
    }

    /** Console output (`DOTNET` logcat tag, info and above) of a game process, dead or alive. */
    private fun readConsoleLines(pid: Int): List<String> = runCatching {
        val process = ProcessBuilder(
            "logcat", "-d", "--pid=$pid", "-v", "threadtime", "$CONSOLE_TAG:I", "*:S"
        ).redirectErrorStream(true).start()
        try {
            val lines = ArrayDeque<String>()
            process.inputStream.bufferedReader(Charsets.UTF_8).useLines { sequence ->
                for (line in sequence) {
                    lines.addLast(line)
                    if (lines.size > MAX_CONSOLE_LINES) lines.removeFirst()
                }
            }
            process.waitFor(CONSOLE_READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            lines.toList()
        } finally {
            process.destroy()
        }
    }.onFailure { AppLog.w(TAG, "Failed to read console output of game process $pid", it) }
        .getOrDefault(emptyList())

    // ---------------------------------------------------------------- report

    private fun buildReport(context: Context, session: Session, cause: Cause): GameCrashReport {
        val title = context.getString(R.string.crash_game_exited_abnormally)
        val message = "${cause.message}\n${context.getString(R.string.crash_exit_code_label)}: ${cause.exitCode}"

        val errorDetails = buildString {
            val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
            append("${context.getString(R.string.crash_time_occurred)}: ${sdf.format(Date(cause.occurredAtMs))}\n\n")

            val versionName = runCatching {
                @Suppress("DEPRECATION")
                appContext.packageManager.getPackageInfo(appContext.packageName, 0).versionName
            }.getOrNull()
            append("${context.getString(R.string.crash_app_version)}: ${versionName ?: context.getString(R.string.crash_unknown)}\n")
            append("${context.getString(R.string.crash_device_model)}: ${Build.MANUFACTURER} ${Build.MODEL}\n")
            append("${context.getString(R.string.crash_android_version)}: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})\n\n")

            append("${context.getString(R.string.crash_error_type_label)}: $title\n")
            append("${context.getString(R.string.crash_exit_code_label)}: ${cause.exitCode}\n")
            append("${context.getString(R.string.crash_error_message_label)}: ${cause.message}\n")
            session.gameStorageId?.let { append("Game: $it\n") }
        }

        val stackTrace = buildString {
            append("$title\n")
            append("${context.getString(R.string.crash_exit_code_label)}: ${cause.exitCode}\n\n")
            cause.nativeSection?.let {
                append("${context.getString(R.string.crash_stacktrace_native_section)}\n")
                append(it).append("\n\n")
            }
            cause.logcatSection?.let {
                append("${context.getString(R.string.crash_stacktrace_logcat_section)}\n")
                append(it).append("\n")
            }
        }.let { text ->
            if (text.length <= MAX_REPORT_CHARS) text
            else text.take(MAX_REPORT_CHARS / 2) +
                "\n${context.getString(R.string.crash_logcat_truncated_prefix)}\n" +
                text.takeLast(MAX_REPORT_CHARS / 2)
        }

        return GameCrashReport(
            stackTrace = stackTrace,
            errorDetails = errorDetails,
            exceptionClass = "GameExitException",
            exceptionMessage = message
        )
    }
}
