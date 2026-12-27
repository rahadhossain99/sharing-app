package com.jholok.share.qr

import android.view.HapticFeedbackConstants
import androidx.annotation.OptIn
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.jholok.share.model.QrPayload
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicBoolean

@OptIn(ExperimentalGetImage::class)
@Composable
fun QrScannerOverlay(
    onQrScanned: (QrPayload) -> Unit,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val view = LocalView.current

    var torchEnabled by remember { mutableStateOf(false) }
    var cameraRef by remember { mutableStateOf<Camera?>(null) }
    var errorText by remember { mutableStateOf<String?>(null) }

    val handled = remember { AtomicBoolean(false) }
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    val barcodeScanner = remember {
        val options = BarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
            .build()
        BarcodeScanning.getClient(options)
    }

    DisposableEffect(Unit) {
        onDispose {
            try {
                cameraRef?.cameraControl?.enableTorch(false)
            } catch (_: Exception) {
            }
            try {
                barcodeScanner.close()
            } catch (_: Exception) {
            }
            analysisExecutor.shutdownNow()
        }
    }

    val infiniteTransition = rememberInfiniteTransition(label = "laser_anim")
    val laserProgress by infiniteTransition.animateFloat(
        initialValue = 0.08f,
        targetValue = 0.92f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1900, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "laser_y"
    )

    val accentColor = MaterialTheme.colorScheme.primary

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0A1014))
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                val previewView = PreviewView(ctx).apply {
                    scaleType = PreviewView.ScaleType.FILL_CENTER
                }
                val cameraProviderFuture = ProcessCameraProvider.getInstance(ctx)
                cameraProviderFuture.addListener({
                    try {
                        val cameraProvider = cameraProviderFuture.get()
                        val preview = Preview.Builder().build().also {
                            it.surfaceProvider = previewView.surfaceProvider
                        }
                        val analysis = ImageAnalysis.Builder()
                            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                            .build()

                        analysis.setAnalyzer(analysisExecutor) { imageProxy ->
                            val mediaImage = imageProxy.image
                            if (mediaImage == null || handled.get()) {
                                imageProxy.close()
                                return@setAnalyzer
                            }
                            val inputImage = InputImage.fromMediaImage(
                                mediaImage,
                                imageProxy.imageInfo.rotationDegrees
                            )
                            barcodeScanner.process(inputImage)
                                .addOnSuccessListener { barcodes ->
                                    for (barcode in barcodes) {
                                        val raw = barcode.rawValue ?: continue
                                        val payload = QrPayload.fromJsonString(raw)
                                        if (payload != null && handled.compareAndSet(false, true)) {
                                            view.post {
                                                view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                                                onQrScanned(payload)
                                            }
                                            break
                                        }
                                    }
                                }
                                .addOnCompleteListener {
                                    imageProxy.close()
                                }
                        }

                        cameraProvider.unbindAll()
                        cameraRef = cameraProvider.bindToLifecycle(
                            lifecycleOwner,
                            CameraSelector.DEFAULT_BACK_CAMERA,
                            preview,
                            analysis
                        )
                    } catch (_: RejectedExecutionException) {
                        // Executor shut down while closing
                    } catch (e: Exception) {
                        errorText = "ক্যামেরা চালু করা যায়নি: ${e.message ?: ""}"
                    }
                }, ContextCompat.getMainExecutor(ctx))

                previewView
            }
        )

        // Viewfinder reticle + animated scanning beam
        Canvas(modifier = Modifier.fillMaxSize()) {
            if (size.minDimension <= 0f) return@Canvas
            val boxDim = size.minDimension * 0.68f
            val left = (size.width - boxDim) / 2f
            val top = (size.height - boxDim) / 2f

            // Dimmed outer vignette
            drawRect(color = Color.Black.copy(alpha = 0.45f), size = Size(size.width, top))
            drawRect(
                color = Color.Black.copy(alpha = 0.45f),
                topLeft = Offset(0f, top + boxDim),
                size = Size(size.width, size.height - (top + boxDim))
            )
            drawRect(
                color = Color.Black.copy(alpha = 0.45f),
                topLeft = Offset(0f, top),
                size = Size(left, boxDim)
            )
            drawRect(
                color = Color.Black.copy(alpha = 0.45f),
                topLeft = Offset(left + boxDim, top),
                size = Size(size.width - (left + boxDim), boxDim)
            )

            // Rounded frame outline
            drawRoundRect(
                color = Color.White.copy(alpha = 0.35f),
                topLeft = Offset(left, top),
                size = Size(boxDim, boxDim),
                cornerRadius = CornerRadius(24.dp.toPx(), 24.dp.toPx()),
                style = Stroke(width = 2.dp.toPx())
            )

            // Expressive corner brackets
            val cornerLen = 30.dp.toPx()
            val stroke = 4.5.dp.toPx()
            // Top-left
            drawLine(accentColor, Offset(left, top + cornerLen), Offset(left, top), stroke, StrokeCap.Round)
            drawLine(accentColor, Offset(left, top), Offset(left + cornerLen, top), stroke, StrokeCap.Round)
            // Top-right
            drawLine(accentColor, Offset(left + boxDim - cornerLen, top), Offset(left + boxDim, top), stroke, StrokeCap.Round)
            drawLine(accentColor, Offset(left + boxDim, top), Offset(left + boxDim, top + cornerLen), stroke, StrokeCap.Round)
            // Bottom-left
            drawLine(accentColor, Offset(left, top + boxDim - cornerLen), Offset(left, top + boxDim), stroke, StrokeCap.Round)
            drawLine(accentColor, Offset(left, top + boxDim), Offset(left + cornerLen, top + boxDim), stroke, StrokeCap.Round)
            // Bottom-right
            drawLine(accentColor, Offset(left + boxDim - cornerLen, top + boxDim), Offset(left + boxDim, top + boxDim), stroke, StrokeCap.Round)
            drawLine(accentColor, Offset(left + boxDim, top + boxDim - cornerLen), Offset(left + boxDim, top + boxDim), stroke, StrokeCap.Round)

            // Scanning laser line
            val laserY = top + boxDim * laserProgress
            drawLine(
                brush = Brush.horizontalGradient(
                    colors = listOf(Color.Transparent, accentColor, Color.White, accentColor, Color.Transparent),
                    startX = left + 14.dp.toPx(),
                    endX = left + boxDim - 14.dp.toPx()
                ),
                start = Offset(left + 14.dp.toPx(), laserY),
                end = Offset(left + boxDim - 14.dp.toPx(), laserY),
                strokeWidth = 3.dp.toPx(),
                cap = StrokeCap.Round
            )
        }

        // Top Header + Controls
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 20.dp, vertical = 16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = CircleShape,
                color = Color.Black.copy(alpha = 0.52f),
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable { onClose() }
            ) {
                Text(
                    text = "ফিরুন",
                    color = Color.White,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp)
                )
            }

            Surface(
                shape = CircleShape,
                color = if (torchEnabled) accentColor else Color.Black.copy(alpha = 0.52f),
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable {
                        val next = !torchEnabled
                        torchEnabled = next
                        try {
                            cameraRef?.cameraControl?.enableTorch(next)
                        } catch (_: Exception) {
                        }
                    }
            ) {
                Text(
                    text = if (torchEnabled) "ফ্ল্যাশ চালু" else "ফ্ল্যাশ",
                    color = Color.White,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp)
                )
            }
        }

        // Bottom Prompt
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = 28.dp, vertical = 48.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = Color.Black.copy(alpha = 0.62f)
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 22.dp, vertical = 14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "অন্য ফোনের QR কোড স্ক্যান করুন",
                        color = Color.White,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = errorText ?: "স্ক্যান করা মাত্রই দুই ফোন অটোমেটিক কানেক্ট হয়ে যাবে",
                        color = Color.White.copy(alpha = 0.82f),
                        style = MaterialTheme.typography.bodySmall,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}
