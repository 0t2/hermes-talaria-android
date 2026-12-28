package me.zerot2.talaria.integration.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.os.Build
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.glance.GlanceId
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import java.time.ZoneId
import java.security.MessageDigest
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import me.zerot2.talaria.AppContainer
import me.zerot2.talaria.R
import me.zerot2.talaria.TalariaApplication
import me.zerot2.talaria.integration.RecentChats
import me.zerot2.talaria.ui.theme.AppPalette

/**
 * "Talaria chats" on the home screen: a New chat button and the most recent chats, by title.
 *
 * It is drawn from the chat list kept on the phone and never asks the server anything. It has no
 * timer of its own: it is drawn again when the app or the background check has read the list,
 * and when somebody signs in or out.
 */
class ChatsWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Responsive(setOf(SMALL, LARGE))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val container = (context.applicationContext as TalariaApplication).container
        // Declared for the home screen only; a device that puts it on the lock screen all the same gets no titles.
        val options = AppWidgetManager.getInstance(context).getAppWidgetOptions(GlanceAppWidgetManager(context).getAppWidgetId(id))
        val onLockScreen = options.getInt(AppWidgetManager.OPTION_APPWIDGET_HOST_CATEGORY, -1) == AppWidgetProviderInfo.WIDGET_CATEGORY_KEYGUARD
        val first = load(container, onLockScreen)
        provideContent {
            // Read again whenever the app says the list changed: a widget being shown keeps this composition.
            val version by changes.collectAsState()
            val content by produceState(first, version) { value = load(container, onLockScreen) }
            WidgetTheme(container.preferences.palette, container.preferences.also { it.followClock() }.shownAppearance) { Widget(context, content) }
        }
    }

    // What the widget picker shows: the layout, with no chat of anybody's in it.
    override suspend fun providePreview(context: Context, widgetCategory: Int) {
        val sample = WidgetContent.Chats(
            listOf(R.string.widget_sample_one, R.string.widget_sample_two, R.string.widget_sample_three).mapIndexed { index, title ->
                WidgetRow("sample$index", context.getString(title), "")
            },
        )
        provideContent { WidgetTheme(AppPalette.Default) { Widget(context, sample) } }
    }

    private suspend fun load(container: AppContainer, onLockScreen: Boolean): WidgetContent {
        val dashboard = container.signedIn() ?: return WidgetContent.OpenApp
        val scope = dashboard.session.dataScope
        val chats = RecentChats.read(dashboard.cache, scope)
        if (container.active !== dashboard || dashboard.session.dataScope != scope) return WidgetContent.OpenApp
        return widgetContent(chats, container.preferences.titlesOutside && !onLockScreen,
            System.currentTimeMillis(), ZoneId.systemDefault(), Locale.getDefault(), scope)
    }

    companion object {
        private val SMALL = DpSize(110.dp, 48.dp)
        private val LARGE = DpSize(180.dp, 140.dp)
        private val changes = MutableStateFlow(0)

        /**
         * Gives the widget picker a picture of each widget (Android 15 and later; before that it
         * shows the app's icon). Android allows this only a few times an hour, and the picture
         * changes only with the app or its language: done once for each.
         */
        fun publishPreview(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) return
            val app = context.applicationContext as? TalariaApplication ?: return
            val stored = app.getSharedPreferences("widget", Context.MODE_PRIVATE)
            // Local builds often share a version code while changing the widget layout or palette.
            val installed = app.packageManager.getPackageInfo(app.packageName, 0).lastUpdateTime
            val made = "$installed:${Locale.getDefault().toLanguageTag()}"
            if (stored.getString("preview", null) == made) return
            app.container.appScope.launch {
                try {
                    val results = listOf(ChatsWidgetReceiver::class, RecentWidgetReceiver::class).map { GlanceAppWidgetManager(app).setWidgetPreviews(it) }
                    // Refused for having asked too often: the next start of the app asks again.
                    if (results.all { it == GlanceAppWidgetManager.SET_WIDGET_PREVIEWS_RESULT_SUCCESS }) stored.edit { putString("preview", made) }
                } catch (_: IllegalStateException) {
                } catch (_: IllegalArgumentException) {
                }
            }
        }

        /** A background start can restore the same sign-in without redrawing the widget. */
        fun followAccount(context: Context, scope: String?) {
            val stored = context.getSharedPreferences("widget", Context.MODE_PRIVATE)
            val account = scope?.let {
                MessageDigest.getInstance("SHA-256").digest(it.encodeToByteArray()).joinToString("") { byte -> "%02x".format(byte) }
            }.orEmpty()
            if (stored.getString("account", null) == account) return
            stored.edit { putString("account", account) }
            refresh(context)
        }

        /** The chat list on the phone changed, or who is signed in did: every widget is drawn again. Costs no network. */
        fun refresh(context: Context) {
            val app = context.applicationContext as? TalariaApplication ?: return
            changes.update { it + 1 }
            // The account, the colours and whether titles may show are the other widget's too.
            RecentWidget.refresh(context)
            app.container.appScope.launch {
                try {
                    ChatsWidget().updateAll(app)
                } catch (_: IllegalStateException) {
                    // No widget host to talk to: nothing is on any screen.
                } catch (_: IllegalArgumentException) {
                }
            }
        }
    }
}

class ChatsWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = ChatsWidget()
}
