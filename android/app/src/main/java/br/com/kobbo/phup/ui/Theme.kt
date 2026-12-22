package br.com.kobbo.phup.ui

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import br.com.kobbo.phup.R

object PhupColors {
    val Wine = Color(0xFF5A0F32)
    val WineLight = Color(0xFF74224A)
    val Mine = Color(0xFF7A1745)
    val MineQuote = Color(0xFF94295B)
    val Magenta = Color(0xFFC2185B)
    val Mango = Color(0xFFFFB627)
    val MangoSoft = Color(0xFFFFC95C)
    val Blush = Color(0xFFFBEAF0)
    val ChatBackground = Color(0xFFF8DCE6)
    val DayChip = Color(0xFFEFC3D2)
    val OnWineMuted = Color(0xFFF6D3E0)
    val Ink = Color(0xFF2A0A19)
    val Muted = Color(0xFF755965)
    val Unread = Color(0xFFA3144F)
    val Missed = Color(0xFFB3261E)
    val HangUp = Color(0xFFD92D3A)
}

val Figtree = FontFamily(
    Font(R.font.figtree_400, FontWeight.Normal),
    Font(R.font.figtree_500, FontWeight.Medium),
    Font(R.font.figtree_600, FontWeight.SemiBold),
    Font(R.font.figtree_700, FontWeight.Bold),
)
val Gabarito = FontFamily(Font(R.font.gabarito_700, FontWeight.Bold))

private fun figtree(size: Int, line: Int, weight: FontWeight = FontWeight.Normal) =
    TextStyle(fontFamily = Figtree, fontSize = size.sp, lineHeight = line.sp, fontWeight = weight)

private fun gabarito(size: Int, line: Int) =
    TextStyle(fontFamily = Gabarito, fontSize = size.sp, lineHeight = line.sp, fontWeight = FontWeight.Bold)

private val PhupTypography = Typography(
    headlineLarge = gabarito(34, 38),
    titleLarge = gabarito(21, 26),
    titleMedium = figtree(17, 22, FontWeight.SemiBold),
    bodyLarge = figtree(16, 22),
    bodyMedium = figtree(15, 20),
    labelLarge = figtree(15, 20, FontWeight.SemiBold),
    labelMedium = figtree(13, 16, FontWeight.Medium),
    labelSmall = figtree(12, 15, FontWeight.SemiBold),
)

private val PhupScheme = lightColorScheme(
    primary = PhupColors.Wine,
    onPrimary = Color.White,
    secondary = PhupColors.Mango,
    onSecondary = PhupColors.Ink,
    background = Color.White,
    onBackground = PhupColors.Ink,
    surface = Color.White,
    onSurface = PhupColors.Ink,
    onSurfaceVariant = PhupColors.Muted,
    surfaceContainerLow = Color.White,
    surfaceContainerHigh = Color.White,
    error = PhupColors.Missed,
)

@Composable
fun PhupTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = PhupScheme, typography = PhupTypography) {
        CompositionLocalProvider(LocalContentColor provides PhupColors.Ink, content = content)
    }
}
