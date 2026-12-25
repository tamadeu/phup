package br.com.kobbo.phup.ui

import android.content.Context
import android.graphics.SurfaceTexture
import android.view.TextureView
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import br.com.kobbo.phup.call.Feed
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.webrtc.EglBase
import org.webrtc.EglRenderer
import org.webrtc.GlRectDrawer
import org.webrtc.VideoFrame
import org.webrtc.VideoSink

/** Mostra as imagens de [feed], cortando as sobras quando o formato é parecido com o da tela. */
@Composable
fun VideoPicture(egl: EglBase.Context, feed: Feed, mirror: Boolean, modifier: Modifier = Modifier) {
    var shape by remember(feed) { mutableFloatStateOf(0f) }
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val difference = if (shape > 0) shape / (maxWidth / maxHeight) else 1f
        // Um vídeo deitado em uma tela em pé perderia quase tudo no corte.
        val fill = difference in 0.55f..1.8f
        AndroidView(
            factory = { VideoView(it, egl, feed) { aspect -> shape = aspect } },
            update = { it.mirror(mirror) },
            onRelease = VideoView::release,
            modifier = if (fill) Modifier.fillMaxSize() else Modifier.aspectRatio(shape, matchHeightConstraintsFirst = difference < 1),
        )
    }
}

/** Em vez de uma SurfaceView, para aceitar cantos arredondados e ficar por baixo dos botões. */
private class VideoView(
    context: Context,
    egl: EglBase.Context,
    private val feed: Feed,
    private val onAspect: (Float) -> Unit,
) : TextureView(context), TextureView.SurfaceTextureListener, VideoSink {
    private val renderer = EglRenderer("video")
    private var aspect = 0f

    init {
        renderer.init(egl, EglBase.CONFIG_PLAIN, GlRectDrawer())
        surfaceTextureListener = this
        feed.add(this)
    }

    fun mirror(on: Boolean) = renderer.setMirror(on)

    fun release() {
        feed.remove(this)
        renderer.release()
    }

    override fun onFrame(frame: VideoFrame) {
        val shape = frame.rotatedWidth.toFloat() / frame.rotatedHeight
        if (shape != aspect) {
            aspect = shape
            post { onAspect(shape) }
        }
        renderer.onFrame(frame)
    }

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
        renderer.setLayoutAspectRatio(width.toFloat() / height)
        renderer.createEglSurface(surface)
    }

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) =
        renderer.setLayoutAspectRatio(width.toFloat() / height)

    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        // O Android só pode soltar a superfície depois que o desenho parar.
        val stopped = CountDownLatch(1)
        renderer.releaseEglSurface(stopped::countDown)
        stopped.await(1, TimeUnit.SECONDS)
        return true
    }

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
}
