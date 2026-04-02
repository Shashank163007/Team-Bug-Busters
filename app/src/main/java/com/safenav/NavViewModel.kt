package com.safenav

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class NavViewModel : ViewModel() {

    private val _allPhones = MutableStateFlow<List<PhoneState>>(emptyList())
    val allPhones: StateFlow<List<PhoneState>> = _allPhones.asStateFlow()

    private val _warnings = MutableStateFlow<List<Warning>>(emptyList())
    val warnings: StateFlow<List<Warning>> = _warnings.asStateFlow()

    private val _myState = MutableStateFlow(PhoneState("", 0f, 0f, 0f, 0f, 0L))
    val myState: StateFlow<PhoneState> = _myState.asStateFlow()

    private val _deviceMode = MutableStateFlow(DeviceMode.VEHICLE)
    val deviceMode: StateFlow<DeviceMode> = _deviceMode.asStateFlow()

    private val _connectedPeers = MutableStateFlow(0)
    val connectedPeers: StateFlow<Int> = _connectedPeers.asStateFlow()

    private val _isDemoRunning = MutableStateFlow(false)
    val isDemoRunning: StateFlow<Boolean> = _isDemoRunning.asStateFlow()

    val bleManager = BLEManager()
    private val kalmanFilter = KalmanFilter()
    private val peerPhones = mutableMapOf<String, PhoneState>()
    private val anchorPositions = mutableMapOf<String, Triple<Float, Float, Long>>()

    private var myPhoneId = ""
    private var lastUpdateTime = System.currentTimeMillis()
    private var updateJob: Job? = null
    private var demoJob: Job? = null
    private var anchorId = ""
    private var anchorX = 0f
    private var anchorY = 0f

    init {
        bleManager.onPayloadReceived = { state ->
            synchronized(peerPhones) { peerPhones[state.id] = state }
        }
        bleManager.onAnchorReceived = { id, x, y ->
            synchronized(anchorPositions) {
                anchorPositions[id] = Triple(x, y, System.currentTimeMillis())
            }
        }
        bleManager.onConnectionChanged = { _, _ ->
            _connectedPeers.value = bleManager.getConnectedCount()
        }
    }

    fun startAsAnchor(anchorId: String, x: Float, y: Float, context: Context) {
        this.anchorId = anchorId; this.anchorX = x; this.anchorY = y
        myPhoneId = "ANCHOR_$anchorId"
        _deviceMode.value = DeviceMode.ANCHOR
        _myState.value = PhoneState(myPhoneId, x, y, 0f, 0f, System.currentTimeMillis())
        bleManager.startAdvertising(myPhoneId, context)
        bleManager.startDiscovery(context)
        updateJob?.cancel()
        updateJob = viewModelScope.launch {
            while (isActive) {
                bleManager.broadcastAnchorPosition(anchorId, anchorX, anchorY)
                _connectedPeers.value = bleManager.getConnectedCount()
                delay(500)
            }
        }
    }

    fun startAsVehicle(phoneId: String, context: Context) {
        myPhoneId = phoneId
        _deviceMode.value = DeviceMode.VEHICLE
        bleManager.startAdvertising(phoneId, context)
        bleManager.startDiscovery(context)
        startUpdateLoop()
    }

    fun updateIMU(ax: Float, ay: Float) {
        val now = System.currentTimeMillis()
        val dt = (now - lastUpdateTime) / 1000f
        lastUpdateTime = now
        if (dt in 0.001f..1f) kalmanFilter.predict(ax, ay, dt)
    }

    fun startDemo() {
        if (_isDemoRunning.value) return
        _isDemoRunning.value = true
        demoJob = viewModelScope.launch {
            val startTime = System.currentTimeMillis()
            val speed = 0.5f
            myPhoneId = "DEMO_A"
            _deviceMode.value = DeviceMode.VEHICLE
            while (isActive && _isDemoRunning.value) {
                val elapsed = (System.currentTimeMillis() - startTime) / 1000f
                val xA = 3.0f - speed * elapsed
                val xB = -3.0f + speed * elapsed
                val now = System.currentTimeMillis()
                val stateA = PhoneState("DEMO_A", xA, 0f, -speed, 0f, now)
                val stateB = PhoneState("DEMO_B", xB, 0f, speed, 0f, now)
                _myState.value = stateA
                synchronized(peerPhones) { peerPhones["DEMO_B"] = stateB }
                val all = mutableListOf(stateA)
                synchronized(peerPhones) { all.addAll(peerPhones.values) }
                _allPhones.value = all
                _warnings.value = CollisionEngine.checkCollisions(all)
                delay(500)
            }
        }
    }

    fun stopDemo() {
        _isDemoRunning.value = false
        demoJob?.cancel(); demoJob = null
        synchronized(peerPhones) { peerPhones.clear() }
        _allPhones.value = emptyList(); _warnings.value = emptyList()
    }

    fun stop() {
        updateJob?.cancel(); demoJob?.cancel(); bleManager.stopAll()
        synchronized(peerPhones) { peerPhones.clear() }
        synchronized(anchorPositions) { anchorPositions.clear() }
    }

    override fun onCleared() { super.onCleared(); stop() }

    private fun startUpdateLoop() {
        updateJob?.cancel()
        updateJob = viewModelScope.launch {
            while (isActive) {
                val now = System.currentTimeMillis()
                synchronized(peerPhones) {
                    peerPhones.keys.removeAll { now - peerPhones[it]!!.timestamp > 3000 }
                }
                synchronized(anchorPositions) {
                    anchorPositions.keys.removeAll { now - anchorPositions[it]!!.third > 3000 }
                }
                val anchors: List<Triple<Float, Float, Float>>
                synchronized(anchorPositions) {
                    anchors = anchorPositions.values.map { Triple(it.first, it.second, 0f) }
                }
                if (anchors.size >= 3) {
                    Trilateration.trilaterate(anchors)?.let { (px, py) ->
                        kalmanFilter.update(px, py)
                    }
                }
                val myCurrentState = PhoneState(
                    myPhoneId, kalmanFilter.getX(), kalmanFilter.getY(),
                    kalmanFilter.getVx(), kalmanFilter.getVy(), now
                )
                _myState.value = myCurrentState
                bleManager.broadcastPayload(myCurrentState)
                val all = mutableListOf(myCurrentState)
                synchronized(peerPhones) { all.addAll(peerPhones.values) }
                _allPhones.value = all
                _warnings.value = CollisionEngine.checkCollisions(all)
                _connectedPeers.value = bleManager.getConnectedCount()
                delay(500)
            }
        }
    }
}
