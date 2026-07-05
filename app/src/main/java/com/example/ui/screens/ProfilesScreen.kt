package com.example.ui.screens

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.database.ServerProfile
import com.example.ui.viewmodel.ComfyViewModel
import kotlinx.coroutines.launch

@Composable
fun ProfilesScreen(viewModel: ComfyViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val profiles by viewModel.allProfiles.collectAsState()
    val activeProfile by viewModel.activeProfile.collectAsState()

    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("http://10.0.2.2:8188") } // emulator default
    var apiKey by remember { mutableStateOf("") }
    var customHeaders by remember { mutableStateOf("{}") }

    var isTestingConnection by remember { mutableStateOf(false) }
    var showFailureDialog by remember { mutableStateOf(false) }
    var errorType by remember { mutableStateOf("") }
    var errorMessage by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
            .windowInsetsPadding(WindowInsets.safeDrawing)
    ) {
        Text(
            text = "Server Profiles",
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold,
            color = Color(0xFF1A1C1E),
            modifier = Modifier.padding(bottom = 16.dp)
        )

        // Profile Form
        Card(
            modifier = Modifier.fillMaxWidth().border(1.dp, Color(0xFFDEE2F1), RoundedCornerShape(12.dp)),
            colors = CardDefaults.cardColors(containerColor = Color.White),
            shape = RoundedCornerShape(12.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Add New ComfyUI Server", color = Color(0xFF1A1C1E), fontWeight = FontWeight.Bold, fontSize = 16.sp)

                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Profile Name (e.g., Local PC, RunPod A)") },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color(0xFF1A1C1E),
                        unfocusedTextColor = Color(0xFF44474E),
                        focusedBorderColor = Color(0xFF6750A4),
                        unfocusedBorderColor = Color(0xFFDEE2F1)
                    ),
                    modifier = Modifier.fillMaxWidth().testTag("profile_name_input"),
                    singleLine = true
                )

                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("Base URL (http://<ip>:8188)") },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color(0xFF1A1C1E),
                        unfocusedTextColor = Color(0xFF44474E),
                        focusedBorderColor = Color(0xFF6750A4),
                        unfocusedBorderColor = Color(0xFFDEE2F1)
                    ),
                    modifier = Modifier.fillMaxWidth().testTag("profile_url_input"),
                    singleLine = true
                )

                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    label = { Text("API Key / Bearer Auth Token (Optional)") },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color(0xFF1A1C1E),
                        unfocusedTextColor = Color(0xFF44474E),
                        focusedBorderColor = Color(0xFF6750A4),
                        unfocusedBorderColor = Color(0xFFDEE2F1)
                    ),
                    modifier = Modifier.fillMaxWidth().testTag("profile_apikey_input"),
                    singleLine = true
                )

                OutlinedTextField(
                    value = customHeaders,
                    onValueChange = { customHeaders = it },
                    label = { Text("Custom Reverse-Proxy Headers JSON (Optional)") },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color(0xFF1A1C1E),
                        unfocusedTextColor = Color(0xFF44474E),
                        focusedBorderColor = Color(0xFF6750A4),
                        unfocusedBorderColor = Color(0xFFDEE2F1)
                    ),
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 2
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Button(
                        onClick = {
                            if (name.isEmpty() || url.isEmpty()) {
                                Toast.makeText(context, "Fill in name and url", Toast.LENGTH_SHORT).show()
                                return@Button
                            }
                            isTestingConnection = true
                            scope.launch {
                                val dummyProfile = ServerProfile(name = name, baseUrl = url, apiKey = apiKey, authHeadersJson = customHeaders)
                                when (val result = viewModel.repository.testConnectionDetailed(dummyProfile)) {
                                    is com.example.data.api.ConnectionResult.Success -> {
                                        isTestingConnection = false
                                        viewModel.setServerConnected(true)
                                        Toast.makeText(context, "Connection Successful!", Toast.LENGTH_SHORT).show()
                                    }
                                    is com.example.data.api.ConnectionResult.Failure -> {
                                        isTestingConnection = false
                                        errorType = result.type
                                        errorMessage = result.message
                                        showFailureDialog = true
                                    }
                                }
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFFE2E4EB),
                            contentColor = Color(0xFF44474E)
                        ),
                        modifier = Modifier.weight(1f)
                    ) {
                        if (isTestingConnection) {
                            CircularProgressIndicator(color = Color(0xFF6750A4), modifier = Modifier.size(16.dp))
                        } else {
                            Text("Test Link")
                        }
                    }

                    Button(
                        onClick = {
                            if (name.isEmpty() || url.isEmpty()) {
                                Toast.makeText(context, "Fill in name and url", Toast.LENGTH_SHORT).show()
                                return@Button
                            }
                            viewModel.addProfile(name, url, apiKey, customHeaders)
                            name = ""
                            url = "http://10.0.2.2:8188"
                            apiKey = ""
                            customHeaders = "{}"
                            Toast.makeText(context, "Profile Saved", Toast.LENGTH_SHORT).show()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF6750A4), contentColor = Color.White),
                        modifier = Modifier.weight(1f).testTag("save_profile_button")
                    ) {
                        Text("Add Profile")
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(20.dp))

        Text("SAVED PROFILES", color = Color(0xFF757780), fontWeight = FontWeight.Bold, fontSize = 11.sp, modifier = Modifier.padding(bottom = 8.dp))

        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(profiles) { profile ->
                val isActive = activeProfile?.id == profile.id
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { viewModel.selectProfile(profile) }
                        .border(1.dp, if (isActive) Color(0xFF6750A4) else Color(0xFFDEE2F1), RoundedCornerShape(10.dp)),
                    colors = CardDefaults.cardColors(
                        containerColor = if (isActive) Color(0xFFF0E6FF) else Color.White
                    ),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(profile.name, color = Color(0xFF1A1C1E), fontWeight = FontWeight.Bold, fontSize = 16.sp)
                                if (isActive) {
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Icon(Icons.Default.CheckCircle, "Active", tint = Color(0xFF6750A4), modifier = Modifier.size(16.dp))
                                }
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(profile.baseUrl, color = Color(0xFF44474E), fontSize = 13.sp)
                        }

                        IconButton(onClick = { viewModel.deleteProfile(profile) }) {
                            Icon(Icons.Default.Delete, "Delete", tint = Color(0xFFBA1A1A))
                        }
                    }
                }
            }
        }
    }

    if (showFailureDialog) {
        val actionableExplanation = when (errorType) {
            "UnknownHostException" -> "The host IP address or domain could not be resolved. Please verify the URL is correct, contains no extra symbols, and is formatted correctly (e.g. 192.168.29.64:8188)."
            "ConnectException" -> "Could not establish a connection. Ensure ComfyUI is running, port (typically 8188) is active, and your Android device is connected to the same Wi-Fi / local LAN network."
            "SocketTimeoutException" -> "The connection attempt timed out (10s). Make sure the server is not overloaded and is responding, and check your network strength."
            "SSLHandshakeException" -> "SSL/TLS handshake failed. You might have used 'https://' but the server doesn't support HTTPS or has an invalid certificate. Try changing 'https://' to 'http://'."
            "CleartextNotPermittedException" -> "Cleartext (HTTP) connection is not permitted by Android. Check if security configurations allow unencrypted HTTP traffic."
            else -> {
                if (errorType.startsWith("HTTP_")) {
                    "The server returned an HTTP error response. Double-check your API Key and reverse proxy configuration headers."
                } else if (errorMessage.contains("cleartext", ignoreCase = true)) {
                    "Cleartext (HTTP) connection is not permitted by Android security policies."
                } else {
                    "An unexpected network or system error occurred. Please verify your server status."
                }
            }
        }

        AlertDialog(
            onDismissRequest = { showFailureDialog = false },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.Warning,
                        contentDescription = "Error icon",
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(24.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Connection Failed", fontWeight = FontWeight.Bold, color = Color(0xFF1A1C1E))
                }
            },
            text = {
                Column {
                    Text(
                        text = actionableExplanation,
                        color = Color(0xFF44474E),
                        fontSize = 14.sp
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = "Technical Details ($errorType):",
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF1A1C1E),
                        fontSize = 12.sp
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = errorMessage,
                        color = Color(0xFFBA1A1A),
                        fontSize = 11.sp,
                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showFailureDialog = false }) {
                    Text("Dismiss", color = Color(0xFF6750A4), fontWeight = FontWeight.Bold)
                }
            },
            containerColor = Color(0xFFFEF7FF)
        )
    }
}
