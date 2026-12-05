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
