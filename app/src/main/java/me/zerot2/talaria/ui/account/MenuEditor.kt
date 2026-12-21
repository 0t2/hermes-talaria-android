package me.zerot2.talaria.ui.account

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import me.zerot2.talaria.R
import me.zerot2.talaria.ui.navigation.HomeMenu
import me.zerot2.talaria.ui.navigation.HomeTab
import kotlin.math.abs

@Composable
internal fun MenuEditor(menu: HomeMenu, update: (HomeMenu) -> Unit) {
    val centers = remember { mutableMapOf<HomeTab, Float>() }
    var target by remember(menu) { mutableStateOf<HomeTab?>(null) }
    Text(stringResource(R.string.menu_hint), Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
    for ((index, tab) in menu.order.withIndex()) key(tab) {
        val name = stringResource(tab.label)
        Row(
            Modifier.fillMaxWidth().onGloballyPositioned { centers[tab] = it.positionInRoot().y + it.size.height / 2f }
                .background(if (target == tab) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                .padding(end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(48.dp).pointerInput(menu) {
                var y = 0f
                detectDragGesturesAfterLongPress(
                    onDragStart = { y = centers.getValue(tab); target = tab },
                    onDragCancel = { target = null },
                    onDragEnd = {
                        target?.let { update(menu.move(tab, menu.order.indexOf(it))) }
                        target = null
                    },
                ) { change, delta ->
                    change.consume()
                    y += delta.y
                    target = centers.minByOrNull { abs(it.value - y) }?.key
                }
            }, contentAlignment = Alignment.Center) {
                Text("⠿", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(name, Modifier.weight(1f))
            for (step in listOf(-1, 1)) {
                val action = stringResource(if (step < 0) R.string.menu_up else R.string.menu_down)
                IconButton(enabled = index + step in menu.order.indices, onClick = { update(menu.move(tab, index + step)) }) {
                    Icon(painterResource(R.drawable.ic_up), "$action · $name", Modifier.size(18.dp).rotate(if (step < 0) 0f else 180f))
                }
            }
            if (tab == HomeTab.Chats) {
                Text(stringResource(R.string.menu_always), Modifier.widthIn(max = 64.dp), style = MaterialTheme.typography.labelSmall)
            } else {
                Switch(tab !in menu.hidden, { update(menu.show(tab, it)) }, Modifier.semantics { contentDescription = name })
            }
        }
    }
    Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.tab_settings), Modifier.weight(1f))
        Text(stringResource(R.string.menu_last), Modifier.widthIn(max = 110.dp), style = MaterialTheme.typography.labelSmall)
    }
    TextButton(onClick = { update(HomeMenu()) }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.menu_reset)) }
}
