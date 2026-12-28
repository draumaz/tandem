package xyz.draumaz.tandem

import android.graphics.Bitmap
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.*
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

@Composable
fun InviteImage(invitation: Invitation) {
    val image = remember(invitation) {
        val matrix = invitation.matrix()
        val pixels = IntArray(matrix.width * matrix.height) { i ->
            if (matrix[i % matrix.width, i / matrix.width]) android.graphics.Color.BLACK else android.graphics.Color.WHITE
        }
        Bitmap.createBitmap(pixels, matrix.width, matrix.height, Bitmap.Config.ARGB_8888).asImageBitmap()
    }
    Image(image, "Tandem invitation", Modifier.sizeIn(maxWidth = 320.dp)
        .fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(28.dp)).background(Color.White),
        filterQuality = FilterQuality.None)
}

// ZXing handles QR rotation. Read raw luminance, before any front-camera preview mirroring.
private fun decode(frame: ImageProxy): String? {
    val y = frame.planes.first()
    val buffer = y.buffer.duplicate()
    val bytes = ByteArray(frame.width * frame.height)
    val origin = buffer.position()
    for (row in 0 until frame.height) {
        buffer.position(origin + row * y.rowStride)
        buffer.get(bytes, row * frame.width, frame.width)
    }
    val source = PlanarYUVLuminanceSource(bytes, frame.width, frame.height,
        0, 0, frame.width, frame.height, false)
    return try { QRCodeReader().decode(BinaryBitmap(HybridBinarizer(source))).text }
    catch (_: ReaderException) { null }
}

@Composable
fun QrCamera(onScan: (Invitation) -> Unit, onError: (String) -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val view = remember(context) {
        PreviewView(context).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE }
    }
    val scan by rememberUpdatedState(onScan)
    val error by rememberUpdatedState(onError)
    AndroidView(factory = { view }, modifier = Modifier.fillMaxWidth().height(300.dp).clip(RoundedCornerShape(30.dp)))
    DisposableEffect(view, owner) {
        val finished = AtomicBoolean()
        val worker = Executors.newSingleThreadExecutor()
        val provider = ProcessCameraProvider.getInstance(context)
        val preview = Preview.Builder().build().also { it.setSurfaceProvider(view.surfaceProvider) }
        val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
        var bound: ProcessCameraProvider? = null
        analysis.setAnalyzer(worker) { frame ->
            try {
                val value = decode(frame)
                if (value != null) {
                    val invite = Invitation.parse(value)
                    context.mainExecutor.execute {
                        if (finished.compareAndSet(false, true)) {
                            if (invite == null) error("Scan a Tandem code from the Share screen.")
                            else scan(invite)
                        }
                    }
                }
            } finally { frame.close() }
        }
        provider.addListener({
            if (!finished.get()) {
                try {
                    val camera = provider.get()
                    val selector = if (camera.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA))
                        CameraSelector.DEFAULT_BACK_CAMERA else CameraSelector.DEFAULT_FRONT_CAMERA
                    camera.bindToLifecycle(owner, selector, preview, analysis)
                    bound = camera
                } catch (_: Exception) {
                    error("Camera unavailable. Close other camera apps or use manual pairing.")
                }
            }
        }, context.mainExecutor)
        onDispose {
            finished.set(true)
            analysis.clearAnalyzer()
            bound?.unbind(preview, analysis)
            worker.shutdown()
        }
    }
}
