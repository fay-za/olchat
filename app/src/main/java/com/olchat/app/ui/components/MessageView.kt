package com.olchat.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.olchat.app.data.db.MessageEntity
import com.olchat.app.domain.format.BoldText
import com.olchat.app.domain.format.MessageParser
import com.olchat.app.domain.format.RevealTiming
import com.olchat.app.domain.format.ScenarioMarkers
import com.olchat.app.domain.format.SegmentType
import com.olchat.app.domain.model.AppearanceSettings
import com.olchat.app.domain.model.TextStyleSlot
import com.olchat.app.domain.theme.ResolvedTheme
import kotlinx.coroutines.flow.StateFlow

fun annotatedColor(argb: Long, alpha: Float): Color = Color(argb).copy(alpha = alpha.coerceIn(0f, 1f))

/**
 * ONE bubble per message: action and dialogue segments become styled spans that flow inline
 * (or start on a new line when [newLinePerSegment] is on). Delimiters are hidden unless enabled.
 */
fun annotateMessage(
    raw: String,
    isUser: Boolean,
    theme: ResolvedTheme,
    fontSizeSp: Float,
    showAsterisks: Boolean,
    showQuotes: Boolean,
    newLinePerSegment: Boolean,
    revealedWords: Int? = null,
    /** Range (in the annotated text) drawn with [fadeAlpha]; used for the word fade-in effect. */
    fadeRange: IntRange? = null,
    fadeAlpha: Float = 1f,
): AnnotatedString {
    val text = if (revealedWords != null) RevealTiming.visibleText(raw, revealedWords) else ScenarioMarkers.strip(raw)
    val segments = MessageParser.parse(text, streaming = revealedWords != null)
    val fadeStart = fadeRange?.first ?: 0
    val fadeEnd = if (fadeRange != null) fadeRange.last + 1 else 0
    val fading = fadeRange != null && fadeAlpha < 0.999f
    return buildAnnotatedString {
        var cursor = 0
        var segmentColor = Color(theme.textPrimary)
        var segmentAlpha = 1f
        // Appends text, splitting it so the part inside [fadeStart, fadeEnd) is drawn with alpha * fadeAlpha.
        fun emit(part: String) {
            if (part.isEmpty()) return
            if (!fading) { append(part); cursor += part.length; return }
            var i = 0
            while (i < part.length) {
                val inside = (cursor + i) in fadeStart until fadeEnd
                var j = i + 1
                while (j < part.length && (((cursor + j) in fadeStart until fadeEnd) == inside)) j++
                val chunk = part.substring(i, j)
                if (inside) {
                    withStyle(SpanStyle(color = segmentColor.copy(alpha = (segmentAlpha * fadeAlpha).coerceIn(0f, 1f)))) { append(chunk) }
                } else {
                    append(chunk)
                }
                i = j
            }
            cursor += part.length
        }
        segments.forEachIndexed { index, segment ->
            if (index > 0) emit(if (newLinePerSegment) "\n" else " ")
            val action = segment.type == SegmentType.ACTION
            val slot = when {
                action && isUser -> TextStyleSlot.USER_ACTION
                action -> TextStyleSlot.CHARACTER_ACTION
                isUser -> TextStyleSlot.USER_DIALOGUE
                else -> TextStyleSlot.CHARACTER_DIALOGUE
            }
            val style = theme.styles.getValue(slot)
            segmentColor = Color(style.color)
            segmentAlpha = style.alpha.coerceIn(0f, 1f)
            val span = SpanStyle(
                color = annotatedColor(style.color, style.alpha),
                fontWeight = if (style.bold) FontWeight.Bold else null,
                fontStyle = if (style.italic) FontStyle.Italic else null,
                textDecoration = if (style.underline) TextDecoration.Underline else null,
                fontSize = (fontSizeSp * style.sizeScale).sp,
            )
            withStyle(span) {
                if (action && showAsterisks) emit("*")
                if (!action && showQuotes) emit("\"")
                BoldText.split(segment.text).forEach { (chunk, bold) ->
                    if (bold) withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { emit(chunk) } else emit(chunk)
                }
                if (!action && showQuotes) emit("\"")
                if (action && showAsterisks) emit("*")
            }
        }
    }
}

private fun commonPrefixLength(a: String, b: String): Int {
    val n = minOf(a.length, b.length)
    var i = 0
    while (i < n && a[i] == b[i]) i++
    return i
}

/**
 * Message text where newly appearing words fade in instead of popping in.
 * - [revealedWords] != null: Instant replies reveal — shows exactly that many visible words; each tick fades in the new word.
 * - [revealedWords] == null: live streaming — only the characters that just arrived fade in.
 * [semanticsText], when set, becomes the accessibility text (TalkBack reads the complete message once, not per word).
 * The system "remove animations" setting disables the fade.
 */
