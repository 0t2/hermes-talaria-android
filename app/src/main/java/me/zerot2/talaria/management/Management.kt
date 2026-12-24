package me.zerot2.talaria.management

import androidx.annotation.StringRes
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.auth.Session
import me.zerot2.talaria.gateway.mutateSession
import me.zerot2.talaria.gateway.Inbound
import me.zerot2.talaria.gateway.GatewaySocket
import me.zerot2.talaria.net.DashboardApi
import me.zerot2.talaria.net.failure
import me.zerot2.talaria.net.pathSegment
import okhttp3.OkHttpClient

internal enum class Method { HEAD, GET, POST, PUT, PATCH, DELETE, RPC }
internal enum class Input { Text, Integer, Decimal, Boolean, Lines, Integers, Object, Array, Properties, Records, JsonValue, Secret, SecretProperties, SecretObject }

internal data class Field(
    val key: String,
    @StringRes val label: Int,
    val type: Input = Input.Text,
    val required: Boolean = true,
    val initial: String = "",
    val options: List<String> = emptyList(),
    val query: Boolean = false,
    val group: String? = null,
) {
    val sensitive get() = type == Input.Secret || type == Input.SecretProperties || type == Input.SecretObject

    fun value(raw: String): JsonElement {
        require(options.isEmpty() || raw in options)
        return when (type) {
            Input.Integer -> JsonPrimitive(raw.toLong())
            Input.Decimal -> JsonPrimitive(raw.toDouble().also { require(it.isFinite()) })
            Input.Integers -> JsonArray(raw.lines().filter(String::isNotBlank).map { JsonPrimitive(it.trim().toLong()) })
            Input.JsonValue -> Json.parseToJsonElement(raw)
            Input.Object, Input.SecretObject -> Json.parseToJsonElement(raw).also { require(it is JsonObject) }
            Input.Array -> Json.parseToJsonElement(raw).also { require(it is JsonArray) }
            Input.Boolean -> JsonPrimitive(raw.toBooleanStrict())
            Input.Lines -> JsonArray(raw.lines().map(String::trim).filter(String::isNotEmpty).map(::JsonPrimitive))
            Input.Properties, Input.SecretProperties -> buildJsonObject {
                val keys = mutableSetOf<String>()
                for (line in raw.lines().filter(String::isNotBlank)) {
                    val cut = line.indexOf('=')
                    require(cut > 0)
                    val name = line.substring(0, cut).trim()
                    require(name.isNotEmpty() && keys.add(name))
                    put(name, line.substring(cut + 1))
                }
            }
            Input.Records -> Json.parseToJsonElement(raw).also { require(it is JsonArray && it.all { row -> row is JsonObject }) }
            Input.Text, Input.Secret -> JsonPrimitive(raw)
        }
    }
}

internal data class Operation(
    @StringRes val label: Int,
    val method: Method,
    val route: String,
    val fields: List<Field> = emptyList(),
    val hostWide: Boolean = false,
    val fixed: JsonObject = JsonObject(emptyMap()),
    val confidential: Boolean = false,
    val bodyProfile: Boolean = false,
) {
    val protectWindow get() = confidential || fields.any { it.sensitive } || "/oauth/" in route

    fun prepare(values: Map<String, String>, profile: String?): Prepared {
        var path = route
        val params = fixed.toMutableMap()
        val query = mutableListOf<Pair<String, String?>>()
        for (field in fields) {
            val raw = values[field.key] ?: field.initial
            if (raw.isBlank()) {
                require(!field.required)
                continue
            }
            val value = field.value(raw)
            when {
                "{${field.key}}" in path -> {
                    val parts = if (field.key == "name" && (route.startsWith("/api/dashboard/agent-plugins/") || route.startsWith("/api/dashboard/plugins/"))) raw.split('/') else listOf(raw)
                    require(parts.all { it.isNotEmpty() && it != "." && it != ".." && '/' !in it && '\\' !in it })
                    path = path.replace("{${field.key}}", parts.joinToString("/") { pathSegment(it) })
                }
                field.query || method == Method.GET || method == Method.HEAD -> query.add(field.key to raw)
                field.group != null -> {
                    val nested = params[field.group] as? JsonObject ?: JsonObject(emptyMap())
                    params[field.group] = JsonObject(nested + (field.key to value))
                }
                else -> params[field.key] = value
            }
        }
        if (!hostWide && profile != null) {
            if (method == Method.RPC || bodyProfile) params["profile"] = JsonPrimitive(profile) else query.add("profile" to profile)
        }
        if (route == "profiles.set_asset") {
            require(params["clear"] == JsonPrimitive(true) || (params["data"] as? JsonPrimitive)?.content?.isNotEmpty() == true)
        }
        if (method == Method.POST && route == "/api/gateway-connections") {
            val address = if (values["kind"] == "ssh") "host" else "url"
            require(!values[address].isNullOrBlank())
        }
        return Prepared(path, JsonObject(params), query)
    }
}

internal class Prepared(val path: String, val body: JsonObject, val query: List<Pair<String, String?>>)

