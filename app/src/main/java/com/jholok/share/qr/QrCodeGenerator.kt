package com.jholok.share.qr

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import kotlin.math.hypot

data class QrMatrix(
    val size: Int,
    val modules: BooleanArray
) {
    operator fun get(x: Int, y: Int): Boolean {
        if (x < 0 || y < 0 || x >= size || y >= size) return false
        return modules[y * size + x]
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is QrMatrix) return false
        if (size != other.size) return false
        return modules.contentEquals(other.modules)
    }

    override fun hashCode(): Int {
        var result = size
        result = 31 * result + modules.contentHashCode()
        return result
    }
}

object QrCodeGenerator {

    fun encode(content: String): QrMatrix? {
        if (content.isBlank()) return null
        return try {
            val hints = mapOf(
                EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
                EncodeHintType.MARGIN to 1,
                EncodeHintType.CHARACTER_SET to "UTF-8"
            )
            val bitMatrix = QRCodeWriter().encode(
                content,
                BarcodeFormat.QR_CODE,
                0,
                0,
                hints
            )
            val size = bitMatrix.width
            val modules = BooleanArray(size * size)
            for (y in 0 until size) {
                for (x in 0 until size) {
                    modules[y * size + x] = bitMatrix.get(x, y)
                }
            }
            QrMatrix(size = size, modules = modules)
        } catch (_: Exception) {
            null
        }
    }
}

@Composable
fun StylizedQrCode(
    data: String,
    foregroundColor: Color,
    accentColor: Color,
    backgroundColor: Color,
    modifier: Modifier = Modifier
) {
    val matrix = remember(data) { QrCodeGenerator.encode(data) }

    Canvas(modifier = modifier) {
        if (size.minDimension <= 0f) return@Canvas

        val canvasDim = size.minDimension
        val topLeftOffset = Offset(
            x = (size.width - canvasDim) / 2f,
            y = (size.height - canvasDim) / 2f
        )

        drawRoundRect(
            color = backgroundColor,
            topLeft = topLeftOffset,
            size = Size(canvasDim, canvasDim),
            cornerRadius = CornerRadius(canvasDim * 0.08f, canvasDim * 0.08f)
        )

        if (matrix == null || matrix.size <= 0) return@Canvas

        val padding = canvasDim * 0.045f
        val qrDim = canvasDim - padding * 2f
        val originX = topLeftOffset.x + padding
        val originY = topLeftOffset.y + padding
        val cellSize = qrDim / matrix.size.toFloat()

        val quietZone = detectQuietZone(matrix)
        val finderSize = 7
        val centerPx = Offset(
            x = originX + qrDim / 2f,
            y = originY + qrDim / 2f
        )
        val cutoutRadius = qrDim * 0.125f
        val dotRadius = cellSize * 0.43f

        for (y in 0 until matrix.size) {
            for (x in 0 until matrix.size) {
                if (!matrix[x, y]) continue
                if (isInFinderPattern(x, y, matrix.size, quietZone, finderSize)) continue

                val cx = originX + (x + 0.5f) * cellSize
                val cy = originY + (y + 0.5f) * cellSize
                val distFromCenter = hypot(cx - centerPx.x, cy - centerPx.y)
                if (distFromCenter < cutoutRadius + dotRadius * 0.7f) continue

                drawCircle(
                    color = foregroundColor,
                    radius = dotRadius,
                    center = Offset(cx, cy)
                )
            }
        }

        // Top-left, top-right, and bottom-left rounded finder eyes
        drawFinderEye(
            originX = originX + quietZone * cellSize,
            originY = originY + quietZone * cellSize,
            cellSize = cellSize,
            foregroundColor = foregroundColor,
            accentColor = accentColor,
            backgroundColor = backgroundColor
        )
        drawFinderEye(
            originX = originX + (matrix.size - quietZone - finderSize) * cellSize,
            originY = originY + quietZone * cellSize,
            cellSize = cellSize,
            foregroundColor = foregroundColor,
            accentColor = accentColor,
            backgroundColor = backgroundColor
        )
        drawFinderEye(
            originX = originX + quietZone * cellSize,
            originY = originY + (matrix.size - quietZone - finderSize) * cellSize,
            cellSize = cellSize,
            foregroundColor = foregroundColor,
            accentColor = accentColor,
            backgroundColor = backgroundColor
        )

        // Center circular cutout with Jholok lightning emblem
        drawCircle(
            color = backgroundColor,
            radius = cutoutRadius,
            center = centerPx
        )
        drawCircle(
            color = foregroundColor,
            radius = cutoutRadius * 0.84f,
            center = centerPx
        )
        val r = cutoutRadius * 0.52f
        val boltPath = Path().apply {
            moveTo(centerPx.x + r * 0.15f, centerPx.y - r * 0.95f)
            lineTo(centerPx.x - r * 0.65f, centerPx.y + r * 0.10f)
            lineTo(centerPx.x - r * 0.05f, centerPx.y + r * 0.10f)
            lineTo(centerPx.x - r * 0.22f, centerPx.y + r * 0.95f)
            lineTo(centerPx.x + r * 0.65f, centerPx.y - r * 0.12f)
            lineTo(centerPx.x + r * 0.05f, centerPx.y - r * 0.12f)
            close()
        }
        drawPath(path = boltPath, color = backgroundColor)
    }
}

