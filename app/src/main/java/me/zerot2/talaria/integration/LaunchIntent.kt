package me.zerot2.talaria.integration

import android.content.ComponentName
import android.content.Context
import android.content.Intent

/** Only this private alias accepts routing metadata in addition to the public link. */
internal fun internalChatComponent(context: Context) =
    ComponentName(context.packageName, "me.zerot2.talaria.InternalChatLaunch")

internal fun parseLaunch(context: Context, intent: Intent): Launch? {
    if (intent.component != internalChatComponent(context)) {
        if (intent.action != Intent.ACTION_VIEW) return null
        return parseLaunch(intent.action, intent.dataString, emptyMap())
    }
    if (intent.getBooleanExtra(LaunchExtras.RUNNING, false)) {
        return Launch.Running(me.zerot2.talaria.notify.ReplyWatchService.currentReplies)
    }
    val extras = mapOf(
        LaunchExtras.CHAT to intent.getStringExtra(LaunchExtras.CHAT),
        LaunchExtras.TITLE to intent.getStringExtra(LaunchExtras.TITLE),
        LaunchExtras.PROFILE to intent.getStringExtra(LaunchExtras.PROFILE),
        LaunchExtras.INCOMING to intent.getStringExtra(LaunchExtras.INCOMING),
        LaunchExtras.DASHBOARD to intent.getStringExtra(LaunchExtras.DASHBOARD),
        LaunchExtras.REPORT to intent.getStringExtra(LaunchExtras.REPORT),
        LaunchExtras.SHORTCUT to intent.getStringExtra(LaunchExtras.SHORTCUT),
        LaunchExtras.PROGRESS to intent.getBooleanExtra(LaunchExtras.PROGRESS, false).toString(),
        LaunchExtras.REPLY to intent.getBooleanExtra(LaunchExtras.REPLY, false).toString(),
        LaunchExtras.ROOM to intent.getBooleanExtra(LaunchExtras.ROOM, false).toString(),
        LaunchExtras.PRIVATE_INBOX to intent.getBooleanExtra(LaunchExtras.PRIVATE_INBOX, false).toString(),
        LaunchExtras.NOTIFICATIONS to intent.getBooleanExtra(LaunchExtras.NOTIFICATIONS, false).toString(),
    )
    return parseLaunch(intent.action, intent.dataString, extras)
}
