package me.zerot2.talaria.privateinbox

import android.security.keystore.KeyProperties
import android.security.keystore.KeyProtection
import java.security.KeyStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.zerot2.talaria.net.DashboardApi
import me.zerot2.talaria.ops.FilesApi

/** Only an opaque fingerprint appears in the key alias. Keep pairings separate across sign-ins. */
internal class InboxKeys(account: String) {
    private val prefix = "talaria.inbox.v1." + digest(account.encodeToByteArray()) + "."
    private val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    fun load(): Device? {
        val alias = store.aliases().toList().firstOrNull { it.startsWith(prefix) } ?: return null
        return Device(alias.removePrefix(prefix), (store.getEntry(alias, null) as KeyStore.SecretKeyEntry).secretKey)
    }

    fun pair(code: String): Device {
        check(load() == null)
        val device = Device.parse(code.trim())
        val policy = KeyProtection.Builder(KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .build()
        store.setEntry(prefix + device.id, KeyStore.SecretKeyEntry(device.key), policy)
        return checkNotNull(load())
    }

    fun forget(device: Device) = store.deleteEntry(prefix + device.id)
}

/** The picker can show eligibility, never a title or value before confirmation. */
internal class InboxChoice(val expiry: Long, val use: (suspend () -> String)?)

internal fun prepareChoice(letter: Letter, now: () -> Long, accept: suspend () -> Unit): InboxChoice {
    val value = inboxValue(letter.text?.takeIf { it.length <= 49152 }) ?: return InboxChoice(letter.exp, null)
    return InboxChoice(letter.exp) {
        check(letter.exp > now())
        accept()
        check(letter.exp > now())
        value
    }
}

internal class Inbox(
    private val api: DashboardApi,
    private val current: () -> Boolean,
    private val now: () -> Long = { System.currentTimeMillis() / 1000 },
) {
    private val files = FilesApi(api) { null }

    suspend fun list(device: Device): List<Row> {
        check(current())
        val root = files.details()
        val folder = root.path.trimEnd('/') + "/Talaria-Inbox-v1"
        if (root.entries.none { it.isDirectory && it.name == "Talaria-Inbox-v1" && it.path == folder }) return emptyList()
        check(current())
        val page = files.details(folder)
        check(page.path == folder)
        val rows = page.entries.mapNotNull { entry ->
            if (entry.isDirectory || (entry.size ?: 0) > MAX_ENVELOPE) return@mapNotNull null
            Row.parse(folder, device.id, entry.name, entry.mtime ?: 0.0)?.takeIf { it.path == entry.path }
        }
        // Never remove an unrelated file just because its name has an old timestamp.
        for (row in rows.filter { it.exp <= now() }.take(5)) {
            try {
                read(device, row)
                remove(row)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { /* Leave an unverifiable or unavailable item alone. */ }
        }
        return rows.filter { it.exp > now() }.sortedByDescending { it.time }
    }

    private suspend fun read(device: Device, row: Row): Letter = withContext(Dispatchers.IO) {
        check(current())
        val reply = api.getBounded("/api/files/download", MAX_ENVELOPE.toLong(), "path" to row.path)
        check(reply.status == 200 && current())
        decrypt(device, row, reply.text)
    }

    suspend fun choose(device: Device, row: Row): InboxChoice {
        val letter = read(device, row)
        return prepareChoice(letter, now) {
            if (letter.once) remove(row)
            check(current())
        }
    }

    suspend fun open(device: Device, row: Row): Letter {
        val letter = read(device, row)
        if (letter.once || letter.exp <= now()) remove(row)
        check(current() && letter.exp > now())
        return letter
    }

    suspend fun remove(row: Row) {
        check(current())
        val reply = api.deleteWith("/api/files", buildJsonObject { put("path", row.path); put("recursive", false) })
        check(reply.status == 200 && reply.decode<kotlinx.serialization.json.JsonObject>()?.get("ok") == kotlinx.serialization.json.JsonPrimitive(true))
    }
}
