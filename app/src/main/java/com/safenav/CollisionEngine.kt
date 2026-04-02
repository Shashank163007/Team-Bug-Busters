package com.safenav

import kotlin.math.sqrt

/**
 * Collision detection engine.
 * Evaluates pairwise distances and time-to-collision (TTC) for all phones.
 *
 * Warning thresholds:
 * - RED:    distance < 1.5m OR (TTC > 0 && TTC < 3s)
 * - YELLOW: distance < 3.0m OR (TTC > 0 && TTC < 8s)
 * - GREEN:  otherwise
 */
object CollisionEngine {

    /**
     * Check all pairwise collisions between phones.
     *
     * For each pair:
     * 1. Compute Euclidean distance.
     * 2. Compute approach speed as dot product of relative velocity
     *    onto the unit vector pointing from A to B.
     * 3. Compute TTC = distance / approach_speed (if approaching), else -1.
     * 4. Assign warning level based on thresholds.
     *
     * @param phones List of all known phone states
     * @return List of warnings for all pairs (including GREEN)
     */
    fun checkCollisions(phones: List<PhoneState>): List<Warning> {
        val warnings = mutableListOf<Warning>()

        for (i in phones.indices) {
            for (j in i + 1 until phones.size) {
                val a = phones[i]
                val b = phones[j]

                // Relative position: B - A
                val dx = b.x - a.x
                val dy = b.y - a.y
                val distance = sqrt(dx * dx + dy * dy)

                // Relative velocity: B's velocity - A's velocity
                val dvx = b.vx - a.vx
                val dvy = b.vy - a.vy

                // Time to collision
                val ttc: Float = if (distance > 0.001f) {
                    // Unit vector from A to B
                    val ux = dx / distance
                    val uy = dy / distance

                    // Approach speed = dot product of relative velocity onto unit vector
                    // Negative value means approaching (relative velocity is toward A)
                    val approachSpeed = -(dvx * ux + dvy * uy)

                    if (approachSpeed > 0.001f) {
                        // They are approaching each other
                        distance / approachSpeed
                    } else {
                        -1f // Not approaching
                    }
                } else {
                    0f // Already at same position
                }

                // Determine warning level
                val level = when {
                    distance < 1.5f -> WarningLevel.RED
                    ttc in 0f..3f -> WarningLevel.RED
                    distance < 3.0f -> WarningLevel.YELLOW
                    ttc in 0f..8f -> WarningLevel.YELLOW
                    else -> WarningLevel.GREEN
                }

                warnings.add(
                    Warning(
                        phoneA = a.id,
                        phoneB = b.id,
                        level = level,
                        distance = distance,
                        ttc = ttc
                    )
                )
            }
        }

        return warnings
    }
}
