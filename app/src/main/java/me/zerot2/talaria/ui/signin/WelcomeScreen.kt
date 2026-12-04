package me.zerot2.talaria.ui.signin

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import me.zerot2.talaria.Preferences
import me.zerot2.talaria.R
import me.zerot2.talaria.ui.components.BrandMark
import me.zerot2.talaria.ui.components.SettingsCard
import me.zerot2.talaria.ui.theme.AppearancePickerRow
import me.zerot2.talaria.ui.theme.AppearanceSample
import me.zerot2.talaria.ui.theme.LocalAppearance
import me.zerot2.talaria.ui.theme.Spacing
import me.zerot2.talaria.ui.theme.ThemePickerRow

/**
 * The first launch: what the app is, then how it looks. What the app can do is left for after
 * signing in, where it can be seen; the ways to connect are on the sign-in screen itself.
 */
private enum class WelcomePage { Intro, Look }

@Composable
internal fun WelcomeScreen(preferences: Preferences, onFinish: () -> Unit) {
    val pages = WelcomePage.entries
    val pager = rememberPagerState { pages.size }
    val scope = rememberCoroutineScope()
    val page = pager.settledPage
    val lastPage = page == pages.lastIndex

    BackHandler(enabled = pager.currentPage > 0) {
        scope.launch { pager.animateScrollToPage(pager.currentPage - 1) }
    }

    Scaffold { insets ->
        Column(
            modifier = Modifier.fillMaxSize().padding(insets),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            HorizontalPager(state = pager, modifier = Modifier.weight(1f).fillMaxWidth()) { index ->
                when (pages[index]) {
                    WelcomePage.Intro -> IntroPage()
                    WelcomePage.Look -> LookPage(preferences)
                }
            }
            Column(
                modifier = Modifier.widthIn(max = 480.dp).fillMaxWidth()
                    .padding(start = Spacing.extraLarge, end = Spacing.extraLarge, bottom = Spacing.extraLarge),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Spacing.large),
            ) {
                val progress = stringResource(R.string.welcome_progress, page + 1, pages.size)
                PageDots(
                    count = pages.size,
                    current = page,
                    modifier = Modifier.clearAndSetSemantics {
                        contentDescription = progress
                        liveRegion = LiveRegionMode.Polite
                    },
                )
                Button(
                    onClick = {
                        if (lastPage) onFinish() else scope.launch { pager.animateScrollToPage(page + 1) }
                    },
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    enabled = !pager.isScrollInProgress,
                ) {
                    Text(stringResource(if (lastPage) R.string.welcome_connect else R.string.welcome_start))
                }
            }
        }
    }
}

@Composable
private fun PageDots(count: Int, current: Int, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
        repeat(count) { index ->
            val on = index == current
            val width by animateDpAsState(if (on) 20.dp else 8.dp, label = "dot width")
            val color by animateColorAsState(
                if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                label = "dot colour",
            )
            Box(Modifier.size(width, 8.dp).background(color, CircleShape))
        }
    }
}

@Composable
private fun IntroPage() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            modifier = Modifier.widthIn(max = 480.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = Spacing.extraLarge, vertical = Spacing.large),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing.large),
        ) {
            BrandMark(96.dp)
            // The name, and the agent it is for: Hermes is named in words, its own mark is not borrowed.
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    stringResource(R.string.app_name),
                    modifier = Modifier.semantics { heading() },
                    style = MaterialTheme.typography.headlineLarge,
                )
                Text(
                    stringResource(R.string.brand_for_hermes),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                stringResource(R.string.welcome_intro_body),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** The look of the app, chosen before anything else is on screen; Settings has the same choices. */
@Composable
private fun LookPage(preferences: Preferences) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        // The card insets itself by Spacing.large; with Spacing.small here it lines up with the button below.
        Column(
            modifier = Modifier.widthIn(max = 480.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = Spacing.small, vertical = Spacing.large),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing.large),
        ) {
            Text(
                stringResource(R.string.welcome_look_title),
                modifier = Modifier.semantics { heading() },
                style = MaterialTheme.typography.headlineMedium,
                textAlign = TextAlign.Center,
            )
            // The whole screen takes on a choice at once; the sample shows it on a conversation.
            AppearanceSample(
                preferences.palette,
                LocalAppearance.current,
                Modifier.padding(horizontal = Spacing.large),
                compact = false,
            )
            SettingsCard {
                AppearancePickerRow(preferences)
                ThemePickerRow(preferences)
            }
            Text(
                stringResource(R.string.welcome_look_body),
                modifier = Modifier.padding(horizontal = Spacing.large),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}
