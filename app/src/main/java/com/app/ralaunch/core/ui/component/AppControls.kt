package com.app.ralaunch.core.ui.component

import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SliderColors
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.app.ralaunch.core.theme.AppTokens

/** Height of primary and secondary buttons (design.md §8.1/§8.2); also the 48 dp touch target. */
val AppButtonHeight = 48.dp

/**
 * Primary button colors (design.md §8.1). Disabled keeps the accent container and fades the whole
 * control to 38 % instead of switching to a grey fill (design.md §8 "desabilitado").
 */
@Composable
fun appPrimaryButtonColors(): ButtonColors {
    val colors = AppTokens.colors
    return ButtonDefaults.buttonColors(
        containerColor = colors.accentPrimary,
        contentColor = colors.accentOnPrimary,
        disabledContainerColor = colors.accentPrimary.copy(alpha = 0.38f),
        disabledContentColor = colors.accentOnPrimary.copy(alpha = 0.38f)
    )
}

/** Secondary button (design.md §8.2): 1 dp border.strong outline, text.primary content. */
@Composable
fun appSecondaryButtonColors(): ButtonColors {
    val colors = AppTokens.colors
    return ButtonDefaults.outlinedButtonColors(
        contentColor = colors.textPrimary,
        disabledContentColor = colors.textPrimary.copy(alpha = 0.38f)
    )
}

@Composable
fun appSecondaryButtonBorder(enabled: Boolean = true): BorderStroke {
    val colors = AppTokens.colors
    return BorderStroke(1.dp, if (enabled) colors.borderStrong else colors.borderStrong.copy(alpha = 0.38f))
}

/**
 * Slider colors: the inactive track uses border.strong so the whole control keeps ≥ 3:1
 * against every surface (WCAG 1.4.11), instead of the near-invisible sunken fill.
 */
@Composable
fun appSliderColors(): SliderColors {
    val colors = AppTokens.colors
    return SliderDefaults.colors(
        thumbColor = colors.accentPrimary,
        activeTrackColor = colors.accentPrimary,
        inactiveTrackColor = colors.borderStrong,
        activeTickColor = colors.accentOnPrimary,
        inactiveTickColor = colors.bgSurface,
        disabledThumbColor = colors.textPrimary.copy(alpha = 0.38f),
        disabledActiveTrackColor = colors.textPrimary.copy(alpha = 0.38f),
        disabledInactiveTrackColor = colors.borderStrong.copy(alpha = 0.38f)
    )
}

/**
 * Sets the dialog window's dim to the theme scrim (design.md §3 `scrim`: 40 % / 60 % / 70 %).
 * Call from inside a Dialog/AlertDialog content lambda.
 */
@Composable
fun DialogThemeScrim() {
    val colors = AppTokens.colors
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window ?: return
    SideEffect { window.setDimAmount(colors.scrim.alpha) }
}

/**
 * Page header (design.md §8.17): every top-level destination opens with its name in Title
 * (headlineSmall, condensed), text.primary, 24 dp from the zone's left edge and 16 dp from its top, no divider.
 * [contentPadding] lets a caller that already pads its zone keep the title on those same lines.
 */
@Composable
fun PageTitle(
    text: String,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 12.dp),
    trailing: (@Composable () -> Unit)? = null
) {
    Row(
        modifier = modifier.fillMaxWidth().padding(contentPadding),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.headlineSmall,
            color = AppTokens.colors.textPrimary,
            maxLines = 1,
            modifier = Modifier.weight(1f)
        )
        trailing?.invoke()
    }
}

/**
 * Error state (design.md §8.13): Section title in status.error, Body explanation in text.secondary
 * that says what happened and how to fix it, and a primary retry action.
 */
@Composable
fun ErrorState(
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    icon: ImageVector = Icons.Default.ErrorOutline
) {
    val colors = AppTokens.colors
    Column(
        modifier = modifier.padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(icon, contentDescription = null, tint = colors.statusError, modifier = Modifier.size(32.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = colors.statusError,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 420.dp)
        )
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textSecondary,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 420.dp)
        )
        if (actionLabel != null && onAction != null) {
            Button(
                onClick = onAction,
                colors = appPrimaryButtonColors(),
                modifier = Modifier.padding(top = 8.dp).heightIn(min = com.app.ralaunch.core.ui.component.AppButtonHeight)
            ) { Text(actionLabel) }
        }
    }
}
