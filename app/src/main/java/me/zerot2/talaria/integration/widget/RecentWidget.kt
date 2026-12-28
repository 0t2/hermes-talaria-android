package me.zerot2.talaria.integration.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalSize
import androidx.glance.action.ActionParameters
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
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
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.core.net.toUri
import java.time.ZoneId
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import me.zerot2.talaria.AppContainer
import me.zerot2.talaria.MainActivity
import me.zerot2.talaria.R
import me.zerot2.talaria.TalariaApplication
import me.zerot2.talaria.auth.Dashboard
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.integration.recentLink
import me.zerot2.talaria.ops.MatterState
import me.zerot2.talaria.ops.OpsRecentApi
import me.zerot2.talaria.ops.RecentReader
import me.zerot2.talaria.ops.RecentSnapshot
import me.zerot2.talaria.ui.theme.AppPalette
import me.zerot2.talaria.ui.theme.Spacing

/**
 * "Recent work" on the home screen: how much is stuck, under way and finished today, and the titles of what is not finished.
 *
 * It is drawn from what the phone kept of the Recent page. That is read again by the page itself, by the background check
 * while the widget is on a home screen, and by its own button.
 */
class RecentWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Responsive(setOf(SMALL, LARGE))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val container = (context.applicationContext as TalariaApplication).container
        // As the chats widget: no titles where a device puts it on the lock screen.
        val options = AppWidgetManager.getInstance(context).getAppWidgetOptions(GlanceAppWidgetManager(context).getAppWidgetId(id))
        val onLockScreen = options.getInt(AppWidgetManager.OPTION_APPWIDGET_HOST_CATEGORY, -1) == AppWidgetProviderInfo.WIDGET_CATEGORY_KEYGUARD
        val first = load(container, onLockScreen)
        provideContent {
            val version by changes.collectAsState()
            val content by produceState(first, version) { value = load(container, onLockScreen) }
            WidgetTheme(container.preferences.palette, container.preferences.also { it.followClock() }.shownAppearance) { RecentWork(context, content) }
        }
    }

    override suspend fun providePreview(context: Context, widgetCategory: Int) {
        val rows = listOf(R.string.widget_sample_two to MatterState.Stuck, R.string.widget_sample_three to MatterState.Doing, R.string.widget_sample_one to MatterState.Doing)
            .mapIndexed { index, (title, state) -> RecentRow("sample$index", context.getString(title), "", state) }
        provideContent { WidgetTheme(AppPalette.Default) { RecentWork(context, RecentContent.Work(1, 2, 3, rows, "", false)) } }
    }

    private suspend fun load(container: AppContainer, onLockScreen: Boolean): RecentContent {
        val dashboard = container.signedIn() ?: return RecentContent.OpenApp
        val scope = dashboard.session.accountScope
        val kept = dashboard.cache.read(scope, KEY, RecentGlance.serializer())
        if (container.active !== dashboard || dashboard.session.accountScope != scope) return RecentContent.OpenApp
        return recentContent(kept, container.preferences.titlesOutside && !onLockScreen, System.currentTimeMillis() / 1000, ZoneId.systemDefault(), Locale.getDefault())
    }

    companion object {
        private val SMALL = DpSize(110.dp, 48.dp)
        private val LARGE = DpSize(180.dp, 140.dp)
        private const val KEY = "recent-work"
        private const val READ_LIMIT_MILLIS = 30_000L

        /** What is the same as before is kept again only after this many seconds, for the time that is shown. */
        private const val KEEP_EVERY = 5 * 60L
        private val changes = MutableStateFlow(0)

        /** Keeps what was read of [on]; null when its Kanban plugin is off. [scope] is the account it was read for. */
        internal suspend fun keep(context: Context, on: Dashboard, scope: String, snapshot: RecentSnapshot?) {
            // Signed out, or in as someone else, while it was read.
            if (scope.isEmpty() || on.session.accountScope != scope) return
            if (snapshot == null) {
                on.cache.remove(scope, KEY)
            } else {
                val next = recentGlance(snapshot, System.currentTimeMillis() / 1000)
                val before = on.cache.read(scope, KEY, RecentGlance.serializer())
                if (before != null && before.sameAs(next) && next.at - before.at in 0 until KEEP_EVERY) return
                on.cache.write(scope, KEY, RecentGlance.serializer(), next)
            }
            refresh(context)
        }

        /** Reads the boards of [on], if a widget is there to show them. A failure leaves what was kept, with its time. */
        internal suspend fun read(context: Context, on: Dashboard) {
            val placed = AppWidgetManager.getInstance(context)?.getAppWidgetIds(ComponentName(context, RecentWidgetReceiver::class.java))
            if (placed == null || placed.isEmpty()) return
            val scope = on.session.accountScope
            if (scope.isEmpty()) return
            withTimeoutOrNull(READ_LIMIT_MILLIS) {
                try {
                    keep(context, on, scope, RecentReader(OpsRecentApi(on.ops)).read())
                } catch (_: HermesException) {
                }
            }
        }

        /** Every widget is drawn again from what was kept. Costs no network. */
        fun refresh(context: Context) {
            val app = context.applicationContext as? TalariaApplication ?: return
            changes.update { it + 1 }
            app.container.appScope.launch {
                try {
                    RecentWidget().updateAll(app)
                } catch (_: IllegalStateException) {
                    // No widget host to talk to: nothing is on any screen.
                } catch (_: IllegalArgumentException) {
                }
            }
        }
    }
}

class RecentWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = RecentWidget()

    /** The first one was put on a home screen: it need not wait for the next background check. */
    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        val container = (context.applicationContext as TalariaApplication).container
        container.appScope.launch { container.signedIn()?.let { RecentWidget.read(context.applicationContext, it) } }
    }
}

/** The widget's button: reads the boards now. */
class ReadRecentWork : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val container = (context.applicationContext as TalariaApplication).container
        container.signedIn()?.let { RecentWidget.read(context.applicationContext, it) }
    }
}

private fun open(context: Context, key: String? = null) =
    actionStartActivity(Intent(Intent.ACTION_VIEW, recentLink(key).toUri(), context, MainActivity::class.java))

@Composable
private fun RecentWork(context: Context, content: RecentContent) {
    val frame = GlanceModifier.fillMaxSize().appWidgetBackground().background(GlanceTheme.colors.widgetBackground).cornerRadius(24.dp).clickable(open(context))
    val quiet = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 12.sp)
    when {
        content !is RecentContent.Work -> Box(frame.padding(Spacing.medium), contentAlignment = Alignment.Center) {
            Text(context.getString(R.string.widget_open_app), style = TextStyle(color = GlanceTheme.colors.onSurface, fontSize = 15.sp, fontWeight = FontWeight.Medium))
        }
        LocalSize.current.height < 120.dp -> Row(frame.padding(Spacing.small), verticalAlignment = Alignment.CenterVertically) {
            Count(content.stuck, context.getString(R.string.recent_stuck), stuck = true, GlanceModifier.defaultWeight())
            Count(content.doing, context.getString(R.string.recent_doing), stuck = false, GlanceModifier.defaultWeight())
        }
        else -> Column(frame.padding(Spacing.medium)) {
            Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Count(content.stuck, context.getString(R.string.recent_stuck), stuck = true, GlanceModifier.defaultWeight())
                Count(content.doing, context.getString(R.string.recent_doing), stuck = false, GlanceModifier.defaultWeight())
                Count(content.doneToday, context.getString(R.string.widget_recent_today), stuck = false, GlanceModifier.defaultWeight())
            }
            Spacer(GlanceModifier.height(Spacing.small))
            if (content.stuck + content.doing == 0) {
                Text(context.getString(R.string.recent_empty), modifier = GlanceModifier.fillMaxWidth().defaultWeight(), style = quiet)
            } else LazyColumn(GlanceModifier.fillMaxWidth().defaultWeight()) {
                items(content.rows, itemId = { it.key.hashCode().toLong() }) { RecentLine(context, it) }
            }
            Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (content.partial) context.getString(R.string.recent_partial) else content.time,
                    modifier = GlanceModifier.defaultWeight(), style = quiet, maxLines = 1,
                )
                Box(GlanceModifier.size(32.dp).clickable(actionRunCallback<ReadRecentWork>()), contentAlignment = Alignment.CenterEnd) {
                    Image(
                        ImageProvider(R.drawable.ic_refresh), context.getString(R.string.widget_recent_read), GlanceModifier.size(18.dp),
                        colorFilter = ColorFilter.tint(GlanceTheme.colors.onSurfaceVariant),
                    )
                }
            }
        }
    }
}

@Composable
private fun Count(number: Int, label: String, stuck: Boolean, modifier: GlanceModifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text("$number", style = TextStyle(color = if (stuck && number > 0) GlanceTheme.colors.error else GlanceTheme.colors.onSurface, fontSize = 20.sp, fontWeight = FontWeight.Bold), maxLines = 1)
        Text(label, style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 12.sp), maxLines = 1)
    }
}

@Composable
private fun RecentLine(context: Context, row: RecentRow) {
    val stuck = row.state == MatterState.Stuck
    Row(GlanceModifier.fillMaxWidth().padding(vertical = 6.dp).clickable(open(context, row.key)), verticalAlignment = Alignment.CenterVertically) {
        Image(
            ImageProvider(if (stuck) R.drawable.ic_hand else R.drawable.ic_play),
            context.getString(if (stuck) R.string.recent_stuck else R.string.recent_doing), GlanceModifier.size(16.dp),
            colorFilter = ColorFilter.tint(if (stuck) GlanceTheme.colors.error else GlanceTheme.colors.primary),
        )
        Spacer(GlanceModifier.width(Spacing.small))
        Text(row.title.ifEmpty { row.code }, modifier = GlanceModifier.defaultWeight(), style = TextStyle(color = GlanceTheme.colors.onSurface, fontSize = 14.sp), maxLines = 1)
        if (row.code.isNotEmpty() && row.title.isNotEmpty()) {
            Spacer(GlanceModifier.width(Spacing.small))
            Text(row.code, style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 12.sp), maxLines = 1)
        }
    }
}
