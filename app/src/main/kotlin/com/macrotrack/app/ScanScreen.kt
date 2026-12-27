package com.macrotrack.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FlashlightOff
import androidx.compose.material.icons.filled.FlashlightOn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import java.util.concurrent.Executors

@Composable
fun ScanScreen(mode: ScanMode, onBarcode: (String) -> Unit, onPhoto: (Bitmap) -> Unit, onError: (String) -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = it }
    LaunchedEffect(Unit) { if (!allowed) ask.launch(Manifest.permission.CAMERA) }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (allowed) Camera(mode, onBarcode, onPhoto, onError)
        else Column(Modifier.align(Alignment.Center).padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("MacroTrack needs the camera to scan barcodes and labels.", color = Color.White, textAlign = TextAlign.Center)
            Button({ context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))); onClose() }) { Text("Open settings") }
        }
        IconButton(onClose, Modifier.safeDrawingPadding().padding(8.dp)) { Icon(Icons.Default.Close, "Close camera", tint = Color.White) }
    }
}

@Composable
private fun Camera(mode: ScanMode, onBarcode: (String) -> Unit, onPhoto: (Bitmap) -> Unit, onError: (String) -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val view = remember { PreviewView(context) }
    val capture = remember { ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY).build() }
    var control by remember { mutableStateOf<androidx.camera.core.CameraControl?>(null) }
    var torch by remember { mutableStateOf(false) }
    var taking by remember { mutableStateOf(false) }

    DisposableEffect(mode) {
        val main = ContextCompat.getMainExecutor(context)
        val worker = Executors.newSingleThreadExecutor()
        val scanner = BarcodeScanning.getClient(BarcodeScannerOptions.Builder().setBarcodeFormats(
            Barcode.FORMAT_UPC_A, Barcode.FORMAT_UPC_E, Barcode.FORMAT_EAN_13, Barcode.FORMAT_EAN_8).build())
        var provider: ProcessCameraProvider? = null
        var closed = false
        var found = false
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            if (closed) return@addListener
            try {
                val p = future.get().also { provider = it }
                val preview = Preview.Builder().build().apply { surfaceProvider = view.surfaceProvider }
                val useCase = if (mode == ScanMode.LABEL) capture else ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build().apply {
                        setAnalyzer(worker) { frame ->
                            scan(frame, scanner) { code -> main.execute { if (!found && !closed) { found = true; onBarcode(code) } } }
                        }
                    }
                p.unbindAll()
                control = p.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, useCase).cameraControl
            } catch (e: Exception) { onError("The camera couldn't start.") }
        }, main)
        onDispose { closed = true; provider?.unbindAll(); worker.shutdown(); scanner.close() }
    }

    Box(Modifier.fillMaxSize()) {
        AndroidView({ view }, Modifier.fillMaxSize())
        Box(Modifier.align(Alignment.Center).fillMaxWidth(0.82f).fillMaxHeight(if (mode == ScanMode.BARCODE) 0.22f else 0.6f)
            .border(3.dp, Color.White, RoundedCornerShape(16.dp)))
        IconButton({ torch = !torch; control?.enableTorch(torch) }, Modifier.align(Alignment.TopEnd).safeDrawingPadding().padding(8.dp)) {
            Icon(if (torch) Icons.Default.FlashlightOn else Icons.Default.FlashlightOff, "Flashlight", tint = Color.White)
        }
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color.Black.copy(alpha = 0.55f)).navigationBarsPadding().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(if (mode == ScanMode.BARCODE) "Point at the barcode" else "Fill the frame with the nutrition label", color = Color.White, style = MaterialTheme.typography.titleMedium)
            if (mode == ScanMode.LABEL) Button(enabled = !taking, onClick = {
                taking = true
                capture.takePicture(ContextCompat.getMainExecutor(context), object : ImageCapture.OnImageCapturedCallback() {
                    override fun onCaptureSuccess(image: ImageProxy) = onPhoto(image.use { upright(it) })
                    override fun onError(e: ImageCaptureException) { taking = false; onError("The photo didn't work. Try again.") }
                })
            }) { Text(if (taking) "Hold still" else "Take photo") }
        }
    }
}

private fun upright(image: ImageProxy): Bitmap {
    val b = image.toBitmap()
    val turn = image.imageInfo.rotationDegrees
    return if (turn == 0) b else Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postRotate(turn.toFloat()) }, true)
}

@OptIn(ExperimentalGetImage::class)
private fun scan(frame: ImageProxy, scanner: com.google.mlkit.vision.barcode.BarcodeScanner, onFound: (String) -> Unit) {
    val image = frame.image ?: return frame.close()
    scanner.process(InputImage.fromMediaImage(image, frame.imageInfo.rotationDegrees))
        .addOnSuccessListener { codes ->
            codes.firstOrNull { it.rawValue != null }?.let { c ->
                onFound(if (c.format == Barcode.FORMAT_UPC_E) expandUpcE(c.rawValue!!) else c.rawValue!!)
            }
        }
        .addOnCompleteListener { frame.close() }
}

/** Short barcodes on small packages are stored in the databases in their full 12-digit form. */
internal fun expandUpcE(code: String): String {
    if (code.length != 8) return code
    val d = code.substring(1, 7)
    val body = when (d[5]) {
        '0', '1', '2' -> d.substring(0, 2) + d[5] + "0000" + d.substring(2, 5)
        '3' -> d.substring(0, 3) + "00000" + d.substring(3, 5)
        '4' -> d.substring(0, 4) + "00000" + d[4]
        else -> d.substring(0, 5) + "0000" + d[5]
    }
    return "${code[0]}$body${code[7]}"
}
