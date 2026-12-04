package me.zerot2.talaria.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetDefaults
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.contentColorFor
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout

/**
 * The app's modal bottom sheet. Use it instead of Material's `ModalBottomSheet`. It is as tall
 * wherever it is, and at its tallest it stops below the status bar.
 *
 * Material 3 1.5.0 pads a sheet's content by as much of the status bar as the sheet has moved
 * under. A sheet about as tall as the screen therefore grows while it is flung or dragged up, and
 * its anchors change during the gesture. `AnchoredDraggableState` then keeps reporting a running
 * animation, the sheet takes every touch as the start of a drag, and nothing in it can be tapped
 * until Back is pressed. Here the content is never padded at the top. It is kept short enough to
 * leave the status bar clear instead.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AppBottomSheet(
    onDismissRequest: () -> Unit,
    sheetState: SheetState = rememberBottomSheetState(SheetValue.Hidden),
    containerColor: Color = BottomSheetDefaults.ContainerColor,
    contentColor: Color = contentColorFor(containerColor),
    properties: ModalBottomSheetProperties = ModalBottomSheetDefaults.properties,
    content: @Composable ColumnScope.() -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = sheetState,
        containerColor = containerColor,
        contentColor = contentColor,
        contentWindowInsets = { WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom) },
        properties = properties,
    ) {
        val insets = WindowInsets.safeDrawing
        Column(
            Modifier.layout { measurable, constraints ->
                val height = if (constraints.hasBoundedHeight) (constraints.maxHeight - insets.getTop(this)).coerceAtLeast(constraints.minHeight) else constraints.maxHeight
                val placeable = measurable.measure(constraints.copy(maxHeight = height))
                layout(placeable.width, placeable.height) { placeable.place(0, 0) }
            },
            content = content,
        )
    }
}
