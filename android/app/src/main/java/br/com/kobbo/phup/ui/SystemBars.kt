package br.com.kobbo.phup.ui

import android.app.Activity
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.LocalActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import java.util.WeakHashMap

@Composable
actual fun SystemBars(palette: Palette) {
    val activity = LocalActivity.current as? ComponentActivity
    // Na hora, e não depois: uma tela com LightStatusBarIcons vem em seguida e precisa ter a última palavra.
    DisposableEffect(palette) {
        activity?.showBehindSystemBars(palette)
        onDispose {}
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

@Composable
actual fun LightStatusBarIcons() {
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
