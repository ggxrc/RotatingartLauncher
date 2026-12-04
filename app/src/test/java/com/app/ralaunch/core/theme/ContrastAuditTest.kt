package com.app.ralaunch.core.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * WCAG 2.x contrast audit of every text/background and on-color pair in the three themes
 * (design.md §3, §9). Also sweeps custom accent seeds, because users can pick any theme color.
 * Writes a machine-readable report to build/reports/contrast/contrast-report.md.
 */
class ContrastAuditTest {

    private data class Row(val theme: String, val pair: String, val ratio: Double, val min: Double)

    private val themes = listOf(
        "Claro" to DesignTokens.Light,
        "Escuro" to DesignTokens.Dark,
        "AMOLED" to DesignTokens.Amoled,
    )

    private fun backgrounds(t: ColorTokens) = listOf(
        "bg.canvas" to t.bgCanvas,
        "bg.surface" to t.bgSurface,
        "bg.elevated" to t.bgElevated,
        "bg.sunken" to t.bgSunken,
    )

    private fun rowsFor(name: String, t: ColorTokens): List<Row> {
        val rows = mutableListOf<Row>()
        val foregrounds = listOf(
            Triple("text.primary", t.textPrimary, 4.5),
            Triple("text.secondary", t.textSecondary, 4.5),
            Triple("text.muted", t.textMuted, 4.5),
            Triple("accent.primary", t.accentPrimary, 4.5),
            Triple("status.success", t.statusSuccess, 4.5),
            Triple("status.warning", t.statusWarning, 4.5),
            Triple("status.error", t.statusError, 4.5),
            Triple("border.strong", t.borderStrong, 3.0),
        )
        for ((fgName, fg, min) in foregrounds) {
            for ((bgName, bg) in backgrounds(t)) {
                rows += Row(name, "$fgName / $bgName", Wcag.contrast(fg, bg), min)
            }
        }
        val onPairs = listOf(
            Triple("accent.onPrimary / accent.primary", t.accentOnPrimary, t.accentPrimary),
            Triple("accent.onContainer / accent.container", t.accentOnContainer, t.accentContainer),
            Triple("status.onSuccess / status.success", t.statusOnSuccess, t.statusSuccess),
            Triple("status.onWarning / status.warning", t.statusOnWarning, t.statusWarning),
            Triple("status.onError / status.error", t.statusOnError, t.statusError),
            Triple("status.onErrorContainer / status.errorContainer", t.statusOnErrorContainer, t.statusErrorContainer),
            Triple("text.primary / accent.container", t.textPrimary, t.accentContainer),
            Triple("text.primary / status.errorContainer", t.textPrimary, t.statusErrorContainer),
        )
        for ((pair, fg, bg) in onPairs) rows += Row(name, pair, Wcag.contrast(fg, bg), 4.5)
        return rows
    }

    @Test
    fun `amoled canvas is pure black and dark canvas is not`() {
        assertEquals(0xFF000000, DesignTokens.Amoled.bgCanvas)
        assertTrue(DesignTokens.Dark.bgCanvas != 0xFF000000)
        assertEquals(0xFF0A0A0C, DesignTokens.Amoled.bgSurface)
        assertEquals(0xFF121216, DesignTokens.Amoled.bgElevated)
        assertEquals(0xFFF7F8FA, DesignTokens.Light.bgCanvas)
        assertEquals(0xFF111318, DesignTokens.Light.textPrimary)
        assertEquals(0xFF111318, DesignTokens.Dark.bgCanvas)
    }

    @Test
    fun `all token pairs meet WCAG AA in all three themes`() {
        val rows = themes.flatMap { (n, t) -> rowsFor(n, t) }
        writeReport(rows)
        val failures = rows.filter { it.ratio < it.min }
        assertTrue(
            "Contrast failures:\n" + failures.joinToString("\n") {
                "${it.theme} ${it.pair} = ${"%.2f".format(it.ratio)} < ${it.min}"
            },
            failures.isEmpty()
        )
    }

    @Test
    fun `custom accent seeds keep AA contrast in every theme`() {
        val failures = mutableListOf<String>()
        for (hueStep in 0 until 24) {
            for (sat in listOf(0.35f, 0.7f, 1f)) {
                for (light in listOf(0.3f, 0.5f, 0.75f)) {
                    val seed = Wcag.hslToArgb(hueStep * 15f, sat, light).toInt()
                    for (variant in ThemeVariant.entries) {
                        val t = DesignTokens.palette(variant, seed)
                        for ((bgName, bg) in backgrounds(t)) {
                            val r = Wcag.contrast(t.accentPrimary, bg)
                            if (r < 4.5) failures += "seed=${"%08X".format(seed)} $variant accent/$bgName=${"%.2f".format(r)}"
                        }
                        val on = Wcag.contrast(t.accentOnPrimary, t.accentPrimary)
                        if (on < 4.5) failures += "seed=${"%08X".format(seed)} $variant onPrimary=${"%.2f".format(on)}"
                        val onC = Wcag.contrast(t.accentOnContainer, t.accentContainer)
                        if (onC < 4.5) failures += "seed=${"%08X".format(seed)} $variant onContainer=${"%.2f".format(onC)}"
                    }
                }
            }
        }
        assertTrue(failures.take(20).joinToString("\n"), failures.isEmpty())
    }

    @Test
    fun `legacy default seed maps to the default palette`() {
        for (v in ThemeVariant.entries) {
            assertEquals(DesignTokens.palette(v), DesignTokens.palette(v, DesignTokens.LEGACY_DEFAULT_SEED))
        }
    }

    private fun writeReport(rows: List<Row>) {
        val dir = File("build/reports/contrast").apply { mkdirs() }
        val sb = StringBuilder("# Contrast audit (WCAG 2.x)\n\n| Tema | Par | Razão | Mínimo | OK |\n|---|---|---|---|---|\n")
        rows.forEach {
            sb.append("| ${it.theme} | `${it.pair}` | ${"%.2f".format(it.ratio)} | ${it.min} | ${if (it.ratio >= it.min) "sim" else "**NÃO**"} |\n")
        }
        File(dir, "contrast-report.md").writeText(sb.toString())
    }
}
