package me.zerot2.talaria.ui.navigation

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import me.zerot2.talaria.chat.MessagePage
import me.zerot2.talaria.chat.MessageRow
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.chat.ChatApi
import me.zerot2.talaria.chat.ChatStoreUnavailable
import me.zerot2.talaria.chat.SearchHit
import me.zerot2.talaria.chat.SessionPage
import me.zerot2.talaria.chat.Profile
import me.zerot2.talaria.chat.SessionRow
import org.junit.Assert.assertEquals
import org.junit.Test

class CombinedChatsTest {
    @Test fun equalSessionIdsAreKeptSeparateByDashboardAccountAndProfile() = runTest {
        val home = CombinedSource("home", "alice", "Home", "")
        val work = CombinedSource("work", "bob", "Work", "primary")
        val result = loadCombinedChats(
            listOf(home, work),
            profiles = { if (it == home) listOf(Profile("primary"), Profile("notes")) else listOf(Profile("primary")) },
            fetch = { owner, _ ->
                val time = if (owner.source == work) 3.0 else if (owner.profile.name == "notes") 2.0 else 1.0
                val row = SessionRow("same-id", lastActive = time)
                SessionPage(listOf(row, row))
            },
        )
        val routes = result.chats.map { it.route }
        assertEquals(listOf("work", "home", "home"), routes.map { it.dashboardId })
        assertEquals(listOf("bob", "alice", "alice"), routes.map { it.dashboardAccount })
        assertEquals(listOf("primary", "notes", "primary"), routes.map { it.profile })
        assertEquals(listOf("same-id", "same-id", "same-id"), routes.map { it.sessionId })
    }

    @Test fun profileAndChatFailuresKeepSuccessfulPagesAndReportTheirSources() = runTest {
        val home = CombinedSource("home", "alice", "Home", "fallback")
        val work = CombinedSource("work", "bob", "Work", "")
        val result = loadCombinedChats(
            listOf(home, work),
            profiles = { if (it == home) throw HermesException.NotHermes() else listOf(Profile("broken"), Profile("healthy")) },
            fetch = { owner, _ ->
                if (owner.profile.name == "broken") throw ChatStoreUnavailable()
                SessionPage(listOf(SessionRow(owner.profile.name)))
            },
        )
        assertEquals(listOf("fallback", "healthy"), result.chats.map { it.route.sessionId })
        assertEquals(listOf("Home", "Work"), result.incomplete)
    }

    @Test fun olderPagesKeepIndependentOffsetsAndRetryOnlyTheOffsetThatFailed() = runTest {
        val home = CombinedSource("home", "alice", "Home", "")
        val work = CombinedSource("work", "bob", "Work", "")
        val firstPage = ChatApi.SESSION_PAGE_SIZE
        val recent = SessionRow("recent", lastActive = 10.0)
        val result = loadCombinedChats(listOf(home, work), { listOf(Profile("primary")) }) { owner, offset ->
            assertEquals(0, offset)
            SessionPage(listOf(recent), total = if (owner.source == home) firstPage * 2 else firstPage + 1)
        }
        val partial = loadMoreCombinedChats(result) { owner, offset ->
            assertEquals(firstPage, offset)
            if (owner.source == work) throw ChatStoreUnavailable()
            SessionPage(listOf(recent, SessionRow("older-home", lastActive = 2.0)), total = firstPage * 2)
        }
        assertEquals(listOf("recent", "recent", "older-home"), partial.chats.map { it.row.id })
        assertEquals(listOf("Work"), partial.incomplete)
        assertEquals(mapOf(CombinedProfile(work, Profile("primary")) to firstPage), partial.pending)
        val complete = loadMoreCombinedChats(partial) { owner, offset ->
            assertEquals(work, owner.source)
            assertEquals(firstPage, offset)
            SessionPage(listOf(SessionRow("older-work", lastActive = 4.0)), total = firstPage + 1)
        }
        assertEquals(listOf("recent", "recent", "older-work", "older-home"), complete.chats.map { it.row.id })
        assertEquals(emptyList<String>(), complete.incomplete)
        assertEquals(emptyMap<CombinedProfile, Int>(), complete.pending)
    }

    @Test fun aSaturatedSearchExpandsItsSourcesAndKeepsTheirUniqueMatches() = runTest {
        val home = CombinedSource("home", "alice", "Home", "")
        val first = List(70) { SearchHit("desktop-$it") }
        val second = List(65) { SearchHit("tui-$it") } + first.last()
        val calls = mutableListOf<String>()
        val result = searchCombinedChats(listOf(home), { listOf(Profile("main")) }, listOf("desktop", "tui")) { owner, filter ->
            assertEquals("main", owner.profile.name)
            calls += filter
            when (filter) {
                "desktop,tui" -> (first + second).take(ChatApi.MAX_SESSION_SEARCH_LIMIT)
                "desktop" -> first
                else -> second
            }
        }
        assertEquals(listOf("desktop,tui", "desktop", "tui"), calls)
        assertEquals(135, result.chats.size)
        assertEquals(false, result.searchCapped)
        assertEquals(emptyMap<CombinedProfile, Int>(), result.pending)
    }

