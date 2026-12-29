package com.olchat.app.ui.screens.chat

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.lazy.LazyListState
import com.olchat.app.domain.chat.ChatAutoScroll

/**
 * Signals that can change the bottom position of the chat list: a new item, the last bubble growing by a line
 * (streaming or instant reveal), the newest text changing, or the viewport resizing (keyboard/banner).
 */
internal data class ChatScrollSignal(
    val totalItems: Int,
    val lastItemSize: Int,
    val viewportEnd: Int,
    val newestId: String,
    val newestLength: Int,
    val revealId: String,
    val revealWords: Int,
)

/**
 * Scrolls the chat list smoothly (ease in/out) so the bottom of the newest bubble is visible. If the newest bubble
 * is taller than the viewport, first brings it into view and then eases down the remaining overflow.
 */
internal suspend fun LazyListState.animateToBottomSmooth(durationMs: Int = 260) {
    val info = layoutInfo
    if (info.totalItemsCount == 0) return
    val lastIndex = info.totalItemsCount - 1
    val lastVisible = info.visibleItemsInfo.lastOrNull() ?: return
    if (lastVisible.index < lastIndex) {
        animateScrollToItem(lastIndex)
    }
    val fresh = layoutInfo
    val last = fresh.visibleItemsInfo.lastOrNull { it.index == lastIndex } ?: return
    val overflow = ChatAutoScroll.bottomOverflowPx(last.offset, last.size, fresh.viewportEndOffset, fresh.afterContentPadding)
    if (overflow > 0) {
        animateScrollBy(overflow.toFloat(), tween(durationMillis = durationMs, easing = FastOutSlowInEasing))
    }
}
