// SPDX-License-Identifier: GPL-3.0-or-later
package dev.shanxal.proxima.optics

import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.util.concurrent.Executors

/**
 * Camera view for the infrared and lens-glint checks, with detected spots circled.
 * [onSpots] reports how many spots are currently highlighted and the scene's mean brightness (0–255).
 */
@Composable
fun OpticsCamera(
    mode: OpticsAnalyzer.Mode,
    torch: Boolean,
    front: Boolean,
    highlight: Color,
    modifier: Modifier = Modifier,
    onSpots: (count: Int, brightness: Int) -> Unit = { _, _ -> },
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current
    var spots by remember { mutableStateOf<List<OpticsAnalyzer.Spot>>(emptyList()) }
    var camera by remember { mutableStateOf<Camera?>(null) }
    val currentMode by rememberUpdatedState(mode)
    val report by rememberUpdatedState(onSpots)
    val previewView = remember { PreviewView(context).apply { scaleType = PreviewView.ScaleType.FIT_CENTER } }
    val executor = remember { Executors.newSingleThreadExecutor() }

    DisposableEffect(front) {
        val providerFuture = ProcessCameraProvider.getInstance(context)
        var provider: ProcessCameraProvider? = null
        providerFuture.addListener({
            val p = providerFuture.get()
            provider = p
            val selector = ResolutionSelector.Builder().setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY).build()
            val preview = Preview.Builder().setResolutionSelector(selector).build().also { it.surfaceProvider = previewView.surfaceProvider }
            val analysis = ImageAnalysis.Builder()
                .setResolutionSelector(selector)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
            analysis.setAnalyzer(executor, OpticsAnalyzer({ currentMode }) { found, brightness ->
                spots = found
                report(found.size, brightness)
            })
            val cam = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
            runCatching {
                p.unbindAll()
                camera = p.bindToLifecycle(lifecycle, cam, preview, analysis)
            }
        }, ContextCompat.getMainExecutor(context))
        onDispose {
            runCatching { provider?.unbindAll() }
            camera = null
        }
    }
    DisposableEffect(Unit) { onDispose { executor.shutdown() } }

    LaunchedEffect(torch, camera) {
        camera?.let { c -> if (c.cameraInfo.hasFlashUnit()) c.cameraControl.enableTorch(torch) }
    }

    Box(modifier.fillMaxWidth().aspectRatio(3f / 4f)) {
        AndroidView({ previewView }, Modifier.fillMaxSize())
        Canvas(Modifier.fillMaxSize()) {
            for (s in spots) {
                val x = if (front) 1 - s.x else s.x
                val r = 14.dp.toPx() + s.strength * 10.dp.toPx()
                drawCircle(highlight, r, Offset(x * size.width, s.y * size.height), style = Stroke(3.dp.toPx()))
                drawCircle(highlight.copy(alpha = 0.25f), r * 1.6f, Offset(x * size.width, s.y * size.height), style = Stroke(1.5.dp.toPx()))
            }
        }
    }
}
