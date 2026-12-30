package com.olchat.app.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.olchat.app.data.db.ThemeEntity
import com.olchat.app.domain.model.AppearanceSettings
import com.olchat.app.domain.theme.DynamicPalette
import com.olchat.app.domain.theme.ResolvedTextStyle
import com.olchat.app.domain.theme.ResolvedTheme
import com.olchat.app.domain.theme.ThemeCatalog
import com.olchat.app.domain.theme.ThemeDerivation
import com.olchat.app.ui.i18n.LocalStrings
import com.olchat.app.ui.i18n.loadStrings

val LocalOlTheme = staticCompositionLocalOf {
    ThemeDerivation.resolve("dark", "Dark", ThemeCatalog.builtInConfig("dark")!!)
}
val LocalAppearance = staticCompositionLocalOf { AppearanceSettings() }

fun ResolvedTextStyle.toComposeColor(): Color = Color(color).copy(alpha = alpha.coerceIn(0f, 1f))

private fun schemeFrom(theme: ResolvedTheme): ColorScheme {
    val accent = Color(theme.accent)
    val surface = Color(theme.surface)
    val containerLow = Color(ThemeDerivation.blend(theme.surface, 1f, theme.background))
    val containerHigh = Color(ThemeDerivation.blend(theme.accent, 0.08f, theme.surface))
    val secondaryContainer = Color(ThemeDerivation.blend(theme.accent, 0.22f, theme.surface))
    val base = if (theme.isDark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = accent,
        onPrimary = Color(theme.onUserBubble),
        primaryContainer = Color(ThemeDerivation.blend(theme.accent, 0.30f, theme.surface)),
        onPrimaryContainer = Color(theme.textPrimary),
        secondary = accent,
        onSecondary = Color(theme.onUserBubble),
        secondaryContainer = secondaryContainer,
        onSecondaryContainer = Color(theme.textPrimary),
        tertiary = accent,
        onTertiary = Color(theme.onUserBubble),
        background = Color(theme.background),
        onBackground = Color(theme.textPrimary),
        surface = surface,
        onSurface = Color(theme.textPrimary),
        surfaceVariant = Color(theme.characterBubble),
        onSurfaceVariant = Color(theme.textSecondary),
        surfaceTint = accent,
        outline = Color(ThemeDerivation.blend(theme.textSecondary, 0.6f, theme.background)),
        outlineVariant = Color(ThemeDerivation.blend(theme.textSecondary, 0.3f, theme.background)),
        surfaceContainerLowest = Color(theme.background),
        surfaceContainerLow = containerLow,
        surfaceContainer = surface,
        surfaceContainerHigh = containerHigh,
        surfaceContainerHighest = containerHigh,
        surfaceBright = surface,
        surfaceDim = Color(theme.background),
        inverseSurface = Color(theme.textPrimary),
        inverseOnSurface = Color(theme.background),
    )
}

@Composable
fun OLChatTheme(appearance: AppearanceSettings, customThemes: List<ThemeEntity> = emptyList(), content: @Composable () -> Unit) {
    val context = LocalContext.current
    val systemDark = isSystemInDarkTheme()
    val themeId = appearance.themeId
    val dynamicColor = appearance.dynamicColor
    val resolved = remember(themeId, dynamicColor, systemDark, customThemes) {
        val dynamic: DynamicPalette? = if (dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val scheme = if (systemDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            DynamicPalette(
                isDark = systemDark, accent = scheme.primary.toArgb().toLong(), background = scheme.background.toArgb().toLong(), surface = scheme.surface.toArgb().toLong(),
                userBubble = scheme.primary.toArgb().toLong(), characterBubble = scheme.surfaceVariant.toArgb().toLong(), textPrimary = scheme.onBackground.toArgb().toLong(),
                textSecondary = scheme.onSurfaceVariant.toArgb().toLong(), onUserBubble = scheme.onPrimary.toArgb().toLong(),
            )
        } else null
        ThemeCatalog.resolve(themeId, customThemes.associate { it.id to (it.name to it.config) }, systemDark, dynamic)
    }
    val scheme = remember(resolved) { schemeFrom(resolved) }
    val strings = remember(appearance.language) { loadStrings(context, appearance.language) }
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = !resolved.isDark
            WindowCompat.getInsetsController(window, view).isAppearanceLightNavigationBars = !resolved.isDark
        }
    }
    CompositionLocalProvider(LocalOlTheme provides resolved, LocalAppearance provides appearance, LocalStrings provides strings) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}

/** Theme for the live preview inside the theme editor (uses a draft config directly, independent of global appearance). */
@Composable
fun PreviewTheme(config: com.olchat.app.domain.model.ThemeConfig, content: @Composable () -> Unit) {
    val resolved = remember(config) { ThemeDerivation.resolve("preview", "Preview", config) }
    val scheme = remember(resolved) { schemeFrom(resolved) }
    CompositionLocalProvider(LocalOlTheme provides resolved, LocalAppearance provides AppearanceSettings()) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}

