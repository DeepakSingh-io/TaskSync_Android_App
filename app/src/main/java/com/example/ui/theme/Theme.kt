package com.example.ui.theme

import android.app.Activity
import android.content.Context
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat

enum class AppThemeMode(val label: String, val shortLabel: String) {
    SYSTEM("System Default", "System"),
    LIGHT("Light", "Light"),
    DARK("Dark", "Dark");

    companion object {
        fun fromKey(key: String?): AppThemeMode =
            entries.firstOrNull { it.name.equals(key, ignoreCase = true) } ?: SYSTEM
    }
}

enum class AppThemeAccent(
    val label: String,
    val lightPrimary: Color,
    val lightOnPrimary: Color,
    val lightPrimaryContainer: Color,
    val lightOnPrimaryContainer: Color,
    val darkPrimary: Color,
    val darkOnPrimary: Color,
    val darkPrimaryContainer: Color,
    val darkOnPrimaryContainer: Color,
    val swatchColor: Color
) {
    TEAL(
        label = "Teal Mint",
        lightPrimary = Color(0xFF0D9488),
        lightOnPrimary = Color(0xFFFFFFFF),
        lightPrimaryContainer = Color(0xFFCCFBF1),
        lightOnPrimaryContainer = Color(0xFF115E59),
        darkPrimary = Color(0xFF2DD4BF),
        darkOnPrimary = Color(0xFF042F2E),
        darkPrimaryContainer = Color(0xFF115E59),
        darkOnPrimaryContainer = Color(0xFFCCFBF1),
        swatchColor = Color(0xFF0D9488)
    ),
    INDIGO(
        label = "Royal Indigo",
        lightPrimary = Color(0xFF4F46E5),
        lightOnPrimary = Color(0xFFFFFFFF),
        lightPrimaryContainer = Color(0xFFE0E7FF),
        lightOnPrimaryContainer = Color(0xFF312E81),
        darkPrimary = Color(0xFF818CF8),
        darkOnPrimary = Color(0xFF1E1B4B),
        darkPrimaryContainer = Color(0xFF312E81),
        darkOnPrimaryContainer = Color(0xFFE0E7FF),
        swatchColor = Color(0xFF4F46E5)
    ),
    OCEAN(
        label = "Ocean Blue",
        lightPrimary = Color(0xFF0284C7),
        lightOnPrimary = Color(0xFFFFFFFF),
        lightPrimaryContainer = Color(0xFFE0F2FE),
        lightOnPrimaryContainer = Color(0xFF075985),
        darkPrimary = Color(0xFF38BDF8),
        darkOnPrimary = Color(0xFF082F49),
        darkPrimaryContainer = Color(0xFF075985),
        darkOnPrimaryContainer = Color(0xFFE0F2FE),
        swatchColor = Color(0xFF0284C7)
    ),
    CORAL(
        label = "Sunset Coral",
        lightPrimary = Color(0xFFE11D48),
        lightOnPrimary = Color(0xFFFFFFFF),
        lightPrimaryContainer = Color(0xFFFFE4E6),
        lightOnPrimaryContainer = Color(0xFF881337),
        darkPrimary = Color(0xFFFB7185),
        darkOnPrimary = Color(0xFF4C0519),
        darkPrimaryContainer = Color(0xFF881337),
        darkOnPrimaryContainer = Color(0xFFFFE4E6),
        swatchColor = Color(0xFFE11D48)
    ),
    AMBER(
        label = "Amber Gold",
        lightPrimary = Color(0xFFD97706),
        lightOnPrimary = Color(0xFFFFFFFF),
        lightPrimaryContainer = Color(0xFFFEF3C7),
        lightOnPrimaryContainer = Color(0xFF78350F),
        darkPrimary = Color(0xFFFBBF24),
        darkOnPrimary = Color(0xFF451A03),
        darkPrimaryContainer = Color(0xFF78350F),
        darkOnPrimaryContainer = Color(0xFFFEF3C7),
        swatchColor = Color(0xFFD97706)
    ),
    VIOLET(
        label = "Violet Orchid",
        lightPrimary = Color(0xFF7C3AED),
        lightOnPrimary = Color(0xFFFFFFFF),
        lightPrimaryContainer = Color(0xFFEDE9FE),
        lightOnPrimaryContainer = Color(0xFF4C1D95),
        darkPrimary = Color(0xFFA78BFA),
        darkOnPrimary = Color(0xFF2E1065),
        darkPrimaryContainer = Color(0xFF4C1D95),
        darkOnPrimaryContainer = Color(0xFFEDE9FE),
        swatchColor = Color(0xFF7C3AED)
    );

    companion object {
        fun fromKey(key: String?): AppThemeAccent =
            entries.firstOrNull { it.name.equals(key, ignoreCase = true) } ?: TEAL
    }
}

