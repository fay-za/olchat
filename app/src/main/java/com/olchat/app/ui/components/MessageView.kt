package com.olchat.app.ui.components

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
): AnnotatedString {
    val text = if (revealedWords != null) RevealTiming.visibleText(raw, revealedWords) else ScenarioMarkers.strip(raw)
    val segments = MessageParser.parse(text, streaming = revealedWords != null)
    return buildAnnotatedString {
        segments.forEachIndexed { index, segment ->
            if (index > 0) append(if (newLinePerSegment) "\n" else " ")
            val action = segment.type == SegmentType.ACTION
            val slot = when {
                action && isUser -> TextStyleSlot.USER_ACTION
                action -> TextStyleSlot.CHARACTER_ACTION
                isUser -> TextStyleSlot.USER_DIALOGUE
                else -> TextStyleSlot.CHARACTER_DIALOGUE
            }
            val style = theme.styles.getValue(slot)
            val span = SpanStyle(
                color = annotatedColor(style.color, style.alpha),
                fontWeight = if (style.bold) FontWeight.Bold else null,
                fontStyle = if (style.italic) FontStyle.Italic else null,
                textDecoration = if (style.underline) TextDecoration.Underline else null,
                fontSize = (fontSizeSp * style.sizeScale).sp,
            )
            withStyle(span) {
                if (action && showAsterisks) append("*")
                if (!action && showQuotes) append("\"")
                BoldText.split(segment.text).forEach { (chunk, bold) ->
                    if (bold) withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(chunk) } else append(chunk)
                }
                if (!action && showQuotes) append("\"")
                if (action && showAsterisks) append("*")
            }
        }
    }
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

/** Only this composable recomposes on each reveal tick (40-100 ms), never the surrounding list. */
@Composable
private fun RevealingText(raw: String, isUser: Boolean, theme: ResolvedTheme, fontSize: Float, showAsterisks: Boolean, showQuotes: Boolean, newLine: Boolean, revealWords: StateFlow<Int>, fullText: String) {
    val words by revealWords.collectAsState()
    val annotated = remember(raw, words, theme, fontSize, showAsterisks, showQuotes, newLine) {
        annotateMessage(raw, isUser, theme, fontSize, showAsterisks, showQuotes, newLine, revealedWords = words)
    }
    // TalkBack reads the complete message (constant during the reveal), never word by word.
    Text(annotated, color = Color(theme.textPrimary), modifier = Modifier.clearAndSetSemantics { contentDescription = fullText })
}

/** Animated three-dot typing indicator shown next to the character's avatar while the reply is generating. */
@Composable
fun TypingIndicator(name: String, avatar: String?, showAvatar: Boolean = true, modifier: Modifier = Modifier) {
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
