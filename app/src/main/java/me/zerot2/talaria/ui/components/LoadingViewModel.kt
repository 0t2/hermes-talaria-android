package me.zerot2.talaria.ui.components

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.gateway.RpcException

/** Load and action state shared by dashboard management screens. */
abstract class LoadingViewModel : ViewModel() {
    /** False until the first read has finished, successfully or not. */
    var loaded by mutableStateOf(false)
        protected set

    /** The last read failed; what was read before is still shown. */
    var error by mutableStateOf<Throwable?>(null)
        protected set

    /** The last action (save, move, delete, ...) failed. */
    var actionError by mutableStateOf<Throwable?>(null)
        private set

    fun dismissActionError() {
        actionError = null
    }

    protected fun load(read: suspend () -> Unit) {
        viewModelScope.launch {
            error = try {
                read()
                null
            } catch (e: HermesException) {
                e
            }
            loaded = true
        }
    }

    /** Runs [action], then [after] whether it worked or not, so the screen shows the server's state. */
    protected fun act(after: () -> Unit, action: suspend () -> Unit) {
        actionError = null
        viewModelScope.launch {
            try {
                action()
            } catch (e: HermesException) {
                actionError = e
            } catch (e: RpcException) {
                actionError = e
            }
            after()
        }
    }
}
