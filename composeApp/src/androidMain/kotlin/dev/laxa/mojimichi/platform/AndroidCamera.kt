package dev.laxa.mojimichi.platform

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.RectF
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.UseCaseGroup
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text as MlText
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import dev.laxa.mojimichi.core.kana.Kana
import dev.laxa.mojimichi.ui.i18n.LocalStrings
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

/** CameraX preview with ML Kit's on-device Japanese text recognition running on live frames. */
class AndroidCameraCapture : CameraTextCapture {
    override val supported = true

    @Composable
    override fun Preview(aim: AimBox, paused: Boolean, onText: (List<String>) -> Unit, modifier: Modifier) {
        val context = LocalContext.current
        val s = LocalStrings.current
        var granted by remember {
            mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
        }
        val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
        LaunchedEffect(Unit) { if (!granted) permission.launch(Manifest.permission.CAMERA) }
        if (!granted) {
            Column(modifier.safeDrawingPadding().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(s.cameraPermission)
                Button(onClick = { permission.launch(Manifest.permission.CAMERA) }, modifier = Modifier.padding(top = 12.dp)) { Text(s.retry) }
            }
            return
        }

        val lifecycleOwner = LocalLifecycleOwner.current
        val currentOnText by rememberUpdatedState(onText)
        // Read from the analysis thread.
        val pausedFlag = remember { AtomicBoolean(paused) }.also { it.set(paused) }
        val recognizer = remember { TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build()) }
        val executor = remember { Executors.newSingleThreadExecutor() }
        DisposableEffect(Unit) {
            onDispose {
                recognizer.close()
                executor.shutdown()
            }
        }

        AndroidView(
            factory = { ctx ->
                PreviewView(ctx).also { view ->
                    view.scaleType = PreviewView.ScaleType.FILL_CENTER
                    val main = ContextCompat.getMainExecutor(ctx)
                    // Both streams at the sensor's 4:3, so preview and analysis frame the same scene.
                    val fourByThree = ResolutionSelector.Builder().setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY).build()
                    val analysis = ImageAnalysis.Builder()
                        .setResolutionSelector(fourByThree)
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build()
                    var last = 0L
                    analysis.setAnalyzer(executor) { proxy ->
                        val now = SystemClock.elapsedRealtime()
                        if (pausedFlag.get() || now - last < MIN_INTERVAL_MS) {
                            proxy.close()
                            return@setAnalyzer
                        }
                        last = now
                        recognize(proxy, recognizer) { text, visible ->
                            val lines = linesIn(text, visible, aim)
                            main.execute { if (!pausedFlag.get()) currentOnText(lines) }
                        }
                    }
                    val future = ProcessCameraProvider.getInstance(ctx)
                    future.addListener({
                        val provider = future.get()
                        val preview = Preview.Builder().setResolutionSelector(fourByThree).build().also { it.surfaceProvider = view.surfaceProvider }
                        // Once laid out, the view's viewport makes the analysed frames' crop match
                        // what is on screen, so the aiming box maps onto them exactly.
                        view.post {
                            val viewPort = view.viewPort ?: return@post
                            val group = UseCaseGroup.Builder().setViewPort(viewPort).addUseCase(preview).addUseCase(analysis).build()
                            provider.unbindAll()
                            provider.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, group)
                        }
                    }, main)
                }
            },
            modifier = modifier,
        )
    }

    /** Runs recognition on one frame; the frame is released when it finishes, which lets the next one in. */
    @androidx.annotation.OptIn(androidx.camera.core.ExperimentalGetImage::class)
    private fun recognize(proxy: ImageProxy, recognizer: com.google.mlkit.vision.text.TextRecognizer, onDone: (MlText, RectF) -> Unit) {
        val media = proxy.image
        if (media == null) {
            proxy.close()
            return
        }
        val visible = upright(RectF(proxy.cropRect), proxy.width.toFloat(), proxy.height.toFloat(), proxy.imageInfo.rotationDegrees)
        recognizer.process(InputImage.fromMediaImage(media, proxy.imageInfo.rotationDegrees))
            .addOnSuccessListener { onDone(it, visible) }
            .addOnCompleteListener { proxy.close() }
    }

    /** [r], given in the sensor buffer ([w] x [h]), in the upright image that ML Kit reports boxes in. */
    private fun upright(r: RectF, w: Float, h: Float, rotation: Int): RectF = when (rotation) {
        90 -> RectF(h - r.bottom, r.left, h - r.top, r.right)
        180 -> RectF(w - r.right, h - r.bottom, w - r.left, h - r.top)
        270 -> RectF(r.top, w - r.right, r.bottom, w - r.left)
        else -> r
    }

    /**
     * Japanese lines inside the aiming box, nearest to its centre first. [visible] is the part
     * of the upright frame shown on screen, which the aiming box fractions refer to.
     */
    private fun linesIn(text: MlText, visible: RectF, aim: AimBox): List<String> {
        val box = RectF(
            visible.left + aim.left * visible.width(), visible.top + aim.top * visible.height(),
            visible.left + aim.right * visible.width(), visible.top + aim.bottom * visible.height(),
        )
        return text.textBlocks.flatMap { it.lines }
            .mapNotNull { line ->
                val r = line.boundingBox?.let(::RectF) ?: return@mapNotNull null
                // Most of the line's height must be inside, not just an edge of its box.
                val overlap = minOf(r.bottom, box.bottom) - maxOf(r.top, box.top)
                val across = r.right > box.left && r.left < box.right
                if (across && overlap >= 0.4f * r.height()) line to abs(r.centerY() - box.centerY()) else null
            }
            .sortedBy { it.second }
            .map { it.first.text.replace(" ", "").trim() }
            .filter { Kana.hasJapanese(it) }
            .distinct()
    }

    private companion object {
        const val MIN_INTERVAL_MS = 350L
    }
}