    @Test fun aFailedSourceKeepsInitialHitsAndReportsTheRemainingCap() = runTest {
        val home = CombinedSource("home", "alice", "Home", "")
        val original = List(ChatApi.MAX_SESSION_SEARCH_LIMIT) { SearchHit("chat-$it") }
        val result = searchCombinedChats(listOf(home), { listOf(Profile("main")) }, listOf("desktop", "tui")) { _, filter ->
            when (filter) {
                "desktop,tui" -> original
                "desktop" -> listOf(SearchHit("additional"))
                else -> throw HermesException.NotHermes()
            }
        }
        assertEquals(original.size + 1, result.chats.size)
        assertEquals(listOf("Home"), result.incomplete)
        assertEquals(true, result.searchCapped)
    }

    @Test fun anUncappedSearchOnlyMakesTheCombinedRequest() = runTest {
        val home = CombinedSource("home", "alice", "Home", "")
        val result = searchCombinedChats(listOf(home), { listOf(Profile("main")) }, listOf("desktop", "tui")) { _, filter ->
            assertEquals("desktop,tui", filter)
            listOf(SearchHit("found"))
        }
        assertEquals(listOf("found"), result.chats.map { it.row.id })
        assertEquals(false, result.searchCapped)
    }
    @Test fun olderTextScanStaysInTheCappedProfileAndContinuesAConversationAcrossBatches() = runTest {
        val dashboard = CombinedSource("home", "alice", "Home", "")
        val catalog = List(ChatApi.MAX_SESSION_SEARCH_LIMIT) { SearchHit("indexed-$it") }
        val initial = searchCombinedChats(listOf(dashboard), { listOf(Profile("main"), Profile("notes")) },
            filters = listOf("desktop", "tui")) { owner, source ->
            when {
                owner.profile.name != "notes" -> emptyList()
                source == "tui" -> listOf(SearchHit("different-source"))
                else -> catalog
            }
        }
        val owner = CombinedProfile(dashboard, Profile("notes"))
        val checked = mutableListOf<Int>()
        val list: suspend (HistorySearchScope, Int) -> SessionPage = { scope, offset ->
            assertEquals(HistorySearchScope(owner, "desktop"), scope)
            assertEquals(0, offset)
            SessionPage(listOf(SessionRow("indexed-0"), SessionRow("old-chat", archived = true)), total = 2)
        }
        val messages: suspend (CombinedProfile, String, Int) -> MessagePage = { actualOwner, id, offset ->
            assertEquals(owner, actualOwner)
            assertEquals("old-chat", id)
            checked += offset
            if (offset == 0) {
                MessagePage(id, List(HISTORY_MESSAGE_PAGE) { index -> MessageRow(index.toLong() + 1, role = "user", content = JsonPrimitive("Opening message")) })
            } else {
                MessagePage(id, listOf(
                    MessageRow(60, role = "tool", content = JsonPrimitive("Reports from Mars in a hidden tool")),
                    MessageRow(61, role = "assistant", content = JsonPrimitive("The reports from Mars arrived.")),
                ))
            }
        }

        val firstBatch = advanceCombinedHistorySearch(initial, "reports from Mars", list, messages, requestLimit = 2)
        assertEquals(listOf(0), checked)
        assertEquals(HISTORY_MESSAGE_PAGE, firstBatch.historySearch?.positions?.single()?.messageOffset)
        assertEquals(catalog.size + 1, firstBatch.chats.size)
        val finished = advanceCombinedHistorySearch(firstBatch, "reports from Mars", list, messages)
        assertEquals(listOf(0, HISTORY_MESSAGE_PAGE), checked)
        assertEquals(catalog.size + 2, finished.chats.size)
        assertEquals("The reports from Mars arrived.", finished.chats.single { it.row.id == "old-chat" }.row.preview)
        assertEquals(1, finished.historySearch?.checked)
        assertEquals(emptyList<HistorySearchPosition>(), finished.historySearch?.positions)
    }

    @Test fun olderTextScanRetainsItsPlaceOnFailureAndSkipsToolOnlyMatches() = runTest {
        val dashboard = CombinedSource("home", "alice", "Home", "")
        val owner = CombinedProfile(dashboard, Profile("archived"))
        val scope = HistorySearchScope(owner, "tui")
        val old = SessionRow("old")
        val result = CombinedResult(emptyList(), historySearch = CombinedHistorySearch(
            listOf(HistorySearchPosition(scope, sessions = listOf(old), hasMoreSessions = false, messageOffset = 50)),
        ))
        val failed = advanceCombinedHistorySearch(result, "hidden", { _, _ -> error("Page already read") }, messages = { _, _, _ ->
            throw HermesException.NotHermes()
        })
        assertEquals(listOf("Home"), failed.historySearch?.failures)
        assertEquals(50, failed.historySearch?.positions?.single()?.messageOffset)

        val retry = advanceCombinedHistorySearch(failed, "hidden", { _, _ -> error("Page already read") }, messages = { _, id, offset ->
            assertEquals(50, offset)
            MessagePage(id, listOf(MessageRow(51, role = "tool", content = JsonPrimitive("hidden"))))
        })
        assertEquals(emptyList<CombinedChat>(), retry.chats)
        assertEquals(1, retry.historySearch?.checked)
        assertEquals(emptyList<String>(), retry.historySearch?.failures)
    }

}
