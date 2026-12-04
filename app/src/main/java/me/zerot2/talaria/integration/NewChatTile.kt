package me.zerot2.talaria.integration

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.TileService
import androidx.core.net.toUri
import me.zerot2.talaria.MainActivity

/**
 * "New chat" in Quick Settings: a tap opens the app on a new chat. The tile shows no state and
 * nothing of any chat, so it is the same on a locked phone, where the tap first asks to unlock.
 */
class NewChatTile : TileService() {
    override fun onClick() {
        if (isLocked) unlockAndRun(::open) else open()
    }

    private fun open() {
        val intent = Intent(Intent.ACTION_VIEW, "$LINK_SCHEME://new".toUri(), this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        } else {
            @Suppress("DEPRECATION", "StartActivityAndCollapseDeprecated")
            startActivityAndCollapse(intent)
        }
    }
}
