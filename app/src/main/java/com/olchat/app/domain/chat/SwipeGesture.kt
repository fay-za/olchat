package com.olchat.app.domain.chat

/**
 * Pure decision rules for the swipe-to-next-answer gesture on the newest character message.
 * A left swipe reveals/generates the next alternate (the old bubble leaves to the left, the new one enters from
 * the right); a right swipe goes back to the previous alternate (mirrored animation).
 */
object SwipeGesture {
    const val NONE = 0
    /** Swipe left: next alternate, or a new generation when there is none yet (and one is not already running). */
    const val NEXT = -1
    /** Swipe right: previous alternate, only when there is one. */
    const val PREV = 1

    fun slopFor(widthPx: Float): Float = (widthPx * 0.2f).coerceAtLeast(80f)

    fun direction(totalDx: Float, slop: Float, hasNext: Boolean, hasPrev: Boolean, generating: Boolean): Int = when {
        totalDx <= -slop && (hasNext || !generating) -> NEXT
        totalDx >= slop && hasPrev -> PREV
        else -> NONE
    }

    /** While dragging, the bubble fades a little as it moves away from the centre. */
    fun dragAlpha(offsetPx: Float, widthPx: Float): Float = (1f - kotlin.math.abs(offsetPx) / (widthPx * 1.6f)).coerceIn(0.4f, 1f)

    /** Where the old message slides off to: the same side as the swipe (left swipe -> off to the left). */
    fun exitOffset(direction: Int, widthPx: Float): Float = direction * widthPx * 1.15f

    /** Where the new message starts before sliding in: the opposite side of where the old one left to. */
    fun incomingOffset(direction: Int, widthPx: Float): Float = -direction * widthPx * 0.35f
}
