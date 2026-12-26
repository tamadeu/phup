package br.com.kobbo.phup.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.provider.Settings
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.BinaryBitmap
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation

@Composable
actual fun QrCamera(modifier: Modifier, onRead: (String) -> Unit) {
    val context = LocalContext.current
    fun allowed() = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    var granted by remember { mutableStateOf(allowed()) }
    var broken by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    LaunchedEffect(Unit) { if (!granted) permission.launch(Manifest.permission.CAMERA) }
    // A pessoa pode voltar das configurações com a câmera liberada.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { granted = allowed() }

    when {
        broken -> CameraNotice("Não foi possível abrir a câmera deste aparelho.", modifier)
        granted -> CameraPicture(modifier, onRead) { broken = true }
        else -> CameraNotice("Para ler um QR code, libere a câmera nas configurações do Android.", modifier) {
            context.open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
        }
    }
}

@Composable
private fun CameraNotice(text: String, modifier: Modifier, onSettings: (() -> Unit)? = null) {
    Column(
        modifier.background(PhupColors.Card).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(text, style = MaterialTheme.typography.bodyLarge, color = PhupColors.Ink, textAlign = TextAlign.Center)
        if (onSettings != null) TextButton(onSettings) { Text("Abrir configurações", color = PhupColors.Accent) }
    }
}

@Composable
private fun CameraPicture(modifier: Modifier, onRead: (String) -> Unit, onBroken: () -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val read by rememberUpdatedState(onRead)
    // Só este modo respeita os cantos arredondados.
    val picture = remember { PreviewView(context).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE } }
    LaunchedEffect(owner) {
        val main = ContextCompat.getMainExecutor(context)
        val worker = Executors.newSingleThreadExecutor()
        val preview = Preview.Builder().build()
        val analysis = ImageAnalysis.Builder()
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setResolutionStrategy(ResolutionStrategy(Size(1280, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER))
                    .build(),
            )
            .build()
        var provider: ProcessCameraProvider? = null
        try {
            provider = ProcessCameraProvider.awaitInstance(context)
            preview.surfaceProvider = picture.surfaceProvider
            analysis.setAnalyzer(worker) { frame ->
                val text = frame.use(::readQr)
                if (text != null) main.execute { read(text) }
            }
            val back = CameraSelector.DEFAULT_BACK_CAMERA
            provider.bindToLifecycle(owner, if (provider.hasCamera(back)) back else CameraSelector.DEFAULT_FRONT_CAMERA, preview, analysis)
            awaitCancellation()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Sem câmera, ou com ela presa em outro app, cada fabricante falha de um jeito.
            onBroken()
        } finally {
            provider?.unbind(preview, analysis)
            analysis.clearAnalyzer()
            worker.shutdown()
        }
    }
    AndroidView({ picture }, modifier)
}

private fun readQr(frame: ImageProxy): String? {
    // O primeiro plano é só o brilho, que basta para o código.
    val plane = frame.planes[0]
    val light = ByteArray(plane.rowStride * frame.height)
    plane.buffer.run { get(light, 0, remaining().coerceAtMost(light.size)) }
    return readQr(light, plane.rowStride, frame.width, frame.height)
}

/** O texto do QR code em uma imagem em tons de cinza, com um byte por ponto e [stride] bytes por linha. */
fun readQr(light: ByteArray, stride: Int, width: Int, height: Int): String? = try {
    val source = PlanarYUVLuminanceSource(light, stride, height, 0, 0, width, height, false)
    QRCodeReader().decode(BinaryBitmap(HybridBinarizer(source))).text
} catch (_: ReaderException) {
    null
}

/** Manda o código como imagem, junto com o convite, para quem estiver longe poder tocar no endereço. */
fun shareCode(context: Context, username: String) {
    val message = Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_TEXT, invitation(username))
    try {
        val file = File(File(context.cacheDir, "qr").apply { mkdirs() }, "phup-$username.png")
        file.outputStream().use { codePicture(personLink(username)).compress(Bitmap.CompressFormat.PNG, 100, it) }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.arquivos", file)
        message.setType("image/png").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    } catch (_: IOException) {
        message.setType("text/plain") // sem espaço para a imagem, o endereço basta
    }
    context.open(Intent.createChooser(message, null))
}

private fun codePicture(text: String): Bitmap {
    val squares = qrSquares(text)
    val side = 24
    val width = (squares.size + 2 * QR_MARGIN) * side
    val picture = Bitmap.createBitmap(width, width, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(picture)
    val ink = Paint().apply { color = Color.BLACK }
    canvas.drawColor(Color.WHITE)
    squares.forEachIndexed { y, row ->
        row.forEachIndexed { x, dark ->
            val left = (QR_MARGIN + x) * side.toFloat()
            val top = (QR_MARGIN + y) * side.toFloat()
            if (dark) canvas.drawRect(left, top, left + side, top + side, ink)
        }
    }
    return picture
}
