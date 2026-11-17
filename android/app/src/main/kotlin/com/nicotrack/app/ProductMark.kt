package com.nicotrack.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.nicotrack.core.ProductType

private val VapeBody = Color(0xFF143D38)
private val VapeMouth = Color(0xFF3D635C)
private val VapeWindow = Color(0xFF5EEAD4)
private val PatchFill = Color(0xFFF4E7D4)
private val PatchStroke = Color(0xFFB08968)
private val PouchFill = Color(0xFFE7F6F3)
private val PouchInk = Color(0xFF0F766E)
private val PaperWhite = Color(0xFFF7F3EA)
private val FilterTan = Color(0xFFC4A574)
private val OtherFill = Color(0xFFE7E5E4)
private val OtherStroke = Color(0xFFA8A29E)

/** Flat packaging mark: a pod with a liquid window, a peeled patch, and the other types in that language. */
@Composable
fun ProductMark(type: ProductType, modifier: Modifier = Modifier) {
    val well = if (isSystemInDarkTheme()) Color(0xFF1A2E2B) else Color(0xFFF6F1E8)
    Canvas(modifier.size(36.dp)) {
        val s = size.minDimension / 32f
        fun box(x: Float, y: Float, w: Float, h: Float, r: Float, color: Color) {
            drawRoundRect(
                color,
                topLeft = Offset(x * s, y * s),
                size = Size(w * s, h * s),
                cornerRadius = CornerRadius(r * s, r * s),
            )
        }
        fun outline(x: Float, y: Float, w: Float, h: Float, r: Float, color: Color) {
            drawRoundRect(
                color,
                topLeft = Offset(x * s, y * s),
                size = Size(w * s, h * s),
                cornerRadius = CornerRadius(r * s, r * s),
                style = Stroke(width = 1.25f * s),
            )
        }
        box(0f, 0f, 32f, 32f, 8f, well)
        when (type) {
            ProductType.VAPE -> {
                box(12f, 11f, 8f, 16f, 3f, VapeBody)
                box(13.5f, 4f, 5f, 9f, 2f, VapeMouth)
                box(14f, 15f, 4f, 8f, 1.2f, VapeWindow)
            }
            ProductType.PATCH -> {
                box(6f, 6f, 20f, 20f, 5f, PatchFill)
                outline(6f, 6f, 20f, 20f, 5f, PatchStroke)
                val peel = Path().apply {
                    moveTo(15f * s, 6.7f * s)
                    lineTo(25.3f * s, 6.7f * s)
                    lineTo(25.3f * s, 17f * s)
                    close()
                }
                drawPath(peel, FilterTan)
                drawPath(
                    Path().apply {
                        moveTo(15f * s, 7.2f * s)
                        lineTo(24.8f * s, 17f * s)
                    },
                    Color(0xFF8C6848),
                    style = Stroke(width = 0.7f * s),
                )
            }
            ProductType.POUCH -> {
                box(5f, 9f, 22f, 14f, 4f, PouchFill)
                outline(5f, 9f, 22f, 14f, 4f, PouchInk)
                box(7f, 14f, 18f, 3.5f, 1f, PouchInk)
            }
            ProductType.CIGARETTE -> {
                box(6f, 13.5f, 13f, 5f, 1f, PaperWhite)
                outline(6f, 13.5f, 13f, 5f, 1f, Color(0xFFD6C7AE))
                box(19f, 13.5f, 7f, 5f, 1f, FilterTan)
            }
            ProductType.GUM -> {
                box(8f, 11f, 16f, 10f, 5f, Color.White)
                outline(8f, 11f, 16f, 10f, 5f, PouchInk)
            }
            ProductType.OTHER -> {
                box(8f, 8f, 16f, 16f, 4f, OtherFill)
                outline(8f, 8f, 16f, 16f, 4f, OtherStroke)
            }
        }
    }
}
