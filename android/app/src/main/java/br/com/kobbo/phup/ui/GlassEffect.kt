package br.com.kobbo.phup.ui

import android.graphics.RenderEffect as AndroidRenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect

internal actual val hasBlur = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

@RequiresApi(Build.VERSION_CODES.S)
internal actual fun glassEffect(size: Size, radius: Float, blur: Float, density: Float): RenderEffect {
    val blurred = AndroidRenderEffect.createBlurEffect(blur, blur, Shader.TileMode.CLAMP)
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return blurred.asComposeRenderEffect()
    return AndroidRenderEffect.createChainEffect(lensEffect(size, radius, density), blurred).asComposeRenderEffect()
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun lensEffect(size: Size, radius: Float, density: Float): AndroidRenderEffect {
    val shader = RuntimeShader(LENS).apply {
        setFloatUniform("size", size.width, size.height)
        setFloatUniform("radius", radius)
        setFloatUniform("bezel", 18f * density)
        setFloatUniform("strength", 26f * density)
    }
    return AndroidRenderEffect.createRuntimeShaderEffect(shader, "content")
}
