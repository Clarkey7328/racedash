package com.racedash

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.racedash.core.speed.SpeedAcquisitionManager
import kotlinx.coroutines.*
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.util.UUID

class MainActivity : ComponentActivity() {
    private val sppUuid: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    private var socket: BluetoothSocket? = null
    private var reader: BufferedReader? = null
    private var output: OutputStream? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val speedManager = SpeedAcquisitionManager()

    private var onData: ((String, String) -> Unit)? = null
    private var onStatus: ((String) -> Unit)? = null

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestBtPermissionIfNeeded()
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                RaceDashScreen(
                    pairedDevices = { getPairedDevices() },
                    connect = { device -> connect(device) },
                    disconnect = { disconnect() }
                )
            }
        }
    }

    private fun requestBtPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 31 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT)
            != PackageManager.PERMISSION_GRANTED
        ) permissionLauncher.launch(arrayOf(Manifest.permission.BLUETOOTH_CONNECT))
    }

    @Suppress("MissingPermission")
    private fun getPairedDevices(): List<BluetoothDevice> {
        if (Build.VERSION.SDK_INT >= 31 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT)
            != PackageManager.PERMISSION_GRANTED
        ) return emptyList()
        return BluetoothAdapter.getDefaultAdapter()?.bondedDevices
            ?.filter { it.name?.contains("OBD", true) == true ||
                       it.name?.contains("ELM", true) == true ||
                       it.name?.contains("Vgate", true) == true }
            ?.sortedBy { it.name } ?: emptyList()
    }

    @Suppress("MissingPermission")
    private fun connect(device: BluetoothDevice) {
        scope.launch {
            try {
                onStatus?.invoke("Connecting to ${device.name}…")
                disconnectInternal()
                val s = device.createRfcommSocketToServiceRecord(sppUuid)
                s.connect()
                socket = s
                reader = BufferedReader(InputStreamReader(s.inputStream))
                output = s.outputStream
                onStatus?.invoke("Connected: ${device.name}. Initialising ELM327…")
                listOf("ATZ", "ATE0", "ATL0", "ATS0", "ATH0", "ATSP0").forEach {
                    command(it)
                }
                onStatus?.invoke("ELM327 ready – reading live OBD data")
                pollLoop()
            } catch (e: Exception) {
                onStatus?.invoke("Connection failed: ${e.message ?: "check adapter and pairing"}")
                disconnectInternal()
            }
        }
    }

    private suspend fun command(cmd: String): String {
        val out = output ?: return ""
        val input = reader ?: return ""
        out.write((cmd + "\r").toByteArray())
        out.flush()
        val result = StringBuilder()
        withTimeoutOrNull(1800) {
            while (true) {
                val ch = input.read()
                if (ch < 0 || ch.toChar() == '>') break
                result.append(ch.toChar())
            }
        }
        return result.toString().replace("\r", "").replace("\n", "").trim()
    }

    private suspend fun pollLoop() {
        while (socket?.isConnected == true) {
            val rpmRaw = command("010C")
            val speedRaw = command("010D")
            val coolantRaw = command("0105")
            val intakeRaw = command("010F")
            val mapRaw = command("010B")
            val throttleRaw = command("0111")
            onData?.invoke("RPM", decodeRpm(rpmRaw)?.let { "%.0f".format(it) } ?: "--")
            onData?.invoke("Speed", decodeSpeed(speedRaw)?.let { "%.0f".format(it) } ?: "--")
            onData?.invoke("Coolant", decodeTemp(coolantRaw)?.let { "%.0f °C".format(it) } ?: "--")
            onData?.invoke("Intake", decodeTemp(intakeRaw)?.let { "%.0f °C".format(it) } ?: "--")
            onData?.invoke("MAP", decodeBytePid(mapRaw)?.let { "$it kPa" } ?: "--")
            onData?.invoke("Throttle", decodePercent(throttleRaw)?.let { "%.0f%%".format(it) } ?: "--")
            delay(150)
        }
    }

    private fun bytes(response: String, pid: String): List<Int>? {
        val clean = response.uppercase().replace(Regex("[^0-9A-F]"), "")
        val marker = "41$pid"
        val idx = clean.indexOf(marker)
        if (idx < 0 || clean.length < idx + marker.length + 2) return null
        return clean.substring(idx + marker.length).chunked(2)
            .takeWhile { it.length == 2 }.mapNotNull { it.toIntOrNull(16) }
    }
    private fun decodeRpm(s: String): Double? {
        val b = bytes(s, "0C") ?: return null
        if (b.size < 2) return null
        return (b[0] * 256 + b[1]) / 4.0
    }
    private fun decodeSpeed(s: String): Double? = bytes(s, "0D")?.firstOrNull()?.toDouble()
    private fun decodeTemp(s: String, pid: String = if (s.contains("410F")) "0F" else "05"): Double? =
        bytes(s, pid)?.firstOrNull()?.minus(40)?.toDouble()
    private fun decodeBytePid(s: String): Int? = bytes(s, "0B")?.firstOrNull()
    private fun decodePercent(s: String): Double? = bytes(s, "11")?.firstOrNull()?.let { it * 100.0 / 255.0 }

    private fun disconnect() { scope.launch { disconnectInternal() } }
    private fun disconnectInternal() {
        try { socket?.close() } catch (_: Exception) {}
        socket = null; reader = null; output = null
    }

    @Composable
    private fun RaceDashScreen(
        pairedDevices: () -> List<BluetoothDevice>,
        connect: (BluetoothDevice) -> Unit,
        disconnect: () -> Unit
    ) {
        var status by remember { mutableStateOf("Not connected") }
        var devices by remember { mutableStateOf(emptyList<BluetoothDevice>()) }
        val values = remember { mutableStateMapOf("RPM" to "--", "Speed" to "--", "Coolant" to "--",
            "Intake" to "--", "MAP" to "--", "Throttle" to "--") }

        SideEffect {
            onStatus = { status = it }
            onData = { key, value -> values[key] = value }
        }
        Column(Modifier.fillMaxSize().background(Color(0xFF090D12)).padding(16.dp)) {
            Text("RACE DASH", style = MaterialTheme.typography.headlineMedium, color = Color.White)
            Text("OBD-II test build • Read-only", color = Color(0xFF9AA8B5))
            Spacer(Modifier.height(12.dp))
            Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF18212B))) {
                Column(Modifier.padding(12.dp)) {
                    Text(status, color = Color.White)
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { devices = pairedDevices() }) { Text("Find paired ELM327") }
                        OutlinedButton(onClick = disconnect) { Text("Disconnect") }
                    }
                    devices.forEach { d ->
                        TextButton(onClick = { connect(d) }) {
                            Text("${d.name}  •  ${d.address}", color = Color(0xFF65D69A))
                        }
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            Text("LIVE ENGINE DATA", color = Color(0xFF65D69A))
            val primary = listOf("Speed", "RPM")
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                primary.forEach { key ->
                    MetricCard(key, values[key] ?: "--", Modifier.weight(1f), large = true)
                }
            }
            Spacer(Modifier.height(10.dp))
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(listOf("Coolant", "Intake", "MAP", "Throttle")) { key ->
                    MetricCard(key, values[key] ?: "--", Modifier.fillMaxWidth())
                }
            }
            Spacer(Modifier.height(8.dp))
            Text("Speed calibration, GPS, saved themes, alarms and dual AFR are planned modules and are not active in this test build.",
                color = Color(0xFF9AA8B5), style = MaterialTheme.typography.bodySmall)
        }
    }

    @Composable
    private fun MetricCard(label: String, value: String, modifier: Modifier, large: Boolean = false) {
        Card(modifier = modifier, shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF18212B))) {
            Column(Modifier.padding(14.dp)) {
                Text(label.uppercase(), color = Color(0xFF9AA8B5), style = MaterialTheme.typography.labelMedium)
                Text(value, color = Color.White,
                    style = if (large) MaterialTheme.typography.headlineLarge else MaterialTheme.typography.headlineSmall)
            }
        }
    }

    override fun onDestroy() {
        disconnect()
        scope.cancel()
        super.onDestroy()
    }
}
