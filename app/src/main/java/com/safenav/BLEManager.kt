package com.safenav

import android.content.Context
import android.util.Log
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.connection.*

/**
 * BLE Manager using Google Nearby Connections API.
 * Handles peer discovery, advertising, and payload exchange.
 *
 * Payload formats:
 * - Vehicle state: "STATE|id|x|y|vx|vy|timestamp"
 * - Anchor position: "ANCHOR|id|x|y"
 *
 * Strategy: P2P_CLUSTER (many-to-many)
 */
class BLEManager {

    companion object {
        private const val TAG = "BLEManager"
        const val SERVICE_ID = "nav.hackathon.el10"
        private val STRATEGY = Strategy.P2P_CLUSTER
    }

    private var connectionsClient: ConnectionsClient? = null
    private var localPhoneId: String = ""
    private val connectedEndpoints = mutableSetOf<String>()

    /** Callback invoked when a PhoneState payload is received from a peer */
    var onPayloadReceived: ((PhoneState) -> Unit)? = null

    /** Callback invoked when an Anchor position payload is received */
    var onAnchorReceived: ((id: String, x: Float, y: Float) -> Unit)? = null

    /** Callback for connection status changes */
    var onConnectionChanged: ((endpointId: String, connected: Boolean) -> Unit)? = null

    // ── Connection lifecycle callbacks ──────────────────────────────────────────

    private val connectionLifecycleCallback = object : ConnectionLifecycleCallback() {
        override fun onConnectionInitiated(endpointId: String, info: ConnectionInfo) {
            Log.d(TAG, "Connection initiated with: ${info.endpointName} ($endpointId)")
            // Auto-accept all connections
            connectionsClient?.acceptConnection(endpointId, payloadCallback)
        }

        override fun onConnectionResult(endpointId: String, result: ConnectionResolution) {
            when (result.status.statusCode) {
                ConnectionsStatusCodes.STATUS_OK -> {
                    Log.d(TAG, "Connected to: $endpointId")
                    connectedEndpoints.add(endpointId)
                    onConnectionChanged?.invoke(endpointId, true)
                }
                ConnectionsStatusCodes.STATUS_CONNECTION_REJECTED -> {
                    Log.w(TAG, "Connection rejected by: $endpointId")
                }
                ConnectionsStatusCodes.STATUS_ERROR -> {
                    Log.e(TAG, "Connection error with: $endpointId")
                }
            }
        }

        override fun onDisconnected(endpointId: String) {
            Log.d(TAG, "Disconnected from: $endpointId")
            connectedEndpoints.remove(endpointId)
            onConnectionChanged?.invoke(endpointId, false)
        }
    }

    // ── Payload callback ────────────────────────────────────────────────────────

    private val payloadCallback = object : PayloadCallback() {
        override fun onPayloadReceived(endpointId: String, payload: Payload) {
            val data = payload.asBytes() ?: return
            val message = String(data, Charsets.UTF_8)
            parsePayload(message)
        }

        override fun onPayloadTransferUpdate(endpointId: String, update: PayloadTransferUpdate) {
            // No-op for byte payloads (they arrive in a single transfer)
        }
    }

    // ── Discovery callback ──────────────────────────────────────────────────────

    private val endpointDiscoveryCallback = object : EndpointDiscoveryCallback() {
        override fun onEndpointFound(endpointId: String, info: DiscoveredEndpointInfo) {
            Log.d(TAG, "Endpoint found: ${info.endpointName} ($endpointId)")
            // Request connection to discovered endpoint
            connectionsClient?.requestConnection(
                localPhoneId,
                endpointId,
                connectionLifecycleCallback
            )?.addOnSuccessListener {
                Log.d(TAG, "Connection request sent to: $endpointId")
            }?.addOnFailureListener { e ->
                Log.e(TAG, "Failed to request connection to $endpointId: ${e.message}")
            }
        }

        override fun onEndpointLost(endpointId: String) {
            Log.d(TAG, "Endpoint lost: $endpointId")
        }
    }

    // ── Public API ──────────────────────────────────────────────────────────────

