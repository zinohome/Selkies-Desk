package io.github.zinohome.selkiesdesk

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val LightColors = lightColorScheme(
    primary = Color(0xFF0B63D6),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE1EDFF),
    onPrimaryContainer = Color(0xFF123A70),
    background = Color(0xFFF2F5FA),
    onBackground = Color(0xFF172438),
    surface = Color(0xFFFBFCFF),
    onSurface = Color(0xFF172438),
    surfaceVariant = Color(0xFFE4EAF3),
    onSurfaceVariant = Color(0xFF506079),
    surfaceContainer = Color(0xFFEDF1F7),
    surfaceContainerHigh = Color(0xFFF6F8FC),
    outline = Color(0xFF66758A),
    outlineVariant = Color(0xFFD9E1ED),
    error = Color(0xFFAE3229),
    errorContainer = Color(0xFFFFE9E5),
    onErrorContainer = Color(0xFF801C17)
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFA9CCFF),
    onPrimary = Color(0xFF092F65),
    primaryContainer = Color(0xFF203E65),
    onPrimaryContainer = Color(0xFFD7E8FF),
    background = Color(0xFF101722),
    onBackground = Color(0xFFE5EDF9),
    surface = Color(0xFF182230),
    onSurface = Color(0xFFE5EDF9),
    surfaceVariant = Color(0xFF27364B),
    onSurfaceVariant = Color(0xFFB2BED0),
    surfaceContainer = Color(0xFF202D40),
    surfaceContainerHigh = Color(0xFF243247),
    outline = Color(0xFF8B9BB2),
    outlineVariant = Color(0xFF344358),
    error = Color(0xFFFFB4AB),
    errorContainer = Color(0xFF472823),
    onErrorContainer = Color(0xFFFFDAD4)
)

private val DeskShapes = Shapes(
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(24.dp)
)

@Composable
fun DeskTheme(
    theme: ThemeMode = ThemeMode.SYSTEM,
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = when (theme) {
            ThemeMode.SYSTEM -> if (isSystemInDarkTheme()) DarkColors else LightColors
            ThemeMode.LIGHT -> LightColors
            ThemeMode.DARK -> DarkColors
        },
        shapes = DeskShapes,
        content = content
    )
}
