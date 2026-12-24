package me.zerot2.talaria.ui.components

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.runtime.remember
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.graphics.Color
import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Surface
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import me.zerot2.talaria.ui.theme.LocalAppearance
import me.zerot2.talaria.ui.theme.look
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import me.zerot2.talaria.R
import me.zerot2.talaria.ui.account.settingSearchTarget
import me.zerot2.talaria.ui.theme.Spacing

/** The heading of a group of settings. [caption] says how far the group's settings reach. */
@Composable
internal fun SettingsSection(title: String, caption: String? = null) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(start = Spacing.extraLarge, end = Spacing.extraLarge, top = Spacing.large, bottom = Spacing.small)
            .semantics(mergeDescendants = true) { heading() },
    ) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        if (caption != null) {
            Text(caption, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** A card of rows that belong together, a step lighter than the page. */
@Composable
internal fun SettingsCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val look = LocalAppearance.current.look
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.large),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = look?.stroke(MaterialTheme.colorScheme),
    ) {
        val hairline = MaterialTheme.colorScheme.outlineVariant
        if (look?.rowDividers != true) {
            Column(Modifier.padding(vertical = Spacing.extraSmall), content = content)
        } else {
            // A hairline between one row and the next, as a grouped list has. Where the rows are is
            // learnt from the column's own arrangement, so that no caller has to draw a line.
            val rows = remember { RowEdges() }
            // The lines begin where the rows' text does: past the icons, in a card whose rows have them.
            val iconRows = remember { mutableStateOf(false) }
            CompositionLocalProvider(LocalCardIcons provides iconRows) {
            Column(
                Modifier.padding(vertical = Spacing.extraSmall).drawWithContent {
                    drawContent()
                    val inset = (if (iconRows.value) Spacing.large + 40.dp + Spacing.large else Spacing.large).toPx()
                    val rtl = layoutDirection == LayoutDirection.Rtl
                    for (edge in rows.between) {
                        drawLine(
                            hairline, Offset(if (rtl) 0f else inset, edge.toFloat()), Offset(if (rtl) size.width - inset else size.width, edge.toFloat()),
                            strokeWidth = Dp.Hairline.toPx().coerceAtLeast(1f),
                        )
                    }
                },
                verticalArrangement = rows,
                content = content,
            )
            }
        }
    }
}

/** Set by a row that has an icon, for the card it lies in; null outside a card that draws lines between its rows. */
private val LocalCardIcons = compositionLocalOf<MutableState<Boolean>?> { null }

/** Rows from the top, one under another, and where each of them begins but the first: where a line between two rows goes. */
private class RowEdges : Arrangement.Vertical {
    var between: List<Int> = emptyList()
        private set

    override fun Density.arrange(totalSize: Int, sizes: IntArray, outPositions: IntArray) {
        var top = 0
        val edges = ArrayList<Int>()
        var above = false
        for (index in sizes.indices) {
            outPositions[index] = top
            // What takes no room has no line of its own, and nothing is drawn above the first row.
            if (sizes[index] > 0) {
                if (above) edges += top
                above = true
            }
            top += sizes[index]
        }
        between = edges
    }
}

/** A heading and the card of rows under it. */
@Composable
internal fun SettingsGroup(title: String, caption: String? = null, content: @Composable ColumnScope.() -> Unit) {
    SettingsSection(title, caption)
    SettingsCard(content = content)
}

/** A row's icon on a tinted tile, so that the icons of a list read as one set. */
@Composable
internal fun IconTile(@DrawableRes icon: Int, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(40.dp)
            .background(MaterialTheme.colorScheme.primaryContainer, MaterialTheme.shapes.small),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
    }
}

/** One setting or one link to a page of settings. [summary] is its present state where it has one, else what it is for. */
@Composable
internal fun SettingsRow(
    title: String,
    modifier: Modifier = Modifier,
    @DrawableRes icon: Int? = null,
    summary: String? = null,
    summaryMaxLines: Int = Int.MAX_VALUE,
    enabled: Boolean = true,
    trailing: (@Composable () -> Unit)? = null,
    // Last, so that a trailing lambda is what a tap does and never content drawn in the row.
    onClick: (() -> Unit)? = null,
) {
    val cardIcons = LocalCardIcons.current
    if (icon != null && cardIcons != null) SideEffect { cardIcons.value = true }
    val target = modifier.settingSearchTarget(title)
    AppListItem(
        modifier = if (onClick != null) target.clickable(enabled = enabled, role = Role.Button, onClick = onClick) else target,
        leadingContent = icon?.let { { IconTile(it) } },
        // A row that cannot be used now is drawn as M3 draws what is disabled.
        headlineContent = { Text(title, color = if (enabled) Color.Unspecified else MaterialTheme.colorScheme.onSurface.copy(alpha = .38f)) },
        supportingContent = summary?.let { { Text(it, maxLines = summaryMaxLines, overflow = TextOverflow.Ellipsis) } },
        trailingContent = trailing,
    )
}

/** A setting that is on or off. */
@Composable
internal fun SettingsSwitchRow(title: String, summary: String?, checked: Boolean, enabled: Boolean = true, onCheckedChange: (Boolean) -> Unit) {
    SettingsRow(
        title = title,
        modifier = Modifier.toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange),
        summary = summary,
        trailing = { Switch(checked = checked, onCheckedChange = null, enabled = enabled) },
    )
}

/**
 * A profile's model settings: the model its chats start with, where models come from, and the
 * helper models. The Settings tab shows them for the profile in use, a bot's page for the bot.
 */
@Composable
internal fun ModelRows(
    defaultModel: String,
    helperModels: String,
    onDefaultModel: () -> Unit,
    onProviders: () -> Unit,
    onHelperModels: () -> Unit,
    /** The providers set up, or null to describe the page instead. */
    providers: String? = null,
) {
    SettingsRow(stringResource(R.string.model_title_default), summary = defaultModel, onClick = onDefaultModel)
    SettingsRow(stringResource(R.string.providers_title), summary = providers ?: stringResource(R.string.providers_about), onClick = onProviders)
    SettingsRow(stringResource(R.string.aux_title), summary = helperModels, onClick = onHelperModels)
}
