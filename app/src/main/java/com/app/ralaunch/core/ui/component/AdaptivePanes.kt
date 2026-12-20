package com.app.ralaunch.core.ui.component

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.app.ralaunch.R
import com.app.ralaunch.core.theme.AppTokens

/** One pane at a time on phones, side by side when there is room for both. */
@Composable
fun AdaptiveListDetail(
    detailAvailable: Boolean,
    modifier: Modifier = Modifier,
    listWidth: Dp? = null,
    listFraction: Float = 0.6f,
    initiallyOpen: Boolean = false,
    onCloseDetail: () -> Unit = {},
    list: @Composable (Modifier, () -> Unit) -> Unit,
    detail: @Composable (Modifier) -> Unit
) {
    var detailOpen by rememberSaveable { mutableStateOf(initiallyOpen) }
    val stateHolder = rememberSaveableStateHolder()
    BoxWithConstraints(modifier.fillMaxSize()) {
        val compact = maxWidth < 600.dp
        val showDetail = detailOpen && detailAvailable
        val closeDetail = {
            detailOpen = false
            onCloseDetail()
        }
        BackHandler(enabled = compact && showDetail, onBack = closeDetail)
        Row(Modifier.fillMaxSize()) {
            if (!compact || !showDetail) {
                val paneModifier = when {
                    compact -> Modifier.weight(1f)
                    listWidth != null -> Modifier.width(listWidth)
                    else -> Modifier.weight(listFraction)
                }
                stateHolder.SaveableStateProvider("list") {
                    list(paneModifier.fillMaxHeight()) { detailOpen = true }
                }
            }
            if (!compact) {
                VerticalDivider(color = AppTokens.colors.borderSubtle)
            }
            if (!compact || showDetail) {
                Column(Modifier.weight(if (compact) 1f else 1f - listFraction).fillMaxHeight()) {
                    if (compact) {
                        TextButton(onClick = closeDetail, modifier = Modifier.padding(start = 8.dp).heightIn(min = 48.dp)) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.back))
                        }
                    }
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        stateHolder.SaveableStateProvider("detail") {
                            detail(Modifier.fillMaxSize())
                        }
                    }
                }
            }
        }
    }
}

/** Two bounded panels, stacked vertically when the available width is narrow. */
@Composable
fun AdaptiveSplit(
    modifier: Modifier = Modifier,
    firstFraction: Float = 0.5f,
    compactFirstFraction: Float = firstFraction,
    gap: Dp = 12.dp,
    first: @Composable (Modifier, Boolean) -> Unit,
    second: @Composable (Modifier, Boolean) -> Unit
) {
    BoxWithConstraints(modifier) {
        val compact = maxWidth < 600.dp
        if (compact) {
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(gap)) {
                first(Modifier.weight(compactFirstFraction).fillMaxWidth(), true)
                second(Modifier.weight(1f - compactFirstFraction).fillMaxWidth(), true)
            }
        } else {
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                first(Modifier.weight(firstFraction).fillMaxHeight(), false)
                second(Modifier.weight(1f - firstFraction).fillMaxHeight(), false)
            }
        }
    }
}
