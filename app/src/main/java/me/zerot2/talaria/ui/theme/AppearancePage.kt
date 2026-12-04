package me.zerot2.talaria.ui.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.delay
import me.zerot2.talaria.Preferences
import me.zerot2.talaria.R
import me.zerot2.talaria.ui.components.BackBar

/** Keeps the night switch in step with the clock while the app is on screen. */
@Composable
internal fun FollowClock(preferences: Preferences) {
    LifecycleResumeEffect(preferences) {
        preferences.followClock()
        onPauseOrDispose {}
    }
    LaunchedEffect(preferences) {
        while (true) {
            delay(60_000)
            preferences.followClock()
        }
    }
}

/**
 * The choice of an appearance, on a page of its own: a tap on one shows it in the sample at the
 * top, and nothing changes until it is applied.
 *
 * @param night chooses the appearance used at night in place of the one for the day
 */
@Composable
internal fun AppearancePage(preferences: Preferences, night: Boolean, onBack: () -> Unit) {
    val context = LocalContext.current
    val chosen = if (night) preferences.nightAppearance else preferences.appearance
    var previewed by rememberSaveable { mutableStateOf(chosen) }
    val candidate = previewed.takeIf { it in AppAppearance.offered } ?: chosen
    Scaffold(
        topBar = { BackBar(stringResource(if (night) R.string.appearance_night else R.string.appearance_title), onBack) },
        bottomBar = {
            Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                Row(
                    Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = Spacing.large, vertical = Spacing.medium),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.medium), verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(candidate.label), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    Button(
                        onClick = {
                            if (night) preferences.selectNightAppearance(context, candidate) else preferences.selectAppearance(context, candidate)
                            onBack()
                        },
                        enabled = candidate != chosen,
                    ) { Text(stringResource(R.string.appearance_apply)) }
                }
            }
        },
    ) { innerPadding ->
        BoxWithConstraints(Modifier.padding(innerPadding).fillMaxSize().padding(horizontal = Spacing.large)) {
            val previewHeight = maxHeight * 0.6f
            val compactPreview = previewHeight < 200.dp * LocalDensity.current.fontScale
            Column(Modifier.fillMaxSize().padding(top = Spacing.large), verticalArrangement = Arrangement.spacedBy(Spacing.large)) {
                AppearanceSample(preferences.palette, candidate, Modifier.heightIn(max = previewHeight), compactPreview)
                AppearanceOptions(
                    candidate,
                    preferences.palette,
                    Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = Spacing.large),
                ) { previewed = it }
            }
        }
    }
}

/** A corner of a conversation as [appearance] would draw it: the search field, a reply and a message of the user's. Not read out: it says nothing. */
@Composable
internal fun AppearanceSample(palette: AppPalette, appearance: AppAppearance, modifier: Modifier, compact: Boolean) {
    val frame = RoundedCornerShape(20.dp)
    val edge = MaterialTheme.colorScheme.outlineVariant
    AppearanceTheme(palette, appearance) {
        val colors = MaterialTheme.colorScheme
        val look = appearance.look
        val classic = appearance == AppAppearance.Classic
        Box(
            modifier.fillMaxWidth().clip(frame).border(1.dp, edge, frame).background(colors.background)
                .clearAndSetSemantics {},
        ) {
            val spacing = if (compact) Spacing.small else Spacing.medium
            Column(
                Modifier.padding(horizontal = Spacing.large, vertical = if (compact) Spacing.small else Spacing.large),
                verticalArrangement = Arrangement.spacedBy(spacing),
            ) {
                if (!compact) {
                    val field = look?.field ?: CircleShape
                    val filled = look?.filledField == true
                    val fieldColor = when {
                        classic -> ClassicFinish.controlFill
                        filled -> colors.surfaceContainerHighest
                        else -> colors.surfaceContainerLow
                    }
                    val fieldBorder = when {
                        classic -> BorderStroke(0.5.dp, ClassicFinish.hairline)
                        filled -> null
                        else -> look?.stroke(colors) ?: BorderStroke(1.dp, colors.outlineVariant)
                    }
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 40.dp)
                            .background(fieldColor, field)
                            .then(fieldBorder?.let { Modifier.border(it, field) } ?: Modifier)
                            .padding(horizontal = Spacing.medium),
                        horizontalArrangement = Arrangement.spacedBy(Spacing.small), verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(painterResource(R.drawable.ic_search), null, Modifier.size(18.dp), tint = colors.onSurfaceVariant)
                        Text(stringResource(R.string.search_hint), color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                // Match the conversation surface used by this appearance.
                val incoming = look?.incoming ?: RoundedCornerShape(6.dp, 18.dp, 18.dp, 18.dp)
                Text(
                    text = stringResource(R.string.appearance_sample_reply),
                    modifier = Modifier.widthIn(max = 240.dp).then(
                        if (appearance.hasPlainReplies) {
                            Modifier
                        } else {
                            Modifier
                                .background(colors.surfaceContainerHigh, incoming)
                                .then(look?.stroke(colors)?.let { Modifier.border(it, incoming) } ?: Modifier)
                                .padding(horizontal = Spacing.medium, vertical = Spacing.small)
                        },
                    ),
                    color = colors.onSurface,
                    style = MaterialTheme.typography.bodyLarge,
                )
                val outgoing = if (classic) ClassicFinish.userBubbleShape else appearance.outgoingShape
                Text(
                    text = stringResource(R.string.appearance_sample_message),
                    modifier = Modifier.align(Alignment.End).widthIn(max = 240.dp)
                        .background(if (classic) ClassicFinish.userFill else colors.secondaryContainer, outgoing)
                        .then(look?.stroke(colors)?.let { Modifier.border(it, outgoing) } ?: Modifier)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    color = if (classic) colors.onSurface else colors.onSecondaryContainer,
                    style = MaterialTheme.typography.bodyLarge,
                )
                if (!compact) {
                    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.small), verticalAlignment = Alignment.CenterVertically) {
                        Spacer(Modifier.size(28.dp, 10.dp).background(colors.primary, CircleShape))
                        Spacer(Modifier.size(28.dp, 10.dp).background(colors.secondaryContainer, CircleShape))
                        Spacer(Modifier.size(28.dp, 10.dp).background(colors.tertiary, CircleShape))
                        Spacer(Modifier.size(28.dp, 10.dp).background(colors.surfaceContainerLow, CircleShape).border(1.dp, colors.outlineVariant, CircleShape))
                    }
                }
            }
        }
    }
}
