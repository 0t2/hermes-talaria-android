package me.zerot2.talaria.auth

import java.io.File
import java.util.concurrent.TimeUnit
import me.zerot2.talaria.bots.ProfileAvatars
import me.zerot2.talaria.cache.DiskCache
import me.zerot2.talaria.chat.ChatApi
import me.zerot2.talaria.chat.FileUnsentStore
import me.zerot2.talaria.chat.SettingsApi
import me.zerot2.talaria.chat.UnsentStore
import me.zerot2.talaria.groups.FileSendJournal
import me.zerot2.talaria.groups.SendJournal
import me.zerot2.talaria.net.AddressException
import me.zerot2.talaria.net.DashboardApi
import me.zerot2.talaria.net.GatewayProbe
import me.zerot2.talaria.net.ServerAddress
import me.zerot2.talaria.net.withExtraHeaders
import me.zerot2.talaria.notify.ReportStore
import me.zerot2.talaria.notify.RoomSeenStore
import me.zerot2.talaria.notify.SeenStore
import me.zerot2.talaria.ops.FileCache
import me.zerot2.talaria.ops.FilesApi
import me.zerot2.talaria.ops.OpsApi
import okhttp3.OkHttpClient

/**
 * Everything the app has for one saved dashboard: its session, its HTTP clients, the calls made
 * through them, and what it keeps on the phone. Nothing in here is shared with another
 * dashboard, so a token or an extra header of this one has no way to another.
 *
 * It is made for one record as it was at that moment. Signing in again, or changing the extra
 * headers, makes a new one in its place.
 *
 * @param record the dashboard as saved when this was made
 * @param baseHttp the app's client; this dashboard's own is derived from it and shares its connections
 * @param cacheFolder what was read from this dashboard, kept to open with; the system may empty it
 * @param journalFolder messages to group chats whose fate is not known yet, and what was written and not sent; must not be lost
 */
class Dashboard(
    record: Saved,
    store: SavedStore,
    baseHttp: OkHttpClient,
    cacheFolder: File,
    journalFolder: File,
    shareFolder: File = File(cacheFolder, "shares"),
) {
    val id: String = record.id

    private val address: ServerAddress? = try {
        ServerAddress.parse(record.address)
    } catch (_: AddressException) {
        null
    }

    /** Sends this dashboard's extra headers, to this dashboard only. */
    val http: OkHttpClient = baseHttp.withExtraHeaders(address, record.headers)

    /** For chat sockets: pings every 20 s, so a dead connection is noticed and replaced. */
    val socketHttp: OkHttpClient = http.newBuilder().pingInterval(20, TimeUnit.SECONDS).build()
    val api = AuthApi(http)
    val session = Session(api, store, SignInFlow(api))
    val probe = GatewayProbe(socketHttp)
    val dashboard = DashboardApi(http, session)
    val chats = ChatApi(dashboard) { session.profile }
    val settings = SettingsApi(dashboard) { session.profile }
    val ops = OpsApi(dashboard) { session.profile }
    val files = FilesApi(dashboard) { session.profile }
    internal val avatars by lazy { ProfileAvatars(session, socketHttp) }
    val fileCache = FileCache(File(cacheFolder, "downloads"), shares = shareFolder) { session.state.value is SessionState.SignedIn }
    val cache = DiskCache(cacheFolder)
    val groupSends: SendJournal = FileSendJournal(journalFolder)

    /** What the user wrote in each chat and has not sent. */
    val unsent: UnsentStore = FileUnsentStore(File(journalFolder, "unsent"))

    /** What the user has already seen of each chat, for the background check. */
    val seen = SeenStore(cache)

    /** Which scheduled reports were announced, and how many are unread. */
    val reports = ReportStore(cache)

    /** How far the user has seen each group chat, for the same. */
    val roomsSeen = RoomSeenStore(cache)

    /** Removes what the app kept of this dashboard's content. The record itself is the registry's. */
    suspend fun forget() {
        fileCache.clear()
        cache.clear()
        unsent.clearAll()
        groupSends.clearAll()
    }
}
