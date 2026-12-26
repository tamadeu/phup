package br.com.kobbo.phup.ui

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.ImageFilter
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.RuntimeShaderBuilder

internal actual val hasBlur = true

private val lens by lazy { RuntimeEffect.makeForShader(LENS) }

internal actual fun glassEffect(size: Size, radius: Float, blur: Float, density: Float): RenderEffect {
    // O Android recebe o raio do desfoque; aqui, o desvio, com a mesma conta que ele faz por dentro.
    val sigma = blur * 0.57735f + 0.5f
    val blurred = ImageFilter.makeBlur(sigma, sigma, FilterTileMode.CLAMP)
    val shader = RuntimeShaderBuilder(lens).apply {
        uniform("size", size.width, size.height)
        uniform("radius", radius)
        uniform("bezel", 18f * density)
        uniform("strength", 26f * density)
    }
    return ImageFilter.makeRuntimeShader(shader, "content", blurred).asComposeRenderEffect()
}
