package com.olchat.app.ui.i18n

import android.content.Context
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text as M3Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import org.json.JSONObject
import java.util.Locale

/** Selectable languages: "system" follows the device language, everything else is a concrete code. */
val LANGUAGE_OPTIONS: List<Pair<String, String>> = listOf(
    "system" to "Follow system",
    "en" to "English",
    "ru" to "Русский",
    "uk" to "Українська",
    "es" to "Español",
    "fr" to "Français",
)

val SUPPORTED_LANGUAGE_CODES = setOf("en", "ru", "uk", "es", "fr")

/** Resolves the language setting ("system" or a code) to one of the supported language codes. */
fun resolveLanguage(setting: String, systemTag: String = Locale.getDefault().language): String {
    val code = if (setting == "system") systemTag.lowercase(Locale.ROOT).substringBefore('-') else setting.lowercase(Locale.ROOT)
    return if (code in SUPPORTED_LANGUAGE_CODES) code else "en"
}

/** English -> localized text map for the active language. Empty for English or when the asset is missing. */
val LocalStrings = staticCompositionLocalOf<Map<String, String>> { emptyMap() }

fun loadStrings(context: Context, setting: String): Map<String, String> {
    val code = resolveLanguage(setting)
    if (code == "en") return emptyMap()
    return runCatching {
        val text = context.assets.open("i18n/$code.json").bufferedReader().use { it.readText() }
        val obj = JSONObject(text)
        buildMap {
            val keys = obj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                put(key, obj.optString(key))
            }
        }
    }.getOrDefault(emptyMap())
}

/** Translates a UI string (exact match against the generated dictionary); unknown strings pass through in English. */
fun translate(text: String, strings: Map<String, String>): String = strings[text] ?: text

/**
 * Drop-in replacement for Material3 [Text] that translates the English UI dictionary key before rendering.
 * All app screens import this instead of material3.Text, so strings in helper composables are translated too.
 */
@Composable
fun Text(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    fontStyle: FontStyle? = null,
    fontWeight: FontWeight? = null,
    fontFamily: FontFamily? = null,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    lineHeight: TextUnit = TextUnit.Unspecified,
    overflow: TextOverflow = TextOverflow.Clip,
    softWrap: Boolean = true,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
    style: TextStyle = LocalTextStyle.current,
) {
    M3Text(
        text = translate(text, LocalStrings.current),
        modifier = modifier, color = color, fontSize = fontSize, fontStyle = fontStyle, fontWeight = fontWeight,
        fontFamily = fontFamily, letterSpacing = letterSpacing, textDecoration = textDecoration, textAlign = textAlign,
        lineHeight = lineHeight, overflow = overflow, softWrap = softWrap, maxLines = maxLines, minLines = minLines,
        onTextLayout = onTextLayout, style = style,
    )
}

/** Styled/annotated text passes through unchanged (spans are preserved). */
@Composable
fun Text(
    text: AnnotatedString,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    fontStyle: FontStyle? = null,
    fontWeight: FontWeight? = null,
    fontFamily: FontFamily? = null,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    lineHeight: TextUnit = TextUnit.Unspecified,
    overflow: TextOverflow = TextOverflow.Clip,
    softWrap: Boolean = true,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
    style: TextStyle = LocalTextStyle.current,
    inlineContent: Map<String, InlineTextContent> = emptyMap(),
) {
    M3Text(
        text = text, modifier = modifier, color = color, fontSize = fontSize, fontStyle = fontStyle, fontWeight = fontWeight,
        fontFamily = fontFamily, letterSpacing = letterSpacing, textDecoration = textDecoration, textAlign = textAlign,
        lineHeight = lineHeight, overflow = overflow, softWrap = softWrap, maxLines = maxLines, minLines = minLines,
        onTextLayout = { onTextLayout?.invoke(it) }, style = style, inlineContent = inlineContent,
    )
}
