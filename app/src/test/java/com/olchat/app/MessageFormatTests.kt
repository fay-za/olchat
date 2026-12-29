package com.olchat.app

import com.olchat.app.domain.format.RevealController
import com.olchat.app.domain.format.RevealPolicy
import com.olchat.app.domain.format.RevealTiming
import com.olchat.app.domain.format.StyleCheck
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StyleCheckTest {
    @Test fun wellFormattedGreetingHasNoHints() {
        assertTrue(StyleCheck.check("*Mira tilts her head and smiles softly.* \"I missed you more than I expected.\" *She steps closer.*").isEmpty())
        assertTrue(StyleCheck.check("*She smiles.* \"Hello.\"").isEmpty())
    }

    @Test fun firstPersonInsideActionIsFlagged() {
        val hints = StyleCheck.check("*I smile and wave.* \"Hi there!\"")
        assertTrue(hints.any { it.title.contains("first person") })
        assertTrue(hints.none { it.title.contains("outside") })
        assertTrue(StyleCheck.check("*She brushes my hair aside.* \"There.\"").any { it.title.contains("first person") })
    }

    @Test fun unquotedSpeechIsFlagged() {
        val hints = StyleCheck.check("*Mira smiles.* Hello there, I missed you.")
        assertTrue(hints.any { it.title.contains("outside") })
        assertTrue(StyleCheck.check("{{char}}: Hello there, how are you?").any { it.title.contains("outside") })
        // bare single-word speaker labels are not flagged
        assertTrue(StyleCheck.check("{{char}}: \"Hello there.\"").isEmpty())
        assertTrue(StyleCheck.check("*She waves.*").isEmpty())
    }

    @Test fun curlyQuotesAndOnlyWarns() {
        assertTrue(StyleCheck.check("*She smiles.* “Hi there, welcome.”").isEmpty())
        assertTrue(StyleCheck.check("").isEmpty())
        assertTrue(StyleCheck.check("5 * 3 = 15").isEmpty())
    }
}

class RevealTest {
    private val sample = "*Mira tilts her head and smiles softly.* \"I missed you more than I expected.\" *She steps closer.*"

    @Test fun countsOnlyVisibleWords() {
        // 17 words in the sample
        assertEquals(17, RevealTiming.countWords(sample))
        assertEquals(0, RevealTiming.countWords("  * \" \" "))
        assertEquals(2, RevealTiming.countWords("**bold** text [[milestone_done]]"))
        assertEquals(2, RevealTiming.countWords("one — two"))
    }

    @Test fun revealsOneWordPerHundredMilliseconds() {
        val c = RevealController("one two three", startMs = 1_000)
        assertEquals(3, c.totalWords)
        assertEquals(1, c.revealedWords(1_000))
        assertEquals(1, c.revealedWords(1_099))
        assertEquals(2, c.revealedWords(1_100))
        assertEquals(2, c.revealedWords(1_199))
        assertEquals(3, c.revealedWords(1_200))
        assertTrue(c.isComplete(1_200))
        assertFalse(c.isComplete(1_199))
        assertEquals("one two three", c.textAt(5_000))
        assertEquals(200, c.durationMs)
    }

    @Test fun skippedRevealShowsCompleteText() {
        val c = RevealController(sample, startMs = 0)
        val complete = RevealTiming.visibleText(sample, c.totalWords)
        assertEquals(sample, complete)
        // jump straight to "all words revealed" (what tapping the message does)
        assertEquals(sample, RevealTiming.visibleText(sample, 999))
    }

    @Test fun partialRevealKeepsDelimitersOutOfTheVisiblePrefix() {
        val raw = "*Mira smiles.* \"Hello there.\""
        assertEquals("*Mira", RevealTiming.visibleText(raw, 1))
        assertEquals("*Mira smiles.", RevealTiming.visibleText(raw, 2))
        assertEquals("*Mira smiles.* \"Hello", RevealTiming.visibleText(raw, 3))
        assertEquals(raw, RevealTiming.visibleText(raw, 4))
        // the visible prefix is always a raw-text prefix, so the streaming parser renders it without flicker
        assertTrue(raw.startsWith(RevealTiming.visibleText(raw, 3)))
    }

    @Test fun stopWithPartialTextUsesTheSameReveal() {
        val partial = "*Mira tilts her head.* \"I missed"
        val c = RevealController(partial, startMs = 500, msPerWord = 100)
        assertEquals(6, c.totalWords)
        assertEquals("*Mira tilts her head.* \"I missed", c.textAt(500 + 500))
        assertEquals("*Mira", c.textAt(500))
    }

    @Test fun onlyTheNewestLiveMessageAnimatesAndAnimationsCanBeDisabled() {
        assertTrue(RevealPolicy.shouldAnimate(instantRepliesOn = true, animationsEnabled = true, isNewestLiveMessage = true, liveMessageId = "m1"))
        assertFalse(RevealPolicy.shouldAnimate(instantRepliesOn = false, animationsEnabled = true, isNewestLiveMessage = true, liveMessageId = "m1"))
        assertFalse(RevealPolicy.shouldAnimate(instantRepliesOn = true, animationsEnabled = false, isNewestLiveMessage = true, liveMessageId = "m1"))
        assertFalse(RevealPolicy.shouldAnimate(instantRepliesOn = true, animationsEnabled = true, isNewestLiveMessage = false, liveMessageId = "m1"))
        assertFalse(RevealPolicy.shouldAnimate(instantRepliesOn = true, animationsEnabled = true, isNewestLiveMessage = true, liveMessageId = null))
    }
}
