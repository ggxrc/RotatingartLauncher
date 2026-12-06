package com.app.ralaunch.core.theme

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Static check (design.md intro): no literal colors outside the token definitions in core/theme.
 * Flags `Color(0x…)`, named Compose/Android color constants, `parseColor("#…")`, `0xAARRGGBB.toInt()`
 * and `Color.rgb/argb` with literal channels.
 */
class HardcodedColorScanTest {

    private val patterns = listOf(
        Regex("""Color\(0x[0-9A-Fa-f]+"""),
        Regex("""\bColor\.(White|Black|Red|Gray|Green|Yellow|Blue|Cyan|Magenta|LightGray|DarkGray)\b"""),
        Regex("""\bColor\.(WHITE|BLACK|RED|GRAY|GREEN|BLUE|YELLOW|CYAN|MAGENTA|LTGRAY|DKGRAY)\b"""),
        Regex("""parseColor\(\s*"#"""),
        Regex("""0x[0-9A-Fa-f]{8}L?\.toInt\(\)"""),
        Regex("""Color\.a?rgb\(([^()]*,\s*)?\d+\s*,\s*\d+\s*,\s*\d+\s*\)"""),
        Regex("""Color\(\s*red\s*=\s*\d"""),
        // Negative ARGB ints, e.g. -0x828283 (= 0xFF7D7D7D)
        Regex("""-0x[0-9A-Fa-f]{6,8}\b"""),
        // Any hex literal assigned to something named *color* (e.g. `color = -0x1` is white)
        Regex("""(?i)colou?r\w*\s*=\s*(if\s*\(.*\)\s*)?-?0x[0-9a-f]+"""),
    )

    /** Integer literals that are bit masks, not colors (file → reason). */
    private val allowList = mapOf(
        "core/extractor/BmpDecoder.kt" to "0xFF000000 is the opaque alpha mask when decoding BMP pixels",
        "core/extractor/PeReader.kt" to "0x80000000 is the PE resource-directory flag bit",
        // Loading screen over the game surface: it must stay black/white to
        // cover the black SDL surface, whatever the app theme is.
        "feature/game/ui/sdl2/EverestLoadingOverlay.kt" to "Black/White literals are intentional here, not theme colors",
    )

    @Test
    fun `no literal colors outside core theme`() {
        val root = File("src/main/java/com/app/ralaunch")
        assertTrue("source root not found: ${root.absolutePath}", root.isDirectory)
        val offenders = mutableListOf<String>()
        root.walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { file ->
            val rel = file.relativeTo(root).invariantSeparatorsPath
            if (rel.startsWith("core/theme/")) return@forEach
            file.readLines().forEachIndexed { i, line ->
                val code = line.substringBefore("//")
                patterns.forEach { p ->
                    if (p.containsMatchIn(code) && rel !in allowList) {
                        offenders += "$rel:${i + 1}: ${line.trim()}"
                    }
                }
            }
        }
        assertTrue("Literal colors found:\n" + offenders.joinToString("\n"), offenders.isEmpty())
    }
}
