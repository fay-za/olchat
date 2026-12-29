package com.olchat.app.ui.screens.chat

import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.olchat.app.domain.chat.SwipeGesture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Animation state for "swipe to the next message" on the newest character bubble:
 * 1. the bubble follows the finger while dragging;
 * 2. past the threshold the old message fades out and slides off in the swipe direction;
 * 3. once the content changes (next alternate selected, or a regenerated reply stored) the new message fades in
 *    and slides in from the opposite side;
 * 4. if generating ends without new text (error/empty), the old message slides back in.
 */
@Stable
class SwipeBubbleState internal constructor(private val scope: CoroutineScope, private val widthPx: Float) {
    /** Message currently being dragged/hidden. Other messages ignore the animation values. */
    var animId by mutableStateOf<String?>(null); private set
    var offsetPx by mutableFloatStateOf(0f); private set
    var alpha by mutableFloatStateOf(1f); private set

    private var awaitingId by mutableStateOf<String?>(null)
    private var awaitingText by mutableStateOf<String?>(null)
    private var awaitingRegen = false
    private var awaitDir = SwipeGesture.NONE
    private var dragTotal = 0f
    private var job: Job? = null
    private val slop get() = SwipeGesture.slopFor(widthPx)

    fun onDragStart(id: String) {
        if (awaitingId == id) return // its old content slid out; wait for the replacement
        job?.cancel(); job = null
        animId = id
        dragTotal = 0f
        offsetPx = 0f
        alpha = 1f
    }

    fun onDrag(id: String, deltaPx: Float) {
        if (animId != id || awaitingId != null) return
        dragTotal = (dragTotal + deltaPx).coerceIn(-widthPx, widthPx)
        offsetPx = dragTotal
        alpha = SwipeGesture.dragAlpha(dragTotal, widthPx)
    }

    fun onDragCancel() {
        if (animId == null || awaitingId != null) return
        dragTotal = 0f
        job?.cancel()
        job = scope.launch { slideBack() }
    }

    /** Called when the finger lifts. Slides the old bubble out first, then triggers the next/previous alternate. */
    suspend fun onDragEnd(
        id: String, textNow: String, generating: Boolean, hasNext: Boolean, hasPrev: Boolean,
        onNext: () -> Unit, onPrev: () -> Unit,
    ) {
        if (animId != id || awaitingId != null) return
        val dir = SwipeGesture.direction(dragTotal, slop, hasNext, hasPrev, generating)
        if (dir == SwipeGesture.NONE) { dragTotal = 0f; slideBack(); return }
        awaitingId = id
        awaitingText = textNow
        awaitingRegen = dir == SwipeGesture.NEXT && !hasNext
        awaitDir = dir
        dragTotal = 0f
        slideOutAndThen(dir) { if (dir == SwipeGesture.NEXT) onNext() else onPrev() }
    }

    private suspend fun slideOutAndThen(dir: Int, then: () -> Unit) {
        val startX = offsetPx
        val startA = alpha
        val endX = SwipeGesture.exitOffset(dir, widthPx)
        animate(0f, 1f, animationSpec = tween(180, easing = FastOutLinearInEasing)) { t, _ ->
            offsetPx = startX + (endX - startX) * t
            alpha = startA + (0f - startA) * t
        }
        offsetPx = endX
        alpha = 0f
        then()
    }

    private suspend fun slideBack() {
        val startX = offsetPx
        val startA = alpha
        animate(0f, 1f, animationSpec = tween(160, easing = FastOutSlowInEasing)) { t, _ ->
            offsetPx = startX * (1f - t)
            alpha = startA + (1f - startA) * t
        }
        offsetPx = 0f
        alpha = 1f
    }

    /**
     * Call from a LaunchedEffect keyed on the message text and the generating flag. Detects when the new content
     * arrived and plays the slide-in; when a regeneration finishes without new text, restores the old bubble.
     */
    suspend fun onContentMaybeChanged(id: String, text: String, generating: Boolean) {
        if (awaitingId != id) return
        if (text != awaitingText) {
            val dir = awaitDir
            awaitingId = null
            awaitingRegen = false
            dragTotal = 0f
            job?.cancel()
            val from = SwipeGesture.incomingOffset(dir, widthPx)
            offsetPx = from
            alpha = 0f
            animate(0f, 1f, animationSpec = tween(260, easing = FastOutSlowInEasing)) { t, _ ->
                offsetPx = from * (1f - t)
                alpha = t
            }
            offsetPx = 0f
            alpha = 1f
        } else if (awaitingRegen && !generating) {
            // Give Room a moment to emit the newly stored alternate before deciding nothing arrived.
            delay(600)
            if (awaitingId != id) return // text change cancelled this effect and started the slide-in above
            awaitingId = null
            awaitingRegen = false
            dragTotal = 0f
            job?.cancel()
            val from = awaitDir * widthPx * 0.25f // returns from the side it left to
            offsetPx = from
            alpha = 0f
            animate(0f, 1f, animationSpec = tween(220, easing = FastOutSlowInEasing)) { t, _ ->
                offsetPx = from * (1f - t)
                alpha = t
            }
            offsetPx = 0f
            alpha = 1f
            if (animId == id) animId = null
        }
    }
}

@Composable
fun rememberSwipeBubbleState(): SwipeBubbleState {
    val scope = rememberCoroutineScope()
    val widthPx = with(LocalDensity.current) { LocalConfiguration.current.screenWidthDp.dp.toPx() }
    return remember(scope, widthPx) { SwipeBubbleState(scope, widthPx) }
}
