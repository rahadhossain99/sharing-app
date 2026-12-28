package com.jholok.share.ui.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

object JholokIcons {

    private fun icon(name: String, block: ImageVector.Builder.() -> Unit): ImageVector {
        return ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply(block).build()
    }

    private fun strokeIcon(name: String, build: PathBuilder.() -> Unit): ImageVector {
        return icon(name) {
            path(
                fill = SolidColor(Color.Transparent),
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2.0f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                pathBuilder = build
            )
        }
    }

    val Bolt: ImageVector by lazy {
        icon("Bolt") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(13.2f, 2.5f)
                lineTo(5.5f, 13.2f)
                lineTo(11.4f, 13.2f)
                lineTo(10.2f, 21.5f)
                lineTo(18.5f, 10.6f)
                lineTo(12.6f, 10.6f)
                close()
            }
        }
    }

    val QrCode: ImageVector by lazy {
        icon("QrCode") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(3f, 3f); lineTo(10.5f, 3f); lineTo(10.5f, 10.5f); lineTo(3f, 10.5f); close()
                moveTo(5f, 5f); lineTo(5f, 8.5f); lineTo(8.5f, 8.5f); lineTo(8.5f, 5f); close()
                moveTo(13.5f, 3f); lineTo(21f, 3f); lineTo(21f, 10.5f); lineTo(13.5f, 10.5f); close()
                moveTo(15.5f, 5f); lineTo(15.5f, 8.5f); lineTo(19f, 8.5f); lineTo(19f, 5f); close()
                moveTo(3f, 13.5f); lineTo(10.5f, 13.5f); lineTo(10.5f, 21f); lineTo(3f, 21f); close()
                moveTo(5f, 15.5f); lineTo(5f, 19f); lineTo(8.5f, 19f); lineTo(8.5f, 15.5f); close()
                moveTo(13.5f, 13.5f); lineTo(16.5f, 13.5f); lineTo(16.5f, 16.5f); lineTo(13.5f, 16.5f); close()
                moveTo(18f, 13.5f); lineTo(21f, 13.5f); lineTo(21f, 16.5f); lineTo(18f, 16.5f); close()
                moveTo(13.5f, 18f); lineTo(16.5f, 18f); lineTo(16.5f, 21f); lineTo(13.5f, 21f); close()
                moveTo(18f, 18f); lineTo(21f, 18f); lineTo(21f, 21f); lineTo(18f, 21f); close()
            }
        }
    }

    val QrScan: ImageVector by lazy {
        strokeIcon("QrScan") {
            moveTo(4f, 8.5f); lineTo(4f, 5.5f); curveTo(4f, 4.7f, 4.7f, 4f, 5.5f, 4f); lineTo(8.5f, 4f)
            moveTo(15.5f, 4f); lineTo(18.5f, 4f); curveTo(19.3f, 4f, 20f, 4.7f, 20f, 5.5f); lineTo(20f, 8.5f)
            moveTo(20f, 15.5f); lineTo(20f, 18.5f); curveTo(20f, 19.3f, 19.3f, 20f, 18.5f, 20f); lineTo(15.5f, 20f)
            moveTo(8.5f, 20f); lineTo(5.5f, 20f); curveTo(4.7f, 20f, 4f, 19.3f, 4f, 18.5f); lineTo(4f, 15.5f)
            moveTo(5.5f, 12f); lineTo(18.5f, 12f)
        }
    }

    val Wifi: ImageVector by lazy {
        icon("Wifi") {
            path(
                fill = SolidColor(Color.Transparent),
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2.1f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(2.5f, 8.8f); quadTo(12f, 1.8f, 21.5f, 8.8f)
                moveTo(5.8f, 12.6f); quadTo(12f, 7.6f, 18.2f, 12.6f)
                moveTo(9.2f, 16.2f); quadTo(12f, 13.7f, 14.8f, 16.2f)
            }
            path(fill = SolidColor(Color.Black)) {
                moveTo(12f, 18.2f)
                curveTo(12.9f, 18.2f, 13.6f, 18.9f, 13.6f, 19.8f)
                curveTo(13.6f, 20.7f, 12.9f, 21.4f, 12f, 21.4f)
                curveTo(11.1f, 21.4f, 10.4f, 20.7f, 10.4f, 19.8f)
                curveTo(10.4f, 18.9f, 11.1f, 18.2f, 12f, 18.2f)
                close()
            }
        }
    }

    val Hotspot: ImageVector by lazy {
        icon("Hotspot") {
            path(
                fill = SolidColor(Color.Transparent),
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2.0f,
                strokeLineCap = StrokeCap.Round
            ) {
                moveTo(8.5f, 15.5f); curveTo(6.6f, 13.6f, 6.6f, 10.4f, 8.5f, 8.5f)
                moveTo(15.5f, 8.5f); curveTo(17.4f, 10.4f, 17.4f, 13.6f, 15.5f, 15.5f)
                moveTo(5.6f, 18.4f); curveTo(2.1f, 14.9f, 2.1f, 9.1f, 5.6f, 5.6f)
                moveTo(18.4f, 5.6f); curveTo(21.9f, 9.1f, 21.9f, 14.9f, 18.4f, 18.4f)
            }
            path(fill = SolidColor(Color.Black)) {
                moveTo(12f, 9.8f)
                curveTo(13.2f, 9.8f, 14.2f, 10.8f, 14.2f, 12f)
                curveTo(14.2f, 13.2f, 13.2f, 14.2f, 12f, 14.2f)
                curveTo(10.8f, 14.2f, 9.8f, 13.2f, 9.8f, 12f)
                curveTo(9.8f, 10.8f, 10.8f, 9.8f, 12f, 9.8f)
                close()
            }
        }
    }

    val Folder: ImageVector by lazy {
        icon("Folder") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(3f, 6.5f)
                curveTo(3f, 5.4f, 3.9f, 4.5f, 5f, 4.5f)
                lineTo(9.5f, 4.5f)
                lineTo(11.5f, 6.8f)
                lineTo(19f, 6.8f)
                curveTo(20.1f, 6.8f, 21f, 7.7f, 21f, 8.8f)
                lineTo(21f, 17.5f)
                curveTo(21f, 18.6f, 20.1f, 19.5f, 19f, 19.5f)
                lineTo(5f, 19.5f)
                curveTo(3.9f, 19.5f, 3f, 18.6f, 3f, 17.5f)
                close()
            }
        }
    }

    val Transfer: ImageVector by lazy {
        strokeIcon("Transfer") {
            moveTo(5f, 8f); lineTo(19f, 8f)
            moveTo(15f, 4.5f); lineTo(19f, 8f); lineTo(15f, 11.5f)
            moveTo(19f, 16f); lineTo(5f, 16f)
            moveTo(9f, 12.5f); lineTo(5f, 16f); lineTo(9f, 19.5f)
        }
    }

    val Settings: ImageVector by lazy {
        strokeIcon("Settings") {
            moveTo(12f, 8.6f)
            curveTo(13.9f, 8.6f, 15.4f, 10.1f, 15.4f, 12f)
            curveTo(15.4f, 13.9f, 13.9f, 15.4f, 12f, 15.4f)
            curveTo(10.1f, 15.4f, 8.6f, 13.9f, 8.6f, 12f)
            curveTo(8.6f, 10.1f, 10.1f, 8.6f, 12f, 8.6f)
            close()
            moveTo(12f, 3.2f); lineTo(12f, 5.4f)
            moveTo(12f, 18.6f); lineTo(12f, 20.8f)
            moveTo(3.2f, 12f); lineTo(5.4f, 12f)
            moveTo(18.6f, 12f); lineTo(20.8f, 12f)
            moveTo(5.8f, 5.8f); lineTo(7.4f, 7.4f)
            moveTo(16.6f, 16.6f); lineTo(18.2f, 18.2f)
            moveTo(18.2f, 5.8f); lineTo(16.6f, 7.4f)
            moveTo(7.4f, 16.6f); lineTo(5.8f, 18.2f)
        }
    }

    val Send: ImageVector by lazy {
        icon("Send") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(3.5f, 20f)
                lineTo(21f, 12f)
                lineTo(3.5f, 4f)
                lineTo(3.5f, 10.2f)
                lineTo(14.5f, 12f)
                lineTo(3.5f, 13.8f)
                close()
            }
        }
    }

    val Download: ImageVector by lazy {
        strokeIcon("Download") {
            moveTo(12f, 4f); lineTo(12f, 15.5f)
            moveTo(7.5f, 11.5f); lineTo(12f, 16f); lineTo(16.5f, 11.5f)
            moveTo(5f, 19.5f); lineTo(19f, 19.5f)
        }
    }

    val ArrowUp: ImageVector by lazy {
        strokeIcon("ArrowUp") {
            moveTo(12f, 19f); lineTo(12f, 5f)
            moveTo(6.5f, 10.5f); lineTo(12f, 5f); lineTo(17.5f, 10.5f)
        }
    }

    val ArrowDown: ImageVector by lazy {
        strokeIcon("ArrowDown") {
            moveTo(12f, 5f); lineTo(12f, 19f)
            moveTo(6.5f, 13.5f); lineTo(12f, 19f); lineTo(17.5f, 13.5f)
        }
    }

    val Check: ImageVector by lazy {
        strokeIcon("Check") {
            moveTo(5f, 12.5f); lineTo(9.8f, 17.2f); lineTo(19.2f, 7.2f)
        }
    }

    val Close: ImageVector by lazy {
        strokeIcon("Close") {
            moveTo(6f, 6f); lineTo(18f, 18f)
            moveTo(18f, 6f); lineTo(6f, 18f)
        }
    }

    val Search: ImageVector by lazy {
        strokeIcon("Search") {
            moveTo(11f, 4.5f)
            curveTo(14.6f, 4.5f, 17.5f, 7.4f, 17.5f, 11f)
            curveTo(17.5f, 14.6f, 14.6f, 17.5f, 11f, 17.5f)
            curveTo(7.4f, 17.5f, 4.5f, 14.6f, 4.5f, 11f)
            curveTo(4.5f, 7.4f, 7.4f, 4.5f, 11f, 4.5f)
            moveTo(19.8f, 19.8f); lineTo(16f, 16f)
        }
    }

    val Sort: ImageVector by lazy {
        strokeIcon("Sort") {
            moveTo(4f, 7f); lineTo(20f, 7f)
            moveTo(4f, 12f); lineTo(14.5f, 12f)
            moveTo(4f, 17f); lineTo(9.5f, 17f)
        }
    }

    val Share: ImageVector by lazy {
        strokeIcon("Share") {
            moveTo(15f, 5f); lineTo(20f, 10f); lineTo(15f, 15f)
            moveTo(20f, 10f); lineTo(9.5f, 10f)
            curveTo(6.5f, 10f, 4f, 12.5f, 4f, 15.5f); lineTo(4f, 19f)
        }
    }

    val OpenExternal: ImageVector by lazy {
        strokeIcon("OpenExternal") {
            moveTo(14f, 4f); lineTo(20f, 4f); lineTo(20f, 10f)
            moveTo(20f, 4f); lineTo(10.5f, 13.5f)
            moveTo(18f, 13.5f); lineTo(18f, 18f)
            curveTo(18f, 19.1f, 17.1f, 20f, 16f, 20f); lineTo(6f, 20f)
            curveTo(4.9f, 20f, 4f, 19.1f, 4f, 18f); lineTo(4f, 8f)
            curveTo(4f, 6.9f, 4.9f, 6f, 6f, 6f); lineTo(10.5f, 6f)
        }
    }

    val Trash: ImageVector by lazy {
        strokeIcon("Trash") {
            moveTo(4.5f, 7f); lineTo(19.5f, 7f)
            moveTo(9f, 7f); lineTo(9f, 4.5f); lineTo(15f, 4.5f); lineTo(15f, 7f)
            moveTo(6.5f, 7f); lineTo(7.4f, 19f)
            curveTo(7.5f, 19.9f, 8.2f, 20.5f, 9.1f, 20.5f); lineTo(14.9f, 20.5f)
            curveTo(15.8f, 20.5f, 16.5f, 19.9f, 16.6f, 19f); lineTo(17.5f, 7f)
            moveTo(10f, 11f); lineTo(10f, 16.8f)
            moveTo(14f, 11f); lineTo(14f, 16.8f)
        }
    }

    val Copy: ImageVector by lazy {
        strokeIcon("Copy") {
            moveTo(9f, 9f); lineTo(19f, 9f); lineTo(19f, 20f); lineTo(9f, 20f); close()
            moveTo(5f, 15f); lineTo(5f, 4f); lineTo(15f, 4f)
        }
    }

    val NoteText: ImageVector by lazy {
        strokeIcon("NoteText") {
            moveTo(5f, 4f); lineTo(19f, 4f); lineTo(19f, 20f); lineTo(5f, 20f); close()
            moveTo(8.5f, 9f); lineTo(15.5f, 9f)
            moveTo(8.5f, 13f); lineTo(15.5f, 13f)
            moveTo(8.5f, 17f); lineTo(12.5f, 17f)
        }
    }

    val Archive: ImageVector by lazy {
        strokeIcon("Archive") {
            moveTo(4f, 5f); lineTo(20f, 5f); lineTo(20f, 9f); lineTo(4f, 9f); close()
            moveTo(5.5f, 9f); lineTo(5.5f, 19f); lineTo(18.5f, 19f); lineTo(18.5f, 9f)
            moveTo(10f, 13.2f); lineTo(14f, 13.2f)
        }
    }

    val SelectAll: ImageVector by lazy {
        strokeIcon("SelectAll") {
            moveTo(4f, 4f); lineTo(15.5f, 4f); lineTo(15.5f, 15.5f); lineTo(4f, 15.5f); close()
            moveTo(8.5f, 19.5f); lineTo(19.5f, 19.5f); lineTo(19.5f, 8.5f)
            moveTo(7.2f, 9.8f); lineTo(9.3f, 12f); lineTo(12.8f, 7.8f)
        }
    }

    val Refresh: ImageVector by lazy {
        strokeIcon("Refresh") {
            moveTo(19.5f, 12f)
            curveTo(19.5f, 16.1f, 16.1f, 19.5f, 12f, 19.5f)
            curveTo(7.9f, 19.5f, 4.5f, 16.1f, 4.5f, 12f)
            curveTo(4.5f, 7.9f, 7.9f, 4.5f, 12f, 4.5f)
            curveTo(14.8f, 4.5f, 17.2f, 6.0f, 18.5f, 8.2f)
            moveTo(19f, 4.2f); lineTo(19f, 8.6f); lineTo(14.6f, 8.6f)
        }
    }

    val Photo: ImageVector by lazy {
        strokeIcon("Photo") {
            moveTo(4.5f, 5.5f); lineTo(19.5f, 5.5f); lineTo(19.5f, 18.5f); lineTo(4.5f, 18.5f); close()
            moveTo(5f, 16f); lineTo(9.5f, 11.5f); lineTo(13.5f, 15.2f); lineTo(16.2f, 12.8f); lineTo(19f, 15.8f)
        }
    }

    val Video: ImageVector by lazy {
        icon("Video") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(4f, 6.5f); lineTo(15.5f, 6.5f); lineTo(15.5f, 17.5f); lineTo(4f, 17.5f); close()
                moveTo(16.5f, 10.2f); lineTo(21f, 7.2f); lineTo(21f, 16.8f); lineTo(16.5f, 13.8f); close()
            }
        }
    }

    val Audio: ImageVector by lazy {
        icon("Audio") {
            path(
                fill = SolidColor(Color.Transparent),
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2.1f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(10f, 17.5f); lineTo(10f, 6.5f); lineTo(19f, 4.5f); lineTo(19f, 15.5f)
            }
            path(fill = SolidColor(Color.Black)) {
                moveTo(7.8f, 15.5f); curveTo(9.1f, 15.5f, 10.1f, 16.5f, 10.1f, 17.8f)
                curveTo(10.1f, 19.1f, 9.1f, 20.1f, 7.8f, 20.1f)
                curveTo(6.5f, 20.1f, 5.5f, 19.1f, 5.5f, 17.8f)
                curveTo(5.5f, 16.5f, 6.5f, 15.5f, 7.8f, 15.5f); close()
                moveTo(16.8f, 13.5f); curveTo(18.1f, 13.5f, 19.1f, 14.5f, 19.1f, 15.8f)
                curveTo(19.1f, 17.1f, 18.1f, 18.1f, 16.8f, 18.1f)
                curveTo(15.5f, 18.1f, 14.5f, 17.1f, 14.5f, 15.8f)
                curveTo(14.5f, 14.5f, 15.5f, 13.5f, 16.8f, 13.5f); close()
            }
        }
    }

    val Document: ImageVector by lazy {
        strokeIcon("Document") {
            moveTo(6f, 3.5f); lineTo(14f, 3.5f); lineTo(18.5f, 8f); lineTo(18.5f, 20.5f); lineTo(6f, 20.5f); close()
            moveTo(9f, 12f); lineTo(15.5f, 12f)
            moveTo(9f, 16f); lineTo(14f, 16f)
        }
    }

    val Apps: ImageVector by lazy {
        icon("Apps") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(4f, 4f); lineTo(10.5f, 4f); lineTo(10.5f, 10.5f); lineTo(4f, 10.5f); close()
                moveTo(13.5f, 4f); lineTo(20f, 4f); lineTo(20f, 10.5f); lineTo(13.5f, 10.5f); close()
                moveTo(4f, 13.5f); lineTo(10.5f, 13.5f); lineTo(10.5f, 20f); lineTo(4f, 20f); close()
                moveTo(13.5f, 13.5f); lineTo(20f, 13.5f); lineTo(20f, 20f); lineTo(13.5f, 20f); close()
            }
        }
    }

    val Sun: ImageVector by lazy {
        icon("Sun") {
            path(
                fill = SolidColor(Color.Transparent),
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2.1f,
                strokeLineCap = StrokeCap.Round
            ) {
                moveTo(12f, 2.5f); lineTo(12f, 5f)
                moveTo(12f, 19f); lineTo(12f, 21.5f)
                moveTo(2.5f, 12f); lineTo(5f, 12f)
                moveTo(19f, 12f); lineTo(21.5f, 12f)
                moveTo(5.3f, 5.3f); lineTo(7.1f, 7.1f)
                moveTo(16.9f, 16.9f); lineTo(18.7f, 18.7f)
                moveTo(18.7f, 5.3f); lineTo(16.9f, 7.1f)
                moveTo(7.1f, 16.9f); lineTo(5.3f, 18.7f)
            }
            path(fill = SolidColor(Color.Black)) {
                moveTo(12f, 8.2f)
                curveTo(14.1f, 8.2f, 15.8f, 9.9f, 15.8f, 12f)
                curveTo(15.8f, 14.1f, 14.1f, 15.8f, 12f, 15.8f)
                curveTo(9.9f, 15.8f, 8.2f, 14.1f, 8.2f, 12f)
                curveTo(8.2f, 9.9f, 9.9f, 8.2f, 12f, 8.2f)
                close()
            }
        }
    }

    val Moon: ImageVector by lazy {
        icon("Moon") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(19.6f, 14.8f)
                curveTo(18.4f, 15.3f, 17.1f, 15.6f, 15.7f, 15.6f)
                curveTo(10.8f, 15.6f, 6.9f, 11.7f, 6.9f, 6.8f)
                curveTo(6.9f, 5.5f, 7.2f, 4.3f, 7.7f, 3.2f)
                curveTo(4.7f, 4.6f, 2.8f, 7.7f, 2.8f, 11.3f)
                curveTo(2.8f, 16.3f, 6.8f, 20.3f, 11.8f, 20.3f)
                curveTo(15.3f, 20.3f, 18.3f, 18.2f, 19.6f, 14.8f)
                close()
            }
        }
    }

    val Play: ImageVector by lazy {
        icon("Play") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(8f, 5.5f)
                lineTo(19f, 12f)
                lineTo(8f, 18.5f)
                close()
            }
        }
    }

    val Gallery: ImageVector by lazy {
        strokeIcon("Gallery") {
            moveTo(3.5f, 6f); lineTo(17.5f, 6f); lineTo(17.5f, 18f); lineTo(3.5f, 18f); close()
            moveTo(6.5f, 21f); lineTo(20.5f, 21f); lineTo(20.5f, 9f)
            moveTo(4f, 15.5f); lineTo(8.5f, 11.2f); lineTo(12.2f, 14.6f); lineTo(14.5f, 12.6f); lineTo(17f, 15.2f)
        }
    }
}
