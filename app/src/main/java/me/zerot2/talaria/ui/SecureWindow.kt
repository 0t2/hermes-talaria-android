package me.zerot2.talaria.ui

import android.os.Build
import android.view.Window
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.editableText
import androidx.compose.ui.semantics.inputText
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import java.util.WeakHashMap

private val secureOwners = WeakHashMap<Window, Int>()

/** All changes run on the main thread. The last owner restores the original flag. */
internal fun protectWindow(window: Window): () -> Unit {
    val owners = secureOwners[window]
    if (owners == null && window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0) return {}
    secureOwners[window] = (owners ?: 0) + 1
    if (owners == null) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    return {
        val remaining = secureOwners.getValue(window) - 1
        if (remaining == 0) {
            secureOwners.remove(window)
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            secureOwners[window] = remaining
        }
    }
}

/** Apply the lock preference immediately to every activity that displays account data. */
@Composable
internal fun ProtectRecents(locked: Boolean) {
    val activity = LocalActivity.current ?: return
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        SideEffect { activity.setRecentsScreenshotEnabled(!locked) }
    } else if (locked) {
        SecureWindow()
    }
}

/**
 * While this is on screen the app's window cannot be captured: no screenshot, no screen
 * recording, and nothing of it in the picture of the app in Recents.
 *
 * A dialog or a sheet is a window of its own, which this does not reach: a form a key is typed
 * into is itself opened with [SECURE_DIALOG] or [SECURE_SHEET]. This covers what shows around it.
 */
@Composable
fun SecureWindow() {
    val window = LocalActivity.current?.window ?: return
    DisposableEffect(window) {
        onDispose(protectWindow(window))
    }
}

/** For a dialog a key, a token or a header's value is typed into: its window cannot be captured. */
val SECURE_DIALOG = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn)

/** The same for a bottom sheet. */
@OptIn(ExperimentalMaterial3Api::class)
val SECURE_SHEET = ModalBottomSheetProperties(securePolicy = SecureFlagPolicy.SecureOn)

/** Preserve editing actions and cursor offsets without exposing a password through node text. */
internal fun Modifier.maskedSemantics(length: () -> Int) = semantics {
    val mask = AnnotatedString("•".repeat(length()))
    editableText = mask
    inputText = mask
}
