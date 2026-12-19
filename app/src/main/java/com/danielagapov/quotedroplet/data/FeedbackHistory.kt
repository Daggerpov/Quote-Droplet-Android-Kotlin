package com.danielagapov.quotedroplet.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.time.Instant

/** What POST /feedback returns; `token` is the only handle the app gets on its own submission. */
@Serializable
data class FeedbackSubmitResponse(
    val success: Boolean? = null,
    val id: Int? = null,
    val token: String? = null,
)

/** Body of POST /feedback/mine (max 50 tokens). */
@Serializable
data class FeedbackTokensRequest(val tokens: List<String>)

/** One entry of POST /feedback/mine. The response doesn't echo tokens, so entries are matched by [id]. */
@Serializable
data class RemoteFeedbackItem(
    val id: Int,
    val type: String? = null,
    val content: String? = null,
    val status: String = "open",
    @SerialName("resolution_note") val resolutionNote: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("resolved_at") val resolvedAt: String? = null,
)

/** A feedback submission this device sent, kept locally with the last status the server reported. */
@Serializable
data class StoredFeedback(
    val token: String,
    /** The backend's id for the submission; /feedback/mine answers by id, not by token. */
    val serverId: Int? = null,
    val type: String,
    val text: String,
    val createdAtMillis: Long,
    /** "open" or "resolved", as last reported by the server (a new submission starts as "open"). */
    val status: String = STATUS_OPEN,
    val resolutionNote: String? = null,
    val resolvedAtMillis: Long? = null,
) {
    val isResolved: Boolean get() = status == STATUS_RESOLVED
    val createdAt: Instant get() = Instant.ofEpochMilli(createdAtMillis)

    companion object {
        const val STATUS_OPEN = "open"
        const val STATUS_RESOLVED = "resolved"
    }
}

private val urlInParentheses = Regex("""\s*\(https?://[^)]*\)""")
private val bareUrl = Regex("""https?://\S+""")
private val emptyParentheses = Regex("""\(\s*\)""")
private val whitespace = Regex("""\s+""")
private const val DANGLING = " :;,-\u2013\u2014("

/** Server notes are already sanitized; this keeps links out even if one slips through. Empty becomes null. */
fun sanitizedFeedbackNote(note: String?): String? {
    var text = note ?: return null
    text = text.replace(urlInParentheses, "").replace(bareUrl, "").replace(emptyParentheses, "")
    text = text.trim().replace(whitespace, " ").trimEnd { it in DANGLING }
    return text.ifEmpty { null }
}

/** Lenient parse of the POST /feedback body: an unreadable body still means the feedback went through. */
fun parseFeedbackSubmitResponse(json: Json, body: String?): FeedbackSubmitResponse =
    runCatching { json.decodeFromString(FeedbackSubmitResponse.serializer(), body.orEmpty()) }
        .getOrDefault(FeedbackSubmitResponse(success = true))

fun parseRemoteFeedback(json: Json, body: String): List<RemoteFeedbackItem> =
    json.decodeFromString(ListSerializer(RemoteFeedbackItem.serializer()), body)

/** Result of [mergeFeedback]. */
data class FeedbackMerge(val items: List<StoredFeedback>, val newlyResolved: List<StoredFeedback>)

/**
 * Merges the server's view into the stored list (matching by server id). Items that just became resolved
 * (stored status was not "resolved" and the server says it is) are returned separately. Stored items the
 * server didn't return are kept as they are.
 */
fun mergeFeedback(stored: List<StoredFeedback>, remote: List<RemoteFeedbackItem>): FeedbackMerge {
    val remoteById = remote.associateBy { it.id }
    val newlyResolved = mutableListOf<StoredFeedback>()
    val items = stored.map { item ->
        val server = item.serverId?.let { remoteById[it] } ?: return@map item
        val resolved = server.status == StoredFeedback.STATUS_RESOLVED
        val updated = item.copy(
            status = if (resolved) StoredFeedback.STATUS_RESOLVED else StoredFeedback.STATUS_OPEN,
            resolutionNote = if (resolved) sanitizedFeedbackNote(server.resolutionNote) else null,
            resolvedAtMillis = if (resolved) parseApiDate(server.resolvedAt)?.toEpochMilli() else null,
        )
        if (updated.isResolved && !item.isResolved) newlyResolved += updated
        updated
    }
    return FeedbackMerge(items, newlyResolved)
}

/** Text of the "feedback resolved" notification. */
data class FeedbackNotificationContent(val title: String, val body: String, val feedbackId: String)

private const val NOTE_MAX_LENGTH = 120