    /**
     * Start advertising this device so others can discover and connect.
     *
     * @param phoneId Unique identifier for this device
     * @param context Android context
     */
    fun startAdvertising(phoneId: String, context: Context) {
        localPhoneId = phoneId
        connectionsClient = Nearby.getConnectionsClient(context)

        val advertisingOptions = AdvertisingOptions.Builder()
            .setStrategy(STRATEGY)
            .build()

        connectionsClient?.startAdvertising(
            phoneId,
            SERVICE_ID,
            connectionLifecycleCallback,
            advertisingOptions
        )?.addOnSuccessListener {
            Log.d(TAG, "Advertising started as: $phoneId")
        }?.addOnFailureListener { e ->
            Log.e(TAG, "Advertising failed: ${e.message}")
        }
    }

    /**
     * Start discovering other nearby devices.
     *
     * @param context Android context
     */
    fun startDiscovery(context: Context) {
        val discoveryOptions = DiscoveryOptions.Builder()
            .setStrategy(STRATEGY)
            .build()

        connectionsClient?.startDiscovery(
            SERVICE_ID,
            endpointDiscoveryCallback,
            discoveryOptions
        )?.addOnSuccessListener {
            Log.d(TAG, "Discovery started")
        }?.addOnFailureListener { e ->
            Log.e(TAG, "Discovery failed: ${e.message}")
        }
    }

    /**
     * Broadcast this device's current state to all connected peers.
     *
     * @param state Current PhoneState to broadcast
     */
    fun broadcastPayload(state: PhoneState) {
        val message = "STATE|${state.id}|${state.x}|${state.y}|${state.vx}|${state.vy}|${state.timestamp}"
        val payload = Payload.fromBytes(message.toByteArray(Charsets.UTF_8))

        for (endpointId in connectedEndpoints.toList()) {
            connectionsClient?.sendPayload(endpointId, payload)
                ?.addOnFailureListener { e ->
                    Log.e(TAG, "Failed to send payload to $endpointId: ${e.message}")
                }
        }
    }

    /**
     * Broadcast this device's anchor position to all connected peers.
     *
     * @param id Anchor identifier (e.g., "A", "B", "C")
     * @param x Anchor X position in meters
     * @param y Anchor Y position in meters
     */
    fun broadcastAnchorPosition(id: String, x: Float, y: Float) {
        val message = "ANCHOR|$id|$x|$y"
        val payload = Payload.fromBytes(message.toByteArray(Charsets.UTF_8))

        for (endpointId in connectedEndpoints.toList()) {
            connectionsClient?.sendPayload(endpointId, payload)
                ?.addOnFailureListener { e ->
                    Log.e(TAG, "Failed to send anchor payload to $endpointId: ${e.message}")
                }
        }
    }

    /**
     * Stop all Nearby Connections activity.
     */
    fun stopAll() {
        connectionsClient?.stopAdvertising()
        connectionsClient?.stopDiscovery()
        connectionsClient?.stopAllEndpoints()
        connectedEndpoints.clear()
        Log.d(TAG, "All connections stopped")
    }

    /**
     * Get the number of currently connected endpoints.
     */
    fun getConnectedCount(): Int = connectedEndpoints.size

    // ── Private helpers ─────────────────────────────────────────────────────────

    private fun parsePayload(message: String) {
        try {
            val parts = message.split("|")
            when (parts[0]) {
                "STATE" -> {
                    if (parts.size >= 7) {
                        val state = PhoneState(
                            id = parts[1],
                            x = parts[2].toFloat(),
                            y = parts[3].toFloat(),
                            vx = parts[4].toFloat(),
                            vy = parts[5].toFloat(),
                            timestamp = parts[6].toLong()
                        )
                        onPayloadReceived?.invoke(state)
                    }
                }
                "ANCHOR" -> {
                    if (parts.size >= 4) {
                        val id = parts[1]
                        val x = parts[2].toFloat()
                        val y = parts[3].toFloat()
                        onAnchorReceived?.invoke(id, x, y)
                    }
                }
                else -> {
                    Log.w(TAG, "Unknown payload type: ${parts[0]}")
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to parse payload: $message", e)
        }
    }
}
