package me.zerot2.talaria.ui.components

import android.content.ActivityNotFoundException
import android.content.Context
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import me.zerot2.talaria.R

/**
 * Opens a system picker. Some devices (Go, TV, managed) have the file picker removed or turned
 * off; then a toast says so instead of a crash.
 */
fun <I> ActivityResultLauncher<I>.launchSafely(input: I, context: Context) {
    try {
        launch(input)
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, R.string.picker_unavailable, Toast.LENGTH_LONG).show()
    }
}