/**
 * Notification wording for the items that just turned resolved (same as the iOS app). Items whose note starts
 * with "test entry" never notify. Returns null when nothing is left to announce.
 */
fun feedbackNotificationContent(resolved: List<StoredFeedback>): FeedbackNotificationContent? {
    val visible = resolved.filterNot { it.resolutionNote.orEmpty().startsWith("test entry", ignoreCase = true) }
    val newest = visible.maxByOrNull { it.resolvedAtMillis ?: it.createdAtMillis } ?: return null
    val id = newest.serverId?.toString() ?: newest.token
    if (visible.size > 1) {
        return FeedbackNotificationContent("${visible.size} of your feedback reports were resolved", "Tap to see what changed.", id)
    }
    val note = newest.resolutionNote
    val body = when {
        note.isNullOrEmpty() -> "Tap to see what changed."
        note.length > NOTE_MAX_LENGTH -> note.take(NOTE_MAX_LENGTH).trim() + "\u2026"
        else -> note
    }
    return FeedbackNotificationContent("Your feedback was resolved", body, id)
}

/**
 * The feedback this device has sent, persisted as JSON (via [persist]) and exposed to the UI as a flow.
 * Each submission is identified by the token the backend returned; the token is also what the app uses to
 * ask for the submission's status later.
 */
class FeedbackStore(
    private val json: Json,
    initialJson: String?,
    private val persist: (String) -> Unit,
) {
    private val serializer = ListSerializer(StoredFeedback.serializer())
    private val _items = MutableStateFlow(
        initialJson?.let { runCatching { json.decodeFromString(serializer, it) }.getOrNull() }.orEmpty().sortedNewestFirst()
    )

    /** Newest first. */
    val items: StateFlow<List<StoredFeedback>> = _items.asStateFlow()

    fun all(): List<StoredFeedback> = _items.value

    fun save(items: List<StoredFeedback>) {
        val sorted = items.sortedNewestFirst()
        persist(json.encodeToString(serializer, sorted))
        _items.value = sorted
    }

    /** Returns false when this token is already stored. */
    fun add(token: String, serverId: Int?, type: String, text: String, nowMillis: Long = System.currentTimeMillis()): Boolean {
        val current = all()
        if (current.any { it.token == token }) return false
        save(current + StoredFeedback(token = token, serverId = serverId, type = type, text = text, createdAtMillis = nowMillis))
        return true
    }

    /** Stores a successful submission. A response without a token can't be tracked, so nothing is stored. */
    fun recordSubmission(
        response: FeedbackSubmitResponse,
        type: String,
        text: String,
        nowMillis: Long = System.currentTimeMillis(),
    ): Boolean {
        val token = response.token?.takeIf { it.isNotBlank() } ?: return false
        return add(token, response.id, type, text.trim(), nowMillis)
    }

    private fun List<StoredFeedback>.sortedNewestFirst() = sortedByDescending { it.createdAtMillis }

    companion object {
        private const val PREFS = "feedback"
        private const val KEY = "stored_feedback"

        fun create(context: Context, json: Json): FeedbackStore {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            return FeedbackStore(json, prefs.getString(KEY, null)) { prefs.edit().putString(KEY, it).apply() }
        }
    }
}

/**
 * Keeps the stored feedback in step with the backend (POST /feedback/mine) and announces submissions that turned
 * resolved. Quote Droplet has no accounts and no push, so this runs when the app opens or comes to the
 * foreground, plus a periodic background job.
 */
class FeedbackHistoryService(
    private val store: FeedbackStore,
    /** Asks the backend about up to 50 tokens; null when it couldn't be reached. */
    private val fetch: suspend (List<String>) -> List<RemoteFeedbackItem>?,
    /** Shows the notification (a no-op when notifications are off). */
    private val announce: (FeedbackNotificationContent) -> Unit,
) {
    // A foreground check and the background job must not both announce the same change
    private val lock = Mutex()

    /**
     * Fetches the status of every stored submission and saves the result. With [notify], announces the
     * submissions that turned resolved since the last check (pass false from the "Your feedback" screen itself,
     * where the person is already looking at the change). Returns whether the server was reached.
     */
    suspend fun refresh(notify: Boolean): Boolean = lock.withLock {
        val tokens = store.all().map { it.token }.take(MAX_TOKENS)
        if (tokens.isEmpty()) return true
        val remote = fetch(tokens) ?: return false
        // Re-read the store: a submission may have been added while the request was in flight
        val merged = mergeFeedback(store.all(), remote)
        store.save(merged.items)
        if (notify) feedbackNotificationContent(merged.newlyResolved)?.let(announce)
        true
    }

    companion object {
        const val MAX_TOKENS = 50
    }
}
