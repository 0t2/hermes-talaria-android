package me.zerot2.talaria.ui.navigation

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.clickable
import androidx.compose.material3.IconButton
import androidx.compose.material3.Icon
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import me.zerot2.talaria.R
import me.zerot2.talaria.ui.components.AppBottomSheet

internal val LocalMenuWriter = compositionLocalOf<(HomeMenu) -> Unit> { {} }

private val destinations = HomeTab.entries - HomeTab.Settings

/** Use stable names, not translated labels or ordinals. New destinations default to visible. */
internal data class HomeMenu(
    val order: List<HomeTab> = destinations,
    val hidden: Set<HomeTab> = emptySet(),
) {
    fun move(tab: HomeTab, index: Int): HomeMenu {
        if (tab !in order || index !in order.indices) return this
        return copy(order = order.toMutableList().apply { remove(tab); add(index, tab) })
    }

    fun show(tab: HomeTab, visible: Boolean): HomeMenu =
        if (tab == HomeTab.Chats || tab !in order) this
        else copy(hidden = if (visible) hidden - tab else hidden + tab)

    fun overflow(current: HomeTab?) = order.filter { it in hidden && it != current }

    /** A null entry opens More. A deep link into a hidden tab keeps that tab until we leave it. */
    fun tabs(current: HomeTab?): List<HomeTab?> = buildList {
        addAll(order.filter { it !in hidden || it == current })
        if (overflow(current).isNotEmpty()) add(null)
        add(HomeTab.Settings)
    }

    fun encode() = order.joinToString(",") { if (it in hidden) "-" + it.name else it.name }

    companion object {
        fun read(saved: String?, boardTab: Boolean): HomeMenu {
            if (saved == null) return HomeMenu().show(HomeTab.Board, boardTab)
            val entries = saved.split(',').mapNotNull { name ->
                destinations.find { it.name == name.removePrefix("-") }?.let { it to name.startsWith("-") }
            }.distinctBy { it.first }
            val order = (entries.map { it.first } + destinations).distinct()
            val hidden = entries.filter { it.second }.map { it.first }.toSet() - HomeTab.Chats
            return HomeMenu(order, hidden)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MoreTabs(current: HomeTab?, onDismiss: () -> Unit, onSelect: (HomeTab) -> Unit) {
    val menu = LocalHomeMenu.current
    val tabs = menu.overflow(current)
    val update = LocalMenuWriter.current
    AppBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
            Text(stringResource(R.string.action_more), Modifier.padding(16.dp), style = MaterialTheme.typography.titleLarge)
            for (tab in tabs) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f).clickable { onDismiss(); onSelect(tab) }.padding(vertical = 16.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        HomeTabIcon(tab)
                        Text(stringResource(tab.label), Modifier.padding(start = 16.dp))
                    }
                    IconButton(onClick = {
                        update(menu.show(tab, true))
                        if (tabs.size == 1) onDismiss()
                    }) {
                        Icon(painterResource(R.drawable.ic_up), stringResource(R.string.menu_restore) + " · " + stringResource(tab.label))
                    }
                }
            }
        }
    }
}
