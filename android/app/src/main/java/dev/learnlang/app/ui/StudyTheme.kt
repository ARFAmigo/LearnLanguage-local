package dev.learnlang.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

internal enum class Ink(val day: Long, val night: Long) {
    Audio(0xFF6042B0, 0xFFCAB8FF),
    Grammar(0xFF1556AC, 0xFF9AC5FF),
    Review(0xFF00695B, 0xFF7CDFC6),
    Reading(0xFF994310, 0xFFFFBC89),
    Mistake(0xFFB32739, 0xFFFFADBA);

    val color: Color @Composable get() = Color(if (isSystemInDarkTheme()) night else day)
}

@Composable
internal fun StudyTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val scheme = if (dark) darkColorScheme(
        primary = Ink.Grammar.color, onPrimary = Color(0xFF062B55),
        primaryContainer = Color(0xFF203F65), onPrimaryContainer = Color(0xFFE3EEFF),
        secondaryContainer = Color(0xFF263F5D), onSecondaryContainer = Color(0xFFE3EEFF),
        background = Color(0xFF0F1621), onBackground = Color(0xFFF0F4FB),
        surface = Color(0xFF151F2E), onSurface = Color(0xFFF0F4FB),
        surfaceVariant = Color(0xFF1D293B), onSurfaceVariant = Color(0xFFC3CEDF),
        surfaceContainer = Color(0xFF192333), surfaceContainerHighest = Color(0xFF1D293B),
        surfaceContainerHigh = Color(0xFF202D40), outline = Color(0xFF94A4BB)
    ) else lightColorScheme(
        primary = Ink.Grammar.color, onPrimary = Color.White,
        primaryContainer = Color(0xFFDDEBFF), onPrimaryContainer = Color(0xFF0B3568),
        secondaryContainer = Color(0xFFDAEBFF), onSecondaryContainer = Color(0xFF113B72),
        background = Color(0xFFF3F6FA), onBackground = Color(0xFF15243B),
        surface = Color.White, onSurface = Color(0xFF15243B),
        surfaceVariant = Color(0xFFEBF0F7), onSurfaceVariant = Color(0xFF44556B),
        surfaceContainer = Color.White, surfaceContainerHighest = Color.White,
        surfaceContainerHigh = Color.White, outline = Color(0xFF687991)
    )
    val t = Typography()
    MaterialTheme(colorScheme = scheme, typography = t.copy(
        bodyLarge = t.bodyLarge.copy(fontSize = 18.sp, lineHeight = 29.sp),
        bodyMedium = t.bodyMedium.copy(fontSize = 16.sp, lineHeight = 25.sp),
        bodySmall = t.bodySmall.copy(fontSize = 14.sp, lineHeight = 22.sp),
        labelLarge = t.labelLarge.copy(fontSize = 16.sp, lineHeight = 22.sp),
        labelMedium = t.labelMedium.copy(fontSize = 14.sp, lineHeight = 20.sp),
        titleMedium = t.titleMedium.copy(fontSize = 18.sp, fontWeight = FontWeight.Bold)
    ), content = content)
}
