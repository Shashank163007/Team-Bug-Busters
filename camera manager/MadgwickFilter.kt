package com.hackathon.navigation.imu.filters

import kotlin.math.sqrt

/**
 * MadgwickFilter
 *
 * Industry-standard quaternion-based IMU fusion algorithm by Sebastian Madgwick.
 * Fuses Accelerometer + Gyroscope into a drift-free 3D orientation quaternion.
 *
 * Advantages over Complementary Filter:
 *  ✅ No gimbal lock (quaternion math)
 *  ✅ Handles all orientations including upside-down phone
 *  ✅ Single tuning parameter (beta)
 *  ✅ Computationally lightweight (no trigonometry in main loop)
 *
 * @param beta  Algorithm gain — controls gyro drift correction aggressiveness
 *              0.01 = very smooth (minimal correction)
 *              0.1  = balanced ← recommended default
 *              1.0  = aggressive correction (jittery but faster convergence)
 */
class MadgwickFilter(var beta: Float = 0.1f) {

    // ── Quaternion state [w, x, y, z] ─────────────────────────────────────────
    var q0 = 1.0f; var q1 = 0.0f; var q2 = 0.0f; var q3 = 0.0f

    /**
     * Update quaternion with new IMU readings.
     *
     * @param gx, gy, gz  Gyroscope  (rad/s)
     * @param ax, ay, az  Accelerometer (any unit — will be normalised)
     * @param dt          Delta time since last update (seconds)
     */
    fun update(
        gx: Float, gy: Float, gz: Float,
        ax: Float, ay: Float, az: Float,
        dt: Float
    ) {
        var localAx = ax; var localAy = ay; var localAz = az

        // ── Normalise accelerometer ───────────────────────────────────────────
        var norm = sqrt(localAx * localAx + localAy * localAy + localAz * localAz)
        if (norm == 0f) return   // Degenerate case — skip
        norm = 1f / norm
        localAx *= norm; localAy *= norm; localAz *= norm

        // ── Pre-compute repeated quaternion products ──────────────────────────
        val _2q0 = 2f * q0; val _2q1 = 2f * q1
        val _2q2 = 2f * q2; val _2q3 = 2f * q3
        val _4q0 = 4f * q0; val _4q1 = 4f * q1; val _4q2 = 4f * q2
        val _8q1 = 8f * q1; val _8q2 = 8f * q2
        val q0q0 = q0 * q0; val q1q1 = q1 * q1
        val q2q2 = q2 * q2; val q3q3 = q3 * q3

        // ── Gradient descent algorithm corrective step ────────────────────────
        var s0 = _4q0 * q2q2 + _2q2 * localAx + _4q0 * q1q1 - _2q1 * localAy
        var s1 = _4q1 * q3q3 - _2q3 * localAx + 4f * q0q0 * q1 - _2q0 * localAy - _4q1 + _8q1 * q1q1 + _8q1 * q2q2 + _4q1 * localAz
        var s2 = 4f * q0q0 * q2 + _2q0 * localAx + _4q2 * q3q3 - _2q3 * localAy - _4q2 + _8q2 * q1q1 + _8q2 * q2q2 + _4q2 * localAz
        var s3 = 4f * q1q1 * q3 - _2q1 * localAx + 4f * q2q2 * q3 - _2q2 * localAy

        // Normalise gradient
        var sNorm = sqrt(s0 * s0 + s1 * s1 + s2 * s2 + s3 * s3)
        if (sNorm == 0f) sNorm = 1f
        sNorm = 1f / sNorm
        s0 *= sNorm; s1 *= sNorm; s2 *= sNorm; s3 *= sNorm

        // ── Rate of change of quaternion from gyroscope ───────────────────────
        val qDot0 = 0.5f * (-q1 * gx - q2 * gy - q3 * gz) - beta * s0
        val qDot1 = 0.5f * ( q0 * gx + q2 * gz - q3 * gy) - beta * s1
        val qDot2 = 0.5f * ( q0 * gy - q1 * gz + q3 * gx) - beta * s2
        val qDot3 = 0.5f * ( q0 * gz + q1 * gy - q2 * gx) - beta * s3

        // ── Integrate to get new quaternion ───────────────────────────────────
        q0 += qDot0 * dt; q1 += qDot1 * dt
        q2 += qDot2 * dt; q3 += qDot3 * dt

        // ── Normalise quaternion ──────────────────────────────────────────────
        var qNorm = sqrt(q0 * q0 + q1 * q1 + q2 * q2 + q3 * q3)
        if (qNorm == 0f) qNorm = 1f
        qNorm = 1f / qNorm
        q0 *= qNorm; q1 *= qNorm; q2 *= qNorm; q3 *= qNorm
    }

    /**
     * Convert internal quaternion to Euler angles (degrees).
     * @return Triple(pitch, roll, yaw) in degrees
     */
    fun toEulerAngles(): Triple<Float, Float, Float> {
        // Pitch (rotation around X-axis)
        val sinPitch = 2f * (q0 * q1 + q2 * q3)
        val cosPitch = 1f - 2f * (q1 * q1 + q2 * q2)
        val pitch = Math.toDegrees(Math.atan2(sinPitch.toDouble(), cosPitch.toDouble())).toFloat()

        // Roll (rotation around Y-axis)
        val sinRoll = 2f * (q0 * q2 - q3 * q1)
        val roll = if (Math.abs(sinRoll) >= 1)
            Math.copySign(90.0, sinRoll.toDouble()).toFloat()
        else
            Math.toDegrees(Math.asin(sinRoll.toDouble())).toFloat()

        // Yaw (rotation around Z-axis)
        val sinYaw = 2f * (q0 * q3 + q1 * q2)
        val cosYaw = 1f - 2f * (q2 * q2 + q3 * q3)
        val yaw = Math.toDegrees(Math.atan2(sinYaw.toDouble(), cosYaw.toDouble())).toFloat()

        return Triple(pitch, roll, yaw)
    }

    fun reset() {
        q0 = 1f; q1 = 0f; q2 = 0f; q3 = 0f
    }
}
