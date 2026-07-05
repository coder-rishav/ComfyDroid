package com.example.ui.screens

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.viewmodel.ComfyViewModel
import org.json.JSONObject

@Composable
fun ServerStatsScreen(viewModel: ComfyViewModel) {
    val context = LocalContext.current
    val activeProfile by viewModel.activeProfile.collectAsState()
    val isServerConnected by viewModel.isServerConnected.collectAsState()
    val rawStats by viewModel.serverStats.collectAsState()

    var isRefreshing by remember { mutableStateOf(false) }

    // Parse values from rawStats JSON
    val statsData = remember(rawStats) {
        try {
            if (rawStats != null) {
                val root = JSONObject(rawStats!!)
                val os = root.optJSONObject("system")?.optString("os", "Unknown") ?: "Unknown"
                val pyVer = root.optJSONObject("system")?.optString("python_version", "Unknown") ?: "Unknown"

                val devices = root.optJSONArray("devices")
                var gpuName = "CPU Only"
                var vramTotal = 0L
                var vramFree = 0L
                if (devices != null && devices.length() > 0) {
                    val firstDevice = devices.getJSONObject(0)
                    gpuName = firstDevice.optString("name", "Unknown GPU")
                    vramTotal = firstDevice.optLong("vram_total", 0L)
                    vramFree = firstDevice.optLong("vram_free", 0L)
                }
                Triple(os, pyVer, Triple(gpuName, vramTotal, vramFree))
            } else {
                null
            }
        } catch (e: Exception) {
            null
        }
    }

    LaunchedEffect(Unit) {
        viewModel.fetchServerStats()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
            .windowInsetsPadding(WindowInsets.safeDrawing)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Server Status",
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF1A1C1E)
            )

            IconButton(onClick = {
                viewModel.fetchServerStats()
                Toast.makeText(context, "Stats Refreshed", Toast.LENGTH_SHORT).show()
            }) {
                Icon(Icons.Default.Refresh, "Refresh", tint = Color(0xFF6750A4))
            }
        }

        // Connection Indicator Status
        Card(
            modifier = Modifier.fillMaxWidth().border(1.dp, Color(0xFFDEE2F1), RoundedCornerShape(12.dp)),
            colors = CardDefaults.cardColors(containerColor = Color.White),
            shape = RoundedCornerShape(12.dp)
        ) {
            Row(
                modifier = Modifier.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(12.dp)
                        .background(if (isServerConnected && activeProfile != null) Color(0xFF2ECC71) else Color(0xFFBA1A1A), shape = CircleShape)
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    Text(
                        text = if (isServerConnected && activeProfile != null) "Connected: ${activeProfile!!.name}" else "Disconnected",
                        color = Color(0xFF1A1C1E),
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                    Text(
                        text = activeProfile?.baseUrl ?: "Configure active endpoint in server settings tab.",
                        color = Color(0xFF757780),
                        fontSize = 12.sp
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(20.dp))

        if (statsData == null) {
            Box(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Default.CloudQueue, "Offline", modifier = Modifier.size(64.dp), tint = Color(0xFF757780))
                    Spacer(modifier = Modifier.height(12.dp))
                    Text("No Server Information Available", color = Color(0xFF44474E), fontWeight = FontWeight.SemiBold)
                    Spacer(modifier = Modifier.height(4.dp))
                    Text("Ensure your server is online and reachable.", color = Color(0xFF757780), fontSize = 12.sp)
                }
            }
        } else {
            val (os, pyVer, gpuDetails) = statsData
            val (gpuName, vramTotal, vramFree) = gpuDetails
            val vramUsed = vramTotal - vramFree
            val vramFraction = if (vramTotal > 0L) vramUsed.toFloat() / vramTotal.toFloat() else 0f

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // GPU Info Card
                Card(
                    modifier = Modifier.fillMaxWidth().border(1.dp, Color(0xFFDEE2F1), RoundedCornerShape(12.dp)),
                    colors = CardDefaults.cardColors(containerColor = Color.White)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.DeveloperBoard, "GPU", tint = Color(0xFF6750A4), modifier = Modifier.size(24.dp))
                            Spacer(modifier = Modifier.width(12.dp))
                            Text("Active GPU Accelerator", color = Color(0xFF1A1C1E), fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(gpuName, color = Color(0xFF6750A4), fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    }
                }

                // VRAM Utilization progress gauge
                Card(
                    modifier = Modifier.fillMaxWidth().border(1.dp, Color(0xFFDEE2F1), RoundedCornerShape(12.dp)),
                    colors = CardDefaults.cardColors(containerColor = Color.White)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("VRAM Usage Gauge", color = Color(0xFF1A1C1E), fontWeight = FontWeight.Bold)
                            Text(
                                text = "${(vramUsed / 1024 / 1024 / 1024)} GB / ${(vramTotal / 1024 / 1024 / 1024)} GB",
                                color = Color(0xFF44474E),
                                fontSize = 13.sp
                            )
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        LinearProgressIndicator(
                            progress = { vramFraction },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                                .clip(RoundedCornerShape(4.dp)),
                            color = if (vramFraction > 0.85f) Color(0xFFBA1A1A) else Color(0xFF6750A4),
                            trackColor = Color(0xFFE2E4EB)
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Utilization: ${(vramFraction * 100).toInt()}%",
                            color = Color(0xFF757780),
                            fontSize = 11.sp
                        )
                    }
                }

                // OS & Version specs
                Card(
                    modifier = Modifier.fillMaxWidth().border(1.dp, Color(0xFFDEE2F1), RoundedCornerShape(12.dp)),
                    colors = CardDefaults.cardColors(containerColor = Color.White)
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("System Specifications", color = Color(0xFF1A1C1E), fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        HorizontalDivider(color = Color(0xFFDEE2F1))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Operating Platform:", color = Color(0xFF757780), fontSize = 13.sp)
                            Text(os.uppercase(), color = Color(0xFF1A1C1E), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Python Engine:", color = Color(0xFF757780), fontSize = 13.sp)
                            Text(pyVer, color = Color(0xFF1A1C1E), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                Spacer(modifier = Modifier.weight(1f))

                // Memory flushing buttons
                Button(
                    onClick = {
                        viewModel.freeVram()
                        Toast.makeText(context, "VRAM memory flushed successfully!", Toast.LENGTH_SHORT).show()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF6750A4), contentColor = Color.White),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Memory, "Flush VRAM")
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Free VRAM Memory / Unload Models")
                }
            }
        }
    }
}
