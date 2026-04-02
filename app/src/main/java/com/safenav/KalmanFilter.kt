package com.safenav

import kotlin.math.pow

/**
 * 2D Kalman Filter for position tracking.
 * State vector: [x, y, vx, vy]
 *
 * Uses constant-acceleration motion model with IMU acceleration inputs.
 * Measurement model observes position [x, y] only.
 *
 * @param q Process noise covariance scalar (default 0.1)
 * @param r Measurement noise covariance scalar (default 4.0)
 * @param initialP Initial state covariance diagonal (default 100.0)
 */
class KalmanFilter(
    private val q: Float = 0.1f,
    private val r: Float = 4.0f,
    initialP: Float = 100.0f
) {
    // State vector: [x, y, vx, vy]
    private var x = FloatArray(4) { 0f }

    // 4x4 state covariance matrix (stored as flat array, row-major)
    private var P = FloatArray(16) { 0f }

    init {
        // Initialize P as diagonal matrix with initialP values
        P[0] = initialP   // P[0,0]
        P[5] = initialP   // P[1,1]
        P[10] = initialP  // P[2,2]
        P[15] = initialP  // P[3,3]
    }

    /**
     * Predict step: propagate state using constant-acceleration model.
     *
     * State transition:
     *   x' = x + vx*dt + 0.5*ax*dt^2
     *   y' = y + vy*dt + 0.5*ay*dt^2
     *   vx' = vx + ax*dt
     *   vy' = vy + ay*dt
     *
     * @param ax Acceleration in x (m/s^2) from IMU
     * @param ay Acceleration in y (m/s^2) from IMU
     * @param dt Time delta in seconds
     */
    fun predict(ax: Float, ay: Float, dt: Float) {
        if (dt <= 0f) return

        val dt2 = dt * dt

        // State prediction
        val newX = x[0] + x[2] * dt + 0.5f * ax * dt2
        val newY = x[1] + x[3] * dt + 0.5f * ay * dt2
        val newVx = x[2] + ax * dt
        val newVy = x[3] + ay * dt

        x[0] = newX
        x[1] = newY
        x[2] = newVx
        x[3] = newVy

        // State transition matrix F:
        // [1  0  dt 0 ]
        // [0  1  0  dt]
        // [0  0  1  0 ]
        // [0  0  0  1 ]

        // P' = F * P * F^T + Q
        // Compute F * P first, then (F*P) * F^T, then add Q

        val fp = FloatArray(16)
        // Row 0: F[0,:] = [1, 0, dt, 0]
        fp[0]  = P[0] + dt * P[8]
        fp[1]  = P[1] + dt * P[9]
        fp[2]  = P[2] + dt * P[10]
        fp[3]  = P[3] + dt * P[11]
        // Row 1: F[1,:] = [0, 1, 0, dt]
        fp[4]  = P[4] + dt * P[12]
        fp[5]  = P[5] + dt * P[13]
        fp[6]  = P[6] + dt * P[14]
        fp[7]  = P[7] + dt * P[15]
        // Row 2: F[2,:] = [0, 0, 1, 0]
        fp[8]  = P[8]
        fp[9]  = P[9]
        fp[10] = P[10]
        fp[11] = P[11]
        // Row 3: F[3,:] = [0, 0, 0, 1]
        fp[12] = P[12]
        fp[13] = P[13]
        fp[14] = P[14]
        fp[15] = P[15]

        // Now compute (F*P) * F^T
        // F^T columns: [1,0,0,0], [0,1,0,0], [dt,0,1,0], [0,dt,0,1]
        val newP = FloatArray(16)
        for (i in 0 until 4) {
            // Column 0 of F^T: [1, 0, 0, 0]
            newP[i * 4 + 0] = fp[i * 4 + 0] + fp[i * 4 + 2] * 0f // just fp[i*4+0]
            // Actually let's be explicit:
            // (F*P * F^T)[i,j] = sum_k fp[i,k] * F^T[k,j] = sum_k fp[i,k] * F[j,k]
        }

        // More straightforward approach:
        for (i in 0 until 4) {
            for (j in 0 until 4) {
                var sum = 0f
                for (k in 0 until 4) {
                    // F^T[k,j] = F[j,k]
                    val ftKJ = when {
                        j == k -> 1f
                        j == 0 && k == 2 -> dt
                        j == 1 && k == 3 -> dt
                        else -> 0f
                    }
                    sum += fp[i * 4 + k] * ftKJ
                }
                newP[i * 4 + j] = sum
            }
        }

        // Add process noise Q (diagonal)
        newP[0] += q
        newP[5] += q
        newP[10] += q
        newP[15] += q

        P = newP
    }

    /**
     * Update step: correct state using measured position.
     *
     * Measurement model H:
     *   z = H * x = [x, y]
     *   H = [[1,0,0,0],[0,1,0,0]]
     *
     * @param measuredX Measured x position in meters
     * @param measuredY Measured y position in meters
     */
    fun update(measuredX: Float, measuredY: Float) {
        // Innovation (measurement residual)
        val y0 = measuredX - x[0]
        val y1 = measuredY - x[1]

        // Innovation covariance S = H * P * H^T + R
        // Since H selects rows 0,1: S is 2x2
        val s00 = P[0] + r   // P[0,0] + R
        val s01 = P[1]       // P[0,1]
        val s10 = P[4]       // P[1,0]
        val s11 = P[5] + r   // P[1,1] + R

        // Inverse of 2x2 matrix S
        val det = s00 * s11 - s01 * s10
        if (det == 0f) return

        val invDet = 1f / det
        val si00 = s11 * invDet
        val si01 = -s01 * invDet
        val si10 = -s10 * invDet
        val si11 = s00 * invDet

        // Kalman gain K = P * H^T * S^-1 (4x2)
        // P * H^T: column 0 = P[:,0], column 1 = P[:,1]
        val k = FloatArray(8) // 4x2
        for (i in 0 until 4) {
            val ph0 = P[i * 4 + 0] // P[i,0]
            val ph1 = P[i * 4 + 1] // P[i,1]
            k[i * 2 + 0] = ph0 * si00 + ph1 * si10
            k[i * 2 + 1] = ph0 * si01 + ph1 * si11
        }

        // Update state: x = x + K * y
        for (i in 0 until 4) {
            x[i] += k[i * 2 + 0] * y0 + k[i * 2 + 1] * y1
        }

        // Update covariance: P = (I - K*H) * P
        // K*H is 4x4, where H = [[1,0,0,0],[0,1,0,0]]
        // (K*H)[i,j] = K[i,0]*H[0,j] + K[i,1]*H[1,j]
        // H[0,j] = if j==0 then 1 else 0
        // H[1,j] = if j==1 then 1 else 0
        // So (K*H)[i,j] = K[i,0] if j==0, K[i,1] if j==1, 0 otherwise
        val newP = FloatArray(16)
        for (i in 0 until 4) {
            for (j in 0 until 4) {
                val ikhIJ = when (j) {
                    0 -> if (i == j) 1f - k[i * 2 + 0] else -k[i * 2 + 0]
                    1 -> if (i == j) 1f - k[i * 2 + 1] else -k[i * 2 + 1]
                    else -> if (i == j) 1f else 0f
                }
                var sum = 0f
                for (m in 0 until 4) {
                    val ikhIM = when (m) {
                        0 -> if (i == m) 1f - k[i * 2 + 0] else -k[i * 2 + 0]
                        1 -> if (i == m) 1f - k[i * 2 + 1] else -k[i * 2 + 1]
                        else -> if (i == m) 1f else 0f
                    }
                    sum += ikhIM * P[m * 4 + j]
                }
                newP[i * 4 + j] = sum
            }
        }
        P = newP
    }

    /** Get current estimated X position */
    fun getX(): Float = x[0]

    /** Get current estimated Y position */
    fun getY(): Float = x[1]

    /** Get current estimated X velocity */
    fun getVx(): Float = x[2]

    /** Get current estimated Y velocity */
    fun getVy(): Float = x[3]

    /** Set state directly (used for initialization) */
    fun setState(px: Float, py: Float, pvx: Float = 0f, pvy: Float = 0f) {
        x[0] = px
        x[1] = py
        x[2] = pvx
        x[3] = pvy
    }

    companion object {
        /**
         * Convert BLE RSSI value to estimated distance in meters.
         * Uses the log-distance path loss model.
         *
         * @param rssi Received signal strength indicator (dBm)
         * @param txPower Calibrated TX power at 1 meter (dBm), default -65
         * @return Estimated distance in meters
         */
        fun rssiToDistance(rssi: Int, txPower: Int = -65): Float {
            return 10.0.pow((txPower - rssi) / 20.0).toFloat()
        }
    }
}
