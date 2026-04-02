package com.hackathon.navigation.imu

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import com.hackathon.navigation.imu.filters.KalmanFilter1D
import com.hackathon.navigation.imu.filters.MadgwickFilter
import kotlin.math.sqrt

// ─────────────────────────────────────────────
//  Data Models
// ─────────────────────────────────────────────

enum class DriveQuality { SMOOTH, ROUGH, SEVERE_BUMP }

data class StabilizedOrientation(
    val pitch: Float, val roll: Float, val yaw: Float,
    val quatW: Float, val quatX: Float, val quatY: Float, val quatZ: Float,
    val linearAccelX: Float, val linearAccelY: Float, val linearAccelZ: Float,
    val vibrationMagnitude: Float,
    val driveQuality: DriveQuality,
    val isStable: Boolean,
    val kalmanGainX: Float, val kalmanGainY: Float, val kalmanGainZ: Float,
    val timestamp: Long
)

data class EngineStats(
    val totalFrames: Long,
    val avgUpdateRateHz: Float,
    val peakVibration: Float,
    val bumpCount: Int
)

// ─────────────────────────────────────────────
//  Listener Interface
// ─────────────────────────────────────────────

interface StabilizedOrientationListener {
    fun onOrientationUpdate(orientation: StabilizedOrientation)
    fun onDriveQualityChanged(quality: DriveQuality, magnitude: Float) {}
    fun onEngineStats(stats: EngineStats) {}
}

// ─────────────────────────────────────────────
//  AntiGravityEngine — Enhanced Production Singleton
// ─────────────────────────────────────────────

/**
 * Full 3-stage pipeline:
 *
 *   Raw Accel ──► [Kalman Filter x3] ──► [Gravity Removal]
 *                                                │
 *   Raw Gyro  ──────────────────────────► [Madgwick Quaternion Fusion]
 *                                                │
 *                                         Euler (Pitch, Roll, Yaw)
 *                                                │
 *                                     [Vibration EMA Classifier]
 *                                                │
 *                                  StabilizedOrientation → Listeners
 */
object AntiGravityEngine : SensorEventListener {

    private const val TAG = "AntiGravityEngine"

    // ── Filter instances ─────────────────────────────────────────────────────
    private val madgwick = MadgwickFilter(beta = 0.1f)
    private val kalmanX  = KalmanFilter1D(0.01, 0.1)
    private val kalmanY  = KalmanFilter1D(0.01, 0.1)
    private val kalmanZ  = KalmanFilter1D(0.01, 0.1)

    // ── Tunable parameters ────────────────────────────────────────────────────
    var madgwickBeta: Float         = 0.1f
    var kalmanQ: Double             = 0.01
    var kalmanR: Double             = 0.1
    var vibrationSmooth: Float      = 0.3f
    var bumpThreshold: Float        = 2.5f
    var severeBumpThreshold: Float  = 6.0f
    var statsIntervalMs: Long       = 2000L

    // ── Internal state ────────────────────────────────────────────────────────
    private val rawAccel  = FloatArray(3)
    private val rawGyro   = FloatArray(3)
    private val gravity   = FloatArray(3)
    private val gravAlpha = 0.85f
    private var smoothedVibration = 0f
    private var lastGyroTimestamp = 0L
    private var lastDriveQuality  = DriveQuality.SMOOTH

    // ── Stats ─────────────────────────────────────────────────────────────────
    private var frameCount    = 0L
    private var bumpCount     = 0
    private var peakVib       = 0f
    private var lastFrameMs   = System.currentTimeMillis()
    private var lastStatsTime = System.currentTimeMillis()
    private var rollingRateHz = 0f

    // ── Hardware ──────────────────────────────────────────────────────────────
    private var sensorManager: SensorManager? = null
    private var sensorThread: HandlerThread?  = null
    private var sensorHandler: Handler?       = null

    // ── Listeners ─────────────────────────────────────────────────────────────
    private val listeners = mutableSetOf<StabilizedOrientationListener>()

    @Volatile var isRunning = false
        private set

    // ─────────────────────────────────────────
    //  Public API
    // ─────────────────────────────────────────

    fun registerListener(l: StabilizedOrientationListener)   { listeners += l }
    fun unregisterListener(l: StabilizedOrientationListener) { listeners -= l }

    /** Tune all parameters at runtime. Safe to call anytime. */
    fun tune(
        beta: Float      = madgwickBeta,
        kQ: Double       = kalmanQ,
        kR: Double       = kalmanR,
        vibSmooth: Float = vibrationSmooth,
        bump: Float      = bumpThreshold,
        severe: Float    = severeBumpThreshold
    ) {
        madgwickBeta = beta; kalmanQ = kQ; kalmanR = kR
        vibrationSmooth = vibSmooth; bumpThreshold = bump; severeBumpThreshold = severe
        madgwick.beta = beta
        kalmanX.tune(kQ, kR); kalmanY.tune(kQ, kR); kalmanZ.tune(kQ, kR)
        Log.i(TAG, "Tuned ► β=$beta  Q=$kQ  R=$kR  bump=$bump  severe=$severe")
    }

    /** Start sensor collection on a dedicated background thread. */
    fun start(context: Context) {
        if (isRunning) { Log.w(TAG, "Already running."); return }

        sensorThread = HandlerThread("AntiGravitySensorThread").also { it.start() }
        sensorHandler = Handler(sensorThread!!.looper)
        sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager

        sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let {
            sensorManager?.registerListener(this, it, SensorManager.SENSOR_DELAY_FASTEST, sensorHandler)
            Log.i(TAG, "Accelerometer registered.")
        } ?: Log.e(TAG, "No accelerometer found!")

        sensorManager?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)?.let {
            sensorManager?.registerListener(this, it, SensorManager.SENSOR_DELAY_FASTEST, sensorHandler)
            Log.i(TAG, "Gyroscope registered.")
        } ?: Log.w(TAG, "No gyroscope — accel-only mode.")

