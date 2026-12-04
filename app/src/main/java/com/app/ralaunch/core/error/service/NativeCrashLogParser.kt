package com.app.ralaunch.core.error.service

/**
 * Extracts the parts of a Fishnet crash log (`crash_logs/native_*.log`) that are useful to show
 * to the user: who crashed, which signal, the crashing thread's backtrace and the tail of the
 * logcat snapshot Fishnet appends ("log main:").
 *
 * Pure Kotlin (no Android dependencies) so it can be unit tested.
 */
object NativeCrashLogParser {

    private const val MAX_LOGCAT_LINES = 120
    private const val MAX_FALLBACK_LINES = 200
    private const val HEADER_SCAN_LINES = 80

    private val PID_REGEX = Regex("""\bpid:\s*(\d+)""")
    private val LOGCAT_LINE_REGEX =
        Regex("""^\s*\d\d-\d\d\s+\d\d:\d\d:\d\d\.\d+\s+\d+\s+\d+\s+([VDIWEF])\s+(.+?)\s*:\s(.*)$""")
    private val SIGNAL_REGEX = Regex("""^signal\s+(\d+)\s+\(([^)]+)\)""")

    /** Tags whose error lines carry the real reason of a process abort. */
    private val ABORT_REASON_TAGS = setOf("DOTNET/stderr", "libc++abi", "DEBUG")

    data class ParsedCrashLog(
        /** Process command line, e.g. `com.app.ralaunch:game`; null when absent. */
        val cmdline: String?,
        val pid: Int?,
        val signalNumber: Int?,
        val signalName: String?,
        /** Raw `signal N (NAME), code ...` line. */
        val signalLine: String?,
        val abortMessage: String?,
        /** Best one-line description of why the process died (never blank). */
        val reason: String,
        /** `backtrace:` block of the crashing thread (or the head of the file for non-native logs). */
        val backtrace: String,
        /** Last lines of the logcat snapshot, empty when the log has none. */
        val logcatTail: String
    ) {
        /** `SIGABRT (signal 6)` style label, or null for non-signal logs. */
        val signalLabel: String?
            get() = if (signalNumber != null) "${signalName ?: "signal"} (signal $signalNumber)" else null
    }

    /** Reads just enough of [headerLines] to tell which process a crash log belongs to. */
    fun readOwner(headerLines: Sequence<String>): Pair<String?, Int?> {
        var cmdline: String? = null
        var pid: Int? = null
        for (line in headerLines.take(HEADER_SCAN_LINES)) {
            if (cmdline == null && line.startsWith("Cmdline:")) cmdline = line.substringAfter(':').trim()
            if (pid == null && line.contains("pid:")) pid = PID_REGEX.find(line)?.groupValues?.get(1)?.toIntOrNull()
            if (cmdline != null && pid != null) break
        }
        return cmdline to pid
    }

    fun parse(lines: Sequence<String>): ParsedCrashLog {
        var cmdline: String? = null
        var pid: Int? = null
        var signalNumber: Int? = null
        var signalName: String? = null
        var signalLine: String? = null
        var abortMessage: String? = null

        val backtrace = StringBuilder()
        var backtraceSeen = false
        var inBacktrace = false

        val logcat = ArrayDeque<String>()
        var inLogcat = false

        val head = ArrayList<String>()

        for (line in lines) {
            if (head.size < MAX_FALLBACK_LINES) head.add(line)

            if (inLogcat) {
                if (line.isNotBlank()) {
                    if (logcat.size == MAX_LOGCAT_LINES) logcat.removeFirst()
                    logcat.addLast(line.trim())
                }
                continue
            }

            if (inBacktrace) {
                if (line.isBlank()) {
                    inBacktrace = false
                } else {
                    backtrace.append(line).append('\n')
                }
                continue
            }

            when {
                line.startsWith("log main:") -> inLogcat = true
                line == "backtrace:" && !backtraceSeen -> {
                    backtraceSeen = true
                    inBacktrace = true
                    backtrace.append("backtrace:\n")
                }
                cmdline == null && line.startsWith("Cmdline:") -> cmdline = line.substringAfter(':').trim()
                pid == null && line.contains("pid:") && line.contains("tid:") ->
                    pid = PID_REGEX.find(line)?.groupValues?.get(1)?.toIntOrNull()
                signalLine == null && SIGNAL_REGEX.containsMatchIn(line) -> {
                    signalLine = line.trim()
                    SIGNAL_REGEX.find(line)?.let {
                        signalNumber = it.groupValues[1].toIntOrNull()
                        signalName = it.groupValues[2]
                    }
                }
                abortMessage == null && line.startsWith("Abort message:") ->
                    abortMessage = line.substringAfter(':').trim().trim('\'')
            }
        }

        val logcatLines = logcat.toList()
        val reason = pickReason(logcatLines, abortMessage, signalLine)
        val backtraceText = backtrace.toString().trimEnd()
            .ifEmpty { head.joinToString("\n").trimEnd() }

        return ParsedCrashLog(
            cmdline = cmdline,
            pid = pid,
            signalNumber = signalNumber,
            signalName = signalName,
            signalLine = signalLine,
            abortMessage = abortMessage?.takeIf { it.isNotEmpty() },
            reason = reason,
            backtrace = backtraceText,
            logcatTail = logcatLines.joinToString("\n")
        )
    }

    /**
     * The libc "Abort message" is frequently stale (it is a per-process buffer that is only
     * refreshed by `android_set_abort_message`), so the error lines Fishnet captured from logcat
     * (e.g. `libc++abi: terminating`) are preferred over it.
     */
    private fun pickReason(logcatLines: List<String>, abortMessage: String?, signalLine: String?): String {
        // The .NET host logs `Unhandled exception. <type>: <message>` right before `Aborting process.`;
        // the former is the useful part.
        for (line in logcatLines.asReversed()) {
            val match = LOGCAT_LINE_REGEX.matchEntire(line) ?: continue
            val (level, tag, message) = match.destructured
            if ((level == "E" || level == "F") && tag == "DOTNET" && message.startsWith("Unhandled exception")) {
                return message.trim()
            }
        }
        for (line in logcatLines.asReversed()) {
            val match = LOGCAT_LINE_REGEX.matchEntire(line) ?: continue
            val (level, tag, message) = match.destructured
            if ((level == "E" || level == "F") && tag in ABORT_REASON_TAGS && message.isNotBlank()) {
                return message.trim()
            }
        }
        return abortMessage?.takeIf { it.isNotBlank() }
            ?: signalLine
            ?: "Unknown native crash"
    }
}
