package com.safenav

import android.Manifest
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.safenav.ui.NavMap

class MainActivity : ComponentActivity(), SensorEventListener {

    private var sensorManager: SensorManager? = null
    private var accelerometer: Sensor? = null
    private var navViewModel: NavViewModel? = null

    private val requiredPermissions = buildList {
        add(Manifest.permission.ACCESS_FINE_LOCATION)
        add(Manifest.permission.ACCESS_COARSE_LOCATION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            add(Manifest.permission.BLUETOOTH_SCAN)
            add(Manifest.permission.BLUETOOTH_ADVERTISE)
            add(Manifest.permission.BLUETOOTH_CONNECT)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(Manifest.permission.NEARBY_WIFI_DEVICES)
        }
    }.toTypedArray()

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { /* permissions granted or denied — app proceeds regardless */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        // Request permissions
        val notGranted = requiredPermissions.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (notGranted.isNotEmpty()) {
            permissionLauncher.launch(notGranted.toTypedArray())
        }

        // Setup sensor
        sensorManager = getSystemService(SENSOR_SERVICE) as SensorManager
        accelerometer = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

        setContent {
            Surface(modifier = Modifier.fillMaxSize()) {
                val vm: NavViewModel = viewModel()
                navViewModel = vm
                SafeNavApp(vm)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        accelerometer?.let {
            sensorManager?.registerListener(this, it, 20_000) // ~50Hz
        }
    }

    override fun onPause() {
        super.onPause()
        sensorManager?.unregisterListener(this)
    }

    override fun onDestroy() {
        super.onDestroy()
        navViewModel?.stop()
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event?.sensor?.type == Sensor.TYPE_ACCELEROMETER) {
            navViewModel?.updateIMU(event.values[0], event.values[1])
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SafeNavApp(viewModel: NavViewModel) {
    val context = LocalContext.current
    val phones by viewModel.allPhones.collectAsState()
    val warnings by viewModel.warnings.collectAsState()
    val deviceMode by viewModel.deviceMode.collectAsState()
    val isDemoRunning by viewModel.isDemoRunning.collectAsState()
    val connectedPeers by viewModel.connectedPeers.collectAsState()

    var selectedMode by remember { mutableStateOf("VEHICLE") }
    var isStarted by remember { mutableStateOf(false) }
    var selectedAnchor by remember { mutableStateOf("A") }

    val bgColor = Color(0xFF0F0F23)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(bgColor)
            .statusBarsPadding()
    ) {
        // Header
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF16213E))
                .padding(16.dp)
        ) {
            Column {
                Text("SafeNav", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                Text(
                    "Indoor Collision Warning • Peers: $connectedPeers",
                    color = Color(0xFF888888), fontSize = 12.sp
                )
            }
        }

        if (!isStarted && !isDemoRunning) {
            // Mode selection screen
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // Mode toggle
                Text("Select Mode", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(16.dp))

                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ModeButton("VEHICLE", selectedMode == "VEHICLE", Color(0xFF4CAF50)) {
                        selectedMode = "VEHICLE"
                    }
                    ModeButton("ANCHOR", selectedMode == "ANCHOR", Color(0xFF2196F3)) {
                        selectedMode = "ANCHOR"
                    }
                }

                Spacer(Modifier.height(32.dp))

                if (selectedMode == "ANCHOR") {
                    Text("Select Anchor Position", color = Color(0xFFCCCCCC), fontSize = 14.sp)
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AnchorButton("A", "0, 0", selectedAnchor == "A") { selectedAnchor = "A" }
                        AnchorButton("B", "5, 0", selectedAnchor == "B") { selectedAnchor = "B" }
                        AnchorButton("C", "2.5, 4.33", selectedAnchor == "C") { selectedAnchor = "C" }
                    }
                    Spacer(Modifier.height(24.dp))
                    Button(
                        onClick = {
                            val (ax, ay) = when (selectedAnchor) {
                                "A" -> 0f to 0f
                                "B" -> 5f to 0f
                                "C" -> 2.5f to 4.33f
                                else -> 0f to 0f
                            }
                            viewModel.startAsAnchor(selectedAnchor, ax, ay, context)
                            isStarted = true
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2196F3)),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth().height(56.dp)
                    ) {
                        Text("START ANCHOR", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    }
                } else {
                    Button(
                        onClick = {
                            val phoneId = "V_${Build.MODEL.take(6)}_${(1000..9999).random()}"
                            viewModel.startAsVehicle(phoneId, context)
                            isStarted = true
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF4CAF50)),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth().height(56.dp)
                    ) {
                        Text("START VEHICLE", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    }
                }

                Spacer(Modifier.height(24.dp))
                HorizontalDivider(color = Color(0xFF333333))
                Spacer(Modifier.height(24.dp))

                Button(
                    onClick = { viewModel.startDemo() },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFF9800)),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) {
                    Text("🎮 DEMO MODE", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                }
            }
        } else {
            // Active mode — show map
            Box(modifier = Modifier.weight(1f)) {
                NavMap(
                    phones = phones,
                    warnings = warnings,
                    mode = if (isDemoRunning) "DEMO" else deviceMode.name
                )
            }

            // Stop button
            Button(
                onClick = {
                    if (isDemoRunning) viewModel.stopDemo()
                    else viewModel.stop()
                    isStarted = false
                },
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF880000)),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
                    .height(48.dp)
                    .navigationBarsPadding()
            ) {
                Text("⏹ STOP", fontSize = 14.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
fun ModeButton(label: String, selected: Boolean, color: Color, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        colors = ButtonDefaults.buttonColors(
            containerColor = if (selected) color else Color(0xFF333333)
        ),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.width(140.dp).height(48.dp)
    ) {
        Text(label, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun AnchorButton(id: String, pos: String, selected: Boolean, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        colors = ButtonDefaults.buttonColors(
            containerColor = if (selected) Color(0xFF2196F3) else Color(0xFF333333)
        ),
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier.height(56.dp)
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(id, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Text("($pos)", fontSize = 10.sp, color = Color(0xFFCCCCCC))
        }
    }
}
