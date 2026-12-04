package me.zerot2.talaria.ui.account

import android.content.Context
import android.content.res.AssetManager
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.foundation.layout.Box
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import me.zerot2.talaria.R
import me.zerot2.talaria.ui.components.AppListItem
import me.zerot2.talaria.ui.components.BackBar
import me.zerot2.talaria.ui.components.EmptyState
import me.zerot2.talaria.ui.components.SettingsRow
import me.zerot2.talaria.ui.theme.Spacing

/** A licence a component is used under, and where its terms are published when the app carries no text of it. */
@Serializable
internal data class ComponentLicence(val name: String, val url: String? = null)

/**
 * One third-party component the APK holds: a library from the build's runtime classpath, or a
 * file bundled as an asset. [texts] are asset paths under `licenses/`: its licence texts and the
 * notice files it carries.
 */
@Serializable
internal data class LicensedComponent(
    val name: String,
    /** group:artifact of a Maven module; null for a bundled asset. */
    val coordinates: String? = null,
    val version: String? = null,
    val url: String? = null,
    val organization: String? = null,
    val licenses: List<ComponentLicence> = emptyList(),
    val texts: List<String> = emptyList(),
) {
    /** What tells this component from every other, also from one of the same name. */
    val key: String get() = coordinates ?: name
}

@Serializable
private class LicenceIndex(val components: List<LicensedComponent>)

/**
 * The open-source licences page's data, which the build writes into the assets (see
 * `buildSrc/src/main/kotlin/OpenSourceLicenses.kt`): every component the APK holds, so none is
 * kept by hand.
 */
internal object OpenSourceLicences {
    private const val DIRECTORY = "licenses"
    private val json = Json { ignoreUnknownKeys = true }

    fun parse(index: String): List<LicensedComponent> = json.decodeFromString<LicenceIndex>(index).components

    suspend fun components(assets: AssetManager): List<LicensedComponent> = withContext(Dispatchers.IO) {
        parse(assets.open("$DIRECTORY/index.json").bufferedReader().use { it.readText() })
    }

    /** [component]'s licence and notice texts, each cut into paragraphs, so that a long one scrolls a part at a time. */
    suspend fun paragraphs(assets: AssetManager, component: LicensedComponent): List<String> = withContext(Dispatchers.IO) {
        component.texts.flatMap { path ->
            val text = assets.open("$DIRECTORY/$path").bufferedReader().use { it.readText() }
            splitParagraphs(text) + TEXT_BREAK
        }.dropLast(1)
    }

    /** Stands between one text and the next. */
    const val TEXT_BREAK = "\u0000"

    internal fun splitParagraphs(text: String): List<String> =
        text.replace("\r\n", "\n").split(Regex("\n(?:[ \t]*\n)+")).map { it.trimEnd() }.filter { it.isNotBlank() }

    /** What the list says under a component's name: its module and version, and its licences. */
    fun summary(component: LicensedComponent): String =
        listOfNotNull(
            listOfNotNull(component.coordinates, component.version).joinToString(" ").ifBlank { null },
            component.licenses.joinToString(", ") { it.name }.ifBlank { null },
        ).joinToString(" · ")

    fun matches(component: LicensedComponent, query: String): Boolean =
        query.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.all { term ->
            listOfNotNull(component.name, component.coordinates, component.organization)
                .plus(component.licenses.map { it.name })
                .any { it.contains(term, ignoreCase = true) }
        }
}

private sealed interface Loaded<out T> {
    data object Loading : Loaded<Nothing>
    data class Ready<T>(val value: T) : Loaded<T>
    data object Failed : Loaded<Nothing>
}

@Composable
private fun rememberComponents(): Loaded<List<LicensedComponent>> {
    val assets = LocalContext.current.assets
    val state by produceState<Loaded<List<LicensedComponent>>>(Loaded.Loading, assets) {
        value = runCatching { OpenSourceLicences.components(assets) }.fold({ Loaded.Ready(it) }, { Loaded.Failed })
    }
    return state
}

/** The version of Talaria that is running, for the About row. */
internal fun appVersion(context: Context): String =
    runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty()

