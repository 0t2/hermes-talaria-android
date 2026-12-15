package me.zerot2.talaria.ui

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import me.zerot2.talaria.notify.Attention
import me.zerot2.talaria.notify.AttentionItem
import me.zerot2.talaria.notify.NoteKind
import me.zerot2.talaria.ui.notifications.AttentionViewModel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AttentionViewModelTest {
    private val reply = AttentionItem(NoteKind.Reply, "work", "c1", "Writer", "Draft", at = 10.0)
    private val other = reply.copy(profile = "other")
    private val request = reply.copy(kind = NoteKind.Request, target = "approval")
    private var server = Attention(listOf(request, reply, other))
    private var delay: CompletableDeferred<Unit>? = null
    private val writes = mutableListOf<AttentionItem>()
    private var current = true
    private fun model() = AttentionViewModel(
        selected = null, isCurrent = { current },
        load = { val snapshot = server; delay?.await(); snapshot },
        write = { writes += it }, sawBot = { _, _ -> }, forget = {},
    )

    @Before fun start() = Dispatchers.setMain(StandardTestDispatcher())
    @After fun stop() = Dispatchers.resetMain()

    @Test fun aCredentialBlocksReadUntilTheActualRequestSettles() = runTest {
        val pending = me.zerot2.talaria.notify.CredentialRequests()
        val model = AttentionViewModel(
            selected = null, isCurrent = { true }, load = { server },
            write = { writes += it }, sawBot = { _, _ -> }, forget = {},
            credentials = pending, account = "mine", credentialLabel = "Credentials required",
        )
        model.refresh()
        pending.set("tab", me.zerot2.talaria.notify.CredentialTarget("mine", "work", "c1"))
        runCurrent()
        val first = model.state.attention!!.items.first()
        assertTrue(first.credential)
        assertEquals(NoteKind.Request, first.kind)
        model.opening(first)
        model.opened("c1", "work")
        model.markRead(listOf(first))
        runCurrent()
        assertTrue(writes.isEmpty())
        pending.set("tab", null)
        runCurrent()
        assertEquals(server, model.state.attention)
    }

    @Test fun anAcknowledgedTranscriptDoesNotWriteTwiceOrReviveTheSameUnreadRevision() = runTest {
        val model = model()
        model.refresh()
        runCurrent()
        model.opening(reply)
        model.opened("c1", "work", alreadyRead = true)
        model.refresh()
        runCurrent()
        assertTrue(writes.isEmpty())
        assertEquals(listOf(request, other), model.state.attention?.items)
        server = Attention(listOf(reply.copy(messageCount = 2)))
        model.refresh()
        runCurrent()
        assertEquals(server, model.state.attention)
    }

    @Test fun leavingAfterHistoryLoadsDoesNotCancelTheReadWhileTheShelfIsRefreshing() = runTest {
        val model = model()
        model.refresh()
        runCurrent()
        val gate = CompletableDeferred<Unit>()
        delay = gate
        model.refresh()
        runCurrent()
        val screen = launch { model.opened("c1", "work") }
        runCurrent()
        screen.cancel()
        server = Attention(listOf(request, other))
        gate.complete(Unit)
        runCurrent()
        assertEquals(listOf(reply), writes)
        assertEquals(listOf(request, other), model.state.attention?.items)
    }

    @Test fun aStaleServerPageCannotBringBackAReadReplyButNewMessagesStillAppear() = runTest {
        val model = model()
        model.refresh()
        runCurrent()
        model.opened("c1", "work")
        runCurrent()
        assertEquals(listOf(request, other), model.state.attention?.items)
        val newer = reply.copy(at = 11.0, text = "New draft")
        server = Attention(listOf(request, newer, other))
        model.refresh()
        runCurrent()
        assertEquals(server, model.state.attention)
        model.opened("approval", "work")
        runCurrent()
        assertEquals(listOf(reply), writes)
    }

    @Test fun anOldReadDoesNotHideTheNextMessageWithTheSameTimestampAndPreview() = runTest {
        val model = model()
        model.refresh()
        runCurrent()
        model.opening(reply)
        model.opened("c1", "work")
        server = Attention(listOf(reply.copy(messageCount = 2)))
        runCurrent()
        assertEquals(server, model.state.attention)
        assertEquals(listOf(reply), writes)
    }

    @Test fun anAccountSwitchOrRequestNeverConsumesAQueuedReply() = runTest {
        val model = model()
        model.refresh()
        runCurrent()
        model.opening(request)
        model.opened("approval", "work")
        current = false
        model.opened("c1", "work")
        runCurrent()
        assertTrue(writes.isEmpty())
        assertEquals(server, model.state.attention)
    }
}
