package com.app.ralaunch.core.error.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Locale

class SilentFailureEvidenceTest {

    private fun line(time: String, text: String, priority: Char = 'I', tag: String = "DOTNET") =
        "12-03 $time 20161 20216 $priority $tag  : $text"

    /** Trimmed copy of what Everest printed when Celeste could not load steam_api64 and quit with code 0. */
    private val everestStartupFailure = listOf(
        line("20:11:02.762", "[EverestPatch] Patch initialized successfully"),
        line("20:11:02.879", "\u001B[91m--------------------------------"),
        line("20:11:02.879", "Detailed exception log:"),
        line("20:11:02.899", "System.DllNotFoundException: Unable to load shared library 'steam_api64' or one of its dependencies."),
        line("20:11:02.899", "dlopen failed: library \"steam_api64.so\" not found"),
        line("20:11:02.899", ""),
        line("20:11:02.899", "   at Steamworks.NativeMethods.SteamAPI_RestartAppIfNecessary(AppId_t unOwnAppID)"),
        line("20:11:02.899", "   at Steamworks.SteamAPI.RestartAppIfNecessary(AppId_t unOwnAppID)"),
        line("20:11:02.899", "   at Celeste.Celeste.orig_Main(String[] args)"),
        line("20:11:02.938", "\u001B[0m\u001B[2m(12/03/2026 20:11:02) [Everest] \u001B[0m\u001B[31m[Error] [ErrorLog] \u001B[91mFailed to open the log!\u001B[0m"),
        line("20:11:02.940", "System.ComponentModel.Win32Exception (2): An error occurred trying to start process"),
        line("20:11:02.940", "   at System.Diagnostics.Process.StartCore(ProcessStartInfo startInfo)"),
        line("20:11:02.949", "Exiting Celeste process")
    )

    @Test
    fun `short session that printed an exception is a failure and names the first exception`() {
        val finding = SilentFailureEvidence.scanConsole(everestStartupFailure, lifetimeMs = 3_600)

        assertNotNull(finding)
        assertEquals(SilentFailureEvidence.Reason.EXCEPTION_BEFORE_EXIT, finding!!.reason)
        assertTrue(finding.summary, finding.summary.startsWith("System.DllNotFoundException: Unable to load"))
        assertTrue(finding.excerpt.contains("at Celeste.Celeste.orig_Main(String[] args)"))
    }

    @Test
    fun `exception right before the end is a failure even in a long session`() {
        val finding = SilentFailureEvidence.scanConsole(everestStartupFailure, lifetimeMs = 20 * 60_000L)

        assertNotNull(finding)
        assertTrue(finding!!.summary.startsWith("System.DllNotFoundException"))
    }

    @Test
    fun `unknown lifetime still reports an exception right before the end`() {
        assertNotNull(SilentFailureEvidence.scanConsole(everestStartupFailure, lifetimeMs = null))
    }

    @Test
    fun `handled exception long before a normal exit is not a failure`() {
        val lines = everestStartupFailure.dropLast(1) + listOf(
            line("20:15:30.000", "[Everest] [Info] Loaded 12 mods"),
            line("20:16:00.000", "Exiting Celeste process")
        )

        assertNull(SilentFailureEvidence.scanConsole(lines, lifetimeMs = 5 * 60_000L))
    }

    @Test
    fun `exception without a stack trace is not a failure`() {
        val lines = listOf(
            line("20:11:02.899", "System.Exception: something was logged"),
            line("20:11:02.949", "Exiting game")
        )

        assertNull(SilentFailureEvidence.scanConsole(lines, lifetimeMs = 1_000))
    }

    @Test
    fun `healthy console output is not a failure`() {
        val lines = listOf(
            line("20:11:01.729", "[StartupHook] ConsolePatch DOTNET_STARTUP_HOOKS executing..."),
            line("20:11:02.949", "Exiting Celeste process")
        )

        assertNull(SilentFailureEvidence.scanConsole(lines, lifetimeMs = 1_000))
        assertNull(SilentFailureEvidence.scanConsole(emptyList(), lifetimeMs = 1_000))
        assertNull(SilentFailureEvidence.scanConsole(listOf("not a logcat line"), lifetimeMs = 1_000))
    }

    @Test
    fun `runtime unhandled exception message is always a failure`() {
        val lines = listOf(
            line("20:11:01.000", "starting"),
            line(
                "20:11:02.000",
                "Unhandled exception. System.IO.FileNotFoundException: Could not load file or assembly 'Foo'",
                priority = 'E'
            ),
            line("20:30:00.000", "later output")
        )

        val finding = SilentFailureEvidence.scanConsole(lines, lifetimeMs = 40 * 60_000L)

        assertNotNull(finding)
        assertEquals(SilentFailureEvidence.Reason.UNHANDLED_EXCEPTION, finding!!.reason)
        assertEquals("System.IO.FileNotFoundException: Could not load file or assembly 'Foo'", finding.summary)
    }

