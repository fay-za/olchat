package com.olchat.app.domain.chat

/** Pure helpers for the chat's follow-bottom auto-scroll (unit-tested). */
object ChatAutoScroll {
    /**
     * How many pixels the list must scroll further down so the last item's bottom edge sits at the bottom of the
     * viewport. Works for last items taller than the viewport (long streaming replies) where scrolling to the item
     * index alone would only align its top edge.
     */
    fun bottomOverflowPx(lastItemOffset: Int, lastItemSize: Int, viewportEndOffset: Int, afterContentPadding: Int): Int {
        val visibleBottom = viewportEndOffset - afterContentPadding
        return (lastItemOffset + lastItemSize - visibleBottom).coerceAtLeast(0)
    }
}
