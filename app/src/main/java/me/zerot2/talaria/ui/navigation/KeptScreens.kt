package me.zerot2.talaria.ui.navigation

import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import me.zerot2.talaria.auth.Dashboard

/**
 * Keeps a dashboard's list screens (chats, bots) while the user moves between tabs, so coming
 * back shows them as they were and refreshes them quietly. A tab's own state is still dropped
 * when it is left; only these view models stay.
 *
 * Kept per [Dashboard] object, not per id: signing in again or changing its headers makes a new
 * object, and what was kept for the old one is dropped with it ([keepOnly]). The view models'
 * connections and timers follow the screen's lifecycle, so a kept one does nothing off screen.
 */
internal class KeptScreens : ViewModel() {
    private val stores = HashMap<Dashboard, ViewModelStore>()

    fun owner(dash: Dashboard): ViewModelStoreOwner {
        val store = stores.getOrPut(dash) { ViewModelStore() }
        return object : ViewModelStoreOwner {
            override val viewModelStore = store
        }
    }

    /** Drops what was kept for dashboards that are gone or were replaced. Call on the main thread. */
    fun keepOnly(current: Collection<Dashboard>) {
        val now = current.toSet()
        val gone = stores.keys.filter { it !in now }
        for (dash in gone) stores.remove(dash)?.clear()
    }

    override fun onCleared() {
        for (store in stores.values) store.clear()
        stores.clear()
    }
}

/** The activity's [KeptScreens]: it outlives tabs and a rotation, and ends with the app's window. */
@Composable
internal fun keptScreens(): KeptScreens {
    val activity = LocalActivity.current as ComponentActivity
    return viewModel(viewModelStoreOwner = activity)
}

/** Where [dash]'s list screens keep their view models across tab switches. */
@Composable
internal fun keptOwner(dash: Dashboard): ViewModelStoreOwner {
    val kept = keptScreens()
    return remember(kept, dash) { kept.owner(dash) }
}