/** Every third-party component the app is built with, and a way to find one. Tapping one opens [onComponent]. */
@Composable
internal fun OpenSourceLicencesScreen(onComponent: (String) -> Unit, onBack: () -> Unit) {
    val loaded = rememberComponents()
    var query by rememberSaveable { mutableStateOf("") }
    Scaffold(topBar = { BackBar(stringResource(R.string.licenses_title), onBack) }) { innerPadding ->
        when (loaded) {
            Loaded.Loading -> Loading(Modifier.padding(innerPadding))
            Loaded.Failed -> EmptyState(stringResource(R.string.licenses_unavailable), Modifier.padding(innerPadding).fillMaxSize())
            is Loaded.Ready -> {
                val shown = remember(loaded.value, query) { loaded.value.filter { OpenSourceLicences.matches(it, query) } }
                LazyColumn(Modifier.fillMaxSize().padding(innerPadding)) {
                    item(key = "intro") {
                        Text(
                            stringResource(R.string.licenses_intro),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = Spacing.large, vertical = Spacing.small),
                        )
                        OutlinedTextField(
                            query, { query = it }, singleLine = true, label = { Text(stringResource(R.string.licenses_search)) },
                            modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.large, vertical = Spacing.small),
                        )
                    }
                    if (shown.isEmpty()) {
                        item(key = "empty") { Text(stringResource(R.string.licenses_search_empty), Modifier.padding(Spacing.large)) }
                    }
                    items(shown, key = { it.key }) { component ->
                        SettingsRow(component.name, summary = OpenSourceLicences.summary(component)) { onComponent(component.key) }
                    }
                    item(key = "end") { Spacer(Modifier.height(Spacing.extraLarge)) }
                }
            }
        }
    }
}

/** One component: what it is, where it comes from, and its licence and notices in full. */
@Composable
internal fun OpenSourceLicenceScreen(key: String, onBack: () -> Unit) {
    val loaded = rememberComponents()
    val component = (loaded as? Loaded.Ready)?.value?.firstOrNull { it.key == key }
    val context = LocalContext.current
    val assets = context.assets
    val paragraphs by produceState<Loaded<List<String>>>(Loaded.Loading, component, loaded) {
        if (component != null) {
            value = runCatching { OpenSourceLicences.paragraphs(assets, component) }.fold({ Loaded.Ready(it) }, { Loaded.Failed })
        } else if (loaded is Loaded.Ready || loaded is Loaded.Failed) {
            value = Loaded.Failed
        }
    }
    Scaffold(topBar = { BackBar(component?.name ?: stringResource(R.string.licenses_title), onBack) }) { innerPadding ->
        when (val texts = paragraphs) {
            Loaded.Loading -> Loading(Modifier.padding(innerPadding))
            Loaded.Failed -> EmptyState(stringResource(R.string.licenses_unavailable), Modifier.padding(innerPadding).fillMaxSize())
            is Loaded.Ready -> LazyColumn(Modifier.fillMaxSize().padding(innerPadding)) {
                val about = checkNotNull(component)
                item(key = "about") {
                    listOfNotNull(about.coordinates, about.version).joinToString(" ").ifBlank { null }?.let {
                        AppListItem(headlineContent = { Text(it, fontFamily = FontFamily.Monospace) }, supportingContent = about.organization?.let { { Text(it) } })
                    }
                    for (licence in about.licenses) {
                        val url = licence.url?.takeIf { it.startsWith("https://") || it.startsWith("http://") }
                        AppListItem(
                            modifier = if (url != null) Modifier.clickable(role = Role.Button) { openPage(context, url) } else Modifier,
                            overlineContent = { Text(stringResource(R.string.licenses_licence)) },
                            headlineContent = { Text(licence.name) },
                            supportingContent = url?.let { { Text(it, color = MaterialTheme.colorScheme.primary, textDecoration = TextDecoration.Underline) } },
                        )
                    }
                    about.url?.takeIf { it.startsWith("https://") || it.startsWith("http://") }?.let { url ->
                        AppListItem(
                            modifier = Modifier.clickable(role = Role.Button) { openPage(context, url) },
                            overlineContent = { Text(stringResource(R.string.licenses_website)) },
                            headlineContent = { Text(url, color = MaterialTheme.colorScheme.primary, textDecoration = TextDecoration.Underline) },
                        )
                    }
                    HorizontalDivider(Modifier.padding(vertical = Spacing.small))
                }
                items(texts.value.size) { index ->
                    val paragraph = texts.value[index]
                    if (paragraph == OpenSourceLicences.TEXT_BREAK) {
                        HorizontalDivider(Modifier.padding(vertical = Spacing.large))
                    } else {
                        SelectionContainer {
                            Text(
                                paragraph,
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.large, vertical = Spacing.extraSmall),
                            )
                        }
                    }
                }
                item(key = "end") { Spacer(Modifier.height(Spacing.extraLarge)) }
            }
        }
    }
}

@Composable
private fun Loading(modifier: Modifier) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
}

private fun openPage(context: Context, url: String) {
    runCatching { CustomTabsIntent.Builder().build().launchUrl(context, url.toUri()) }
}
