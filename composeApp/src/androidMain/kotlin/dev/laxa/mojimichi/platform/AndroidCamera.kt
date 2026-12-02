package dev.laxa.mojimichi.platform

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import dev.laxa.mojimichi.core.kana.Kana
import dev.laxa.mojimichi.ui.i18n.LocalStrings

/** CameraX preview plus ML Kit's on-device Japanese text recognition. */
class AndroidCameraCapture : CameraTextCapture {
    override val supported = true

    @Composable
    override fun Content(onLines: (List<String>) -> Unit, onClose: () -> Unit) {
        val context = LocalContext.current
        val s = LocalStrings.current
        var granted by remember {
            mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
        }
        val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
        LaunchedEffect(Unit) { if (!granted) permission.launch(Manifest.permission.CAMERA) }

        if (!granted) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(s.cameraPermission)
                Button(onClick = { permission.launch(Manifest.permission.CAMERA) }, modifier = Modifier.padding(top = 12.dp)) { Text(s.retry) }
                OutlinedButton(onClick = onClose) { Text(s.close) }
            }
            return
        }

        val lifecycleOwner = LocalLifecycleOwner.current
        val capture = remember { ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).build() }
        var busy by remember { mutableStateOf(false) }
        Box(Modifier.fillMaxSize()) {
            AndroidView(
                factory = { ctx ->
                    PreviewView(ctx).also { view ->
                        val future = ProcessCameraProvider.getInstance(ctx)
                        future.addListener({
                            val provider = future.get()
                            val preview = Preview.Builder().build().also { it.surfaceProvider = view.surfaceProvider }
                            provider.unbindAll()
                            provider.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, capture)
                        }, ContextCompat.getMainExecutor(ctx))
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().safeDrawingPadding().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(s.cameraHint, color = MaterialTheme.colorScheme.onPrimary, style = MaterialTheme.typography.bodyMedium)
                Row(Modifier.padding(top = 8.dp)) {
                    OutlinedButton(onClick = onClose) { Text(s.close) }
                    Button(
                        enabled = !busy,
                        modifier = Modifier.padding(start = 12.dp),
                        onClick = {
                            busy = true
                            capture.takePicture(ContextCompat.getMainExecutor(context), object : ImageCapture.OnImageCapturedCallback() {
                                override fun onCaptureSuccess(image: ImageProxy) {
                                    recognize(image) { lines ->
                                        busy = false
                                        onLines(lines)
                                    }
                                }

                                override fun onError(exception: ImageCaptureException) {
                                    busy = false
                                }
                            })
                        },
                    ) { if (busy) CircularProgressIndicator(Modifier.padding(2.dp)) else Text(s.capture) }
                }
            }
        }
    }

    @androidx.annotation.OptIn(androidx.camera.core.ExperimentalGetImage::class)
    private fun recognize(proxy: ImageProxy, onDone: (List<String>) -> Unit) {
        val media = proxy.image
        if (media == null) {
            proxy.close()
            onDone(emptyList())
            return
        }
        val input = InputImage.fromMediaImage(media, proxy.imageInfo.rotationDegrees)
        TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build()).process(input)
            .addOnSuccessListener { text ->
                onDone(text.textBlocks.flatMap { b -> b.lines.map { it.text.trim() } }.filter { Kana.hasJapanese(it) }.distinct())
            }
            .addOnFailureListener { onDone(emptyList()) }
            .addOnCompleteListener { proxy.close() }
    }
}