private fun detectQuietZone(matrix: QrMatrix): Int {
    for (i in 0 until (matrix.size / 2)) {
        if (matrix[i, i]) return i
    }
    return 1
}

private fun isInFinderPattern(
    x: Int,
    y: Int,
    size: Int,
    quiet: Int,
    finderSize: Int
): Boolean {
    val maxStart = size - quiet - finderSize
    val inTopLeft = x in quiet until (quiet + finderSize) && y in quiet until (quiet + finderSize)
    val inTopRight = x in maxStart until (maxStart + finderSize) && y in quiet until (quiet + finderSize)
    val inBottomLeft = x in quiet until (quiet + finderSize) && y in maxStart until (maxStart + finderSize)
    return inTopLeft || inTopRight || inBottomLeft
}

private fun DrawScope.drawFinderEye(
    originX: Float,
    originY: Float,
    cellSize: Float,
    foregroundColor: Color,
    accentColor: Color,
    backgroundColor: Color
) {
    val outerDim = cellSize * 7f
    val strokeW = cellSize * 1.05f
    drawRoundRect(
        color = backgroundColor,
        topLeft = Offset(originX, originY),
        size = Size(outerDim, outerDim),
        cornerRadius = CornerRadius(cellSize * 2.0f, cellSize * 2.0f)
    )
    drawRoundRect(
        color = foregroundColor,
        topLeft = Offset(originX + strokeW / 2f, originY + strokeW / 2f),
        size = Size(outerDim - strokeW, outerDim - strokeW),
        cornerRadius = CornerRadius(cellSize * 1.8f, cellSize * 1.8f),
        style = Stroke(width = strokeW)
    )
    val innerDim = cellSize * 3f
    val innerOffset = cellSize * 2f
    drawRoundRect(
        color = accentColor,
        topLeft = Offset(originX + innerOffset, originY + innerOffset),
        size = Size(innerDim, innerDim),
        cornerRadius = CornerRadius(cellSize * 0.9f, cellSize * 0.9f)
    )
    drawRoundRect(
        color = foregroundColor,
        topLeft = Offset(originX + innerOffset + cellSize * 0.35f, originY + innerOffset + cellSize * 0.35f),
        size = Size(innerDim - cellSize * 0.7f, innerDim - cellSize * 0.7f),
        cornerRadius = CornerRadius(cellSize * 0.6f, cellSize * 0.6f)
    )
}
