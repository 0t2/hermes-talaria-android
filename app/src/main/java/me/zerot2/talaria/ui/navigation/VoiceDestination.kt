package me.zerot2.talaria.ui.navigation

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import me.zerot2.talaria.AppContainer
import me.zerot2.talaria.ui.CapabilitiesRoute
import me.zerot2.talaria.ui.VoiceRoute
import me.zerot2.talaria.ui.voice.VoiceHome

internal fun NavGraphBuilder.voiceDestination(
    navController: NavHostController,
    container: AppContainer,
) {
    composable<VoiceRoute> {
        DashboardContent(container) { dash ->
            VoiceHome(
                container, dash, rosterViewModel(dash),
                onClose = { navController.popBackStack() },
                onOpenSpeechSettings = { navController.navigate(CapabilitiesRoute(it.profile.ifEmpty { null }, tools = true)) },
            )
        }
    }
}
