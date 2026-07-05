package com.example.ui.screens

import android.widget.Toast
import androidx.compose.foundation.background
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
import com.example.ui.viewmodel.ComfyViewModel

@Composable
fun ManagerScreen(viewModel: ComfyViewModel) {
    val context = LocalContext.current
    val isCapable by viewModel.managerCapability.collectAsState()
    val installedNodes by viewModel.managerInstalledNodes.collectAsState()

    var customGitUrl by remember { mutableStateOf("") }
    var installLogs by remember { mutableStateOf("Ready to install custom nodes...\n") }
    var showWarningDialog by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
            .windowInsetsPadding(WindowInsets.safeDrawing)
    ) {
        Text(
            text = "Node Manager",
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold,
            color = Color.White,
            modifier = Modifier.padding(bottom = 16.dp)
        )

        if (!isCapable) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF2C1E1E)),
                shape = RoundedCornerShape(12.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Default.Warning, "No Manager", tint = Color.Red, modifier = Modifier.size(48.dp))
                    Spacer(modifier = Modifier.height(12.dp))
                    Text("ComfyUI-Manager Not Detected", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "ComfyUI-Manager extension not found on this server. Install it from https://github.com/ltdrdata/ComfyUI-Manager to enable node/model management.",
                        color = Color.LightGray,
                        fontSize = 12.sp,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                }
            }
        } else {
            // Install from Git URL Section
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF1E1E22)),
                shape = RoundedCornerShape(12.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Install From Git URL", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)

                    OutlinedTextField(
                        value = customGitUrl,
                        onValueChange = { customGitUrl = it },
                        label = { Text("https://github.com/author/custom-node-repo") },
                        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Color.Cyan),
                        modifier = Modifier.fillMaxWidth().testTag("manager_git_url_input"),
                        singleLine = true
                    )

                    Button(
                        onClick = { showWarningDialog = true },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                        modifier = Modifier.align(Alignment.End).testTag("trigger_install_button")
                    ) {
                        Icon(Icons.Default.Download, "Install")
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Install Node")
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Install Logs / Status panel
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = Color.Black),
                shape = RoundedCornerShape(12.dp)
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text("INSTALLATION LOGS", color = Color.Gray, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    Spacer(modifier = Modifier.height(6.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(110.dp)
                    ) {
                        Text(
                            text = installLogs,
                            color = Color.Green,
                            fontSize = 11.sp,
                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Controls
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Button(
                    onClick = {
                        viewModel.rebootServerAndPoll { log ->
                            installLogs += "$log\n"
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFC0392B)),
                    modifier = Modifier.weight(1f).testTag("reboot_server_button")
                ) {
                    Icon(Icons.Default.PowerSettingsNew, "Reboot")
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Reboot Server")
                }

                Button(
                    onClick = {
                        viewModel.loadManagerCustomNodes()
                        Toast.makeText(context, "Refreshed package catalog", Toast.LENGTH_SHORT).show()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color.DarkGray),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.Refresh, "Refresh")
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Refresh Registry")
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            Text("INSTALLED CUSTOM PACKAGES", color = Color.Gray, fontWeight = FontWeight.Bold, fontSize = 11.sp, modifier = Modifier.padding(bottom = 8.dp))

            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(installedNodes) { nodeObj ->
                    val name = nodeObj.optString("name")
                    val repo = nodeObj.optString("repo")
                    val desc = nodeObj.optString("description")

                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF1E1E22))
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(name, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(repo, color = Color.Cyan, fontSize = 11.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(desc, color = Color.LightGray, fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }

    // Security warning dialog
    if (showWarningDialog) {
        AlertDialog(
            onDismissRequest = { showWarningDialog = false },
            title = { Text("Security Alert", color = Color.White, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "You are triggering the installation of a custom node package from an external URL. Installing unknown custom nodes from arbitrary sources can run server scripts on your host machine. Make sure you trust the source repository before proceeding.",
                    color = Color.LightGray,
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showWarningDialog = false
                        viewModel.installCustomNode(customGitUrl) { log ->
                            installLogs += "$log\n"
                        }
                        customGitUrl = ""
                    }
                ) {
                    Text("Proceed Install", color = Color.Red)
                }
            },
            dismissButton = {
                TextButton(onClick = { showWarningDialog = false }) {
                    Text("Cancel")
                }
            },
            containerColor = Color(0xFF222226)
        )
    }
}
