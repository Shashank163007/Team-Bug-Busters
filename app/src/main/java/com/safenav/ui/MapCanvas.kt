package com.safenav.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.safenav.PhoneState
import com.safenav.Warning
import com.safenav.WarningLevel

private val colorGreen = Color(0xFF4CAF50)
private val colorYellow = Color(0xFFFFC107)
private val colorRed = Color(0xFFF44336)
private val colorAnchor = Color(0xFF2196F3)
private val colorGrid = Color(0xFF333333)
private val colorBg = Color(0xFF1A1A2E)

@Composable
fun NavMap(
    phones: List<PhoneState>,
    warnings: List<Warning>,
    mode: String,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val scalePx = with(density) { 50.dp.toPx() } // 50dp = 1 meter

    // Pulse animation for RED warnings
    val infiniteTransition = rememberInfiniteTransition(label = "pulse")
    val pulseAlpha by infiniteTransition.animateFloat(
        initialValue = 0.3f, targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(500, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ), label = "pulseAlpha"
    )
    val pulseRadius by infiniteTransition.animateFloat(
        initialValue = 1f, targetValue = 1.8f,
        animationSpec = infiniteRepeatable(
            animation = tween(500, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ), label = "pulseRadius"
    )

    // Determine worst warning per phone
    val worstWarning = mutableMapOf<String, WarningLevel>()
    for (w in warnings) {
        val current = worstWarning[w.phoneA] ?: WarningLevel.GREEN
        if (w.level.ordinal > current.ordinal) worstWarning[w.phoneA] = w.level
        val currentB = worstWarning[w.phoneB] ?: WarningLevel.GREEN
        if (w.level.ordinal > currentB.ordinal) worstWarning[w.phoneB] = w.level
    }

    // Highest warning & nearest distance
    val highestWarning = warnings.maxByOrNull { it.level.ordinal }?.level ?: WarningLevel.GREEN
    val nearestWarning = warnings.filter { it.level != WarningLevel.GREEN }
        .minByOrNull { it.distance }

    Column(modifier = modifier.fillMaxSize().background(colorBg)) {
        // Top warning banner
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    when (highestWarning) {
                        WarningLevel.RED -> colorRed
                        WarningLevel.YELLOW -> colorYellow
                        WarningLevel.GREEN -> colorGreen
                    }
                )
                .padding(12.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = when (highestWarning) {
                    WarningLevel.RED -> "⚠ COLLISION WARNING"
                    WarningLevel.YELLOW -> "⚡ CAUTION — NEARBY VEHICLE"
                    WarningLevel.GREEN -> "✓ ALL CLEAR"
                },
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp
            )
        }

        // Canvas map
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(8.dp)
        ) {
            val cx = size.width / 2
            val cy = size.height / 2

            // Draw grid
            drawGrid(cx, cy, scalePx)

            // Draw warning lines between pairs
            for (w in warnings) {
                if (w.level == WarningLevel.GREEN) continue
                val phoneA = phones.find { it.id == w.phoneA } ?: continue
                val phoneB = phones.find { it.id == w.phoneB } ?: continue
                val startOff = Offset(cx + phoneA.x * scalePx, cy - phoneA.y * scalePx)
                val endOff = Offset(cx + phoneB.x * scalePx, cy - phoneB.y * scalePx)
                val lineColor = if (w.level == WarningLevel.RED) colorRed else colorYellow
                drawLine(
                    color = lineColor.copy(alpha = 0.6f),
                    start = startOff, end = endOff,
                    strokeWidth = 3f
                )
                // Distance label at midpoint
                val mid = Offset((startOff.x + endOff.x) / 2, (startOff.y + endOff.y) / 2)
                val distText = "%.1fm".format(w.distance)
                drawContext.canvas.nativeCanvas.apply {
                    val paint = android.graphics.Paint().apply {
                        color = android.graphics.Color.WHITE
                        textSize = 28f
                        textAlign = android.graphics.Paint.Align.CENTER
                        isAntiAlias = true
                    }
                    drawText(distText, mid.x, mid.y - 10f, paint)
                }
            }

            // Draw phones
            for (phone in phones) {
                val px = cx + phone.x * scalePx
                val py = cy - phone.y * scalePx
                val isAnchor = phone.id.startsWith("ANCHOR")
                val warning = worstWarning[phone.id] ?: WarningLevel.GREEN
                val baseColor = when {
                    isAnchor -> colorAnchor
                    warning == WarningLevel.RED -> colorRed
                    warning == WarningLevel.YELLOW -> colorYellow
                    else -> colorGreen
                }

                if (isAnchor) {
                    drawAnchorTriangle(Offset(px, py), 20f, baseColor)
                } else {
                    // Pulse effect for RED
                    if (warning == WarningLevel.RED) {
                        drawCircle(
                            color = colorRed.copy(alpha = pulseAlpha * 0.3f),
                            radius = 20f * pulseRadius,
                            center = Offset(px, py)
                        )
                    }
                    drawCircle(color = baseColor, radius = 16f, center = Offset(px, py))
                    drawCircle(
                        color = Color.White, radius = 16f,
                        center = Offset(px, py), style = Stroke(width = 2f)
                    )
                }

                // ID label
                drawContext.canvas.nativeCanvas.apply {
                    val paint = android.graphics.Paint().apply {
                        color = android.graphics.Color.WHITE
                        textSize = 24f
                        textAlign = android.graphics.Paint.Align.CENTER
                        isAntiAlias = true
                    }
                    val label = phone.id.replace("ANCHOR_", "⚓")
                    drawText(label, px, py - 24f, paint)
                }
            }
        }

        // Bottom info bar
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF16213E))
                .padding(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = if (nearestWarning != null)
                        "Nearest: %.1fm".format(nearestWarning.distance)
                    else "No nearby vehicles",
                    color = Color.White, fontSize = 14.sp
                )
                Text(
                    text = if (nearestWarning != null && nearestWarning.ttc > 0)
                        "TTC: %.1fs".format(nearestWarning.ttc)
                    else "—",
                    color = Color.White, fontSize = 14.sp
                )
                Text(
                    text = "Mode: $mode",
                    color = Color(0xFF888888), fontSize = 12.sp
                )
            }
        }
    }
}

private fun DrawScope.drawGrid(cx: Float, cy: Float, scale: Float) {
    val gridRange = 10 // meters
    for (i in -gridRange..gridRange) {
        val offset = i * scale
        // Vertical lines
        drawLine(colorGrid, Offset(cx + offset, 0f), Offset(cx + offset, size.height), 0.5f)
        // Horizontal lines
        drawLine(colorGrid, Offset(0f, cy + offset), Offset(size.width, cy + offset), 0.5f)
    }
    // Axis lines
    drawLine(Color(0xFF555555), Offset(cx, 0f), Offset(cx, size.height), 1.5f)
    drawLine(Color(0xFF555555), Offset(0f, cy), Offset(size.width, cy), 1.5f)
}

private fun DrawScope.drawAnchorTriangle(center: Offset, sizeVal: Float, color: Color) {
    val path = Path().apply {
        moveTo(center.x, center.y - sizeVal)
        lineTo(center.x - sizeVal * 0.866f, center.y + sizeVal * 0.5f)
        lineTo(center.x + sizeVal * 0.866f, center.y + sizeVal * 0.5f)
        close()
    }
    drawPath(path, color)
    drawPath(path, Color.White, style = Stroke(width = 2f))
}