object ThemePreferenceStore {
    private const val PREF_NAME = "tasksync_ui_prefs"
    private const val KEY_ACCENT = "theme_accent"
    private const val KEY_THEME_MODE = "theme_mode"

    fun loadAccent(context: Context): AppThemeAccent {
        val prefs = context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        return AppThemeAccent.fromKey(prefs.getString(KEY_ACCENT, AppThemeAccent.TEAL.name))
    }

    fun saveAccent(context: Context, accent: AppThemeAccent) {
        val prefs = context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_ACCENT, accent.name).apply()
    }

    fun loadThemeMode(context: Context): AppThemeMode {
        val prefs = context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        return AppThemeMode.fromKey(prefs.getString(KEY_THEME_MODE, AppThemeMode.SYSTEM.name))
    }

    fun saveThemeMode(context: Context, mode: AppThemeMode) {
        val prefs = context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_THEME_MODE, mode.name).apply()
    }
}

private fun buildLightColorScheme(accent: AppThemeAccent): ColorScheme = lightColorScheme(
    primary = accent.lightPrimary,
    onPrimary = accent.lightOnPrimary,
    primaryContainer = accent.lightPrimaryContainer,
    onPrimaryContainer = accent.lightOnPrimaryContainer,
    secondary = LightSecondary,
    onSecondary = LightOnSecondary,
    secondaryContainer = LightSecondaryContainer,
    onSecondaryContainer = LightOnSecondaryContainer,
    tertiary = LightTertiary,
    onTertiary = LightOnTertiary,
    tertiaryContainer = LightTertiaryContainer,
    onTertiaryContainer = LightOnTertiaryContainer,
    error = LightError,
    onError = LightOnError,
    errorContainer = LightErrorContainer,
    onErrorContainer = LightOnErrorContainer,
    background = LightBackground,
    onBackground = LightOnBackground,
    surface = LightSurface,
    onSurface = LightOnSurface,
    surfaceVariant = LightSurfaceVariant,
    onSurfaceVariant = LightOnSurfaceVariant,
    outline = LightOutline,
    outlineVariant = LightOutlineVariant
)

private fun buildDarkColorScheme(accent: AppThemeAccent): ColorScheme = darkColorScheme(
    primary = accent.darkPrimary,
    onPrimary = accent.darkOnPrimary,
    primaryContainer = accent.darkPrimaryContainer,
    onPrimaryContainer = accent.darkOnPrimaryContainer,
    secondary = DarkSecondary,
    onSecondary = DarkOnSecondary,
    secondaryContainer = DarkSecondaryContainer,
    onSecondaryContainer = DarkOnSecondaryContainer,
    tertiary = DarkTertiary,
    onTertiary = DarkOnTertiary,
    tertiaryContainer = DarkTertiaryContainer,
    onTertiaryContainer = DarkOnTertiaryContainer,
    error = DarkError,
    onError = DarkOnError,
    errorContainer = DarkErrorContainer,
    onErrorContainer = DarkOnErrorContainer,
    background = DarkBackground,
    onBackground = DarkOnBackground,
    surface = DarkSurface,
    onSurface = DarkOnSurface,
    surfaceVariant = DarkSurfaceVariant,
    onSurfaceVariant = DarkOnSurfaceVariant,
    outline = DarkOutline,
    outlineVariant = DarkOutlineVariant
)

private fun buildHighContrastLightColorScheme(accent: AppThemeAccent): ColorScheme = lightColorScheme(
    primary = accent.lightPrimary,
    onPrimary = Color.White,
    primaryContainer = accent.lightPrimaryContainer,
    onPrimaryContainer = Color.Black,
    secondary = Color(0xFF000000),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE2E8F0),
    onSecondaryContainer = Color.Black,
    tertiary = LightTertiary,
    onTertiary = Color.White,
    tertiaryContainer = LightTertiaryContainer,
    onTertiaryContainer = Color.Black,
    error = Color(0xFFB91C1C),
    onError = Color.White,
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color.Black,
    background = Color.White,
    onBackground = Color.Black,
    surface = Color.White,
    onSurface = Color.Black,
    surfaceVariant = Color(0xFFF1F5F9),
    onSurfaceVariant = Color(0xFF0F172A),
    outline = Color(0xFF0F172A),
    outlineVariant = Color(0xFF475569)
)

private fun buildHighContrastDarkColorScheme(accent: AppThemeAccent): ColorScheme = darkColorScheme(
    primary = accent.darkPrimary,
    onPrimary = Color.Black,
    primaryContainer = accent.darkPrimaryContainer,
    onPrimaryContainer = Color.White,
    secondary = Color.White,
    onSecondary = Color.Black,
    secondaryContainer = Color(0xFF1E293B),
    onSecondaryContainer = Color.White,
    tertiary = DarkTertiary,
    onTertiary = Color.Black,
    tertiaryContainer = DarkTertiaryContainer,
    onTertiaryContainer = Color.White,
    error = Color(0xFFFCA5A5),
    onError = Color.Black,
    errorContainer = Color(0xFF7F1D1D),
    onErrorContainer = Color.White,
    background = Color.Black,
    onBackground = Color.White,
    surface = Color(0xFF090D16),
    onSurface = Color.White,
    surfaceVariant = Color(0xFF1E293B),
    onSurfaceVariant = Color(0xFFF8FAFC),
    outline = Color(0xFFE2E8F0),
    outlineVariant = Color(0xFF94A3B8)
)

val TaskSyncShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

val LocalAppThemeAccent = androidx.compose.runtime.staticCompositionLocalOf { AppThemeAccent.TEAL }

@Composable
fun TaskSyncTheme(
    themeMode: AppThemeMode = AppThemeMode.SYSTEM,
    accent: AppThemeAccent = AppThemeAccent.TEAL,
    appSettings: com.example.settings.AppSettings = com.example.settings.AppSettings(),
    content: @Composable () -> Unit
) {
    val darkTheme = when (themeMode) {
        AppThemeMode.SYSTEM -> isSystemInDarkTheme()
        AppThemeMode.LIGHT -> false
        AppThemeMode.DARK -> true
    }
    val colorScheme = when {
        appSettings.highContrastMode && darkTheme -> buildHighContrastDarkColorScheme(accent)
        appSettings.highContrastMode && !darkTheme -> buildHighContrastLightColorScheme(accent)
        darkTheme -> buildDarkColorScheme(accent)
        else -> buildLightColorScheme(accent)
    }
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !darkTheme
            controller.isAppearanceLightNavigationBars = !darkTheme
        }
    }

    val baseDensity = androidx.compose.ui.platform.LocalDensity.current
    val targetFontScale = (baseDensity.fontScale * appSettings.effectiveFontScaleMultiplier).coerceIn(0.75f, 2.0f)
    val animatedFontScale by androidx.compose.animation.core.animateFloatAsState(
        targetValue = targetFontScale,
        animationSpec = if (appSettings.reducedAnimations) {
            androidx.compose.animation.core.snap()
        } else {
            androidx.compose.animation.core.spring(
                dampingRatio = androidx.compose.animation.core.Spring.DampingRatioNoBouncy,
                stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow
            )
        },
        label = "smooth_font_scale"
    )
    val scaledDensity = androidx.compose.ui.unit.Density(
        density = baseDensity.density,
        fontScale = animatedFontScale
    )

    val activeTypography = androidx.compose.runtime.remember(appSettings.customFontPath) {
        val path = appSettings.customFontPath
        if (path.isBlank()) {
            TaskSyncTypography
        } else {
            val fontFile = java.io.File(path)
            val customFamily = if (fontFile.exists()) {
                runCatching {
                    androidx.compose.ui.text.font.FontFamily(
                        android.graphics.Typeface.createFromFile(fontFile)
                    )
                }.getOrNull()
            } else {
                null
            }
            if (customFamily == null) {
                TaskSyncTypography
            } else {
                TaskSyncTypography.copy(
                    displayLarge = TaskSyncTypography.displayLarge.copy(fontFamily = customFamily),
                    displayMedium = TaskSyncTypography.displayMedium.copy(fontFamily = customFamily),
                    displaySmall = TaskSyncTypography.displaySmall.copy(fontFamily = customFamily),
                    headlineLarge = TaskSyncTypography.headlineLarge.copy(fontFamily = customFamily),
                    headlineMedium = TaskSyncTypography.headlineMedium.copy(fontFamily = customFamily),
                    headlineSmall = TaskSyncTypography.headlineSmall.copy(fontFamily = customFamily),
                    titleLarge = TaskSyncTypography.titleLarge.copy(fontFamily = customFamily),
                    titleMedium = TaskSyncTypography.titleMedium.copy(fontFamily = customFamily),
                    titleSmall = TaskSyncTypography.titleSmall.copy(fontFamily = customFamily),
                    bodyLarge = TaskSyncTypography.bodyLarge.copy(fontFamily = customFamily),
                    bodyMedium = TaskSyncTypography.bodyMedium.copy(fontFamily = customFamily),
                    bodySmall = TaskSyncTypography.bodySmall.copy(fontFamily = customFamily),
                    labelLarge = TaskSyncTypography.labelLarge.copy(fontFamily = customFamily),
                    labelMedium = TaskSyncTypography.labelMedium.copy(fontFamily = customFamily),
                    labelSmall = TaskSyncTypography.labelSmall.copy(fontFamily = customFamily)
                )
            }
        }
    }

    androidx.compose.runtime.CompositionLocalProvider(
        LocalAppThemeAccent provides accent,
        com.example.settings.LocalAppSettings provides appSettings,
        androidx.compose.ui.platform.LocalDensity provides scaledDensity
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = activeTypography,
            shapes = TaskSyncShapes,
            content = content
        )
    }
}
