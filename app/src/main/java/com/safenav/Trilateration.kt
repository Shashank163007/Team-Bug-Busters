package com.safenav

/**
 * Trilateration engine for estimating 2D position from multiple distance measurements.
 * Uses a least-squares approach to solve for position given 3+ anchor points.
 */
object Trilateration {

    /**
     * Estimate the 2D position from a list of anchor positions and distances.
     *
     * Uses the linearized least-squares method:
     * Given circles (xi, yi, di), subtract the last equation from all others
     * to produce a linear system Ax = b, then solve via (A^T A)^-1 A^T b.
     *
     * @param anchors List of Triple(x, y, distance) for each anchor
     * @return Pair(estimatedX, estimatedY) or null if fewer than 3 anchors or solve fails
     */
    fun trilaterate(anchors: List<Triple<Float, Float, Float>>): Pair<Float, Float>? {
        if (anchors.size < 3) return null

        // Validate distances (must be positive and finite)
        for (a in anchors) {
            if (a.third <= 0f || a.third.isNaN() || a.third.isInfinite()) return null
        }

        val n = anchors.size
        // Use the last anchor as reference to linearize
        val refX = anchors[n - 1].first
        val refY = anchors[n - 1].second
        val refD = anchors[n - 1].third

        val rows = n - 1
        // Build matrix A (rows x 2) and vector b (rows)
        val a = Array(rows) { FloatArray(2) }
        val b = FloatArray(rows)

        for (i in 0 until rows) {
            val xi = anchors[i].first
            val yi = anchors[i].second
            val di = anchors[i].third

            // 2*(xi - xn)*x + 2*(yi - yn)*y = (di^2 - dn^2) - (xi^2 - xn^2) - (yi^2 - yn^2)
            // Rearranged from: xi^2 - 2*xi*x + x^2 + yi^2 - 2*yi*y + y^2 = di^2
            a[i][0] = 2f * (xi - refX)
            a[i][1] = 2f * (yi - refY)
            b[i] = (di * di - refD * refD) -
                    (xi * xi - refX * refX) -
                    (yi * yi - refY * refY)
        }

        // Solve using normal equations: (A^T * A) * x = A^T * b
        // A^T * A is 2x2
        val ata = Array(2) { FloatArray(2) }
        val atb = FloatArray(2)

        for (i in 0 until rows) {
            ata[0][0] += a[i][0] * a[i][0]
            ata[0][1] += a[i][0] * a[i][1]
            ata[1][0] += a[i][1] * a[i][0]
            ata[1][1] += a[i][1] * a[i][1]
            atb[0] += a[i][0] * b[i]
            atb[1] += a[i][1] * b[i]
        }

        // Solve 2x2 system using Cramer's rule
        val det = ata[0][0] * ata[1][1] - ata[0][1] * ata[1][0]
        if (det == 0f || det.isNaN() || det.isInfinite()) return null

        val invDet = 1f / det
        val resultX = (ata[1][1] * atb[0] - ata[0][1] * atb[1]) * invDet
        val resultY = (ata[0][0] * atb[1] - ata[1][0] * atb[0]) * invDet

        // Sanity check: result should be finite
        if (resultX.isNaN() || resultX.isInfinite() || resultY.isNaN() || resultY.isInfinite()) {
            return null
        }

        return Pair(resultX, resultY)
    }
}
