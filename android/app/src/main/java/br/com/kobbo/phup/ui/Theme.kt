package br.com.kobbo.phup.ui

import android.app.Activity
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.LocalActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.core.content.edit
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import br.com.kobbo.phup.R
import java.util.WeakHashMap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** As cores de um esquema, pelo papel que cumprem na tela. */
class Palette(
    /** Fundo das telas e do cabeçalho; os cartões brancos ficam por cima. */
    val header: Color,
    val onHeader: Color,
    val onHeaderMuted: Color,
    val headerIcon: Color,
    val field: Color,
    val soft: Color,
    val ink: Color,
    val muted: Color,
    /** Texto e ícones de destaque sobre branco. */
    val accent: Color,
    /** Botões principais. */
    val action: Color,
    val onAction: Color,
    val badge: Color,
    val onBadge: Color,
    val chat: Color,
    val mine: Color,
    val onMine: Color,
    val mineMuted: Color,
    val mineAccent: Color,
    val quote: Color,
    val note: Color,
    val onNote: Color,
    /** O cabeçalho é escuro e pede ícones claros na barra do Android. */
    val darkHeader: Boolean = false,
)

enum class Scheme(val label: String, val detail: String, val palette: Palette) {
    Sky(
        "Céu", "Azul claro, o padrão",
        Palette(
            header = Color(0xFFE4F1FB), onHeader = Color(0xFF123A7A), onHeaderMuted = Color(0xFF566A84),
            headerIcon = Color(0xFF1550C8), field = Color.White, soft = Color(0xFFE4F1FB),
            ink = Color(0xFF10233F), muted = Color(0xFF566A84), accent = Color(0xFF1550C8),
            action = Color(0xFF1550C8), onAction = Color.White, badge = Color(0xFFFF7A59), onBadge = Color(0xFF10233F),
            chat = Color(0xFFEDF6FD), mine = Color(0xFFBFDDFB), onMine = Color(0xFF10233F),
            mineMuted = Color(0xFF3E5573), mineAccent = Color(0xFF1550C8), quote = Color(0xFF9FC9F4),
            note = Color(0xFFD6E9F9), onNote = Color(0xFF123A7A),
        ),
    ),
    Cotton(
        "Algodão", "Branco com vinho",
        Palette(
            header = Color.White, onHeader = Color(0xFF7A1745), onHeaderMuted = Color(0xFF75606A),
            headerIcon = Color(0xFFA3144F), field = Color(0xFFFCEEF3), soft = Color(0xFFFCEEF3),
            ink = Color(0xFF2B101C), muted = Color(0xFF75606A), accent = Color(0xFFA3144F),
            action = Color(0xFFFFC24A), onAction = Color(0xFF2B101C), badge = Color(0xFFFFC24A), onBadge = Color(0xFF2B101C),
            chat = Color(0xFFFFF6F9), mine = Color(0xFFFBD5E2), onMine = Color(0xFF2B101C),
            mineMuted = Color(0xFF6B4456), mineAccent = Color(0xFFA3144F), quote = Color(0xFFF5BDD0),
            note = Color(0xFFFBE3EB), onNote = Color(0xFF7A1745),
        ),
    ),
    Mango(
        "Manga", "Amarelo e laranja",
        Palette(
            header = Color(0xFFFFE7AE), onHeader = Color(0xFF4A2410), onHeaderMuted = Color(0xFF6E5341),
            headerIcon = Color(0xFFB33A14), field = Color(0xFFFFF7E3), soft = Color(0xFFFFF1CF),
            ink = Color(0xFF33190B), muted = Color(0xFF7A5F4C), accent = Color(0xFFB33A14),
            action = Color(0xFFC8431C), onAction = Color.White, badge = Color(0xFFC8431C), onBadge = Color.White,
            chat = Color(0xFFFFFAEF), mine = Color(0xFFFFDD8C), onMine = Color(0xFF33190B),
            mineMuted = Color(0xFF664527), mineAccent = Color(0xFFA5340F), quote = Color(0xFFFFCB59),
            note = Color(0xFFFFEDC2), onNote = Color(0xFF4A2410),
        ),
    ),
    Wine(
        "Vinho", "O visual original",
        Palette(
            header = Color(0xFF5A0F32), onHeader = Color.White, onHeaderMuted = Color(0xFFF6D3E0),
            headerIcon = Color.White, field = Color(0xFF74224A), soft = Color(0xFFFBEAF0),
            ink = Color(0xFF2A0A19), muted = Color(0xFF755965), accent = Color(0xFFA3144F),
            action = Color(0xFFFFB627), onAction = Color(0xFF2A0A19), badge = Color(0xFFFFB627), onBadge = Color(0xFF2A0A19),
            chat = Color(0xFFF8DCE6), mine = Color(0xFF7A1745), onMine = Color.White,
            mineMuted = Color(0xFFF6D3E0), mineAccent = Color(0xFFFFC95C), quote = Color(0xFF94295B),
            note = Color(0xFFEFC3D2), onNote = Color(0xFF5A0F32),
            darkHeader = true,
        ),
    ),
}

