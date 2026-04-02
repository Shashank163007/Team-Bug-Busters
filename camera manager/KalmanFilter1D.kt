package com.hackathon.navigation.imu.filters

/**
 * KalmanFilter1D
 *
 * A lightweight scalar Kalman filter for smoothing a single sensor axis.
 * Applied independently to each IMU axis (X, Y, Z) for optimal noise rejection.
 *
 * Tuning:
 *  @param processNoise     (Q) How much we trust the sensor model   — higher = faster response, more noise
 *  @param measurementNoise (R) How noisy the raw sensor is          — higher = smoother but more lag
 *  @param estimateError    (P) Initial uncertainty                  — typically set equal to R
 */
class KalmanFilter1D(
    private var processNoise: Double = 0.01,       // Q
    private var measurementNoise: Double = 0.1,    // R
    private var estimateError: Double = 0.1        // P
) {
    private var estimate: Double = 0.0             // x̂ — current best estimate
    private var kalmanGain: Double = 0.0           // K

    /**
     * Feed a new raw measurement and get the filtered value.
     * Call this every time a new sensor reading arrives.
     */
    fun update(measurement: Double): Double {
        // ── Prediction step ───────────────────────────────────────────────────
        // Increase uncertainty by process noise (model drift)
        estimateError += processNoise

        // ── Update step ───────────────────────────────────────────────────────
        // Kalman Gain: how much do we trust the new measurement vs our estimate?
        kalmanGain = estimateError / (estimateError + measurementNoise)

        // Blend estimate with new measurement weighted by Kalman Gain
        estimate = estimate + kalmanGain * (measurement - estimate)

        // Reduce uncertainty after incorporating measurement
        estimateError = (1.0 - kalmanGain) * estimateError

        return estimate
    }

    fun reset(initialValue: Double = 0.0) {
        estimate = initialValue
        estimateError = measurementNoise
        kalmanGain = 0.0
    }

    fun tune(q: Double? = null, r: Double? = null) {
        q?.let { processNoise = it }
        r?.let { measurementNoise = it }
    }

    val currentEstimate get() = estimate.toFloat()
    val currentGain get() = kalmanGain.toFloat()
}
