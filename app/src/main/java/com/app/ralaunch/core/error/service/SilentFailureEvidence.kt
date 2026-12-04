package com.app.ralaunch.core.error.service

import java.text.ParseException
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * Evidence that a game session failed fatally even though its process ended with exit code 0.
 *
 * Some games catch their own fatal exception, log it and then quit cleanly (Everest/Celeste does:
 * `Monocle.ErrorLog.Write` + `Environment.Exit(0)`), so neither the exit code nor a crash signal
 * tells the launcher anything went wrong. What is left is what the session wrote:
 *
 *  - the managed console output (logcat tag `DOTNET`): the runtime's own "Unhandled exception."
 *    message, or an exception with a stack trace printed right before the process ended;
 *  - the Monocle engine `errorLog.txt` that Celeste (and other Monocle games) write on fatal errors.
 *
 * Pure Kotlin (no Android dependencies) so it can be unit tested.
 */
object SilentFailureEvidence {

    /** An exception printed within this window of the last console line is "right before the end". */
    const val TAIL_WINDOW_MS = 3_000

    /** A session shorter than this that printed an exception and then exited is treated as failed. */
    const val SHORT_SESSION_MS = 10_000L

    private const val MAX_EXCERPT_LINES = 120
    private const val MAX_LINE_CHARS = 400
    private const val MAX_SUMMARY_CHARS = 300
    private const val MAX_BLOCK_LOOKAHEAD = 80
    private const val BLOCK_WINDOW_MS = 2_000
    private const val DAY_MS = 86_400_000
    private const val ERROR_LOG_CLOCK_SKEW_MS = 5_000L

    private val LOGCAT_LINE = Regex(
        """^\d\d-\d\d\s+(\d\d):(\d\d):(\d\d)\.(\d{3})\s+\d+\s+\d+\s+([VDIWEF])\s+(.+?)\s*:\s?(.*)$"""
    )
    private val ANSI_ESCAPE = Regex("""\u001B?\[\d{1,3}(?:;\d{1,3})*m""")

    /** `System.DllNotFoundException: msg`, `System.ComponentModel.Win32Exception (2): msg`. */
    private val EXCEPTION_HEADER = Regex("""^(?:[\w`+<>]+\.)+\w*Exception(?: \(\d+\))?: .+""")
    private val STACK_FRAME = Regex("""^\s+at\s+\S+""")
    private val ERROR_LOG_DATE = Regex("""^\d\d/\d\d/\d{4}\s+\d\d:\d\d:\d\d""")

    private val RUNTIME_FATAL_PREFIXES = listOf("Unhandled exception.", "Unhandled Exception:")

    enum class Reason {
        /** The runtime itself reported an unhandled exception. */
        UNHANDLED_EXCEPTION,

        /** An exception with a stack trace was printed shortly before the process ended. */
        EXCEPTION_BEFORE_EXIT,

        /** The game wrote a fresh Monocle `errorLog.txt` entry. */
        ERROR_LOG
    }

    class Finding(
        /** One line naming the failure, e.g. `System.DllNotFoundException: Unable to load ...`. */
        val summary: String,
        /** The relevant console/error-log lines, ready to show in a crash report. */
        val excerpt: String,
        val reason: Reason
    )

    private class Entry(val millisOfDay: Int, val text: String)

    /**
     * Scans raw `logcat -v threadtime` lines of the game's `DOTNET` tag (info level and above).
     *
     * @param lifetimeMs how long the process ran, or null when unknown.
     */
    fun scanConsole(rawLines: List<String>, lifetimeMs: Long?): Finding? {
        val entries = rawLines.mapNotNull(::parseEntry)
        if (entries.isEmpty()) return null

        val fatalIndex = entries.indexOfFirst { entry -> RUNTIME_FATAL_PREFIXES.any { entry.text.startsWith(it) } }
        if (fatalIndex >= 0) {
            val fatal = entries[fatalIndex].text
            val prefix = RUNTIME_FATAL_PREFIXES.first { fatal.startsWith(it) }
            // "Unhandled exception. System.X: msg" carries the exception inline; Mono prints it on the next line.
            val named = fatal.removePrefix(prefix).trim()
                .ifEmpty { entries.getOrNull(fatalIndex + 1)?.text.orEmpty() }
                .ifBlank { fatal }
            return Finding(summarize(named), excerpt(entries, fatalIndex), Reason.UNHANDLED_EXCEPTION)
        }

        val lastTime = entries.last().millisOfDay
        val shortSession = lifetimeMs != null && lifetimeMs < SHORT_SESSION_MS
        var index = 0
        while (index < entries.size) {
            if (EXCEPTION_HEADER.matches(entries[index].text)) {
                val lastFrame = lastStackFrame(entries, index)
                if (lastFrame != null) {
                    val nearEnd = elapsed(entries[lastFrame].millisOfDay, lastTime) <= TAIL_WINDOW_MS
                    if (shortSession || nearEnd) {
                        return Finding(
                            summary = summarize(entries[index].text),
                            excerpt = excerpt(entries, index),
                            reason = Reason.EXCEPTION_BEFORE_EXIT
                        )
                    }
                    index = lastFrame
                }
            }
            index++
        }
        return null
    }