/** Scoped to the dashboard and profile captured by the navigation entry. Calls are user initiated. */
internal class Management(private val api: DashboardApi, private val session: Session, private val http: OkHttpClient, val profile: String?) {
    /** Broadcasts invalidate a view. The view reads fresh data through its bound profile. */
    fun eventUpdates(events: Set<String>, onListening: ((Boolean) -> Unit)? = null) = kotlinx.coroutines.flow.flow {
        val socket = session.withTicket { server, ticket -> GatewaySocket.open(http, server, ticket) }
        try {
            onListening?.invoke(socket.hello.changeEvents)
            for (frame in socket.inbound) if (frame is Inbound.Event && frame.type in events) emit(frame)
        } finally {
            onListening?.invoke(false)
            socket.close()
        }
    }

    fun changes(events: Set<String>, onListening: ((Boolean) -> Unit)? = null) = eventUpdates(events, onListening).map { Unit }

    suspend fun installDisplay(log: (String) -> Unit, password: suspend () -> String): JsonObject {
        val socket = session.withTicket { server, ticket -> GatewaySocket.open(http, server, ticket) }
        try {
            socket.call("client.capabilities", buildJsonObject { put("server_requests", true) })
            val started = socket.call("display.install", buildJsonObject { profile?.let { put("profile", it) } })
            val key = started["profile_key"]?.jsonPrimitive?.contentOrNull ?: throw HermesException.NotHermes()
            for (frame in socket.inbound) {
                when (frame) {
                    is Inbound.Event -> if (frame.payload["profile_key"]?.jsonPrimitive?.contentOrNull == key) {
                        when (frame.type) {
                            "display.install.log" -> frame.payload["line"]?.jsonPrimitive?.contentOrNull?.let(log)
                            "display.install.done" -> return frame.payload
                        }
                    }
                    is Inbound.Request -> if (frame.method == "display.install.sudo" && frame.params["profile_key"]?.jsonPrimitive?.contentOrNull == key)
                        socket.respond(frame.id, buildJsonObject { put("value", password()) })
                    else socket.decline(frame.id, -32601, "Unexpected install request")
                }
            }
            throw HermesException.NotHermes()
        } finally { socket.close() }
    }

    suspend fun execute(op: Operation, values: Map<String, String>, onPetDraft: ((JsonObject, suspend (String) -> Unit) -> Unit)? = null): JsonElement {
        val request = op.prepare(values, profile)
        val (path, body) = request.path to request.body
        val query = request.query.toTypedArray()
        if (op.method == Method.PATCH && op.route == "/api/sessions/{session_id}") {
            val fields = JsonObject(body - "profile")
            require(fields.isNotEmpty())
            val chats = me.zerot2.talaria.chat.ChatApi(api) { profile }
            chats.updateAttributes(values.getValue("session_id"), fields)
            return fields
        }
        if (op.method == Method.HEAD) {
            val reply = api.head(path, *query)
            if (reply.status !in 200..299) throw reply.failure()
            return buildJsonObject {
                for (name in listOf("Content-Type", "Content-Length", "Accept-Ranges", "ETag", "Last-Modified"))
                    reply.headers[name]?.let { put(name, it) }
            }
        }
        if (op.method == Method.RPC) {
            val socket = session.withTicket { server, ticket -> GatewaySocket.open(http, server, ticket) }
            return try {
                if (socket.hello.sessionAuthority && path == "session.workspace.move") {
                    socket.mutateSession(body.getValue("session_key").jsonPrimitive.content, profile, "workspace",
                        buildJsonObject { put("cwd", body.getValue("cwd")) })
                } else if (path == "pet.generate" && onPetDraft != null) coroutineScope {
                    val progress = launch {
                        for (event in socket.inbound) if (event is Inbound.Event && event.type == "pet.generate.progress")
                            onPetDraft(event.payload) { token ->
                                socket.call("pet.cancel", buildJsonObject { put("token", token) })
                            }
                    }
                    try { socket.call(path, body, timeoutMillis = 120_000) } finally { progress.cancel() }
                } else socket.call(path, body, timeoutMillis = 120_000)
            } finally { socket.close() }
        }
        val reply = when (op.method) {
            Method.GET -> api.getLarge(path, *query)
            Method.POST -> api.postSlow(path, body, *query)
            Method.PUT -> api.put(path, body, *query)
            Method.PATCH -> api.patch(path, body, *query)
            Method.DELETE -> if (body.isEmpty()) api.delete(path, *query) else api.deleteWith(path, body, *query)
            Method.HEAD, Method.RPC -> error("Handled above")
        }
        if (reply.status !in 200..299) throw reply.failure()
        if (reply.text.isBlank()) return JsonNull
        return withContext(Dispatchers.Default) {
            val answer = reply.decode<JsonElement>() ?: throw HermesException.NotHermes()
            if (op.method == Method.GET && op.route == "/api/plugins/kanban/boards") me.zerot2.talaria.ops.withoutFocusBoard(answer) else answer
        }
    }
}
