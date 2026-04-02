package com.hackathon.navigation.imu.ui

import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.View
import com.hackathon.navigation.imu.DriveQuality
import com.hackathon.navigation.imu.EngineStats
import com.hackathon.navigation.imu.StabilizedOrientation
import com.hackathon.navigation.imu.StabilizedOrientationListener
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * AntiGravityOverlayView
 *
 * A custom Android View that renders a real-time IMU debug dashboard.
 * Drop this into your layout XML on top of the CameraX PreviewView.
 *
 * Displays:
 *  • Pitch / Roll / Yaw values
 *  • Artificial horizon (attitude indicator)
 *  • Vibration magnitude bar
 *  • Drive quality badge (SMOOTH / ROUGH / SEVERE)
 *  • Kalman gain gauges
 *  • Update rate (Hz) and frame counter
 *
 * Usage in XML:
 *  <com.hackathon.navigation.imu.ui.AntiGravityOverlayView
 *      android:id="@+id/imuOverlay"
 *      android:layout_width="match_parent"
 *      android:layout_height="match_parent" />
 *
 * Usage in code:
 *  AntiGravityEngine.registerListener(binding.imuOverlay)
 */
class AntiGravityOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs), StabilizedOrientationListener {

    // ── Latest data ───────────────────────────────────────────────────────────
    @Volatile private var lastOrientation: StabilizedOrientation? = null
    @Volatile private var lastStats: EngineStats? = null