@Composable
fun FadeInText(
    raw: String,
    isUser: Boolean,
    theme: ResolvedTheme,
    fontSizeSp: Float,
    showAsterisks: Boolean,
    showQuotes: Boolean,
    newLinePerSegment: Boolean,
    revealedWords: Int?,
    modifier: Modifier = Modifier,
    semanticsText: String? = null,
    fadeMillis: Int = 150,
) {
    val context = LocalContext.current
    val animationsOn = remember {
        runCatching { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f }.getOrDefault(true)
    }
    val current = remember(raw, revealedWords, theme, fontSizeSp, showAsterisks, showQuotes, newLinePerSegment) {
        annotateMessage(raw, isUser, theme, fontSizeSp, showAsterisks, showQuotes, newLinePerSegment, revealedWords)
    }
    // Live mode: keep the raw text of the previous step so only the newly arrived characters fade in.
    var previousRaw by remember { mutableStateOf("") }
    val capturedPreviousRaw = remember(raw) { previousRaw }
    val previousAnnotatedText = if (revealedWords != null) {
        remember(raw, revealedWords, theme, fontSizeSp, showAsterisks, showQuotes, newLinePerSegment) {
            annotateMessage(raw, isUser, theme, fontSizeSp, showAsterisks, showQuotes, newLinePerSegment, (revealedWords - 1).coerceAtLeast(0)).text
        }
    } else {
        remember(capturedPreviousRaw, theme, fontSizeSp, showAsterisks, showQuotes, newLinePerSegment) {
            if (capturedPreviousRaw.isEmpty()) "" else annotateMessage(capturedPreviousRaw, isUser, theme, fontSizeSp, showAsterisks, showQuotes, newLinePerSegment, null).text
        }
    }
    val currentText = current.text
    val prefix = commonPrefixLength(previousAnnotatedText, currentText)
    val fadeRange = if (animationsOn && prefix < currentText.length) prefix until currentText.length else null
    val fade = remember { Animatable(1f) }
    LaunchedEffect(currentText, fadeRange, animationsOn) {
        if (revealedWords == null) previousRaw = raw // remember this step before the next live update arrives
        if (!animationsOn || fadeRange == null) {
            fade.snapTo(1f)
        } else {
            fade.snapTo(0f)
            fade.animateTo(1f, animationSpec = tween(durationMillis = fadeMillis))
        }
    }
    val alpha = fade.value
    val display = if (fadeRange == null || alpha >= 0.999f) current else annotateMessage(raw, isUser, theme, fontSizeSp, showAsterisks, showQuotes, newLinePerSegment, revealedWords, fadeRange, alpha)
    val semanticsModifier = if (semanticsText != null) Modifier.clearAndSetSemantics { contentDescription = semanticsText } else Modifier
    Text(display, color = Color(theme.textPrimary), modifier = modifier.then(semanticsModifier))
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MessageBubble(
    message: MessageEntity,
    speakerName: String,
    speakerAvatar: String?,
    isUser: Boolean,
    theme: ResolvedTheme,
    appearance: AppearanceSettings,
    showAsterisks: Boolean,
    showQuotes: Boolean,
    newLinePerSegment: Boolean,
    revealWords: StateFlow<Int>?,
    onLongPress: () -> Unit,
    onSkipReveal: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val raw = message.selectedText
    val fontSize = appearance.fontSizeSp
    val full = remember(raw, isUser, theme, fontSize, showAsterisks, showQuotes, newLinePerSegment) {
        annotateMessage(raw, isUser, theme, fontSize, showAsterisks, showQuotes, newLinePerSegment, revealedWords = null)
    }
    val bubbleColor = Color(if (isUser) theme.userBubble else theme.characterBubble).copy(alpha = appearance.bubbleOpacity.coerceIn(0.25f, 1f))
    val shape = RoundedCornerShape(appearance.bubbleCornerRadiusDp.dp)
    Row(
        modifier = modifier.fillMaxWidth().padding(vertical = appearance.messageSpacingDp.dp / 2),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Top,
    ) {
        if (appearance.showAvatars && !isUser) Avatar(speakerAvatar, speakerName, 34.dp, Modifier.padding(end = 8.dp))
        Column(modifier = Modifier.weight(1f, fill = false), horizontalAlignment = if (isUser) Alignment.End else Alignment.Start) {
            Text(
                speakerName,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 6.dp, end = 6.dp, bottom = 3.dp),
            )
            Box(
                modifier = Modifier
                    .clip(shape)
                    .background(bubbleColor)
                    .combinedClickable(onClick = onSkipReveal, onLongClick = onLongPress)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
            ) {
                if (revealWords != null) {
                    RevealingText(raw, isUser, theme, fontSize, showAsterisks, showQuotes, newLinePerSegment, revealWords, full.text)
                } else {
                    Text(full, color = Color(theme.textPrimary))
                }
            }
        }
        if (appearance.showAvatars && isUser) Avatar(speakerAvatar, speakerName, 34.dp, Modifier.padding(start = 8.dp))
    }
}

/** Only this composable recomposes on each reveal tick, never the surrounding list. Each new word fades in. */
@Composable
private fun RevealingText(raw: String, isUser: Boolean, theme: ResolvedTheme, fontSize: Float, showAsterisks: Boolean, showQuotes: Boolean, newLine: Boolean, revealWords: StateFlow<Int>, fullText: String) {
    val words by revealWords.collectAsState()
    FadeInText(raw, isUser, theme, fontSize, showAsterisks, showQuotes, newLine, revealedWords = words, semanticsText = fullText)
}

/** Animated three-dot typing indicator shown next to the character's avatar while the reply is generating. */
@Composable
fun TypingIndicator(name: String, avatar: String?, modifier: Modifier = Modifier, showAvatar: Boolean = true) {
    val transition = rememberInfiniteTransition(label = "typing")
    val dotColor = MaterialTheme.colorScheme.onSurfaceVariant
    Row(modifier = modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (showAvatar) Avatar(avatar, name, 34.dp, Modifier.padding(end = 8.dp))
        Row(
            modifier = Modifier.clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            repeat(3) { i ->
                val alpha by transition.animateFloat(
                    initialValue = 0.25f, targetValue = 1f,
                    animationSpec = infiniteRepeatable(tween(450, delayMillis = i * 150), RepeatMode.Reverse), label = "dot$i",
                )
                Box(Modifier.size(7.dp).alpha(alpha).clip(RoundedCornerShape(50)).background(dotColor))
            }
        }
        Spacer(Modifier.width(8.dp))
        Text("$name is typing", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