    /**
     * The entries a Monocle `errorLog.txt` gained since [sinceMs]. The file lists entries newest first,
     * separated by blank lines, and a failure often logs a chain (the real error, then the error raised
     * while reporting it):
     * ```
     * Celeste Error Log
     * ==========================================
     *
     * Ver 1.4.0.0-fna [Everest: ...]
     * 12/03/2026 20:23:24
     * System.ComponentModel.Win32Exception (2): ... errorLog.txt ...      <- consequence (newest)
     *
     *
     * Ver 1.4.0.0-fna [Everest: ...]
     * 12/03/2026 20:23:24
     * System.Exception: FMOD Failed: ERR_INTERNAL ...                     <- root cause (oldest of the session)
     *    at Celeste.Audio.CheckFmod(RESULT result)
     * ```
     * The summary names the oldest entry of the session; the excerpt shows all of them, newest first.
     * Entries whose timestamp cannot be read count as fresh only when none can be read at all.
     */
    fun freshMonocleErrorLog(fileText: String, sinceMs: Long): Finding? {
        val text = fileText.replace("\r\n", "\n")
        val separator = text.indexOf("\n====")
        if (separator < 0) return null
        val body = text.substring(text.indexOf('\n', separator + 1).let { if (it < 0) text.length else it + 1 })
            .trimStart('\n')

        val entries = body.split("\n\n\n").map { it.trim() }.filter { it.isNotEmpty() }
        if (entries.isEmpty()) return null

        val timestamps = entries.map(::errorLogTimestamp)
        val fresh = if (timestamps.all { it == null }) {
            entries.take(1)
        } else {
            entries.filterIndexed { i, _ -> timestamps[i]?.let { it >= sinceMs - ERROR_LOG_CLOCK_SKEW_MS } == true }
        }
        if (fresh.isEmpty()) return null

        val root = fresh.last().lines()
        val summaryLine = root.firstOrNull { EXCEPTION_HEADER.matches(it.trim()) }
            ?: root.firstOrNull { it.isNotBlank() && !it.startsWith("Ver ") && !ERROR_LOG_DATE.containsMatchIn(it) }
            ?: return null
        return Finding(
            summary = summarize(summaryLine.trim()),
            excerpt = fresh.joinToString("\n\n")
                .lines().take(MAX_EXCERPT_LINES).joinToString("\n") { it.take(MAX_LINE_CHARS) },
            reason = Reason.ERROR_LOG
        )
    }

    /** Local time written on the entry's date line (`MM/dd/yyyy HH:mm:ss`), or null when unreadable. */
    private fun errorLogTimestamp(entry: String): Long? {
        val stamp = entry.lineSequence().mapNotNull { ERROR_LOG_DATE.find(it)?.value }.firstOrNull() ?: return null
        return try {
            SimpleDateFormat("MM/dd/yyyy HH:mm:ss", Locale.US).apply { isLenient = false }.parse(stamp)?.time
        } catch (_: ParseException) {
            null
        }
    }

    // ---------------------------------------------------------------- helpers

    private fun parseEntry(raw: String): Entry? {
        val groups = LOGCAT_LINE.matchEntire(raw.trimEnd('\r', '\n'))?.groupValues ?: return null
        val millisOfDay =
            ((groups[1].toInt() * 60 + groups[2].toInt()) * 60 + groups[3].toInt()) * 1000 + groups[4].toInt()
        return Entry(millisOfDay, ANSI_ESCAPE.replace(groups[7], ""))
    }

    /** Index of the last stack-trace frame belonging to the exception header at [headerIndex], if any. */
    private fun lastStackFrame(entries: List<Entry>, headerIndex: Int): Int? {
        var last: Int? = null
        val limit = minOf(entries.size, headerIndex + MAX_BLOCK_LOOKAHEAD)
        for (i in headerIndex + 1 until limit) {
            if (elapsed(entries[headerIndex].millisOfDay, entries[i].millisOfDay) > BLOCK_WINDOW_MS) break
            if (STACK_FRAME.containsMatchIn(entries[i].text)) last = i
        }
        return last
    }

    private fun elapsed(from: Int, to: Int): Int = (to - from + DAY_MS) % DAY_MS

    private fun excerpt(entries: List<Entry>, from: Int): String =
        entries.subList(from, minOf(entries.size, from + MAX_EXCERPT_LINES))
            .joinToString("\n") { it.text.take(MAX_LINE_CHARS) }

    private fun summarize(text: String): String =
        text.trim().let { if (it.length > MAX_SUMMARY_CHARS) it.take(MAX_SUMMARY_CHARS) + "..." else it }
}
