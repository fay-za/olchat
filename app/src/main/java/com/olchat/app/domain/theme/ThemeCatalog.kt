package com.olchat.app.domain.theme

import com.olchat.app.data.providers.OLChatJson
import com.olchat.app.domain.model.ThemeConfig
import com.olchat.app.domain.model.TextStyleSlot
import com.olchat.app.domain.model.TextStyleSpec
import com.olchat.app.domain.model.TextStyles
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

data class ResolvedTextStyle(
    val color: Long,
    val alpha: Float,
    val bold: Boolean,
    val italic: Boolean,
    val underline: Boolean,
    val sizeScale: Float,
)

/** Fully resolved colors and text styles for rendering. Pure data so derivation is unit-testable. */
data class ResolvedTheme(
    val id: String,
    val name: String,
    val isDark: Boolean,
    val accent: Long,
    val background: Long,
    val surface: Long,
    val userBubble: Long,
    val characterBubble: Long,
    val textPrimary: Long,
    val textSecondary: Long,
    val onUserBubble: Long,
    val styles: Map<TextStyleSlot, ResolvedTextStyle>,
)

/** Material You palette, passed in by the UI layer when dynamic color is enabled (API 31+). */
data class DynamicPalette(
    val isDark: Boolean,
    val accent: Long,
    val background: Long,
    val surface: Long,
    val userBubble: Long,
    val characterBubble: Long,
    val textPrimary: Long,
    val textSecondary: Long,
    val onUserBubble: Long,
)

object ThemeCatalog {
    const val SYSTEM = "system"

    private val LIGHT = ThemeConfig(
        accent = 0xFF5B5BD6, background = 0xFFF6F6FB, surface = 0xFFFFFFFF, userBubble = 0xFF5B5BD6, characterBubble = 0xFFEAEAF3,
        textPrimary = 0xFF1A1B22, textSecondary = 0xFF5C5F6E,
    )
    private val DARK = ThemeConfig(
        accent = 0xFF8C8CFF, background = 0xFF101216, surface = 0xFF1A1D24, userBubble = 0xFF4F4FBF, characterBubble = 0xFF232733,
        textPrimary = 0xFFF2F3F7, textSecondary = 0xFFA4A8B8,
    )
    private val AMOLED = ThemeConfig(
        accent = 0xFF9C9CFF, background = 0xFF000000, surface = 0xFF0C0D10, userBubble = 0xFF3E3E9E, characterBubble = 0xFF14161C,
        textPrimary = 0xFFF5F5F8, textSecondary = 0xFF9DA0AE,
    )
    private val OCEAN = ThemeConfig(
        accent = 0xFF38BDF8, background = 0xFF0B1B2B, surface = 0xFF122A40, userBubble = 0xFF0369A1, characterBubble = 0xFF16324D,
        textPrimary = 0xFFEAF6FF, textSecondary = 0xFF9FC3DE,
    )
    private val FOREST = ThemeConfig(
        accent = 0xFF4ADE80, background = 0xFF0E1A12, surface = 0xFF16281C, userBubble = 0xFF166534, characterBubble = 0xFF1B3324,
        textPrimary = 0xFFEAF7EE, textSecondary = 0xFFA3C4AE,
    )
    private val SUNSET = ThemeConfig(
        accent = 0xFFFB923C, background = 0xFF1F1218, surface = 0xFF2C1A24, userBubble = 0xFF9A3412, characterBubble = 0xFF38212C,
        textPrimary = 0xFFFFF1E8, textSecondary = 0xFFD9B8A6,
    )
    private val LAVENDER = ThemeConfig(
        accent = 0xFF7C5CDB, background = 0xFFF6F3FC, surface = 0xFFFFFFFF, userBubble = 0xFF7C5CDB, characterBubble = 0xFFECE6FA,
        textPrimary = 0xFF221A33, textSecondary = 0xFF645A7A,
    )

