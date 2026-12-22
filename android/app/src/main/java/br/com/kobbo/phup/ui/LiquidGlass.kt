package br.com.kobbo.phup.ui

import android.graphics.RenderEffect as AndroidRenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** O que está atrás do vidro, gravado em uma camada que o vidro redesenha. */
class Backdrop(internal val layer: GraphicsLayer) {
    internal var origin by mutableStateOf(Offset.Zero)
}

@Composable
fun rememberBackdrop(): Backdrop {
    val layer = rememberGraphicsLayer()
    return remember(layer) { Backdrop(layer) }
}

/** Marca o conteúdo que passa por baixo do vidro. O vidro precisa ser irmão dele, nunca filho. */
fun Modifier.backdropSource(backdrop: Backdrop): Modifier = this
    .onGloballyPositioned { backdrop.origin = it.positionInRoot() }
    .drawWithContent {
        backdrop.layer.record { this@drawWithContent.drawContent() }
        drawLayer(backdrop.layer)
    }

/**
 * Vidro líquido em três níveis:
 * - Android 13+: desfoque e refração nas bordas, como uma lente
 * - Android 12: só desfoque
 * - anteriores: película mais opaca, para o texto continuar legível
 */
@Composable
fun Modifier.liquidGlass(
    backdrop: Backdrop,
    cornerRadius: Dp,
    tint: Color = Color.White.copy(alpha = 0.42f),
    glow: Color = PhupColors.Magenta.copy(alpha = 0.10f),
    blur: Dp = 5.dp,
    shadow: Color = PhupColors.Wine,
): Modifier {
    val lens = rememberGraphicsLayer()
    val effects = remember { GlassEffects() }
    var position by remember { mutableStateOf(Offset.Zero) }
    val hasBlur = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val film = if (hasBlur) tint else tint.copy(alpha = 0.90f)

    return this
        .shadow(12.dp, RoundedCornerShape(cornerRadius), ambientColor = shadow, spotColor = shadow)
        .onGloballyPositioned { position = it.positionInRoot() }
        .drawWithContent {
            val radius = cornerRadius.toPx().coerceAtMost(size.minDimension / 2)
            val outline = Path().apply { addRoundRect(RoundRect(0f, 0f, size.width, size.height, CornerRadius(radius))) }
            val offset = backdrop.origin - position

            if (hasBlur) lens.renderEffect = effects.get(size, radius, blur.toPx(), density)
            lens.record { translate(offset.x, offset.y) { drawLayer(backdrop.layer) } }

            clipPath(outline) {
                drawLayer(lens)
                drawRect(film)
                drawRect(Brush.verticalGradient(0f to Color.White.copy(alpha = 0.35f), 0.35f to Color.Transparent))
                drawRect(Brush.verticalGradient(0.6f to Color.Transparent, 1f to glow))
                // Metade do traço cai fora do recorte, então sobra um fio de luz por dentro da borda.
                drawPath(
                    outline,
                    Brush.linearGradient(
                        0f to Color.White.copy(alpha = 0.95f),
                        0.45f to Color.White.copy(alpha = 0.25f),
                        1f to Color.White.copy(alpha = 0.75f),
                        start = Offset.Zero,
                        end = Offset(size.width, size.height),
                    ),
                    style = Stroke(3.dp.toPx()),
                )
            }
            drawContent()
        }
}

/** Guarda o efeito entre quadros: só recria quando o tamanho muda. */
private class GlassEffects {
    private var key: List<Float>? = null
    private var effect: RenderEffect? = null

    @RequiresApi(Build.VERSION_CODES.S)
    fun get(size: Size, radius: Float, blur: Float, density: Float): RenderEffect? {
        val newKey = listOf(size.width, size.height, radius, blur, density)
        if (newKey != key) {
            key = newKey
            effect = create(size, radius, blur, density).asComposeRenderEffect()
        }
        return effect
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun create(size: Size, radius: Float, blur: Float, density: Float): AndroidRenderEffect {
        val blurred = AndroidRenderEffect.createBlurEffect(blur, blur, Shader.TileMode.CLAMP)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return blurred
        return AndroidRenderEffect.createChainEffect(lensEffect(size, radius, density), blurred)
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
}

/**
 * Lente de borda curva. Perto do contorno, cada ponto busca a imagem mais para dentro,
 * com um pequeno desvio entre vermelho e azul, como em vidro de verdade.
 */
private const val LENS = """
uniform shader content;
uniform float2 size;
uniform float radius;
uniform float bezel;
uniform float strength;

float edge(float2 p) {
    float2 q = abs(p) - size * 0.5 + radius;
    return min(max(q.x, q.y), 0.0) + length(max(q, float2(0.0))) - radius;
}

half4 main(float2 xy) {
    float2 p = xy - size * 0.5;
    float t = clamp(1.0 + edge(p) / bezel, 0.0, 1.0);
    if (t <= 0.0) {
        return content.eval(xy);
    }
    float bend = 1.0 - sqrt(max(1.0 - t * t, 0.0));
    float2 slope = float2(
        edge(p + float2(1.0, 0.0)) - edge(p - float2(1.0, 0.0)),
        edge(p + float2(0.0, 1.0)) - edge(p - float2(0.0, 1.0))
    );
    float2 shift = slope / max(length(slope), 0.001) * bend * strength;
    half4 color = content.eval(xy - shift);
    color.r = content.eval(xy - shift * 1.08).r;
    color.b = content.eval(xy - shift * 0.92).b;
    return color;
}
"""
