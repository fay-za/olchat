package com.olchat.app

import com.olchat.app.domain.chat.ChatAutoScroll
import org.junit.Assert.assertEquals
import org.junit.Test

class AutoScrollTest {
    @Test fun bottomOverflowIsZeroWhenTheLastItemFitsAtTheBottom() {
        // last item top 900, height 200, viewport ends at 1100 (no content padding): it already touches the bottom
        assertEquals(0, ChatAutoScroll.bottomOverflowPx(900, 200, 1100, 0))
        // completely visible with room to spare
        assertEquals(0, ChatAutoScroll.bottomOverflowPx(500, 200, 1100, 0))
        // content padding below the last item is not part of the visible content: at max scroll the bubble ends above it
        assertEquals(0, ChatAutoScroll.bottomOverflowPx(884, 200, 1100, 16))
        assertEquals(16, ChatAutoScroll.bottomOverflowPx(900, 200, 1100, 16))
    }

    @Test fun bottomOverflowMeasuresHowFarALongLastBubbleExtendsBelowTheViewport() {
        // a reply taller than the screen: top aligned at 0, 2400 px tall, viewport 1100 -> need 1300 px more scroll
        assertEquals(1300, ChatAutoScroll.bottomOverflowPx(0, 2400, 1100, 0))
        // streaming added two wrapped lines (2 x 44 px) below the bottom edge
        assertEquals(88, ChatAutoScroll.bottomOverflowPx(880, 264, 1100 - 44, 0))
        // after-scroll padding reduces the remaining overflow
        assertEquals(1400, ChatAutoScroll.bottomOverflowPx(0, 2400, 1100, 100))
    }

    @Test fun scrollingIsNeverNegative() {
        assertEquals(0, ChatAutoScroll.bottomOverflowPx(50, 10, 100, 0))
        assertEquals(0, ChatAutoScroll.bottomOverflowPx(0, 0, 0, 0))
    }
}