    /** Character.AI-style light palette: near-white canvas, white surfaces, soft neutral / periwinkle bubbles, charcoal text, blue accent. */
    private val FAMILIAR = ThemeConfig(
        accent = 0xFF4C6EF5, background = 0xFFF7F7F8, surface = 0xFFFFFFFF, userBubble = 0xFFDDE3FB, characterBubble = 0xFFF1F1F4,
        textPrimary = 0xFF17181C, textSecondary = 0xFF5F626E,
    )

    /** JanitorAI-style default ("Cleaner"): pure white canvas, light grey / pale violet bubbles, slate text, violet accent. */
    private val CLEANER = ThemeConfig(
        accent = 0xFF7C3AED, background = 0xFFFFFFFF, surface = 0xFFF9FAFB, userBubble = 0xFFEDE9FE, characterBubble = 0xFFF3F4F6,
        textPrimary = 0xFF111827, textSecondary = 0xFF4B5563,
    )

    /** Built-in schemes selectable in Appearance (Light/Dark/AMOLED + preset color schemes incl. Familiar and Cleaner). */
    val builtIns: List<Pair<String, Pair<String, ThemeConfig>>> = listOf(
        "light" to ("Light" to LIGHT),
        "dark" to ("Dark" to DARK),
        "amoled" to ("AMOLED black" to AMOLED),
        "ocean" to ("Ocean" to OCEAN),
        "forest" to ("Forest" to FOREST),
        "sunset" to ("Sunset" to SUNSET),
        "lavender" to ("Lavender" to LAVENDER),
        "familiar" to ("Familiar" to FAMILIAR),
        "cleaner" to ("Cleaner" to CLEANER),
    )

    fun builtInConfig(id: String): ThemeConfig? = builtIns.firstOrNull { it.first == id }?.second?.second

    fun builtInName(id: String): String = builtIns.firstOrNull { it.first == id }?.second?.first ?: id

    fun resolve(themeId: String, customThemes: Map<String, Pair<String, ThemeConfig>>, systemDark: Boolean, dynamic: DynamicPalette? = null): ResolvedTheme {
        val id = if (themeId == SYSTEM) (if (systemDark) "dark" else "light") else themeId
        val builtIn = builtInConfig(id)
        val custom = customThemes[id]
        val resolvedId: String
        val name: String
        val config: ThemeConfig
        when {
            builtIn != null -> { resolvedId = id; name = builtInName(id); config = builtIn }
            custom != null -> { resolvedId = id; name = custom.first; config = custom.second }
            else -> { resolvedId = "dark"; name = builtInName("dark"); config = DARK }
        }
        if (dynamic != null) {
            return ThemeDerivation.resolve(
                id = resolvedId, name = name,
                config = config.copy(
                    accent = dynamic.accent, background = dynamic.background, surface = dynamic.surface,
                    userBubble = dynamic.userBubble, characterBubble = dynamic.characterBubble,
                    textPrimary = dynamic.textPrimary, textSecondary = dynamic.textSecondary,
                ),
                isDark = dynamic.isDark, onUserBubbleOverride = dynamic.onUserBubble,
            )
        }
        return ThemeDerivation.resolve(resolvedId, name, config)
    }
}

object ThemeDerivation {
    fun isDarkColor(color: Long): Boolean = luminance(color) < 0.45

    /** Black or white, whichever reads better on [background]. */
    fun onColor(background: Long): Long = if (luminance(background) > 0.42) 0xFF111111 else 0xFFFFFFFF

    fun resolve(id: String, name: String, config: ThemeConfig, isDark: Boolean = isDarkColor(config.background), onUserBubbleOverride: Long? = null): ResolvedTheme {
        val onUser = onUserBubbleOverride ?: onColor(config.userBubble)
        fun resolveStyle(slot: TextStyleSlot, autoColor: Long): ResolvedTextStyle {
            val spec = config.textStyles.get(slot)
            return ResolvedTextStyle(
                color = spec.color ?: autoColor,
                alpha = spec.alpha.coerceIn(0f, 1f),
                bold = spec.bold,
                italic = spec.italic,
                underline = spec.underline,
                sizeScale = spec.sizeScale.coerceIn(0.5f, 2.5f),
            )
        }
        val styles = mapOf(
            TextStyleSlot.CHARACTER_ACTION to resolveStyle(TextStyleSlot.CHARACTER_ACTION, config.textPrimary),
            TextStyleSlot.CHARACTER_DIALOGUE to resolveStyle(TextStyleSlot.CHARACTER_DIALOGUE, config.textPrimary),
            TextStyleSlot.USER_ACTION to resolveStyle(TextStyleSlot.USER_ACTION, onUser),
            TextStyleSlot.USER_DIALOGUE to resolveStyle(TextStyleSlot.USER_DIALOGUE, onUser),
        )
        return ResolvedTheme(id, name, isDark, config.accent, config.background, config.surface, config.userBubble, config.characterBubble, config.textPrimary, config.textSecondary, onUser, styles)
    }

