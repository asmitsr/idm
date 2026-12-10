package ai.antigem.ui.chat

import ai.antigem.domain.model.ChatMessage
import ai.antigem.domain.model.MessageRole
import ai.antigem.i18n.L
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.concurrent.ConcurrentHashMap

/**
 * The part of a chat the screen makes rows for. A chat opens with rows for its newest messages only (from a prompt,
 * about [START_MESSAGES] before the end); older ones are not even parsed until the list comes within [PREFETCH_ROWS]
 * rows of the top, then [MORE_MESSAGES] more at a time (built off the main thread like every update). Rows always
 * start at a prompt, so a reply or a folded run of steps is never cut. What the user reads stays in place when rows are
 * added above it: the list keeps its first visible row by key, and when that row is the loader row itself the row
 * under it is put back where it was ([anchorFor]).
 */
internal object FeedWindow {
    const val START_MESSAGES = 30
    const val MORE_MESSAGES = 40
    const val PREFETCH_ROWS = 40
    /** Rows under the loader remembered to put the list back after older rows came (see FeedWindowState.keepInPlace). */
    const val ANCHOR_ROWS = 8
    /** Older rows asked for and not come after this long (the agent had nothing, a load failed): asked for again. */
    const val ASK_AGAIN_MS = 5_000L
    /** How long the end of an idle chat is on screen before its rows and messages go back to its newest part. */
    const val TRIM_AFTER_MS = 20_000L

    /** The window of the chat on screen (for the prompt list: older prompts without rows are not listed). */
    @Volatile var current: FeedWindowState? = null

    /** Chat → the message its rows started at when it was last on screen (absent: never shown; null: the whole chat). */
    private val saved = ConcurrentHashMap<String, Any>()
    private object Whole

    /** The window of chat [convKey], starting where it was left (or where its kept tail starts, see [startAt]). */
    fun stateFor(convKey: String): FeedWindowState {
        val last = saved[convKey]
        return FeedWindowState(convKey, chosen = last != null, topId = last as? String)
    }

    internal fun remember(convKey: String, topId: String?) {
        if (convKey.isBlank() || convKey == "empty") return
        saved[convKey] = topId ?: Whole
    }

    /**
     * Chat [convKey]'s rows start at message [topId] (its kept tail, read from disk, starts there): also for its window
     * on screen when that has not chosen where to start yet (it was made before the tail was read).
     */
    fun startAt(convKey: String, topId: String) {
        remember(convKey, topId)
        current?.takeIf { it.convKey == convKey }?.startAt(topId)
    }

    /** Forgets chat [convKey]'s window (the chat was deleted). */
    fun forget(convKey: String) {
        saved.remove(convKey)
    }

    /** Forgets every chat's window. */
    fun clear() = saved.clear()

    /**
     * The first message to make rows for when about [count] messages before [end] are wanted: moved back to the prompt
     * that starts its turn. 0 = from the chat's first message.
     */
    fun startIndex(messages: List<ChatMessage>, end: Int, count: Int): Int {
        var i = (end - count).coerceAtLeast(0)
        while (i > 0 && messages[i].role != MessageRole.USER) i--
        return i
    }
}

/** One chat's row window (see [FeedWindow]); made per chat by the screen. */
@Stable
internal class FeedWindowState(val convKey: String, private var chosen: Boolean, topId: String?) {
    /** Rows start at this message; null = the whole chat. */
    var topId: String? = topId
        private set

    /** Bumped when [topId] moves up: the screen reads it, so it builds the rows again. */
    private var version by mutableIntStateOf(0)

    /**
     * The rows under the loader when older rows were asked for (top first, dividers left out) and where each was on
     * screen. Several, not one: a row can be gone once the older rows are in (it folded into a pill, its key changed).
     */
    private class Anchor(val rows: List<Pair<Any, Int>>, val firstIndex: Int)
    private var anchor: Anchor? = null

    /** The message the rows of [messages] start at (picked the first time the chat has messages). */
    fun topFor(messages: List<ChatMessage>): String? {
        @Suppress("UNUSED_EXPRESSION") version
        if (messages.isEmpty()) return topId
        val top = topId
        if (!chosen || (top != null && messages.none { it.id == top })) {
            // first rows of this chat, or the message they started at is gone (rewind, compaction, a reload): the newest part
            chosen = true
            val start = FeedWindow.startIndex(messages, messages.size, FeedWindow.START_MESSAGES)
            topId = if (start == 0) null else messages[start].id
            FeedWindow.remember(convKey, topId)
        }
        return topId
    }

