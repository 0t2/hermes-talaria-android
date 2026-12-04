package me.zerot2.talaria.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import me.zerot2.talaria.R
import me.zerot2.talaria.ui.errorText
import me.zerot2.talaria.ui.theme.Spacing

/** A refreshable list body: loading, error with retry, empty text, or [rows]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LoadingList(
    model: LoadingViewModel,
    empty: Boolean,
    emptyText: String,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    /** Drawn above [emptyText]; not above an error. */
    @DrawableRes emptyIcon: Int? = null,
    rows: LazyListScope.() -> Unit,
) {
    PullToRefreshBox(isRefreshing = false, onRefresh = onRefresh, modifier = modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 88.dp)) {
            when {
                !model.loaded -> item { SkeletonRows(Modifier.fillParentMaxSize(), leading = 40.dp) }
                empty -> item {
                    EmptyState(
                        text = model.error?.let { errorText(it) } ?: emptyText,
                        modifier = Modifier.fillParentMaxSize(),
                        icon = emptyIcon.takeIf { model.error == null },
                        action = if (model.error != null) {
                            { Button(onClick = onRefresh) { Text(stringResource(R.string.action_retry)) } }
                        } else {
                            null
                        },
                    )
                }
                else -> rows()
            }
        }
    }
    model.actionError?.let { error ->
        AlertDialog(
            onDismissRequest = model::dismissActionError,
            text = { Text(errorText(error)) },
            confirmButton = { TextButton(onClick = model::dismissActionError) { Text(stringResource(R.string.action_ok)) } },
        )
    }
}
