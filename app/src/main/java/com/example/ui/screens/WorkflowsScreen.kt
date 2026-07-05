package com.example.ui.screens

import android.widget.Toast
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.database.SavedWorkflow
import com.example.ui.viewmodel.ComfyViewModel
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkflowsScreen(viewModel: ComfyViewModel, onNavigateToCanvas: () -> Unit) {
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val workflows by viewModel.allWorkflows.collectAsState()

    var showImportDialog by remember { mutableStateOf(false) }
    var importJsonText by remember { mutableStateOf("") }
    var importNameText by remember { mutableStateOf("Imported Workflow") }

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
                text = "Workflow Library",
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF1A1C1E)
            )

            Button(
                onClick = { showImportDialog = true },
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF6750A4), contentColor = Color.White)
            ) {
                Icon(Icons.Default.Input, "Import")
                Spacer(modifier = Modifier.width(8.dp))
                Text("Import JSON")
            }
        }

        if (workflows.isEmpty()) {
            Box(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Default.LibraryBooks, "Empty Library", modifier = Modifier.size(64.dp), tint = Color(0xFF757780))
                    Spacer(modifier = Modifier.height(12.dp))
                    Text("No Saved Workflows", color = Color(0xFF44474E), fontWeight = FontWeight.SemiBold)
                    Spacer(modifier = Modifier.height(4.dp))
                    Text("Create and save workflows in the canvas editor", color = Color(0xFF757780), fontSize = 12.sp)
                }
            }
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f)
            ) {
                items(workflows) { workflow ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                viewModel.loadWorkflowFromDb(workflow.id)
                                Toast.makeText(context, "Loaded: ${workflow.name}", Toast.LENGTH_SHORT).show()
                                onNavigateToCanvas()
                            }
                            .border(1.dp, Color(0xFFDEE2F1), RoundedCornerShape(12.dp)),
                        colors = CardDefaults.cardColors(containerColor = Color.White),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.Schema, "Workflow Icon", tint = Color(0xFF6750A4), modifier = Modifier.size(24.dp))
                            Spacer(modifier = Modifier.width(16.dp))

                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = workflow.name,
                                    color = Color(0xFF1A1C1E),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 16.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                val nodesCount = remember(workflow.graphJson) {
                                    try {
                                        org.json.JSONObject(workflow.graphJson).optJSONArray("nodes")?.length() ?: 0
                                    } catch (e: Exception) {
                                        0
                                    }
                                }
                                Text("$nodesCount nodes placed", color = Color(0xFF757780), fontSize = 12.sp)
                            }

                            // Share / Export JSON button
                            IconButton(onClick = {
                                clipboardManager.setText(androidx.compose.ui.text.AnnotatedString(workflow.graphJson))
                                Toast.makeText(context, "Graph JSON copied to clipboard!", Toast.LENGTH_SHORT).show()
                            }) {
                                Icon(Icons.Default.ContentCopy, "Copy", tint = Color(0xFF44474E))
                            }

                            IconButton(onClick = { viewModel.deleteWorkflow(workflow) }) {
                                Icon(Icons.Default.Delete, "Delete", tint = Color(0xFFBA1A1A))
                            }
                        }
                    }
                }
            }
        }
    }

    // Import Workflow Dialog
    if (showImportDialog) {
        AlertDialog(
            onDismissRequest = { showImportDialog = false },
            title = { Text("Import ComfyUI JSON", color = Color(0xFF1A1C1E), fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Paste any ComfyUI JSON (either UI export format or API prompt schema) to load directly onto your canvas.", color = Color(0xFF44474E), fontSize = 12.sp)

                    OutlinedTextField(
                        value = importNameText,
                        onValueChange = { importNameText = it },
                        label = { Text("Workflow Name") },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = Color(0xFF1A1C1E),
                            unfocusedTextColor = Color(0xFF44474E),
                            focusedBorderColor = Color(0xFF6750A4),
                            unfocusedBorderColor = Color(0xFFDEE2F1)
                        ),
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )

                    OutlinedTextField(
                        value = importJsonText,
                        onValueChange = { importJsonText = it },
                        label = { Text("Workflow JSON") },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = Color(0xFF1A1C1E),
                            unfocusedTextColor = Color(0xFF44474E),
                            focusedBorderColor = Color(0xFF6750A4),
                            unfocusedBorderColor = Color(0xFFDEE2F1)
                        ),
                        modifier = Modifier.fillMaxWidth().height(150.dp),
                        minLines = 4
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (importJsonText.isEmpty()) return@TextButton
                    try {
                        viewModel.deserializeWorkflowFromJson(importJsonText)
                        // Save to Db too
                        scope.launch {
                            val sw = SavedWorkflow(name = importNameText, graphJson = viewModel.serializeWorkflowToExportJson())
                            viewModel.repository.saveWorkflow(sw)
                        }

                        Toast.makeText(context, "Import successful!", Toast.LENGTH_SHORT).show()
                        showImportDialog = false
                        onNavigateToCanvas()
                    } catch (e: Exception) {
                        Toast.makeText(context, "Invalid ComfyUI JSON format", Toast.LENGTH_LONG).show()
                    }
                }) {
                    Text("Import", color = Color(0xFF6750A4), fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showImportDialog = false }) { Text("Cancel", color = Color(0xFF757780)) }
            },
            containerColor = Color(0xFFFEF7FF)
        )
    }
}
