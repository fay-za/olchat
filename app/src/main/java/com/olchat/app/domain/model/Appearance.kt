package com.olchat.app.domain.model

import kotlinx.serialization.Serializable

@Serializable
enum class WallpaperType { NONE, SOLID, GRADIENT, IMAGE }

@Serializable
enum class WallpaperScale { FILL, FIT }

@Serializable
data class WallpaperConfig(
    val type: WallpaperType = WallpaperType.NONE,
    val solidColor: Long = 0xFF1E2230,
    val gradientStart: Long = 0xFF263A63,
    val gradientEnd: Long = 0xFF6A3E9E,
    val imagePath: String? = null,
    /** User dim, 0..0.8. An automatic scrim is added on top so text stays readable. */
    val dim: Float = 0.25f,
    /** Blur radius in dp, 0..25. */
    val blur: Float = 0f,
    val scale: WallpaperScale = WallpaperScale.FILL,
) {
    fun isActive(): Boolean = when (type) {
        WallpaperType.NONE -> false
        WallpaperType.IMAGE -> !imagePath.isNullOrBlank()
        else -> true
    }

    companion object {
        val GRADIENT_PRESETS: List<Pair<String, Pair<Long, Long>>> = listOf(
            "Midnight" to (0xFF263A63L to 0xFF6A3E9EL),
            "Aurora" to (0xFF0F3D3EL to 0xFF1E5F74L),
            "Ember" to (0xFF3A1C24L to 0xFFB4532AL),
            "Dusk" to (0xFF2B2350L to 0xFF8C4A7AL),
            "Meadow" to (0xFF1F3B2CL to 0xFF6B8F4EL),
            "Slate" to (0xFF1C1F26L to 0xFF3A4454L),
        )
    }
}

@Serializable
enum class TextStyleSlot(val label: String) {
    CHARACTER_ACTION("Character actions"),
    CHARACTER_DIALOGUE("Character dialogue"),
    USER_ACTION("Your actions"),
    USER_DIALOGUE("Your dialogue"),
}

@Serializable
data class TextStyleSpec(
    /** ARGB color, or null for "automatic" (derived from the theme). */
    val color: Long? = null,
    val alpha: Float = 1f,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val sizeScale: Float = 1f,
)

@Serializable
data class TextStyles(
    val characterAction: TextStyleSpec = TextStyleSpec(alpha = 0.7f, italic = true),
    val characterDialogue: TextStyleSpec = TextStyleSpec(),
    val userAction: TextStyleSpec = TextStyleSpec(alpha = 0.75f, italic = true),
    val userDialogue: TextStyleSpec = TextStyleSpec(),
) {
    fun get(slot: TextStyleSlot): TextStyleSpec = when (slot) {
        TextStyleSlot.CHARACTER_ACTION -> characterAction
        TextStyleSlot.CHARACTER_DIALOGUE -> characterDialogue
        TextStyleSlot.USER_ACTION -> userAction
        TextStyleSlot.USER_DIALOGUE -> userDialogue
    }

    fun with(slot: TextStyleSlot, spec: TextStyleSpec): TextStyles = when (slot) {
        TextStyleSlot.CHARACTER_ACTION -> copy(characterAction = spec)
        TextStyleSlot.CHARACTER_DIALOGUE -> copy(characterDialogue = spec)
        TextStyleSlot.USER_ACTION -> copy(userAction = spec)
        TextStyleSlot.USER_DIALOGUE -> copy(userDialogue = spec)
    }

    companion object {
        /** Automatic defaults, also used by "Reset to automatic". */
        val AUTOMATIC = TextStyles()
    }
}

@Serializable
data class ThemeConfig(
    val accent: Long = 0xFF8C8CFF,
    val background: Long = 0xFF101216,
    val surface: Long = 0xFF1A1D24,
    val userBubble: Long = 0xFF4F4FBF,
    val characterBubble: Long = 0xFF232733,
    val textPrimary: Long = 0xFFF2F3F7,
    val textSecondary: Long = 0xFFA4A8B8,
    val textStyles: TextStyles = TextStyles(),
)

/** Appearance settings that are independent of the selected theme (stored in DataStore). */
@Serializable
data class AppearanceSettings(
    val themeId: String = "dark",
    /** "system" follows the device language, otherwise one of en/ru/uk/es/fr. */
    val language: String = "system",
    val dynamicColor: Boolean = false,
    val bubbleCornerRadiusDp: Float = 18f,
    val bubbleOpacity: Float = 1f,
    val fontSizeSp: Float = 16f,
    val messageSpacingDp: Float = 8f,
    val showAvatars: Boolean = true,
)
