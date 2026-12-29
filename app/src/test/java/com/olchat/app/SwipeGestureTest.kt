package com.olchat.app

import com.olchat.app.domain.chat.SwipeGesture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SwipeGestureTest {
    private val width = 1080f
    private val slop = SwipeGesture.slopFor(width)

    @Test fun slopIsAFifthOfTheWidthWithAMinimum() {
        assertEquals(216f, slop, 0.01f)
        assertEquals(80f, SwipeGesture.slopFor(300f), 0.01f)
    }

    @Test fun shortSwipesDoNothing() {
        assertEquals(SwipeGesture.NONE, SwipeGesture.direction(-slop + 1f, slop, hasNext = true, hasPrev = true, generating = false))
        assertEquals(SwipeGesture.NONE, SwipeGesture.direction(slop - 1f, slop, hasNext = true, hasPrev = true, generating = false))
        assertEquals(SwipeGesture.NONE, SwipeGesture.direction(0f, slop, hasNext = true, hasPrev = true, generating = false))
    }

    @Test fun swipeLeftGoesToNextAlternateOrGeneratesWhenIdle() {
        // there is already a next alternate -> select it
        assertEquals(SwipeGesture.NEXT, SwipeGesture.direction(-slop, slop, hasNext = true, hasPrev = false, generating = false))
        // no next alternate and nothing generating -> regenerate a new one
        assertEquals(SwipeGesture.NEXT, SwipeGesture.direction(-slop * 1.5f, slop, hasNext = false, hasPrev = false, generating = false))
        // already generating: a left swipe cannot start another generation
        assertEquals(SwipeGesture.NONE, SwipeGesture.direction(-slop * 2f, slop, hasNext = false, hasPrev = false, generating = true))
        // ...but selecting an existing alternate still works while generating
        assertEquals(SwipeGesture.NEXT, SwipeGesture.direction(-slop * 2f, slop, hasNext = true, hasPrev = false, generating = true))
    }

    @Test fun swipeRightOnlyGoesToPreviousAlternate() {
        assertEquals(SwipeGesture.PREV, SwipeGesture.direction(slop, slop, hasNext = false, hasPrev = true, generating = false))
        assertEquals(SwipeGesture.NONE, SwipeGesture.direction(slop * 2f, slop, hasNext = true, hasPrev = false, generating = false))
    }

    @Test fun dragAlphaFadesWhileMovingAndNeverFallsBelowTheFloor() {
        assertEquals(1f, SwipeGesture.dragAlpha(0f, width), 0.0001f)
        assertTrue(SwipeGesture.dragAlpha(-width * 0.3f, width) < 1f)
        assertTrue(SwipeGesture.dragAlpha(width * 0.5f, width) < SwipeGesture.dragAlpha(width * 0.2f, width))
        assertEquals(0.4f, SwipeGesture.dragAlpha(width * 5f, width), 0.0001f)
        assertEquals(0.4f, SwipeGesture.dragAlpha(-width * 5f, width), 0.0001f)
    }

    @Test fun oldMessageSlidesOffToTheSideTheUserSwiped() {
        // swipe left (NEXT): the old bubble leaves to the LEFT (negative x)
        assertTrue(SwipeGesture.exitOffset(SwipeGesture.NEXT, width) < 0f)
        // swipe right (PREV): it leaves to the RIGHT
        assertTrue(SwipeGesture.exitOffset(SwipeGesture.PREV, width) > 0f)
        // and the new message always enters from the opposite side
        assertEquals(-SwipeGesture.exitOffset(SwipeGesture.NEXT, width), SwipeGesture.incomingOffset(SwipeGesture.NEXT, width) * (1.15f / 0.35f), 0.01f)
    }

    @Test fun incomingMessageComesFromTheOppositeSide() {
        // old left message left to the left (NEXT = -1): the new one slides in from the right (+)
        assertTrue(SwipeGesture.incomingOffset(SwipeGesture.NEXT, width) > 0f)
        // going back to the previous alternate (PREV = +1): new one enters from the left (-)
        assertTrue(SwipeGesture.incomingOffset(SwipeGesture.PREV, width) < 0f)
        assertEquals(width * 0.35f, SwipeGesture.incomingOffset(SwipeGesture.NEXT, width), 0.01f)
        // unknown direction -> no offset
        assertEquals(0f, SwipeGesture.incomingOffset(SwipeGesture.NONE, width), 0.0001f)
    }
}