/** Guarda neste aparelho o esquema de cores escolhido. */
class ThemeSettings(context: Context) {
    private val preferences = context.getSharedPreferences("aparencia", Context.MODE_PRIVATE)
    private val _scheme = MutableStateFlow(
        Scheme.entries.find { it.name == preferences.getString("cores", null) } ?: Scheme.Sky,
    )
    val scheme = _scheme.asStateFlow()

    fun choose(scheme: Scheme) {
        _scheme.value = scheme
        preferences.edit { putString("cores", scheme.name) }
    }
}

private val LocalPalette = staticCompositionLocalOf { Scheme.Sky.palette }

object PhupColors {
    private val current @Composable get() = LocalPalette.current
    val Header @Composable get() = current.header
    val OnHeader @Composable get() = current.onHeader
    val OnHeaderMuted @Composable get() = current.onHeaderMuted
    val HeaderIcon @Composable get() = current.headerIcon
    val Field @Composable get() = current.field
    val Soft @Composable get() = current.soft

    /** Cartão sobre o fundo da tela. Onde o fundo já é branco, um branco por cima sumiria. */
    val Card @Composable get() = if (current.header == Color.White) current.soft else Color.White
    val Ink @Composable get() = current.ink
    val Muted @Composable get() = current.muted
    val Accent @Composable get() = current.accent
    val Action @Composable get() = current.action
    val OnAction @Composable get() = current.onAction
    val Badge @Composable get() = current.badge
    val OnBadge @Composable get() = current.onBadge
    val ChatBackground @Composable get() = current.chat
    val Mine @Composable get() = current.mine
    val OnMine @Composable get() = current.onMine
    val MineMuted @Composable get() = current.mineMuted
    val MineAccent @Composable get() = current.mineAccent
    val Quote @Composable get() = current.quote
    val Note @Composable get() = current.note
    val OnNote @Composable get() = current.onNote
    val DarkHeader @Composable get() = current.darkHeader
    val Missed = Color(0xFFB3261E)
    val HangUp = Color(0xFFD92D3A)
    val Answer = Color(0xFF1B7F45)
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
    headlineLarge = gabarito(25, 28),
    titleLarge = gabarito(18, 22),
    titleMedium = figtree(15, 19, FontWeight.SemiBold),
    titleSmall = figtree(13, 17, FontWeight.Bold),
    bodyLarge = figtree(15, 20),
    bodyMedium = figtree(14, 18),
    labelLarge = figtree(14, 18, FontWeight.SemiBold),
    labelMedium = figtree(12, 15, FontWeight.Medium),
    labelSmall = figtree(11, 14, FontWeight.SemiBold),
)

@Composable
fun PhupTheme(settings: ThemeSettings, content: @Composable () -> Unit) {
    val scheme by settings.scheme.collectAsStateWithLifecycle()
    val palette = scheme.palette
    val activity = LocalActivity.current as? ComponentActivity
    // Na hora, e não depois: uma tela com LightStatusBarIcons vem em seguida e precisa ter a última palavra.
    DisposableEffect(palette) {
        activity?.showBehindSystemBars(palette)
        onDispose {}
    }
    val colors = lightColorScheme(
        primary = palette.accent,
        onPrimary = Color.White,
        secondary = palette.action,
        onSecondary = palette.onAction,
        background = Color.White,
        onBackground = palette.ink,
        surface = Color.White,
        onSurface = palette.ink,
        onSurfaceVariant = palette.muted,
        surfaceContainerLow = Color.White,
        surfaceContainerHigh = Color.White,
        // Fundos do calendário e do relógio de horas.
        surfaceContainerHighest = palette.soft,
        primaryContainer = palette.note,
        onPrimaryContainer = palette.onNote,
        tertiaryContainer = palette.note,
        onTertiaryContainer = palette.onNote,
        error = PhupColors.Missed,
    )
    MaterialTheme(colorScheme = colors, typography = PhupTypography) {
        CompositionLocalProvider(
            LocalPalette provides palette,
            LocalContentColor provides palette.ink,
            content = content,
        )
    }
}

fun ComponentActivity.showBehindSystemBars(palette: Palette) {
    val clear = android.graphics.Color.TRANSPARENT
    enableEdgeToEdge(
        statusBarStyle = if (palette.darkHeader) SystemBarStyle.dark(clear) else SystemBarStyle.light(clear, clear),
        navigationBarStyle = SystemBarStyle.light(clear, clear),
    )
}

/** Quantas partes da tela pedem ícones claros: a foto ampliada abre por cima do perfil, e a chamada entra antes de ele sair. */
private val darkTops = WeakHashMap<Activity, Int>()

/** Ícones claros na barra do Android enquanto uma foto ou um desenho escuro ocupa o topo da tela. */
@Composable
fun LightStatusBarIcons() {
    val view = LocalView.current
    val activity = LocalActivity.current ?: return
    val darkHeader = PhupColors.DarkHeader
    DisposableEffect(view, darkHeader) {
        val bars = WindowCompat.getInsetsController(activity.window, view)
        darkTops[activity] = (darkTops[activity] ?: 0) + 1
        bars.isAppearanceLightStatusBars = false
        onDispose {
            val left = (darkTops[activity] ?: 1) - 1
            darkTops[activity] = left
            if (left == 0) bars.isAppearanceLightStatusBars = !darkHeader
        }
    }
}
