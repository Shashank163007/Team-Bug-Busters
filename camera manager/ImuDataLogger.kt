package com.hackathon.navigation.imu

import android.content.Context
import android.os.Environment
import android.util.Log
import java.io.BufferedWriter
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean

/**
 * ImuDataLogger
 *
 * Logs [StabilizedOrientation] frames to a CSV file for offline analysis.
 * Writing happens on a dedicated background thread — zero UI impact.
 *
 * Output: /Downloads/imu_log_<timestamp>.csv
 *
 * Usage:
 *   ImuDataLogger.start(context)
 *   ImuDataLogger.log(orientation)  // call from onOrientationUpdate()
 *   ImuDataLogger.stop()            // flushes and closes file
 */
object ImuDataLogger {

    private const val TAG       = "ImuDataLogger"
    private const val QUEUE_CAP = 2000       // Max buffered frames before dropping

    private val isRunning   = AtomicBoolean(false)
    private val logQueue    = LinkedBlockingQueue<StabilizedOrientation>(QUEUE_CAP)
    private var writerThread: Thread? = null
    private var csvWriter: BufferedWriter? = null
    private var logFile: File? = null
    private var frameCount = 0L

    // ─────────────────────────────────────────
    //  Public API
    // ─────────────────────────────────────────

    fun start(context: Context) {
        if (isRunning.get()) { Log.w(TAG, "Logger already running."); return }

        logFile = createLogFile(context)
        csvWriter = BufferedWriter(FileWriter(logFile, true))

        // Write CSV header
        csvWriter?.write(
            "frame,timestamp_ns,pitch_deg,roll_deg,yaw_deg," +
            "quat_w,quat_x,quat_y,quat_z," +
            "lin_accel_x,lin_accel_y,lin_accel_z," +
            "vibration_magnitude,drive_quality,is_stable," +
            "kalman_gain_x,kalman_gain_y,kalman_gain_z\n"
        )
        csvWriter?.flush()

        isRunning.set(true)

        writerThread = Thread {
            while (isRunning.get() || logQueue.isNotEmpty()) {
                val entry = logQueue.poll() ?: run {
                    Thread.sleep(5)
                    return@run null
                } ?: continue
                writeEntry(entry)
            }
            csvWriter?.flush()
            csvWriter?.close()
            Log.i(TAG, "Logger closed. File: ${logFile?.absolutePath}")
        }.also { it.name = "ImuLoggerThread"; it.start() }

        Log.i(TAG, "ImuDataLogger started. Logging to: ${logFile?.absolutePath}")
    }

    fun log(orientation: StabilizedOrientation) {
        if (!isRunning.get()) return
        if (!logQueue.offer(orientation)) {
            Log.w(TAG, "Log queue full — frame dropped.")
        }
    }

    fun stop() {
        isRunning.set(false)
        writerThread?.join(3000)
        writerThread = null
        Log.i(TAG, "ImuDataLogger stopped. Total frames logged: $frameCount")
    }

    fun getLogFilePath(): String? = logFile?.absolutePath

    // ─────────────────────────────────────────
    //  Internal
    // ─────────────────────────────────────────

    private fun writeEntry(o: StabilizedOrientation) {
        try {
            frameCount++
            csvWriter?.write(
                "$frameCount,${o.timestamp}," +
                "${"%.4f".format(o.pitch)},${"%.4f".format(o.roll)},${"%.4f".format(o.yaw)}," +
                "${"%.6f".format(o.quatW)},${"%.6f".format(o.quatX)}," +
                "${"%.6f".format(o.quatY)},${"%.6f".format(o.quatZ)}," +
                "${"%.4f".format(o.linearAccelX)},${"%.4f".format(o.linearAccelY)},${"%.4f".format(o.linearAccelZ)}," +
                "${"%.4f".format(o.vibrationMagnitude)},${o.driveQuality},${o.isStable}," +
                "${"%.6f".format(o.kalmanGainX)},${"%.6f".format(o.kalmanGainY)},${"%.6f".format(o.kalmanGainZ)}\n"
            )
            // Flush every 100 frames to reduce I/O overhead
            if (frameCount % 100L == 0L) csvWriter?.flush()
        } catch (e: Exception) {
            Log.e(TAG, "Write error: ${e.message}")
        }
    }

    private fun createLogFile(context: Context): File {
        val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: context.filesDir
        return File(dir, "imu_log_$ts.csv")
    }
}
