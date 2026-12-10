package me.zerot2.talaria.groups

import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import me.zerot2.talaria.auth.SignedInFixture
import me.zerot2.talaria.chat.FakeGateway
import me.zerot2.talaria.chat.FakeRpcError
import me.zerot2.talaria.net.newHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class GroupConnectionTest {
    private val fixture = SignedInFixture()
    private val gateway = FakeGateway().also { fixture.dashboard.gateway = it }
    private val journal = MemorySendJournal()

    // What the scripted server holds.
    private var epoch = 1
    private val log = ArrayList<String>()
    private var driver = """{"working":false,"blocked":false,"counts":{},"member_activity":[],"pending_actions":[]}"""
    private var disbandedAt: String? = null
    private var onSend: (JsonObject) -> String = { params -> accept(params) }

    private fun message(seq: Int, text: String, id: String = "e$seq", actor: String = "alice") =
        """{"seq":$seq,"event_id":"$id","kind":"message.member","actor":{"kind":"member","id":"$actor"},"payload":{"text":"$text","thread_id":"T","member_id":"$actor"}}"""

    private fun accept(params: JsonObject): String {
        val id = params.text("event_id")
        log += """{"seq":${log.size + 1},"event_id":"user:${sha256(id)}","kind":"message.user","actor":{"kind":"user","id":"desktop"},"payload":{"text":"${params.child("payload")!!.text("text")}","thread_id":"$id"}}"""
        return """{"client_event_id":"$id","accepted":true,"driver_started":true}"""
    }

    private fun sha256(text: String) = MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

    init {
        gateway.handler = { method, params ->
            when (method) {
                "groups.capabilities" -> """{"driver":true,"methods":["groups.send","groups.stop","groups.approve","groups.disband","groups.state","groups.log"],"seatable_profiles":["alice","bob"]}"""
                "groups.state" -> {
                    val gone = disbandedAt?.let { ""","disbanded_at":$it""" }.orEmpty()
                    """{"room":{"room_id":"r1","name":"Trip","authority_epoch":$epoch,"latest_seq":${log.size},"members":[{"member_id":"alice","profile":"alice","handle":"alice"}]$gone},"driver_status":$driver}"""
                }
                "groups.log" -> {
                    val since = params.whole("since_seq")!!.toInt()
                    if (since > log.size) throw FakeRpcError(4001, "invalid_params", """{"reason":"invalid_params"}""")
                    """{"events":[${log.drop(since).joinToString(",")}],"latest_seq":${log.size},"has_more":false}"""
                }
                "groups.send" -> onSend(params)
                "groups.stop" -> """{"cancelled":1}"""
                "groups.approve" -> """{"approved":true,"result":{"status":"resolved"}}"""
                "groups.disband" -> """{"tombstone":{"room_id":"r1","disbanded_at":900}}""".also { disbandedAt = "900" }
                else -> "{}"
            }
        }
    }

    private fun connection() = GroupConnection(
        fixture.session, newHttpClient(), "r1", journal, scope = "me",
        fastPollMillis = 40, slowPollMillis = 150, lingerMillis = 100, retryDelaysMillis = listOf(20),
    )

    @After
    fun tearDown() = fixture.dashboard.close()

    private suspend fun GroupConnection.await(what: String, condition: (GroupState) -> Boolean): GroupState =
        try {
            withTimeout(5_000) { state.first(condition) }
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            throw AssertionError("Timed out waiting until $what. State: ${state.value}; calls: ${gateway.received.map { it["method"] }}", e)
        }

    private fun connected(room: GroupConnection, body: suspend CoroutineScope.() -> Unit) = runBlocking {
        val loop = launch { room.run() }
        try {
            body()
        } finally {
            loop.cancelAndJoin()
        }
    }

    @Test
    fun theRoomIsReadAndThenOnlyWhatIsNew() {
        log += message(1, "one")
        log += message(2, "two")
        val room = connection()
        connected(room) {
            var state = room.await("ready") { it.link == GroupLink.Ready }
            // What may be done is asked first, on every connection.
            assertEquals("groups.capabilities", gateway.received.first()["method"].toString().trim('"'))
            assertEquals(listOf(1L, 2L), state.events.map { it.seq })
            assertTrue(state.canSend)
            assertEquals("""{"room_id":"r1","include_disbanded":true}""", gateway.calls("groups.state").first().toString())

            // The server says the room moved: the next read asks from where this one ended.
            log += message(3, "three")
            gateway.event("groups.changed", "", """{"room_ids":["r1"]}""")
            state = room.await("the new message is read") { it.events.size == 3 }
            assertEquals(2L, gateway.calls("groups.log").last().whole("since_seq"))

            // Without a push the room is still read, on the timer; another room's push is not ours.
            log += message(4, "four")
            gateway.event("groups.changed", "", """{"room_ids":["other"]}""")
            room.await("the timer finds it") { it.events.size == 4 }

            // Another gateway took the room over: its log starts again and replaces what was held.
            epoch = 2
            log.clear()
            log += message(1, "from the new owner")
            state = room.await("the log was read again") { it.events.size == 1 }
            assertEquals("from the new owner", state.events.single().payload.text("text"))
        }
    }

    @Test
    fun aMessageIsRecordedBeforeItLeavesAndForgottenOnceItArrived() {
        val room = connection()
        connected(room) {
            room.await("ready") { it.link == GroupLink.Ready }
            var recordedWhenSent: SendIntent? = null
            onSend = { params ->
                recordedWhenSent = (journal.entries["me\nr1"] as JournalEntry.Pending).intent
                accept(params)
            }
            room.send("  hello  ")
            val sent = gateway.calls("groups.send").single()
            assertEquals("hello", sent.child("payload")!!.text("text"))
            assertEquals("a plain message opens a thread of its own", sent.text("event_id"), sent.child("payload")!!.text("thread_id"))
            assertEquals(SendIntent("r1", sent.text("event_id"), "hello", sent.text("event_id"), attempts = 1, createdAt = recordedWhenSent!!.createdAt), recordedWhenSent)
            assertNull(room.state.value.unconfirmed)
            assertTrue(journal.entries.isEmpty())
            room.await("the message is in the log") { it.events.size == 1 }

            // A reply continues the thread it answers.
            room.send("more", replyThread = "T9")
            assertEquals("T9", gateway.calls("groups.send").last().child("payload")!!.text("thread_id"))
        }
    }

    @Test
    fun aRefusalThatProvesNothingWasPostedHandsTheWordsBack() {
        onSend = { throw FakeRpcError(4001, "runtime_coordination_required", """{"reason":"runtime_coordination_required","admitted":false}""") }
        val room = connection()
        connected(room) {
            room.await("ready") { it.link == GroupLink.Ready }
            try {
                room.send("hello")
                fail("The server refused")
            } catch (e: SendRefused) {
                assertEquals("hello", e.text)
                assertEquals("runtime_coordination_required", e.refusal.reason)
            }
            assertNull(room.state.value.unconfirmed)
            assertTrue("nothing is left to confirm", journal.entries.isEmpty())
        }
    }

    @Test
    fun aMessageWhoseFateIsUnknownWaitsAndIsNeverPostedTwice() {
        // The server posts it but its answer is an error that proves nothing.
        var posts = 0
        onSend = { params ->
            if (posts++ == 0) throw FakeRpcError(5112, "something broke after the commit")
            accept(params)
        }
        val room = connection()
        connected(room) {
            room.await("ready") { it.link == GroupLink.Ready }
            room.send("hello")
            var state = room.state.value
            assertEquals(UnconfirmedSend("hello", sending = false), state.unconfirmed)
            assertFalse("nothing else can be sent meanwhile", state.canSend)
            val kept = (journal.entries["me\nr1"] as JournalEntry.Pending).intent
            assertEquals(1, kept.attempts)

            // Retry sends the very same message, which the server posts once.
            room.retrySend()
            val sends = gateway.calls("groups.send")
            assertEquals(2, sends.size)
            assertEquals(sends[0].toString(), sends[1].toString())
            state = room.await("confirmed") { it.unconfirmed == null }
            assertTrue(journal.entries.isEmpty())
        }
    }

    @Test
    fun aLostAnswerIsSettledByFindingTheMessageInTheLog() {
        onSend = { params ->
            accept(params) // posted
            throw FakeRpcError(5124, "The Hermes gateway did not answer. Try again.")
        }
        val room = connection()
        connected(room) {
            room.await("ready") { it.link == GroupLink.Ready }
            room.send("hello")
            val state = room.await("found in the log without a tap") { it.unconfirmed == null && it.events.size == 1 }
            assertTrue(journal.entries.isEmpty())
            assertEquals(1, gateway.calls("groups.send").size)
            assertTrue(state.canSend)
        }
    }

    @Test
    fun afterTheAppDiedTheRecordSaysWhatToDo() {
        // Died before anything left the device: the words come back, nothing is pending.
        journal.entries["me\nr1"] = JournalEntry.Pending(SendIntent("r1", "id-0", "never sent", "id-0", attempts = 0))
        var room = connection()
        connected(room) {
            room.await("ready") { it.link == GroupLink.Ready }
            assertEquals("never sent", room.takeHandedBack())
            assertNull(room.state.value.unconfirmed)
            assertTrue(journal.entries.isEmpty())
        }

        // Died after a request left: it may have been posted. Nothing is sent without a tap.
        journal.entries["me\nr1"] = JournalEntry.Pending(SendIntent("r1", "id-1", "maybe sent", "id-1", attempts = 1))
        room = connection()
        connected(room) {
            val state = room.await("ready") { it.link == GroupLink.Ready }
            assertEquals(UnconfirmedSend("maybe sent", sending = false), state.unconfirmed)
            assertTrue(gateway.calls("groups.send").isEmpty())
            // Giving up looks at the log once more; not finding it there, the words go back to the user.
            assertEquals("maybe sent", room.discardSend())
            assertTrue(journal.entries.isEmpty())
        }

        // A record that cannot be read blocks sending until the user discards it.
        journal.entries["me\nr1"] = JournalEntry.Unreadable
        room = connection()
        connected(room) {
            val state = room.await("ready") { it.link == GroupLink.Ready }
            assertTrue(state.journalBroken)
            assertFalse(state.canSend)
            room.discardBrokenJournal()
            assertTrue(room.state.value.canSend)
        }
    }

    @Test
    fun givingUpOnAMessageInARoomTheUserWasTakenOutOfHandsTheWordsBackAndEndsTheConnection() {
        journal.entries["me\nr1"] = JournalEntry.Pending(SendIntent("r1", "id-1", "maybe sent", "id-1", attempts = 1))
        val removed = java.util.concurrent.atomic.AtomicBoolean()
        gateway.handler.let { base ->
            gateway.handler = { method, params ->
                if (removed.get() && method == "groups.state") throw FakeRpcError(4001, "permission_denied", """{"reason":"permission_denied"}""")
                base(method, params)
            }
        }
        val room = connection()
        runBlocking {
            val loop = launch { room.run() }
            try {
                room.await("ready") { it.link == GroupLink.Ready && it.unconfirmed != null }
                removed.set(true)
                // The last look at the log is refused: that is news about the room, not a failure of the tap.
                assertEquals("maybe sent", room.discardSend())
                assertEquals("permission_denied", (room.state.value.link as GroupLink.Gone).refusal.reason)
                assertNull(room.state.value.unconfirmed)
                assertTrue(journal.entries.isEmpty())
                withTimeout(5_000) { loop.join() }
            } finally {
                loop.cancelAndJoin()
            }
        }
    }

    @Test
    fun aMessageThatCannotBeRecordedIsNotSent() {
        journal.failWrites = true
        val room = connection()
        connected(room) {
            room.await("ready") { it.link == GroupLink.Ready }
            try {
                room.send("hello")
                fail("Nothing may be sent without a record")
            } catch (_: SendNotRecorded) {
            }
            assertTrue(gateway.calls("groups.send").isEmpty())
        }
    }

    @Test
    fun stopAndApprovalsAreCarriedAndASettledApprovalIsNotAnError() {
        driver = """{"working":true,"blocked":false,"counts":{"running":1},"member_activity":[{"member_id":"alice","status":"running"}],
            "pending_actions":[{"kind":"approval","member_id":"alice","task_id":"t1","execution_generation":2,"request_id":"q1","approval":{"command":"ls","choices":["once","deny"]}}]}"""
        val room = connection()
        connected(room) {
            var state = room.await("ready") { it.link == GroupLink.Ready && it.driver != null }
            val approval = state.driver!!.actions.single() as PendingAction.Approval
            room.answer(approval, "once")
            assertEquals(
                """{"room_id":"r1","member_id":"alice","task_id":"t1","execution_generation":2,"choice":"once","request_id":"q1"}""",
                gateway.calls("groups.approve").single().toString(),
            )

            room.stop()
            assertTrue(gateway.calls("groups.stop").single().text("cancel_id").length >= 32)
            assertEquals(StopState.Requested, room.state.value.stop)
            // Only a read that shows nothing left to stop ends "Stop requested".
            driver = """{"working":false,"blocked":false,"counts":{"cancelled":1},"member_activity":[],"pending_actions":[]}"""
            state = room.await("the stop has settled") { it.stop == StopState.None && it.driver?.busy == false }
        }

        // Somebody else answered first: nothing to report.
        gateway.handler.let { base ->
            gateway.handler = { method, params ->
                if (method == "groups.approve") throw FakeRpcError(4001, "request_failed", """{"reason":"room approval is no longer pending"}""")
                base(method, params)
            }
        }
        val again = connection()
        connected(again) {
            again.await("ready") { it.link == GroupLink.Ready }
            again.answer(PendingAction.Approval("alice", "t1", 2, "q1", "ls", "", listOf("once", "deny")), "deny")
        }
    }

    @Test
    fun disbandingIsOnlyDoneWhenTheServerSaysSoAndTheRoomThenTakesNoMessages() {
        log += message(1, "one")
        val room = connection()
        connected(room) {
            room.await("ready") { it.link == GroupLink.Ready }
            room.disband()
            val state = room.await("the room is shown as disbanded") { it.disbanded }
            assertFalse(state.canSend)
            assertEquals("its history stays", 1, state.events.size)
        }
    }

    @Test
    fun aRoomThatIsNotThereAndAServerWithoutGroupChatsEndTheConnection() {
        gateway.handler.let { base ->
            gateway.handler = { method, params ->
                // What an unknown room answers on a real server.
                if (method == "groups.state") throw FakeRpcError(4001, "permission_denied", """{"reason":"permission_denied"}""")
                base(method, params)
            }
        }
        val missing = connection()
        runBlocking { withTimeout(5_000) { missing.run() } }
        assertEquals("permission_denied", (missing.state.value.link as GroupLink.Gone).refusal.reason)
        assertEquals("a refused call is not repeated", 1, gateway.calls("groups.state").size)

        gateway.handler = { method, _ -> if (method == "groups.capabilities") throw FakeRpcError(-32601, "unknown method") else "{}" }
        val old = connection()
        runBlocking { withTimeout(5_000) { old.run() } }
        assertEquals(GroupLink.TooOld, old.state.value.link)
    }

    @Test
    fun theLaterControlsCarryWhatTheServerNeedsAndReadTheRoomAgain() {
        gateway.handler.let { base ->
            gateway.handler = { method, params ->
                when (method) {
                    "groups.rename" -> """{"room":{"room_id":"r1","name":"${params.text("name")}","authority_epoch":1,"latest_seq":1,"members":[{"member_id":"alice","profile":"alice","handle":"alice"}]}}"""
                    "groups.context" -> """{"context":{"purpose":"${params.text("purpose")}","notes":"${params.text("notes")}","routing":"${params.text("routing")}","lead_member_id":"${params.text("lead_member_id")}"},"event":{}}"""
                    "groups.retry" -> """{"retried":true,"task":{}}"""
                    "groups.discard" -> throw FakeRpcError(4001, "session_busy", """{"reason":"session_busy"}""")
                    "groups.continue" -> """{"continued":true,"event":{}}"""
                    else -> base(method, params)
                }
            }
        }
        val room = connection()
        connected(room) {
            room.await("ready") { it.link == GroupLink.Ready }
            val before = gateway.calls("groups.state").size
            room.rename("  Trip to Rome  ")
            assertEquals("Trip to Rome", room.state.value.room!!.name)
            room.setContext("Plan it", "Be brief", "lead", "alice")
            assertEquals(RoomContext("Plan it", "Be brief", "lead", "alice"), room.state.value.context)
            room.setContext("Plan it", "", "everyone", "alice")
            val stuck = PendingAction.Blocked("retry", "alice", "task-9", generation = 3)
            room.retry(stuck)
            try {
                room.discard(stuck.copy(kind = "discard"))
                fail("a refused discard looked like a success")
            } catch (e: GroupRefusal) {
                assertEquals("session_busy", e.reason)
            }
            room.continueDiscussion("user:abc")
            room.await("the room was read again after the changes") { gateway.calls("groups.state").size > before }
        }
        val rename = gateway.calls("groups.rename").single()
        assertEquals("Trip to Rome", rename.text("name"))
        assertTrue("a repeat must not rename twice", rename.text("event_id").length >= 32)
        val contexts = gateway.calls("groups.context")
        assertEquals(listOf("lead" to "alice", "everyone" to ""), contexts.map { it.text("routing") to it.text("lead_member_id") })
        assertEquals("""{"room_id":"r1","member_id":"alice","task_id":"task-9","execution_generation":3}""", gateway.calls("groups.retry").single().toString())
        assertEquals("""{"room_id":"r1","member_id":"alice","task_id":"task-9","execution_generation":3}""", gateway.calls("groups.discard").single().toString())
        assertEquals("""{"room_id":"r1","discussion_event_id":"user:abc"}""", gateway.calls("groups.continue").single().toString())
    }

    @Test
    fun aFileGoesToTheServerFirstAndTheMessageNamesIt() {
        gateway.handler.let { base ->
            gateway.handler = { method, params ->
                when (method) {
                    "groups.attachment.upload" -> """{"attachment_id":"att_${params.text("name").hashCode().toUInt()}","kind":"${params.text("kind")}","name":"${params.text("name")}","size":5,"mime":"${params.text("mime")}","state":"uploaded"}"""
                    "groups.attachment.download" -> """{"attachment_id":"${params.text("attachment_id")}","data_base64":"aGVsbG8="}"""
                    else -> base(method, params)
                }
            }
        }
        val room = connection()
        connected(room) {
            room.await("ready") { it.link == GroupLink.Ready }
            val note = room.upload("note.txt", "text/plain", "hello".toByteArray())
            val shot = room.upload("shot.png", "image/png", byteArrayOf(1, 2, 3))
            assertEquals(listOf("file", "image"), listOf(note.kind, shot.kind))
            room.send("", attachments = listOf(note, shot))
            room.await("the message arrived") { it.unconfirmed == null && it.events.size == 1 }
            assertEquals("hello", String(room.download("user:x", note)))
        }
        val upload = gateway.calls("groups.attachment.upload").first()
        assertEquals("aGVsbG8=", upload.text("data_base64"))
        assertTrue(upload.text("upload_id").length >= 32)
        val payload = gateway.calls("groups.send").single().child("payload")!!
        assertEquals("a message of files alone is a message", "", payload.text("text"))
        assertEquals(
            listOf("note.txt" to "file", "shot.png" to "image"),
            payload.list("attachments").map { it.text("name") to it.text("kind") },
        )
        assertEquals(setOf("attachment_id", "kind", "name", "size", "mime"), payload.list("attachments").first().keys)
        assertEquals("""{"room_id":"r1","event_id":"user:x","attachment_id":"${gateway.calls("groups.attachment.download").single().text("attachment_id")}"}""", gateway.calls("groups.attachment.download").single().toString())
    }

    @Test
    fun membersAreEditedAsAWholeRosterOfTheRoomAsLastReadAndOnlyWhereTheServerOffersIt() {
        val peer = """{"kind":"peer","peer_id":"p","installation_id":"i","profile":"zed","capability_digest":"${"a".repeat(64)}"}"""
        var revision = 3
        var roster = """[{"member_id":"alice","profile":"alice","handle":"alice","target":{"kind":"local","profile":"alice"}},
            {"member_id":"bob","profile":"bob","handle":"bob","display_name":"Bobby","target":{"kind":"local","profile":"bob"}},
            {"member_id":"far","profile":"zed","handle":"zed","target":$peer}]"""
        var methods = """"groups.state","groups.log","groups.members.update""""
        var driverUp = true
        var refuse: FakeRpcError? = null
        gateway.handler.let { base ->
            gateway.handler = { method, params ->
                when (method) {
                    "groups.capabilities" -> """{"driver":$driverUp,"methods":[$methods],"seatable_profiles":["alice","bob","carol"]}"""
                    "groups.state" -> """{"room":{"room_id":"r1","name":"Trip","authority_epoch":1,"revision":$revision,"latest_seq":${log.size},"members":$roster}}"""
                    "groups.members.update" -> {
                        refuse?.let { throw it }
                        roster = params["members"].toString()
                        revision++
                        """{"room":{"room_id":"r1","name":"Trip","authority_epoch":1,"revision":$revision,"members":$roster}}"""
                    }
                    else -> base(method, params)
                }
            }
        }
        val room = connection()
        connected(room) {
            var state = room.await("ready") { it.link == GroupLink.Ready && it.room?.revision == 3L }
            assertTrue(state.canEditMembers)
            val (alice, _, far) = state.room!!.members
            assertTrue(far.peer)

            // Bob leaves and Carol joins: the whole roster goes, the seats that stay exactly as they were.
            refuse = FakeRpcError(4001, "Finish the current Group Chat work before editing members.", """{"reason":"room_membership_busy"}""")
            try {
                room.updateMembers(listOf(alice, far), listOf(me.zerot2.talaria.bots.Bot("carol", "Carol")))
                fail("a busy room took the edit")
            } catch (e: GroupRefusal) {
                assertEquals("room_membership_busy", e.reason)
            }
            refuse = null
            room.updateMembers(listOf(alice, far), listOf(me.zerot2.talaria.bots.Bot("carol", "Carol")))
            state = room.state.value
            assertEquals(listOf("alice", "far", "carol"), state.room!!.members.map { it.id })
            assertEquals(4L, state.room!!.revision)

            // The next edit names the new revision, and is a new edit with an id of its own.
            room.updateMembers(state.room!!.members.take(2), emptyList())
        }
        val calls = gateway.calls("groups.members.update")
        assertEquals(3, calls.size)
        val first = calls[0]
        assertEquals(setOf("room_id", "event_id", "expected_revision", "members"), first.keys)
        assertEquals("r1", first.text("room_id"))
        assertEquals(3L, first.whole("expected_revision"))
        assertEquals(
            listOf(
                """{"member_id":"alice","profile":"alice","handle":"alice","target":{"kind":"local","profile":"alice"}}""",
                """{"member_id":"far","profile":"zed","handle":"zed","target":$peer}""",
                """{"member_id":"carol","profile":"carol","handle":"carol","display_name":"Carol","target":{"kind":"local","profile":"carol"}}""",
            ),
            first.list("members").map { it.toString() },
        )
        assertTrue(first.text("event_id").length >= 32)
        assertEquals("the same edit asked again is the same edit", first.text("event_id"), calls[1].text("event_id"))
        assertEquals(4L, calls[2].whole("expected_revision"))
        assertTrue("another edit is another event", calls[2].text("event_id") != first.text("event_id"))

        // Hermes 0.23.6 does not list the call, and without the worker the server cannot do it: no entry.
        methods = """"groups.state","groups.log""""
        val old = connection()
        connected(old) { assertFalse(old.await("ready") { it.link == GroupLink.Ready }.canEditMembers) }
        methods = """"groups.state","groups.log","groups.members.update""""
        driverUp = false
        val stopped = connection()
        connected(stopped) { assertFalse(stopped.await("ready") { it.link == GroupLink.Ready }.canEditMembers) }
    }
}