        isRunning = true
        Log.i(TAG, "AntiGravityEngine STARTED.")
    }

    /** Stop sensor collection and release resources. */
    fun stop() {
        sensorManager?.unregisterListener(this)
        sensorThread?.quitSafely()
        sensorThread = null; sensorHandler = null
        isRunning = false; lastGyroTimestamp = 0L
        Log.i(TAG, "AntiGravityEngine STOPPED.")
    }

    /** Reset all filter states back to zero. */
    fun resetFilters() {
        madgwick.reset()
        kalmanX.reset(); kalmanY.reset(); kalmanZ.reset()
        gravity.fill(0f); smoothedVibration = 0f
        frameCount = 0L; bumpCount = 0; peakVib = 0f
        Log.i(TAG, "All filters reset.")
    }

    // ─────────────────────────────────────────
    //  SensorEventListener
    // ─────────────────────────────────────────

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    override fun onSensorChanged(event: SensorEvent) {
        when (event.sensor.type) {
            Sensor.TYPE_ACCELEROMETER -> processAccelerometer(event)
            Sensor.TYPE_GYROSCOPE     -> processGyroscope(event)
        }
    }

    // ─────────────────────────────────────────
    //  Accelerometer Pipeline
    // ─────────────────────────────────────────

    private fun processAccelerometer(event: SensorEvent) {
        // Stage 1 — Kalman per-axis noise reduction
        val kx = kalmanX.update(event.values[0].toDouble()).toFloat()
        val ky = kalmanY.update(event.values[1].toDouble()).toFloat()
        val kz = kalmanZ.update(event.values[2].toDouble()).toFloat()
        rawAccel[0] = kx; rawAccel[1] = ky; rawAccel[2] = kz

        // Stage 2 — Gravity extraction (slow low-pass)
        gravity[0] = gravAlpha * gravity[0] + (1 - gravAlpha) * kx
        gravity[1] = gravAlpha * gravity[1] + (1 - gravAlpha) * ky
        gravity[2] = gravAlpha * gravity[2] + (1 - gravAlpha) * kz

        // Stage 3 — Linear acceleration (gravity-cancelled)
        val linX = kx - gravity[0]
        val linY = ky - gravity[1]
        val linZ = kz - gravity[2]

        // Stage 4 — Vibration EMA
        val rawVib = sqrt(linX * linX + linY * linY + linZ * linZ)
        smoothedVibration = vibrationSmooth * rawVib + (1 - vibrationSmooth) * smoothedVibration
        if (rawVib > peakVib) peakVib = rawVib

        // Stage 5 — Drive quality classification
        val quality = when {
            smoothedVibration >= severeBumpThreshold -> DriveQuality.SEVERE_BUMP
            smoothedVibration >= bumpThreshold       -> DriveQuality.ROUGH
            else                                     -> DriveQuality.SMOOTH
        }
        if (quality != lastDriveQuality) {
            lastDriveQuality = quality
            if (quality != DriveQuality.SMOOTH) bumpCount++
            listeners.forEach { it.onDriveQualityChanged(quality, smoothedVibration) }
        }

        // Stage 6 — Madgwick quaternion fusion
        val dt = if (lastGyroTimestamp == 0L) 0.01f
                 else ((event.timestamp - lastGyroTimestamp) * 1e-9f).coerceIn(0.001f, 0.1f)
        madgwick.update(rawGyro[0], rawGyro[1], rawGyro[2], kx, ky, kz, dt)

        // Stage 7 — Euler angles from quaternion
        val (pitch, roll, yaw) = madgwick.toEulerAngles()

        // Stage 8 — Emit stabilized orientation
        frameCount++
        updateRollingRate()

        listeners.forEach {
            it.onOrientationUpdate(StabilizedOrientation(
                pitch = pitch, roll = roll, yaw = yaw,
                quatW = madgwick.q0, quatX = madgwick.q1,
                quatY = madgwick.q2, quatZ = madgwick.q3,
                linearAccelX = linX, linearAccelY = linY, linearAccelZ = linZ,
                vibrationMagnitude = smoothedVibration,
                driveQuality = quality,
                isStable = quality == DriveQuality.SMOOTH,
                kalmanGainX = kalmanX.currentGain,
                kalmanGainY = kalmanY.currentGain,
                kalmanGainZ = kalmanZ.currentGain,
                timestamp = event.timestamp
            ))
        }

        // Stage 9 — Periodic stats
        val now = System.currentTimeMillis()
        if (now - lastStatsTime >= statsIntervalMs) {
            lastStatsTime = now
            listeners.forEach { it.onEngineStats(EngineStats(frameCount, rollingRateHz, peakVib, bumpCount)) }
            peakVib = 0f
        }
    }

    private fun processGyroscope(event: SensorEvent) {
        rawGyro[0] = event.values[0]
        rawGyro[1] = event.values[1]
        rawGyro[2] = event.values[2]
        lastGyroTimestamp = event.timestamp
    }

    private fun updateRollingRate() {
        val now = System.currentTimeMillis()
        val inst = 1000f / (now - lastFrameMs).coerceAtLeast(1L)
        rollingRateHz = 0.95f * rollingRateHz + 0.05f * inst
        lastFrameMs = now
    }
}