    /** WCAG relative luminance of an ARGB color. */
    fun luminance(color: Long): Double {
        fun channel(v: Int): Double {
            val c = v / 255.0
            return if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
        }
        val r = ((color shr 16) and 0xFF).toInt()
        val g = ((color shr 8) and 0xFF).toInt()
        val b = (color and 0xFF).toInt()
        return 0.2126 * channel(r) + 0.7152 * channel(g) + 0.0722 * channel(b)
    }

    fun contrastRatio(a: Long, b: Long): Double {
        val la = luminance(a); val lb = luminance(b)
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }

    /** Composites [fg] with [alpha] over [bg] (all opaque ARGB). */
    fun blend(fg: Long, alpha: Float, bg: Long): Long {
        val a = alpha.coerceIn(0f, 1f)
        fun ch(shift: Int): Int {
            val f = ((fg shr shift) and 0xFF).toFloat(); val b = ((bg shr shift) and 0xFF).toFloat()
            return (f * a + b * (1 - a)).toInt().coerceIn(0, 255)
        }
        return (0xFFL shl 24) or (ch(16).toLong() shl 16) or (ch(8).toLong() shl 8) or ch(0).toLong()
    }

    /** Gentle contrast warnings (ratio below [minRatio]); the user may keep the colors anyway. */
    fun contrastWarnings(theme: ResolvedTheme, minRatio: Double = 3.0): List<String> {
        val warnings = ArrayList<String>()
        val bubbles = mapOf(
            TextStyleSlot.CHARACTER_ACTION to theme.characterBubble,
            TextStyleSlot.CHARACTER_DIALOGUE to theme.characterBubble,
            TextStyleSlot.USER_ACTION to theme.userBubble,
            TextStyleSlot.USER_DIALOGUE to theme.userBubble,
        )
        TextStyleSlot.entries.forEach { slot ->
            val style = theme.styles.getValue(slot)
            val bg = bubbles.getValue(slot)
            val effective = blend(style.color, style.alpha, bg)
            val ratio = contrastRatio(effective, bg)
            if (ratio < minRatio) warnings.add("${slot.label} may be hard to read on its bubble (contrast ${"%.1f".format(ratio)}:1). You can keep it if you like.")
        }
        if (contrastRatio(theme.textPrimary, theme.background) < minRatio) warnings.add("Main text may be hard to read on the background (contrast ${"%.1f".format(contrastRatio(theme.textPrimary, theme.background))}:1).")
        return warnings
    }
}

@Serializable
data class ThemeFile(val name: String, val config: ThemeConfig)

/** Theme JSON export/import. Tolerates older files that lack newer fields, and a bare ThemeConfig without the wrapper. */
object ThemeCodec {
    private val json = OLChatJson

    fun export(name: String, config: ThemeConfig): String = json.encodeToString(ThemeFile.serializer(), ThemeFile(name, config))

    fun import(text: String): ThemeFile {
        val root = json.parseToJsonElement(text).jsonObject
        return if (root["config"] is JsonObject) {
            json.decodeFromString(ThemeFile.serializer(), text)
        } else {
            ThemeFile(name = (root["name"] as? kotlinx.serialization.json.JsonPrimitive)?.content ?: "Imported theme", config = json.decodeFromString(ThemeConfig.serializer(), text))
        }
    }

    fun spec(): TextStyleSpec = TextStyleSpec()
}