    @Test
    fun `mono style unhandled exception names the exception on the next line`() {
        val lines = listOf(
            line("20:11:02.000", "Unhandled Exception:"),
            line("20:11:02.001", "System.InvalidOperationException: boom")
        )

        assertEquals(
            "System.InvalidOperationException: boom",
            SilentFailureEvidence.scanConsole(lines, lifetimeMs = null)!!.summary
        )
    }

    @Test
    fun `ansi color codes are removed from the excerpt`() {
        val finding = SilentFailureEvidence.scanConsole(everestStartupFailure, lifetimeMs = 3_000)!!

        assertFalse(finding.excerpt.contains("\u001B"))
        assertFalse(finding.excerpt.contains("[91m"))
    }

    @Test
    fun `time window works across midnight`() {
        val lines = listOf(
            line("23:59:59.900", "System.Exception: late failure"),
            line("23:59:59.950", "   at Game.Main()"),
            line("00:00:00.100", "Exiting")
        )

        assertNotNull(SilentFailureEvidence.scanConsole(lines, lifetimeMs = 60 * 60_000L))
    }

    // ---------------------------------------------------------------- Monocle error log

    private fun at(date: String): Long =
        SimpleDateFormat("MM/dd/yyyy HH:mm:ss", Locale.US).parse(date)!!.time

    /** Real shape: newest first; the abort-time exception sits above the FMOD failure that caused it. */
    private val celesteErrorLog = """
        Celeste Error Log
        ==========================================

        Ver 1.4.0.0-fna [Everest: 6722-azure-667ad-stable]
        12/03/2026 20:23:24
        System.ComponentModel.Win32Exception (2): An error occurred trying to start process 'errorLog.txt'
           at Monocle.ErrorLog.orig_Open()


        Ver 1.4.0.0-fna [Everest: 6722-azure-667ad-stable]
        12/03/2026 20:23:24
        System.Exception: FMOD Failed: ERR_INTERNAL (An error occurred that wasn't supposed to.)
           at Celeste.Audio.CheckFmod(RESULT result) in Celeste.Mod.mm/Patches/Audio.cs:line 42
           at Celeste.Audio.Init() in Celeste.Mod.mm/Patches/Audio.cs:line 73


        12/03/2026 20:11:02
        System.DllNotFoundException: Unable to load shared library 'steam_api64'

           at Steamworks.SteamAPI.RestartAppIfNecessary(AppId_t unOwnAppID)
    """.trimIndent()

    @Test
    fun `monocle error log names the first failure of the session and lists the chain`() {
        val finding = SilentFailureEvidence.freshMonocleErrorLog(celesteErrorLog, at("12/03/2026 20:23:00"))

        assertNotNull(finding)
        assertEquals(SilentFailureEvidence.Reason.ERROR_LOG, finding!!.reason)
        assertTrue(finding.summary, finding.summary.startsWith("System.Exception: FMOD Failed: ERR_INTERNAL"))
        assertTrue(finding.excerpt.contains("Win32Exception"))
        assertTrue(finding.excerpt.contains("Celeste.Audio.Init()"))
    }

    @Test
    fun `monocle error log ignores entries from earlier sessions`() {
        val finding = SilentFailureEvidence.freshMonocleErrorLog(celesteErrorLog, at("12/03/2026 20:23:00"))!!

        assertFalse(finding.excerpt.contains("steam_api64"))
    }

    @Test
    fun `monocle error log with only old entries yields nothing`() {
        assertNull(SilentFailureEvidence.freshMonocleErrorLog(celesteErrorLog, at("12/03/2026 21:00:00")))
    }

    @Test
    fun `monocle error log with unreadable timestamps trusts its first entry`() {
        val finding = SilentFailureEvidence.freshMonocleErrorLog(
            "Celeste Error Log\n=========\n\nSteam not found!\n\n\nolder text\n",
            sinceMs = 0
        )

        assertEquals("Steam not found!", finding!!.summary)
    }

    @Test
    fun `monocle error log without a header or entries yields nothing`() {
        assertNull(SilentFailureEvidence.freshMonocleErrorLog("", 0))
        assertNull(SilentFailureEvidence.freshMonocleErrorLog("just some text", 0))
        assertNull(SilentFailureEvidence.freshMonocleErrorLog("Celeste Error Log\n==========\n\n", 0))
    }

    @Test
    fun `monocle error log with windows line endings is understood`() {
        val finding = SilentFailureEvidence.freshMonocleErrorLog(
            celesteErrorLog.replace("\n", "\r\n"),
            at("12/03/2026 20:23:00")
        )

        assertNotNull(finding)
        assertTrue(finding!!.summary.startsWith("System.Exception: FMOD Failed"))
    }

    @Test
    fun `entry without an exception line falls back to its first text line`() {
        val finding = SilentFailureEvidence.freshMonocleErrorLog(
            "Celeste Error Log\n=========\n\nVer 1.4\n12/03/2026 20:23:24\nSteam not found!\n",
            at("12/03/2026 20:20:00")
        )

        assertEquals("Steam not found!", finding!!.summary)
    }
}