    /** Starts at message [id] when no start was chosen yet (see [FeedWindow.startAt]). */
    fun startAt(id: String) {
        if (chosen) return
        chosen = true
        topId = id
        version++
    }

    /** True while older messages of the chat have no rows yet. */
    val hasAbove: Boolean get() = topId != null

    /** Moves the start [FeedWindow.MORE_MESSAGES] messages up (the list came near its top). */
    fun loadEarlier(messages: List<ChatMessage>, listState: LazyListState) {
        val top = topId ?: return
        val index = messages.indexOfFirst { it.id == top }
        if (index < 0) return
        val start = if (index == 0) 0 else FeedWindow.startIndex(messages, index, FeedWindow.MORE_MESSAGES)
        keepInPlace(listState)
        topId = if (start == 0) null else messages[start].id
        FeedWindow.remember(convKey, topId)
        version++
    }

    /**
     * Rows are about to come above the loaded ones (here or from the agent): the rows on screen now are put back where
     * they are once those exist ([anchorFor]). Called again while they are on their way, so a list still moving is put
     * back where it got to.
     */
    fun keepInPlace(listState: LazyListState) {
        val visible = listState.layoutInfo.visibleItemsInfo
        // the rows on screen now, wherever the list is near its top (an older page can put hundreds of rows above them,
        // and the list itself keeps its place by key only within about a hundred rows); messages' rows only: never the
        // loader, never a divider (a day's divider moves up with older rows of the same day)
        val under = visible.filter { it.key != ChatFeedItem.OlderLoader.key && (it.key as? String)?.startsWith("divider_") != true }
            .take(FeedWindow.ANCHOR_ROWS)
        if (under.isNotEmpty()) anchor = Anchor(under.map { it.key to it.offset }, under.first().index)
    }

    /**
     * Back to the newest part of the chat when the rows reach much further up (the user scrolled far up and came back
     * to the end): the rows dropped are far above the screen, so nothing on screen moves. True when it shrank.
     */
    fun shrink(messages: List<ChatMessage>): Boolean {
        if (messages.isEmpty()) return false
        val top = topId
        val from = if (top == null) 0 else messages.indexOfFirst { it.id == top }.coerceAtLeast(0)
        if (messages.size - from <= FeedWindow.START_MESSAGES * 3) return false
        val start = FeedWindow.startIndex(messages, messages.size, FeedWindow.START_MESSAGES)
        if (start <= from) return false
        topId = messages[start].id
        anchor = null
        FeedWindow.remember(convKey, topId)
        version++
        return true
    }

    /** The list left the part near its top: a place kept for rows that did not come yet is forgotten (it must not move the list later). */
    fun dropAnchor() {
        anchor = null
    }

    /** Index and scroll offset that put the row under the loader back where it was, once the new rows exist. */
    fun anchorFor(rows: List<ChatFeedItem>): Pair<Int, Int>? {
        val a = anchor ?: return null
        val firstKey = a.rows.first().first
        val firstIndex = rows.indexOfFirst { it.key == firstKey }
        if (firstIndex == a.firstIndex) {
            // the older rows were not built yet (they come with a later list)
            if (rows.firstOrNull() === ChatFeedItem.OlderLoader) return null
            // nothing came above them (nothing older was left): nothing to put back
            anchor = null
            return null
        }
        // the first of those rows that is still there goes back where it was
        for ((key, offset) in a.rows) {
            val index = if (key == firstKey) firstIndex else rows.indexOfFirst { it.key == key }
            if (index >= 0) {
                anchor = null
                return index to -offset
            }
        }
        // none of them is there any more: given up, so it can never move the list later (when such a key comes back)
        anchor = null
        return null
    }
}

/** The loader row at the top of a chat whose older messages have no rows yet (seen only on a fast fling to the top). */
@Composable
internal fun FeedOlderLoaderRow() {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 14.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 1.5.dp, color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(8.dp))
        Text(
            L.chat.feedWindow.loadingEarlierMessages,
            fontSize = 12.5.sp,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
        )
    }
}
