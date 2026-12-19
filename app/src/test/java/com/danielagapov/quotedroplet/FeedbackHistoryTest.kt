package com.danielagapov.quotedroplet

import com.danielagapov.quotedroplet.data.FeedbackHistoryService
import com.danielagapov.quotedroplet.data.FeedbackNotificationContent
import com.danielagapov.quotedroplet.data.FeedbackStore
import com.danielagapov.quotedroplet.data.FeedbackSubmitResponse
import com.danielagapov.quotedroplet.data.RemoteFeedbackItem
import com.danielagapov.quotedroplet.data.StoredFeedback
import com.danielagapov.quotedroplet.data.feedbackNotificationContent
import com.danielagapov.quotedroplet.data.mergeFeedback
import com.danielagapov.quotedroplet.data.parseFeedbackSubmitResponse
import com.danielagapov.quotedroplet.data.parseRemoteFeedback
import com.danielagapov.quotedroplet.data.sanitizedFeedbackNote
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FeedbackHistoryTest {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false; coerceInputValues = true; isLenient = true }
    private val token = "0123456789abcdef0123456789abcdef"

    /** A store backed by memory; [saved] holds what would have been written to disk. */
    private class Disk { var saved: String? = null }

    private fun store(disk: Disk = Disk()) = FeedbackStore(json, disk.saved) { disk.saved = it }

    private fun remote(id: Int, status: String, note: String? = null) = RemoteFeedbackItem(
        id = id, type = "bug", content = "x", status = status, resolutionNote = note,
        createdAt = "2026-12-01T10:00:00Z", resolvedAt = if (status == "resolved") "2026-12-03T09:30:00Z" else null,
    )

    private fun stored(token: String, id: Int?, resolved: Boolean = false, note: String? = null, created: Long = 1_000) =
        StoredFeedback(
            token = token, serverId = id, type = "General", text = "text $token", createdAtMillis = created,
            status = if (resolved) "resolved" else "open", resolutionNote = note,
        )

    @Test
    fun submissionIsStoredWithTokenIdTypeTextAndDate() {
        val s = store()
        val stored = s.recordSubmission(FeedbackSubmitResponse(true, 12, token), "Bug Report", "  The widget is blank  ", nowMillis = 5_000)

        assertTrue(stored)
        val item = s.all().single()
        assertEquals(token, item.token)
        assertEquals(12, item.serverId)
        assertEquals("Bug Report", item.type)
        assertEquals("The widget is blank", item.text)
        assertEquals(5_000L, item.createdAtMillis)
        assertEquals("open", item.status)
    }

    @Test
    fun submissionWithoutTokenStoresNothing() {
        val s = store()
        assertFalse(s.recordSubmission(FeedbackSubmitResponse(true, 12, null), "General", "Hello"))
        assertFalse(s.recordSubmission(FeedbackSubmitResponse(true, null, "  "), "General", "Hello"))
        assertTrue(s.all().isEmpty())
    }

    @Test
    fun storeIsNewestFirstIgnoresDuplicateTokensAndSurvivesRestart() {
        val disk = Disk()
        val s = store(disk)
        s.add("a", 1, "General", "old", nowMillis = 100)
        s.add("b", 2, "General", "new", nowMillis = 200)
        assertFalse(s.add("a", 1, "General", "dup", nowMillis = 300))

        assertEquals(listOf("b", "a"), s.all().map { it.token })
        // A new store over the same saved data (the app restarting) sees the same list
        assertEquals(s.all(), store(disk).all())
        assertTrue(store(Disk().apply { saved = "not json" }).all().isEmpty())
    }

    @Test
    fun mergeFlagsOnlyNewlyResolvedItemsAndKeepsUnknownOnes() {
        val open = stored("a", 1)
        val done = stored("b", 2, resolved = true, note = "Done")
        val unknown = stored("c", 3)

        val result = mergeFeedback(
            listOf(open, done, unknown),
            listOf(remote(1, "resolved", "Fixed (https://github.com/x/y/pull/1)"), remote(2, "resolved")),
        )

        assertEquals(listOf("a"), result.newlyResolved.map { it.token })
        assertEquals("resolved", result.items[0].status)
        assertEquals("Fixed", result.items[0].resolutionNote)
        assertNotNull(result.items[0].resolvedAtMillis)
        assertEquals(unknown, result.items[2])
    }

    @Test
    fun mergeOfStillOpenOrReopenedItemsDoesNotNotify() {
        val result = mergeFeedback(listOf(stored("a", 1, resolved = true, note = "Done")), listOf(remote(1, "open", "stale")))

        assertTrue(result.newlyResolved.isEmpty())
        assertEquals("open", result.items[0].status)
        assertNull(result.items[0].resolutionNote)
        assertNull(result.items[0].resolvedAtMillis)
    }

    @Test
    fun notificationForOneItemUsesTruncatedNote() {
        val long = List(40) { "word" }.joinToString(" ")
        val item = stored("a", 7, resolved = true, note = long)

        val content = feedbackNotificationContent(listOf(item))!!

        assertEquals("Your feedback was resolved", content.title)
        assertTrue(content.body.length <= 121)
        assertTrue(content.body.endsWith("\u2026"))
        assertEquals("7", content.feedbackId)
        assertEquals("Tap to see what changed.", feedbackNotificationContent(listOf(item.copy(resolutionNote = null)))!!.body)
        assertEquals("Fixed it", feedbackNotificationContent(listOf(item.copy(resolutionNote = "Fixed it")))!!.body)
    }

    @Test
    fun notificationForSeveralItemsIsSummarized() {
        val content = feedbackNotificationContent(
            listOf(stored("a", 1, resolved = true, created = 1), stored("b", 2, resolved = true, created = 2)),
        )!!

        assertEquals("2 of your feedback reports were resolved", content.title)
        assertEquals("Tap to see what changed.", content.body)
        assertEquals("2", content.feedbackId)
    }

    @Test
    fun testEntriesAndEmptyListsNeverNotify() {
        assertNull(feedbackNotificationContent(listOf(stored("a", 1, resolved = true, note = "Test entry, ignore"))))
        assertNull(feedbackNotificationContent(emptyList()))
        // A test entry doesn't count towards the "N reports" summary
        val content = feedbackNotificationContent(
            listOf(stored("a", 1, resolved = true, note = "test entry"), stored("b", 2, resolved = true, note = "Real fix")),
        )!!
        assertEquals("Your feedback was resolved", content.title)
        assertEquals("Real fix", content.body)
    }

    @Test
    fun backendJsonIsDecoded() {
        val submit = parseFeedbackSubmitResponse(json, """{"success":true,"id":12,"token":"$token"}""")
        assertEquals(12, submit.id)
        assertEquals(token, submit.token)
        // An unreadable body still counts as sent, just without a token
        assertNull(parseFeedbackSubmitResponse(json, "OK").token)
        assertNull(parseFeedbackSubmitResponse(json, null).token)

        val items = parseRemoteFeedback(
            json,
            """[{"id":5,"type":"bug","content":"Widget broken","status":"resolved","resolution_note":"Fixed the widget",
               "created_at":"2026-12-01T10:00:00Z","resolved_at":"2026-12-03T09:30:00Z"},
              {"id":4,"type":"feature","content":"Dark mode","status":"open","resolution_note":null,
               "created_at":"2026-12-01T10:00:00Z","resolved_at":null}]""",
        )
        assertEquals(2, items.size)
        assertEquals("Fixed the widget", items[0].resolutionNote)
        assertEquals("2026-12-03T09:30:00Z", items[0].resolvedAt)
        assertNull(items[1].resolutionNote)
        assertNull(items[1].resolvedAt)
    }

    @Test
    fun noteSanitizingRemovesLinksAndDanglingPunctuation() {
        assertEquals("Fixed in v6.5", sanitizedFeedbackNote("Fixed in v6.5 (https://github.com/a/b/pull/1)"))
        assertEquals("Fixed", sanitizedFeedbackNote("Fixed: https://github.com/a/b/pull/1"))
        assertNull(sanitizedFeedbackNote("(https://github.com/a/b/pull/1)"))
        assertEquals("Added dark mode. Thanks!", sanitizedFeedbackNote("Added dark mode.\n\n Thanks!"))
        assertNull(sanitizedFeedbackNote(null))
    }

    @Test
    fun refreshAnnouncesNewlyResolvedOnceAndRespectsNotifyFlag() = runBlocking {
        val s = store()
        s.add("a", 1, "Bug Report", "one", nowMillis = 100)
        s.add("b", 2, "General", "two", nowMillis = 200)
        val announced = mutableListOf<FeedbackNotificationContent>()
        val service = FeedbackHistoryService(s, fetch = { listOf(remote(1, "resolved", "Fixed")) }, announce = { announced += it })

        assertTrue(service.refresh(notify = true))
        assertEquals(1, announced.size)
        assertEquals("Fixed", announced[0].body)
        assertTrue(s.all().first { it.token == "a" }.isResolved)

        // Already seen as resolved: no second notification
        assertTrue(service.refresh(notify = true))
        assertEquals(1, announced.size)
    }

    @Test
    fun refreshFromTheScreenSavesChangesWithoutNotifying() = runBlocking {
        val s = store()
        s.add("a", 1, "General", "one", nowMillis = 100)
        val announced = mutableListOf<FeedbackNotificationContent>()
        val service = FeedbackHistoryService(s, fetch = { listOf(remote(1, "resolved")) }, announce = { announced += it })

        assertTrue(service.refresh(notify = false))
        assertTrue(announced.isEmpty())
        assertTrue(s.all().single().isResolved)
        // ... and the later foreground check has nothing new to announce either
        service.refresh(notify = true)
        assertTrue(announced.isEmpty())
    }

    @Test
    fun refreshSendsAtMost50TokensAndSkipsTheNetworkWhenEmpty() = runBlocking {
        var requested: List<String>? = null
        val s = store()
        val service = FeedbackHistoryService(s, fetch = { requested = it; emptyList() }, announce = {})

        assertTrue(service.refresh(notify = true))
        assertNull(requested)

        repeat(60) { s.add("t$it", it, "General", "x$it", nowMillis = it.toLong()) }
        assertTrue(service.refresh(notify = true))
        assertEquals(50, requested?.size)
        assertEquals("t59", requested?.first()) // newest first
    }

    @Test
    fun unreachableServerKeepsStoredDataAndReportsFailure() = runBlocking {
        val s = store()
        s.add("a", 1, "General", "one", nowMillis = 100)
        val announced = mutableListOf<FeedbackNotificationContent>()
        val service = FeedbackHistoryService(s, fetch = { null }, announce = { announced += it })

        assertFalse(service.refresh(notify = true))
        assertTrue(announced.isEmpty())
        assertEquals("open", s.all().single().status)
    }
}
