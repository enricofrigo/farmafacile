package eu.frigo.farmafacile.presentation.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

@Immutable
data class ExtendedColors(
    val expiredText: Color,
    val expiredContainer: Color,
    val criticalText: Color,
    val criticalContainer: Color,
    val warningText: Color,
    val warningContainer: Color,
    val goodText: Color,
    val goodContainer: Color
)

val LightExtendedColors = ExtendedColors(
    expiredText = ExpiryExpiredRed,
    expiredContainer = ExpiryExpiredRedContainer,
    criticalText = ExpiryCriticalRed,
    criticalContainer = ExpiryExpiredRedContainer,
    warningText = ExpiryWarningAmberText,
    warningContainer = ExpiryWarningAmberContainer,
    goodText = ExpiryGoodGreen,
    goodContainer = ExpiryGoodGreenContainer
)

val DarkExtendedColors = ExtendedColors(
    expiredText = ExpiryExpiredRedDark,
    expiredContainer = ExpiryExpiredRedContainerDark,
    criticalText = ExpiryCriticalRedDark,
    criticalContainer = ExpiryCriticalRedContainerDark,
    warningText = ExpiryWarningAmberDark,
    warningContainer = ExpiryWarningAmberContainerDark,
    goodText = ExpiryGoodGreenDark,
    goodContainer = ExpiryGoodGreenContainerDark
)

val LocalExtendedColors = staticCompositionLocalOf { LightExtendedColors }

object FarmaFacileThemeTokens {
    val extendedColors: ExtendedColors
        @Composable
        get() = LocalExtendedColors.current
}

private val DarkColorScheme = darkColorScheme(
    primary = PrimaryContainerGreen,
    onPrimary = OnPrimaryContainerGreen,
    primaryContainer = PrimaryGreen,
    onPrimaryContainer = PrimaryContainerGreen,
    secondary = SecondaryContainerTeal,
    onSecondary = OnSecondaryContainerTeal,
    background = BackgroundDark,
    onBackground = OnBackgroundDark,
    surface = SurfaceDark,
    onSurface = OnSurfaceDark
)

private val LightColorScheme = lightColorScheme(
    primary = PrimaryGreen,
    onPrimary = OnPrimaryGreen,
    primaryContainer = PrimaryContainerGreen,
    onPrimaryContainer = OnPrimaryContainerGreen,
    secondary = SecondaryTeal,
    onSecondary = OnSecondaryTeal,
    background = BackgroundLight,
    onBackground = OnBackgroundLight,
    surface = SurfaceLight,
    onSurface = OnSurfaceLight
)

@Composable
fun FarmaFacileTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> DarkColorScheme
        else -> LightColorScheme
    }
    val extendedColors = if (darkTheme) DarkExtendedColors else LightExtendedColors

    CompositionLocalProvider(LocalExtendedColors provides extendedColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = Typography,
            content = content
        )
    }
}
