package com.app.ralaunch.core.error.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeCrashLogParserTest {

    /** Trimmed copy of a real Fishnet log from a CoreCLR abort in the `:game` process. */
    private val sampleLog = """
        ****** Fishnet crash report v1.0.0 ******

        Log type: Native

        Timestamp: 2026-12-03 19:28:49.604651988-0300
        Process uptime: 00.05
        Cmdline: com.app.ralaunch:game
        💥 pid: 32271, tid: 32323, uid: 10523, name: ral-game  >>> com.app.ralaunch:game <<<
        signal 6 (SIGABRT), code -1 (SI_QUEUE), fault addr --------
        Abort message: 'Access denied finding property "vendor.perf.ems.egg"'

        registers:
            x0  0000000000000000

        backtrace:
            #00 pc 0000000000075588  /apex/com.android.runtime/lib64/bionic/libc.so (abort+156)
            #01 pc 0000000000577134  libcoreclr.so

        memory near x3 ([anon:stack_and_tls:32323]):
            0000000000000000

        🧵 tid: 32290, name: other
        backtrace:
            #00 pc 0000000000000001  other-thread-frame

        log main:
            12-03 19:28:49.599 32271 32323 I DOTNET  : [StartupHook] EverestPatch.Patcher.Initialize returned: 0
            12-03 19:28:49.604 32271 32323 E libc++abi: terminating
            12-03 19:28:49.604 32271 32329 E DOTNET/stderr: libc++abi: terminating
            12-03 19:28:49.604 32271 32323 E Fishnet : Received signal SIGABRT, code SI_QUEUE
    """.trimIndent().lines()

    @Test
    fun readOwnerFindsCmdlineAndPid() {
        val (cmdline, pid) = NativeCrashLogParser.readOwner(sampleLog.asSequence())

        assertEquals("com.app.ralaunch:game", cmdline)
        assertEquals(32271, pid)
    }

    @Test
    fun parseExtractsSignalAndOnlyTheCrashingThreadBacktrace() {
        val parsed = NativeCrashLogParser.parse(sampleLog.asSequence())

        assertEquals(6, parsed.signalNumber)
        assertEquals("SIGABRT", parsed.signalName)
        assertEquals("SIGABRT (signal 6)", parsed.signalLabel)
        assertTrue(parsed.backtrace.startsWith("backtrace:"))
        assertTrue(parsed.backtrace.contains("abort+156"))
        assertTrue(parsed.backtrace.contains("libcoreclr.so"))
        assertTrue(!parsed.backtrace.contains("other-thread-frame"))
    }

    @Test
    fun reasonPrefersLogcatAbortLineOverStaleAbortMessage() {
        val parsed = NativeCrashLogParser.parse(sampleLog.asSequence())

        assertEquals("libc++abi: terminating", parsed.reason)
        assertEquals("Access denied finding property \"vendor.perf.ems.egg\"", parsed.abortMessage)
    }

    @Test
    fun logcatTailKeepsTrimmedLinesInOrder() {
        val parsed = NativeCrashLogParser.parse(sampleLog.asSequence())
        val lines = parsed.logcatTail.lines()

        assertEquals(4, lines.size)
        assertTrue(lines.first().startsWith("12-03 19:28:49.599"))
        assertTrue(lines.last().endsWith("Received signal SIGABRT, code SI_QUEUE"))
    }

    @Test
    fun reasonFallsBackToAbortMessageWhenNoLogcatErrors() {
        val log = """
            Cmdline: com.app.ralaunch:game
            💥 pid: 1, tid: 2, uid: 3, name: x
            signal 11 (SIGSEGV), code 1 (SEGV_MAPERR), fault addr 0x0
            Abort message: 'boom'

            backtrace:
                #00 pc 1  libfoo.so
        """.trimIndent().lines()

        val parsed = NativeCrashLogParser.parse(log.asSequence())

        assertEquals("boom", parsed.reason)
        assertEquals("SIGSEGV (signal 11)", parsed.signalLabel)
        assertEquals("", parsed.logcatTail)
    }

    @Test
    fun reasonPrefersManagedUnhandledExceptionOverAbortingProcessLine() {
        val log = """
            Cmdline: com.app.ralaunch:game
            💥 pid: 1, tid: 2, uid: 3, name: x
            signal 6 (SIGABRT), code -6 (SI_TKILL), fault addr --------

            backtrace:
                #00 pc 1  libc.so (abort+156)

            log main:
                12-03 20:01:02.100 1 2 E DOTNET  : Unhandled exception. System.IO.FileNotFoundException: Could not load file or assembly 'Steamworks.NET'
                12-03 20:01:02.101 1 2 F DOTNET  : Aborting process.
        """.trimIndent().lines()

        val parsed = NativeCrashLogParser.parse(log.asSequence())

        assertEquals(
            "Unhandled exception. System.IO.FileNotFoundException: Could not load file or assembly 'Steamworks.NET'",
            parsed.reason
        )
    }

    @Test
    fun nonNativeLogHasNoSignalLabel() {
        val parsed = NativeCrashLogParser.parse(sequenceOf("java.lang.RuntimeException: x", "    at a.b.C.d(C.java:1)"))

        assertNull(parsed.signalLabel)
        assertTrue(parsed.backtrace.contains("RuntimeException"))
        assertEquals("Unknown native crash", parsed.reason)
    }
}
