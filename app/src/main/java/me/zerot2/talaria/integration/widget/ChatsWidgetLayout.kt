package me.zerot2.talaria.integration.widget

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.glance.ColorFilter
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.material3.ColorProviders
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import me.zerot2.talaria.MainActivity
import me.zerot2.talaria.R
import me.zerot2.talaria.integration.ChatShortcuts
import me.zerot2.talaria.integration.LINK_SCHEME
import me.zerot2.talaria.ui.theme.AppPalette
import me.zerot2.talaria.ui.theme.AppAppearance
import me.zerot2.talaria.ui.theme.resolvedColors
import me.zerot2.talaria.ui.theme.Spacing

@Composable
internal fun WidgetTheme(palette: AppPalette, appearance: AppAppearance = AppAppearance.Classic, content: @Composable () -> Unit) {
    if (appearance == AppAppearance.Classic && palette.usesSystemColors(appearance)) {
        GlanceTheme(content = content)
    } else {
        val context = LocalContext.current
        val colors = ColorProviders(palette.widgetColors(context, appearance, false), palette.widgetColors(context, appearance, true))
        GlanceTheme(colors = colors, content = content)
    }
}

/**
 * Glance derives a widget's background from `secondaryContainer`. Every appearance keeps that
 * colour for what is selected or for the user's own messages, so the widget is given a card's
 * colour instead.
 */
private fun AppPalette.widgetColors(context: Context, appearance: AppAppearance, dark: Boolean) = resolvedColors(context, appearance, dark).let { colors ->
    colors.copy(secondaryContainer = colors.surfaceContainerLow, onSecondaryContainer = colors.onSurface)
}

@Composable
internal fun Widget(context: Context, content: WidgetContent) {
    val newChat = Intent(Intent.ACTION_VIEW, "$LINK_SCHEME://new".toUri(), context, MainActivity::class.java)
    val frame = GlanceModifier.fillMaxSize().appWidgetBackground().background(GlanceTheme.colors.widgetBackground).cornerRadius(24.dp)
    when (content) {
        WidgetContent.OpenApp -> Box(
            modifier = frame.padding(Spacing.medium).clickable(actionStartActivity(Intent(context, MainActivity::class.java).setAction(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER))),
            contentAlignment = Alignment.Center,
        ) {
            Text(context.getString(R.string.widget_open_app), style = TextStyle(color = GlanceTheme.colors.onSurface, fontSize = 15.sp, fontWeight = FontWeight.Medium))
        }
        is WidgetContent.Chats -> if (LocalSize.current.height < 120.dp) {
            // One line: the button, and the most recent chat beside it.
            Row(frame.padding(Spacing.small), verticalAlignment = Alignment.CenterVertically) {
                val latest = content.rows.firstOrNull()
                NewChatButton(context, newChat, withWords = latest == null)
                if (latest != null) {
                    Spacer(GlanceModifier.width(Spacing.small))
                    ChatLine(context, content.scope, latest, GlanceModifier.defaultWeight())
                }
            }
        } else {
            Column(frame.padding(Spacing.medium)) {
                Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = context.getString(R.string.app_name),
                        modifier = GlanceModifier.defaultWeight(),
                        style = TextStyle(color = GlanceTheme.colors.onSurface, fontSize = 16.sp, fontWeight = FontWeight.Bold),
                    )
                    NewChatButton(context, newChat, withWords = true)
                }
                Spacer(GlanceModifier.height(Spacing.small))
                LazyColumn(GlanceModifier.fillMaxWidth().defaultWeight()) {
                    items(content.rows, itemId = { it.id.hashCode().toLong() }) { row -> ChatLine(context, content.scope, row, GlanceModifier.fillMaxWidth()) }
                }
            }
        }
    }
}

@Composable
private fun NewChatButton(context: Context, intent: Intent, withWords: Boolean) {
    Row(
        modifier = GlanceModifier.background(GlanceTheme.colors.primaryContainer).cornerRadius(20.dp).padding(horizontal = Spacing.medium, vertical = Spacing.small).clickable(actionStartActivity(intent)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(
            provider = ImageProvider(R.drawable.ic_add),
            contentDescription = context.getString(R.string.chat_new),
            modifier = GlanceModifier.size(20.dp),
            colorFilter = ColorFilter.tint(GlanceTheme.colors.onPrimaryContainer),
        )
        if (withWords) {
            Spacer(GlanceModifier.width(6.dp))
            Text(context.getString(R.string.chat_new), style = TextStyle(color = GlanceTheme.colors.onPrimaryContainer, fontSize = 14.sp, fontWeight = FontWeight.Medium), maxLines = 1)
        }
    }
}

@Composable
private fun ChatLine(context: Context, scope: String, row: WidgetRow, modifier: GlanceModifier) {
    Row(
        modifier = modifier.padding(vertical = Spacing.small, horizontal = Spacing.extraSmall).clickable(actionStartActivity(ChatShortcuts.chatIntent(context, scope, row.id, row.label))),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(row.label, modifier = GlanceModifier.defaultWeight(), style = TextStyle(color = GlanceTheme.colors.onSurface, fontSize = 14.sp), maxLines = 1)
        if (row.time.isNotEmpty()) {
            Spacer(GlanceModifier.width(Spacing.small))
            Text(row.time, style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 12.sp), maxLines = 1)
        }
    }
}