    // ── Paints ────────────────────────────────────────────────────────────────
    private val bgPaint = Paint().apply {
        color = Color.argb(160, 0, 0, 0)
        style = Paint.Style.FILL
    }

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 32f
        typeface = Typeface.MONOSPACE
    }

    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(200, 180, 180, 180)
        textSize = 24f
        typeface = Typeface.MONOSPACE
    }

    private val horizonSkyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(180, 30, 100, 200)
        style = Paint.Style.FILL
    }

    private val horizonGroundPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(180, 120, 80, 30)
        style = Paint.Style.FILL
    }

    private val horizonLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        strokeWidth = 4f
        style = Paint.Style.STROKE
    }

    private val reticlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(255, 0, 255, 0)
        strokeWidth = 3f
        style = Paint.Style.STROKE
    }

    private val vibBarBgPaint = Paint().apply {
        color = Color.argb(120, 50, 50, 50)
        style = Paint.Style.FILL
    }

    private val vibBarFgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val clipPath = Path()

    // ─────────────────────────────────────────
    //  Listener callbacks → post to UI thread
    // ─────────────────────────────────────────

    override fun onOrientationUpdate(orientation: StabilizedOrientation) {
        lastOrientation = orientation
        postInvalidate()
    }

    override fun onEngineStats(stats: EngineStats) {
        lastStats = stats
    }

    override fun onDriveQualityChanged(quality: DriveQuality, magnitude: Float) {
        postInvalidate()
    }

    // ─────────────────────────────────────────
    //  Drawing
    // ─────────────────────────────────────────

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val o = lastOrientation ?: return

        val w = width.toFloat()
        val h = height.toFloat()

        // ── Artificial Horizon ────────────────────────────────────────────────
        drawArtificialHorizon(canvas, o, w, h)

        // ── Info Panel (top-left) ─────────────────────────────────────────────
        drawInfoPanel(canvas, o, w, h)

        // ── Vibration Bar (bottom) ────────────────────────────────────────────
        drawVibrationBar(canvas, o, w, h)

        // ── Drive Quality Badge ───────────────────────────────────────────────
        drawDriveQualityBadge(canvas, o, w, h)

        // ── Stats (bottom-left) ───────────────────────────────────────────────
        lastStats?.let { drawStats(canvas, it, w, h) }
    }

    private fun drawArtificialHorizon(canvas: Canvas, o: StabilizedOrientation, w: Float, h: Float) {
        val cx = w / 2f
        val cy = h / 2f
        val radius = min(w, h) * 0.20f

        // Clip to circle
        clipPath.reset()
        clipPath.addCircle(cx, cy, radius, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(clipPath)

        // Pitch offset (pixels per degree)
        val pitchOffset = o.pitch * (radius / 45f)
        val rollRad = Math.toRadians(o.roll.toDouble()).toFloat()

        // Rotate canvas by roll
        canvas.rotate(-o.roll, cx, cy)

        // Sky
        canvas.drawRect(cx - radius, cy - radius * 2 + pitchOffset,
                        cx + radius, cy + pitchOffset, horizonSkyPaint)
        // Ground
        canvas.drawRect(cx - radius, cy + pitchOffset,
                        cx + radius, cy + radius * 2 + pitchOffset, horizonGroundPaint)
        // Horizon line
        canvas.drawLine(cx - radius, cy + pitchOffset, cx + radius, cy + pitchOffset, horizonLinePaint)

        canvas.restore()

        // Circle border
        canvas.drawCircle(cx, cy, radius, reticlePaint)

        // Fixed reticle
        val rl = 30f
        canvas.drawLine(cx - radius * 0.5f, cy, cx - rl, cy, reticlePaint)
        canvas.drawLine(cx + rl, cy, cx + radius * 0.5f, cy, reticlePaint)
        canvas.drawCircle(cx, cy, 6f, reticlePaint)
    }

    private fun drawInfoPanel(canvas: Canvas, o: StabilizedOrientation, w: Float, h: Float) {
        val panelW = 320f; val panelH = 200f
        val px = 20f; val py = 20f

        canvas.drawRoundRect(px, py, px + panelW, py + panelH, 16f, 16f, bgPaint)

        val lines = listOf(
            "PITCH" to "${"%.1f".format(o.pitch)}°",
            "ROLL " to "${"%.1f".format(o.roll)}°",
            "YAW  " to "${"%.1f".format(o.yaw)}°",
            "LIN X" to "${"%.2f".format(o.linearAccelX)} m/s²",
            "LIN Y" to "${"%.2f".format(o.linearAccelY)} m/s²",
        )

        lines.forEachIndexed { i, (label, value) ->
            val yy = py + 38f + i * 34f
            canvas.drawText(label, px + 14f, yy, labelPaint)
            canvas.drawText(value, px + 130f, yy, textPaint)
        }
    }

    private fun drawVibrationBar(canvas: Canvas, o: StabilizedOrientation, w: Float, h: Float) {
        val barX = 20f; val barY = h - 80f
        val barW = w - 40f; val barH = 30f

        canvas.drawRoundRect(barX, barY, barX + barW, barY + barH, 8f, 8f, vibBarBgPaint)

        val maxVib = 10f
        val fillRatio = (o.vibrationMagnitude / maxVib).coerceIn(0f, 1f)

        vibBarFgPaint.color = when (o.driveQuality) {
            DriveQuality.SMOOTH      -> Color.argb(220, 50, 200, 80)
            DriveQuality.ROUGH       -> Color.argb(220, 255, 180, 0)
            DriveQuality.SEVERE_BUMP -> Color.argb(220, 220, 50, 50)
        }

        if (fillRatio > 0f) {
            canvas.drawRoundRect(
                barX, barY, barX + barW * fillRatio, barY + barH, 8f, 8f, vibBarFgPaint
            )
        }

        labelPaint.textSize = 22f
        canvas.drawText(
            "VIB  ${"%.2f".format(o.vibrationMagnitude)} m/s²",
            barX + 10f, barY + barH - 7f, labelPaint
        )
        labelPaint.textSize = 24f
    }

    private fun drawDriveQualityBadge(canvas: Canvas, o: StabilizedOrientation, w: Float, h: Float) {
        val label = o.driveQuality.name
        textPaint.textSize = 28f
        val tw = textPaint.measureText(label)
        val bx = w - tw - 50f; val by = 20f
        val bw = tw + 30f; val bh = 50f

        badgePaint.color = when (o.driveQuality) {
            DriveQuality.SMOOTH      -> Color.argb(200, 30, 150, 60)
            DriveQuality.ROUGH       -> Color.argb(200, 200, 130, 0)
            DriveQuality.SEVERE_BUMP -> Color.argb(220, 180, 30, 30)
        }
        canvas.drawRoundRect(bx, by, bx + bw, by + bh, 12f, 12f, badgePaint)
        canvas.drawText(label, bx + 15f, by + 34f, textPaint)
        textPaint.textSize = 32f
    }

    private fun drawStats(canvas: Canvas, s: EngineStats, w: Float, h: Float) {
        val lines = listOf(
            "FPS   ${"%.0f".format(s.avgUpdateRateHz)} Hz",
            "BUMP  ${s.bumpCount}",
            "FRAME ${s.totalFrames}"
        )
        val py = h - 160f
        canvas.drawRoundRect(20f, py, 240f, py + 100f, 12f, 12f, bgPaint)
        lines.forEachIndexed { i, line ->
            canvas.drawText(line, 32f, py + 28f + i * 32f, labelPaint)
        }
    }
}
