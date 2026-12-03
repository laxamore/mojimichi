package dev.laxa.mojimichi.ui.screens.dictionary

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import dev.laxa.mojimichi.platform.AimBox
import dev.laxa.mojimichi.platform.CameraTextCapture
import dev.laxa.mojimichi.ui.components.JText
import dev.laxa.mojimichi.ui.i18n.LocalStrings
import kotlinx.coroutines.launch

/** Where the aiming box sits on the camera preview. */
private val Aim = AimBox(left = 0.08f, top = 0.28f, right = 0.92f, bottom = 0.44f)

/**
 * Live camera lookup: the Japanese inside the aiming box is read continuously and shown as
 * tappable characters; tapping one searches the word that starts there.
 */
@Composable
fun CameraSearch(
    camera: CameraTextCapture,
    wordAt: suspend (String, Int) -> String,
    onSearch: (String) -> Unit,
    onClose: () -> Unit,
) {
    val s = LocalStrings.current
    val scope = rememberCoroutineScope()
    var paused by remember { mutableStateOf(false) }
    // The line nearest the box's centre. The last one read is kept when the camera moves off it,
    // so it can still be tapped.
    var line by remember { mutableStateOf<String?>(null) }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        camera.Preview(Aim, paused, onText = { it.firstOrNull()?.let { l -> line = l } }, modifier = Modifier.fillMaxSize())
        // Dim everything but the aiming box, so it shows on light and dark backgrounds alike.
        Canvas(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }) {
            val topLeft = Offset(Aim.left * size.width, Aim.top * size.height)
            val box = Size((Aim.right - Aim.left) * size.width, (Aim.bottom - Aim.top) * size.height)
            val corner = CornerRadius(12.dp.toPx())
            drawRect(Color.Black.copy(alpha = 0.45f))
            drawRoundRect(Color.Transparent, topLeft, box, corner, blendMode = BlendMode.Clear)
            drawRoundRect(Color.White, topLeft, box, corner, style = Stroke(3.dp.toPx()))
        }
        IconButton(onClick = onClose, modifier = Modifier.safeDrawingPadding().padding(8.dp).clip(RoundedCornerShape(50)).background(Color.Black.copy(alpha = 0.4f))) {
            Icon(Icons.Filled.Close, s.close, tint = Color.White)
        }
        Surface(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
            shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
            color = MaterialTheme.colorScheme.surface,
        ) {
            // A fixed-height strip however long the text is: one line, scrolled sideways, so the
            // camera and the aiming box stay in view.
            Column(
                Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                Text(
                    if (line == null) s.cameraHint else s.tapToSearch,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val current = line
                LazyRow(Modifier.fillMaxWidth().height(52.dp).padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    if (current != null) {
                        itemsIndexed(current.toList()) { i, ch ->
                            JText(
                                ch.toString(),
                                Modifier.clip(RoundedCornerShape(6.dp)).clickable { scope.launch { onSearch(wordAt(current, i)) } }
                                    .background(MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 6.dp, vertical = 4.dp),
                                style = MaterialTheme.typography.headlineSmall,
                            )
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { current?.let(onSearch) }, enabled = current != null, modifier = Modifier.weight(1f)) {
                        Text(s.searchLine, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    OutlinedButton(onClick = { paused = !paused }) { Text(if (paused) s.cameraResume else s.cameraPause) }
                }
            }
        }
    }
}
