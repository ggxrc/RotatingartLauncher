package com.app.ralaunch.feature.game.ui.sdl2

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.app.ralaunch.R

/**
 * Exact mod-loading progress written by EverestPatch to
 * `.ral-everest-loading.json` in the game directory while Everest loads mods.
 */
data class EverestLoadingStatus(
    val current: Int,
    val total: Int,
    val mod: String,
    val done: Boolean
) {
    val fraction: Float?
        get() = if (total > 0) (current.toFloat() / total).coerceIn(0f, 1f) else null

    val isComplete: Boolean
        get() = done || (total > 0 && current >= total)

    companion object {
        const val STATUS_FILE_NAME = ".ral-everest-loading.json"

        // Hand-parsed on purpose: the patch writes one flat JSON object and
        // this stays unit-testable without the Android org.json stub.
        fun parse(text: String): EverestLoadingStatus? {
            if (!text.contains("\"current\"")) return null
            fun intField(name: String): Int =
                Regex("\"$name\"\\s*:\\s*(-?\\d+)").find(text)
                    ?.groupValues?.get(1)?.toIntOrNull()?.coerceAtLeast(0) ?: 0
            val mod = Regex("\"mod\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").find(text)
                ?.groupValues?.get(1)
                ?.replace("\\\"", "\"")
                ?.replace("\\\\", "\\")
                .orEmpty()
            return EverestLoadingStatus(
                current = intField("current"),
                total = intField("total"),
                mod = mod,
                done = Regex("\"done\"\\s*:\\s*true").containsMatchIn(text)
            )
        }

        /**
         * Heuristic completion evidence from log.txt text appended since
         * the overlay mounted (never the previous session's tail). This is
         * only one dismissal layer; the patch done signal and the stall
         * timeout do not depend on these phrases existing.
         */
        fun logIndicatesLoaded(appendedLogText: String): Boolean {
            val text = appendedLogText.lowercase()
            return LOG_LOADED_MARKERS.any { it in text }
        }

        private val LOG_LOADED_MARKERS = listOf(
            "mods loaded",
            "finished loading",
            "loading finished",
            "loading complete",
            "loading completed",
            "boot complete",
            "everest booted"
        )
    }
}

/**
 * Layered dismissal policy for the Everest loading overlay. The overlay
 * must never trap the game: it goes away on the patch completion signal,
 * on log evidence, after a short stall once progress was seen, after a
 * longer wait when no progress ever arrived, or at an absolute cap —
 * whichever comes first. current >= total alone is not trusted, because
 * the discovered total can count mods that never load.
 */
object EverestOverlayPolicy {
    const val STALL_AFTER_PROGRESS_MS = 30_000L
    const val NO_PROGRESS_MS = 60_000L
    const val MAX_MS = 600_000L

    fun shouldDismiss(
        status: EverestLoadingStatus?,
        logLoaded: Boolean,
        startedAtMs: Long,
        lastProgressChangeAtMs: Long,
        nowMs: Long
    ): Boolean {
        if (status?.done == true || logLoaded) return true
        if (nowMs - startedAtMs > MAX_MS) return true
        val sawProgress = (status?.current ?: 0) > 0
        return if (sawProgress) {
            nowMs - lastProgressChangeAtMs > STALL_AFTER_PROGRESS_MS
        } else {
            nowMs - startedAtMs > NO_PROGRESS_MS
        }
    }
}

/**
 * Native loading screen covering the black SDL surface while Everest loads
 * mods. Shows the exact current/total from the patch when available and
 * degrades to an indeterminate bar plus the last Everest log line otherwise.
 */
@Composable
fun EverestLoadingOverlay(status: EverestLoadingStatus?, fallbackLine: String?) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 520.dp)
                .fillMaxWidth()
                .padding(horizontal = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = stringResource(R.string.olympus_loading_mods),
                style = MaterialTheme.typography.titleLarge,
                color = Color.White,
                textAlign = TextAlign.Center
            )
            val fraction = status?.fraction
            if (fraction != null) {
                LinearProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            val detail = when {
                status != null && status.total > 0 && status.mod.isNotBlank() ->
                    stringResource(
                        R.string.olympus_loading_progress,
                        status.current,
                        status.total,
                        status.mod
                    )
                status != null && status.total > 0 -> "${status.current}/${status.total}"
                status != null && status.mod.isNotBlank() -> status.mod
                else -> fallbackLine.orEmpty()
            }
            if (detail.isNotBlank()) {
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White.copy(alpha = 0.8f),
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
