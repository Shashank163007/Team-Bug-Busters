package com.safenav

/**
 * Represents the state of a device (phone/vehicle) in the system.
 * Position (x, y) in meters, velocity (vx, vy) in m/s.
 */
data class PhoneState(
    val id: String,
    val x: Float,
    val y: Float,
    val vx: Float,
    val vy: Float,
    val timestamp: Long
)

/**
 * Warning severity levels for collision detection.
 * GREEN = safe, YELLOW = caution, RED = danger/imminent collision.
 */
enum class WarningLevel {
    GREEN, YELLOW, RED
}

/**
 * A collision warning between two phones/vehicles.
 * @param phoneA ID of the first device
 * @param phoneB ID of the second device
 * @param level Severity of the warning
 * @param distance Current distance in meters
 * @param ttc Time-to-collision in seconds (-1 if not approaching)
 */
data class Warning(
    val phoneA: String,
    val phoneB: String,
    val level: WarningLevel,
    val distance: Float,
    val ttc: Float
)

/**
 * Device operating mode.
 */
enum class DeviceMode {
    VEHICLE, ANCHOR
}
