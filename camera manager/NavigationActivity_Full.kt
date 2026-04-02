package com.hackathon.navigation

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.hackathon.navigation.imu.*
import com.hackathon.navigation.imu.ui.AntiGravityOverlayView

// ┌─────────────────────────────────────────────────────────────────────────┐
// │  NavigationActivity  — Full Integration Example                         │
// │                                                                         │
// │  Wires together:                                                        │
// │    AntiGravityEngine  → AntiGravityOverlayView (live visual debug)      │
// │    AntiGravityEngine  → ImuDataLogger          (CSV recording)          │
// │    AntiGravityEngine  → Your Obstacle / GPS modules                     │
// └─────────────────────────────────────────────────────────────────────────┘
class NavigationActivity : AppCompatActivity(), StabilizedOrientationListener {

    // In your real layout: overlay AntiGravityOverlayView on top of CameraX PreviewView
    // private lateinit var overlay: AntiGravityOverlayView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        checkPermissions()

        // ── Tune filters for your road conditions ─────────────────────────────
        AntiGravityEngine.tune(
            beta     = 0.1f,    // Madgwick: balanced fusion
            kQ       = 0.005,   // Kalman: low process noise (stable road)
            kR       = 0.1,     // Kalman: moderate measurement trust
            vibSmooth = 0.25f,  // EMA: moderate smoothing
            bump     = 2.5f,    // ROUGH threshold: 2.5 m/s²
            severe   = 6.0f     // SEVERE threshold: 6.0 m/s²
        )

        // ── Register listeners ─────────────────────────────────────────────────
        AntiGravityEngine.registerListener(this)           // This activity

        // Uncomment once you add the overlay to your layout:
        // AntiGravityEngine.registerListener(binding.imuOverlay)

        // ── Start CSV logging ─────────────────────────────────────────────────
        ImuDataLogger.start(this)
    }

    override fun onResume() {
        super.onResume()
        AntiGravityEngine.start(this)
    }

    override fun onPause() {
        super.onPause()
        AntiGravityEngine.stop()
    }

    override fun onDestroy() {
        super.onDestroy()
        AntiGravityEngine.unregisterListener(this)
        ImuDataLogger.stop()
        Log.i("Nav", "Log saved to: ${ImuDataLogger.getLogFilePath()}")
    }

    // ─────────────────────────────────────────────
    //  StabilizedOrientationListener Callbacks
    // ─────────────────────────────────────────────

    override fun onOrientationUpdate(orientation: StabilizedOrientation) {
        // ✅ Log every frame to CSV
        ImuDataLogger.log(orientation)

        // ✅ Feed to GPS positioning correction
        // GpsPositioningModule.applyOrientationCorrection(orientation)

        // ✅ Feed phone tilt to Obstacle detection
        // ObstacleModule.updatePhoneOrientation(orientation)

        // ✅ Use quaternion for 3D camera alignment in AR navigation
        // ArNavigationRenderer.updateDeviceQuaternion(
        //     orientation.quatW, orientation.quatX,
        //     orientation.quatY, orientation.quatZ
        // )
    }

    override fun onDriveQualityChanged(quality: DriveQuality, magnitude: Float) {
        Log.w("Nav", "Drive quality changed: $quality  (${magnitude} m/s²)")

        runOnUiThread {
            when (quality) {
                DriveQuality.ROUGH ->
                    Toast.makeText(this, "⚠️ Rough road detected", Toast.LENGTH_SHORT).show()
                DriveQuality.SEVERE_BUMP ->
                    Toast.makeText(this, "🚨 Severe bump! Reducing speed limit", Toast.LENGTH_SHORT).show()
                DriveQuality.SMOOTH -> { /* Normal driving */ }
            }

            // Adjust safe speed limits dynamically
            // CollisionModule.updateSpeedLimit(
            //     when (quality) {
            //         DriveQuality.SMOOTH      -> 60f  // km/h
            //         DriveQuality.ROUGH       -> 30f
            //         DriveQuality.SEVERE_BUMP -> 10f
            //     }
            // )
        }
    }

    override fun onEngineStats(stats: EngineStats) {
        Log.d("Nav", "IMU Stats → ${stats.avgUpdateRateHz} Hz  |  Bumps: ${stats.bumpCount}  |  Peak vib: ${stats.peakVibration}")
    }

    // ─────────────────────────────────────────────
    //  Permission Handling
    // ─────────────────────────────────────────────

    private fun checkPermissions() {
        val needed = arrayOf(
            Manifest.permission.CAMERA,
            Manifest.permission.WRITE_EXTERNAL_STORAGE
        ).filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (needed.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, needed.toTypedArray(), 1001)
        }
    }
}
