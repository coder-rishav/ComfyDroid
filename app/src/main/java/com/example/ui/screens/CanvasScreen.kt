package com.example.ui.screens

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import kotlinx.coroutines.flow.MutableStateFlow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.example.data.model.*
import com.example.ui.viewmodel.CategoryNode
import com.example.ui.viewmodel.ComfyViewModel
import kotlin.math.roundToInt

// Socket Color Codes
fun getSocketColor(type: String): Color {
    return when (type.uppercase()) {
        "MODEL" -> Color(0xFFB080FF)       // purple
        "IMAGE" -> Color(0xFF80FFB0)       // green
        "LATENT" -> Color(0xFFFF80B0)      // pink
        "CONDITIONING" -> Color(0xFFFFB080)// orange
        "CLIP" -> Color(0xFFFFFF80)        // yellow
        "VAE" -> Color(0xFFFF8080)         // red
        "MASK" -> Color(0xFF90A4AE)        // slate grey
        "INT", "FLOAT", "STRING", "BOOLEAN", "COMBO" -> Color(0xFF80B0FF) // blue
        "*" -> Color(0xFFFFFFFF)           // white / universal
        else -> Color(0xFF80FFFF)          // teal / custom
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CanvasScreen(viewModel: ComfyViewModel) {
    val context = LocalContext.current
    val nodes by viewModel.nodes.collectAsState()
    val scale by viewModel.scale.collectAsState()
    val panOffset by viewModel.panOffset.collectAsState()
    val selectedIds by viewModel.selectedNodeIds.collectAsState()

    val draggingWireStart by viewModel.draggingWireStart.collectAsState()
    val draggingWirePosition by viewModel.draggingWirePosition.collectAsState()

    val isExecuting by viewModel.isExecuting.collectAsState()
    val queueRemaining by viewModel.queueRemaining.collectAsState()
    val errorDetails by viewModel.executionErrorDetails.collectAsState()

    var showNodePicker by remember { mutableStateOf(false) }
    var showSaveDialog by remember { mutableStateOf(false) }
    var workflowName by remember { mutableStateOf("New Workflow") }
    var contextMenuPosition by remember { mutableStateOf<Offset?>(null) }
    var nodeMenuTarget by remember { mutableStateOf<NodeState?>(null) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFFF3F4F9))
    ) {
        // 1. Zoomable & Pannable Node Canvas Container
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTransformGestures(panZoomLock = false) { _, pan, zoom, _ ->
                        viewModel.zoomIn() // Just scale up/down or bind directly:
                        val nextScale = (scale * zoom).coerceIn(0.15f, 4.0f)
                        viewModel.updateNodePosition("", 0f, 0f) // dummy to force snapshot if needed
                        // Directly mutate for high responsiveness
                        val field = ComfyViewModel::class.java.getDeclaredField("_scale")
                        field.isAccessible = true
                        (field.get(viewModel) as MutableStateFlow<Float>).value = nextScale

                        val panField = ComfyViewModel::class.java.getDeclaredField("_panOffset")
                        panField.isAccessible = true
                        val currentPan = panField.get(viewModel) as MutableStateFlow<Offset>
                        currentPan.value = currentPan.value + pan
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = {
                            viewModel.clearSelection()
                            contextMenuPosition = null
                        },
                        onLongPress = { offset ->
                            contextMenuPosition = offset
                        }
                    )
                }
                // Custom scaling grid background
                .drawBehind {
                    val gridPx = 40.dp.toPx() * scale
                    val startX = panOffset.x % gridPx
                    val startY = panOffset.y % gridPx

                    // Grid dots (elegant circles)
                    var x = startX
                    while (x < size.width) {
                        var y = startY
                        while (y < size.height) {
                            drawCircle(
                                color = Color(0xFFD1D5DB),
                                radius = 1.5f * scale,
                                center = Offset(x, y)
                            )
                            y += gridPx
                        }
                        x += gridPx
                    }
                }
        ) {
            // Render Connections / Wires behind nodes
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = panOffset.x
                        translationY = panOffset.y
                    }
            ) {
                // Active links
                nodes.values.forEach { targetNode ->
                    targetNode.inputs.forEach { input ->
                        if (input.connectedNodeId != null && input.connectedOutputIndex != null) {
                            val sourceNode = nodes[input.connectedNodeId]
                            if (sourceNode != null) {
                                val start = getOutputSocketOffset(sourceNode, input.connectedOutputIndex)
                                val end = getInputSocketOffset(targetNode, input.name)
                                val wireColor = getSocketColor(input.type)

                                CanvasWire(start = start, end = end, color = wireColor, scale = scale) {
                                    // Disconnect button callback
                                    viewModel.disconnectSocket(targetNode.id, input.name)
                                }
                            }
                        }
                    }
                }

                // Dragging Wire Preview
                if (draggingWireStart != null && draggingWirePosition != null) {
                    val startNode = nodes[draggingWireStart!!.first]
                    if (startNode != null) {
                        val start = getOutputSocketOffset(startNode, draggingWireStart!!.second)
                        // Inverse scaling to draw properly relative to viewport
                        val rawPos = draggingWirePosition!!
                        val end = Offset(
                            (rawPos.x - panOffset.x) / scale,
                            (rawPos.y - panOffset.y) / scale
                        )
                        val outType = startNode.outputs.find { it.index == draggingWireStart!!.second }?.type ?: "*"
                        CanvasWire(start = start, end = end, color = getSocketColor(outType), scale = scale, onDisconnect = null)
                    }
                }
            }

            // Render Nodes
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = panOffset.x
                        translationY = panOffset.y
                    }
            ) {
                nodes.values.forEach { node ->
                    val isSelected = selectedIds.contains(node.id)
                    Box(
                        modifier = Modifier
                            .offset { IntOffset(node.posX.roundToInt(), node.posY.roundToInt()) }
                            .shadow(
                                elevation = if (isSelected) 12.dp else 4.dp,
                                shape = RoundedCornerShape(12.dp),
                                ambientColor = if (isSelected) Color(0xFF6750A4) else Color.Black,
                                spotColor = if (isSelected) Color(0xFF6750A4) else Color.Black
                            )
                            .pointerInput(node.id) {
                                detectDragGestures(
                                    onDragStart = {
                                        if (!selectedIds.contains(node.id)) {
                                            viewModel.clearSelection()
                                            viewModel.toggleSelectNode(node.id)
                                        }
                                    },
                                    onDrag = { change, dragAmount ->
                                        change.consume()
                                        viewModel.updateNodePosition(node.id, dragAmount.x, dragAmount.y)
                                    }
                                )
                            }
                            .pointerInput(node.id) {
                                detectTapGestures(
                                    onTap = {
                                        viewModel.clearSelection()
                                        viewModel.toggleSelectNode(node.id)
                                    },
                                    onLongPress = {
                                        nodeMenuTarget = node
                                    }
                                )
                            }
                    ) {
                        NodeCard(
                            node = node,
                            isSelected = isSelected,
                            onWidgetValueChange = { name, value ->
                                viewModel.updateWidgetValue(node.id, name, value)
                            },
                            onDragWireStart = { outputIndex ->
                                viewModel.dragWireStart(node.id, outputIndex)
                            },
                            onDragWireMove = { pos ->
                                viewModel.dragWireMove(pos)
                            },
                            onDragWireRelease = { targetNodeId, targetInputName ->
                                viewModel.dragWireRelease(targetNodeId, targetInputName)
                            },
                            onDisconnect = { inputName ->
                                viewModel.disconnectSocket(node.id, inputName)
                            }
                        )
                    }
                }
            }
        }

        // 2. Floating Action Toolbar (Left Side / Bottom HUD)
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(16.dp)
                .windowInsetsPadding(WindowInsets.navigationBars),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            FloatingActionButton(
                onClick = { viewModel.zoomIn() },
                containerColor = Color.White,
                contentColor = Color(0xFF6750A4),
                modifier = Modifier.size(48.dp).border(1.dp, Color(0xFFDEE2F1), RoundedCornerShape(16.dp)),
                shape = RoundedCornerShape(16.dp)
            ) {
                Icon(Icons.Default.Add, "Zoom In")
            }
            FloatingActionButton(
                onClick = { viewModel.zoomOut() },
                containerColor = Color.White,
                contentColor = Color(0xFF6750A4),
                modifier = Modifier.size(48.dp).border(1.dp, Color(0xFFDEE2F1), RoundedCornerShape(16.dp)),
                shape = RoundedCornerShape(16.dp)
            ) {
                Icon(Icons.Default.Remove, "Zoom Out")
            }
            FloatingActionButton(
                onClick = { viewModel.resetView() },
                containerColor = Color.White,
                contentColor = Color(0xFF6750A4),
                modifier = Modifier.size(48.dp).border(1.dp, Color(0xFFDEE2F1), RoundedCornerShape(16.dp)),
                shape = RoundedCornerShape(16.dp)
            ) {
                Icon(Icons.Default.Refresh, "Reset View")
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FloatingActionButton(
                    onClick = { viewModel.undo() },
                    containerColor = Color.White,
                    contentColor = Color(0xFF44474E),
                    modifier = Modifier.size(44.dp).border(1.dp, Color(0xFFDEE2F1), RoundedCornerShape(12.dp)),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Default.Undo, "Undo")
                }
                FloatingActionButton(
                    onClick = { viewModel.redo() },
                    containerColor = Color.White,
                    contentColor = Color(0xFF44474E),
                    modifier = Modifier.size(44.dp).border(1.dp, Color(0xFFDEE2F1), RoundedCornerShape(12.dp)),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Default.Redo, "Redo")
                }
            }
        }

        // 3. Main HUD Execution Trigger panel (Bottom Right)
        Column(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp)
                .windowInsetsPadding(WindowInsets.navigationBars),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            FloatingActionButton(
                onClick = { showNodePicker = true },
                containerColor = Color(0xFF6750A4),
                contentColor = Color.White,
                modifier = Modifier.size(56.dp).testTag("add_node_button")
            ) {
                Icon(Icons.Default.AddCircleOutline, "Add Node")
            }

            ExtendedFloatingActionButton(
                onClick = { viewModel.runWorkflow() },
                containerColor = if (isExecuting) Color(0xFFBA1A1A) else Color(0xFF6750A4),
                contentColor = Color.White,
                modifier = Modifier.testTag("run_workflow_button")
            ) {
                if (isExecuting) {
                    CircularProgressIndicator(color = Color.White, modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Executing ($queueRemaining)")
                } else {
                    Icon(Icons.Default.PlayArrow, "Run")
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Queue Prompt")
                }
            }
        }

        // 4. Save/Load Workflows Bar (Top HUD)
        Card(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(16.dp)
                .windowInsetsPadding(WindowInsets.statusBars)
                .widthIn(max = 400.dp)
                .border(1.dp, Color(0xFFDEE2F1), RoundedCornerShape(16.dp)),
            colors = CardDefaults.cardColors(containerColor = Color(0xECFEF7FF)),
            shape = RoundedCornerShape(16.dp)
        ) {
            Row(
                modifier = Modifier.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(Icons.Default.Folder, "Workflow", tint = Color(0xFF6750A4))
                Text(
                    text = workflowName,
                    color = Color(0xFF1A1C1E),
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = { showSaveDialog = true }) {
                    Icon(Icons.Default.Save, "Save Workflow", tint = Color(0xFF44474E))
                }
                IconButton(onClick = { viewModel.addRerouteNode(Offset(200f, 200f)) }) {
                    Icon(Icons.Default.AddRoad, "Add Reroute Node", tint = Color(0xFF44474E))
                }
            }
        }

        // Dynamic category sheet picker
        if (showNodePicker) {
            NodePickerBottomSheet(
                viewModel = viewModel,
                onDismiss = { showNodePicker = false },
                onNodeSelected = { def ->
                    // Drop onto viewport center
                    val center = Offset(
                        (-panOffset.x + 400) / scale,
                        (-panOffset.y + 400) / scale
                    )
                    viewModel.addNode(def, center)
                    showNodePicker = false
                }
            )
        }

        // Canvas Empty State indicator
        if (nodes.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Default.BubbleChart, "Empty", modifier = Modifier.size(80.dp), tint = Color.DarkGray)
                    Spacer(modifier = Modifier.height(16.dp))
                    Text("Node Canvas Empty", color = Color.Gray, fontWeight = FontWeight.SemiBold)
                    Spacer(modifier = Modifier.height(8.dp))
                    Text("Tap '+' below to add your first node", color = Color.DarkGray, fontSize = 13.sp)
                }
            }
        }

        // 5. Canvas Context Menu (Long-press background)
        if (contextMenuPosition != null) {
            DropdownMenu(
                expanded = true,
                onDismissRequest = { contextMenuPosition = null },
                offset = IntOffset(contextMenuPosition!!.x.toInt(), contextMenuPosition!!.y.toInt()).let {
                    androidx.compose.ui.unit.DpOffset(it.x.dp / 3, it.y.dp / 3)
                }
            ) {
                DropdownMenuItem(
                    text = { Text("Add Node") },
                    onClick = {
                        showNodePicker = true
                        contextMenuPosition = null
                    },
                    leadingIcon = { Icon(Icons.Default.Add, "Add") }
                )
                DropdownMenuItem(
                    text = { Text("Add Reroute") },
                    onClick = {
                        val localPos = Offset(
                            (contextMenuPosition!!.x - panOffset.x) / scale,
                            (contextMenuPosition!!.y - panOffset.y) / scale
                        )
                        viewModel.addRerouteNode(localPos)
                        contextMenuPosition = null
                    },
                    leadingIcon = { Icon(Icons.Default.AddRoad, "Reroute") }
                )
                DropdownMenuItem(
                    text = { Text("Select All") },
                    onClick = {
                        viewModel.selectAll()
                        contextMenuPosition = null
                    },
                    leadingIcon = { Icon(Icons.Default.SelectAll, "Select") }
                )
            }
        }

        // 6. Node Context Menu (Long-press node)
        if (nodeMenuTarget != null) {
            val node = nodeMenuTarget!!
            Dialog(onDismissRequest = { nodeMenuTarget = null }) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                    modifier = Modifier.border(1.dp, Color(0xFFDEE2F1), RoundedCornerShape(12.dp)),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Column(modifier = Modifier.padding(16.dp).width(240.dp)) {
                        Text(node.displayName, color = Color(0xFF1A1C1E), fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 12.dp))
                        HorizontalDivider(color = Color(0xFFDEE2F1))
                        Spacer(modifier = Modifier.height(8.dp))
                        TextButton(onClick = { viewModel.duplicateNode(node.id); nodeMenuTarget = null }) {
                            Icon(Icons.Default.ContentCopy, "Dup", tint = Color(0xFF6750A4))
                            Spacer(modifier = Modifier.width(12.dp))
                            Text("Duplicate", color = Color(0xFF44474E))
                        }
                        TextButton(onClick = { viewModel.toggleCollapse(node.id); nodeMenuTarget = null }) {
                            Icon(Icons.Default.UnfoldLess, "Collapse", tint = Color(0xFF6750A4))
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(if (node.collapsed) "Expand" else "Collapse", color = Color(0xFF44474E))
                        }
                        TextButton(onClick = { viewModel.toggleBypass(node.id); nodeMenuTarget = null }) {
                            Icon(Icons.Default.VisibilityOff, "Bypass", tint = Color(0xFF6750A4))
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(if (node.bypassed) "Unbypass" else "Bypass Node", color = Color(0xFF44474E))
                        }
                        TextButton(onClick = { viewModel.deleteNode(node.id); nodeMenuTarget = null }) {
                            Icon(Icons.Default.Delete, "Delete", tint = Color.Red)
                            Spacer(modifier = Modifier.width(12.dp))
                            Text("Delete Node", color = Color.Red)
                        }
                    }
                }
            }
        }

        // Save Workflow Dialog
        if (showSaveDialog) {
            AlertDialog(
                onDismissRequest = { showSaveDialog = false },
                title = { Text("Save Workflow", color = Color(0xFF1A1C1E), fontWeight = FontWeight.Bold) },
                text = {
                    OutlinedTextField(
                        value = workflowName,
                        onValueChange = { workflowName = it },
                        textStyle = TextStyle(fontSize = 13.sp, color = Color(0xFF1A1C1E)),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = Color(0xFF1A1C1E),
                            unfocusedTextColor = Color(0xFF44474E),
                            focusedBorderColor = Color(0xFF6750A4),
                            unfocusedBorderColor = Color(0xFFDEE2F1)
                        )
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        viewModel.saveWorkflowToDb(workflowName)
                        showSaveDialog = false
                        Toast.makeText(context, "Saved to library", Toast.LENGTH_SHORT).show()
                    }) {
                        Text("Save", color = Color(0xFF6750A4), fontWeight = FontWeight.Bold)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showSaveDialog = false }) { Text("Cancel", color = Color(0xFF757780)) }
                },
                containerColor = Color(0xFFFEF7FF)
            )
        }

        // Error Traceback Drawer
        if (errorDetails != null) {
            AlertDialog(
                onDismissRequest = { viewModel.interrupt() },
                title = { Text("Execution Error", color = Color.Red, fontWeight = FontWeight.Bold) },
                text = {
                    Column {
                        Text("Node Class: ${errorDetails!!.first}", color = Color(0xFF1A1C1E), fontWeight = FontWeight.SemiBold)
                        Spacer(modifier = Modifier.height(10.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(200.dp)
                                .background(Color.Black, shape = RoundedCornerShape(8.dp))
                                .verticalScroll(rememberScrollState())
                                .padding(10.dp)
                        ) {
                            Text(errorDetails!!.second, color = Color(0xFFE74C3C), fontSize = 11.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { viewModel.interrupt() }) {
                        Text("Close & Clear", color = Color(0xFF6750A4), fontWeight = FontWeight.Bold)
                    }
                },
                containerColor = Color(0xFFFEF7FF)
            )
        }
    }
}

// Cubic Bezier wire drawer
@Composable
fun CanvasWire(start: Offset, end: Offset, color: Color, scale: Float, onDisconnect: (() -> Unit)? = null) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        val path = Path().apply {
            moveTo(start.x, start.y)
            cubicTo(
                start.x + 80f, start.y,
                end.x - 80f, end.y,
                end.x, end.y
            )
        }
        drawPath(
            path = path,
            color = color,
            style = Stroke(width = 3.dp.toPx() * scale)
        )
    }

    // Optional tap to disconnect overlay indicator
    if (onDisconnect != null) {
        val midX = (start.x + end.x) / 2
        val midY = (start.y + end.y) / 2
        Box(
            modifier = Modifier
                .offset { IntOffset(midX.roundToInt() - 10, midY.roundToInt() - 10) }
                .size(20.dp)
                .background(Color(0xFF2C2C2E), shape = CircleShape)
                .border(1.dp, Color.Red, shape = CircleShape)
                .clickable { onDisconnect() },
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Default.Close, "Disconnect", tint = Color.Red, modifier = Modifier.size(12.dp))
        }
    }
}

// Compute precise relative offsets for sockets
fun getOutputSocketOffset(node: NodeState, index: Int): Offset {
    val x = node.posX + 240f // card width is hardcoded at 240
    val y = node.posY + 48f + (index * 44f) + 22f
    return Offset(x, y)
}

fun getInputSocketOffset(node: NodeState, name: String): Offset {
    val index = node.inputs.indexOfFirst { it.name == name }.coerceAtLeast(0)
    val x = node.posX
    val y = node.posY + 48f + (index * 44f) + 22f
    return Offset(x, y)
}

// Individual Node card rendering
@Composable
fun NodeCard(
    node: NodeState,
    isSelected: Boolean,
    onWidgetValueChange: (String, String) -> Unit,
    onDragWireStart: (Int) -> Unit,
    onDragWireMove: (Offset) -> Unit,
    onDragWireRelease: (String?, String?) -> Unit,
    onDisconnect: (String) -> Unit
) {
    Card(
        modifier = Modifier
            .width(240.dp)
            .border(
                width = if (isSelected) 2.dp else 1.dp,
                color = when {
                    node.bypassed -> Color(0xFFC4C6D0)
                    node.executionState == NodeExecutionState.RUNNING -> Color(0xFF6750A4)
                    node.executionState == NodeExecutionState.ERROR -> Color(0xFFBA1A1A)
                    node.executionState == NodeExecutionState.DONE -> Color(0xFF2ECC71)
                    isSelected -> Color(0xFF6750A4)
                    else -> Color(0xFFDEE2F1)
                },
                shape = RoundedCornerShape(12.dp)
            ),
        colors = CardDefaults.cardColors(
            containerColor = if (node.bypassed) Color(0xFFE2E4EB) else Color.White
        ),
        shape = RoundedCornerShape(12.dp)
    ) {
        Column {
            // Node Header Title
            val categoryColor = remember(node.category) { getSocketColor(node.category.split("/").firstOrNull() ?: "") }
            val headerBrush = if (node.bypassed) {
                Brush.horizontalGradient(colors = listOf(Color(0xFFE2E4EB), Color(0xFFC4C6D0)))
            } else {
                Brush.horizontalGradient(colors = listOf(categoryColor, categoryColor.copy(alpha = 0.7f)))
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(headerBrush)
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = node.displayName,
                        color = if (node.bypassed) Color(0xFF757780) else Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (node.collapsed) {
                        Icon(
                            imageVector = Icons.Default.ExpandMore,
                            contentDescription = "Collapsed",
                            tint = if (node.bypassed) Color(0xFF757780) else Color.White,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }

            if (!node.collapsed) {
                // Node Body with Inputs & Outputs
                Spacer(modifier = Modifier.height(4.dp))

                // Interactive Sockets Row listing
                Column(modifier = Modifier.padding(horizontal = 8.dp)) {
                    // Render Inputs on Left
                    node.inputs.forEach { input ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(44.dp)
                        ) {
                            // Input socket circle (Drop-target)
                            Box(
                                modifier = Modifier
                                    .size(14.dp)
                                    .background(getSocketColor(input.type), shape = CircleShape)
                                    .pointerInput(input.name) {
                                        // Simple snap area mapping directly
                                    }
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = input.name,
                                color = if (input.isOptional) Color(0xFF757780) else Color(0xFF1A1C1E),
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    // Render Widgets (Sliders, Steppers, Inputs, etc.)
                    node.widgets.forEach { widget ->
                        if (!widget.isConvertedToInput) {
                            WidgetControl(widget = widget, onValueChange = { onWidgetValueChange(widget.name, it) })
                        }
                    }

                    // Render Outputs on Right
                    node.outputs.forEach { output ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.End,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(44.dp)
                        ) {
                            Text(
                                text = output.name,
                                color = Color(0xFF1A1C1E),
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            // Output socket circle (Drag-wire start source)
                            Box(
                                modifier = Modifier
                                    .size(14.dp)
                                    .background(getSocketColor(output.type), shape = CircleShape)
                                    .pointerInput(output.index) {
                                        detectDragGestures(
                                            onDragStart = { onDragWireStart(output.index) },
                                            onDrag = { change, dragAmount ->
                                                change.consume()
                                                onDragWireMove(change.position)
                                            },
                                            onDragEnd = { onDragWireRelease(null, null) }
                                        )
                                    }
                            )
                        }
                    }
                }

                // Inline execution progress bar
                if (node.executionState == NodeExecutionState.RUNNING) {
                    LinearProgressIndicator(
                        progress = { node.progress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp),
                        color = Color(0xFF6750A4),
                        trackColor = Color(0xFFE2E4EB),
                    )
                }
            }
        }
    }
}

// Rendering Widget type components dynamically
@Composable
fun WidgetControl(widget: WidgetState, onValueChange: (String) -> Unit) {
    Column(modifier = Modifier.padding(vertical = 4.dp)) {
        Text(widget.name.uppercase(), color = Color(0xFF757780), fontSize = 9.sp, fontWeight = FontWeight.Bold)
        Spacer(modifier = Modifier.height(2.dp))

        when (widget.type.uppercase()) {
            "INT" -> {
                // Stepper + seed dice randomization support
                val isSeed = widget.name.contains("seed", ignoreCase = true)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = widget.value,
                        onValueChange = onValueChange,
                        modifier = Modifier.weight(1f).height(40.dp),
                        textStyle = TextStyle(fontSize = 11.sp, color = Color(0xFF1A1C1E)),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = Color(0xFF1A1C1E),
                            unfocusedTextColor = Color(0xFF44474E),
                            focusedBorderColor = Color(0xFF6750A4),
                            unfocusedBorderColor = Color(0xFFDEE2F1),
                            focusedContainerColor = Color(0xFFF1F3F8),
                            unfocusedContainerColor = Color(0xFFF1F3F8)
                        ),
                        shape = RoundedCornerShape(8.dp),
                        singleLine = true
                    )
                    if (isSeed) {
                        IconButton(
                            onClick = { onValueChange((0..Long.MAX_VALUE).random().toString()) },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(Icons.Default.Casino, "Random", tint = Color(0xFF6750A4), modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
            "FLOAT" -> {
                // Slider + text combo
                val floatVal = widget.value.toFloatOrNull() ?: 0f
                val min = widget.config.min?.toFloat() ?: 0f
                val max = widget.config.max?.toFloat() ?: 1f
                Slider(
                    value = floatVal.coerceIn(min, max),
                    onValueChange = { onValueChange(it.toString()) },
                    valueRange = min..max,
                    colors = SliderDefaults.colors(
                        thumbColor = Color(0xFF6750A4),
                        activeTrackColor = Color(0xFF6750A4),
                        inactiveTrackColor = Color(0xFFDEE2F1)
                    ),
                    modifier = Modifier.height(20.dp)
                )
            }
            "BOOLEAN" -> {
                val boolVal = widget.value.lowercase() == "true"
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(
                        checked = boolVal,
                        onCheckedChange = { onValueChange(it.toString()) },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = Color(0xFF6750A4),
                            uncheckedThumbColor = Color(0xFF757780),
                            uncheckedTrackColor = Color(0xFFE2E4EB)
                        ),
                        modifier = Modifier.scale(0.8f)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (boolVal) (widget.config.labelOn ?: "ON") else (widget.config.labelOff ?: "OFF"),
                        color = Color(0xFF44474E),
                        fontSize = 11.sp
                    )
                }
            }
            "COMBO" -> {
                // Dropdown text fallback (simple entry box)
                OutlinedTextField(
                    value = widget.value,
                    onValueChange = onValueChange,
                    modifier = Modifier.fillMaxWidth().height(40.dp),
                    textStyle = TextStyle(fontSize = 11.sp, color = Color(0xFF1A1C1E)),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color(0xFF1A1C1E),
                        unfocusedTextColor = Color(0xFF44474E),
                        focusedBorderColor = Color(0xFF6750A4),
                        unfocusedBorderColor = Color(0xFFDEE2F1),
                        focusedContainerColor = Color(0xFFF1F3F8),
                        unfocusedContainerColor = Color(0xFFF1F3F8)
                    ),
                    shape = RoundedCornerShape(8.dp),
                    singleLine = true
                )
            }
            else -> {
                // TEXT string multiline support
                val isMultiline = widget.config.multiline
                OutlinedTextField(
                    value = widget.value,
                    onValueChange = onValueChange,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(if (isMultiline) 72.dp else 40.dp),
                    textStyle = TextStyle(fontSize = 11.sp, color = Color(0xFF1A1C1E)),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color(0xFF1A1C1E),
                        unfocusedTextColor = Color(0xFF44474E),
                        focusedBorderColor = Color(0xFF6750A4),
                        unfocusedBorderColor = Color(0xFFDEE2F1),
                        focusedContainerColor = Color(0xFFF1F3F8),
                        unfocusedContainerColor = Color(0xFFF1F3F8)
                    ),
                    shape = RoundedCornerShape(8.dp),
                    maxLines = if (isMultiline) 4 else 1,
                    singleLine = !isMultiline
                )
            }
        }
    }
}

// Side-sheet Picker
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NodePickerBottomSheet(
    viewModel: ComfyViewModel,
    onDismiss: () -> Unit,
    onNodeSelected: (NodeDefinition) -> Unit
) {
    val searchResults by viewModel.nodeDefinitions.collectAsState()
    val categoryRoot by viewModel.categoryTreeRoot.collectAsState()
    var searchTxt by remember { mutableStateOf("") }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFFFEF7FF),
        dragHandle = { BottomSheetDefaults.DragHandle(color = Color(0xFF757780)) }
    ) {
        Column(
            modifier = Modifier
                .fillMaxHeight(0.8f)
                .padding(16.dp)
        ) {
            Text("Add Node Picker", color = Color(0xFF1A1C1E), fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.padding(bottom = 12.dp))

            // Search text box with fuzzy matches
            OutlinedTextField(
                value = searchTxt,
                onValueChange = { searchTxt = it },
                placeholder = { Text("Search nodes (e.g. KSampler, LoadImage)") },
                modifier = Modifier.fillMaxWidth().testTag("search_node_input"),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = Color(0xFF1A1C1E),
                    unfocusedTextColor = Color(0xFF44474E),
                    focusedBorderColor = Color(0xFF6750A4),
                    unfocusedBorderColor = Color(0xFFDEE2F1),
                    focusedContainerColor = Color(0xFFF1F3F8),
                    unfocusedContainerColor = Color(0xFFF1F3F8)
                ),
                shape = RoundedCornerShape(12.dp),
                singleLine = true
            )

            Spacer(modifier = Modifier.height(16.dp))

            if (searchTxt.isEmpty()) {
                // Collapsible category tree recursive renderer
                LazyColumn(modifier = Modifier.weight(1f)) {
                    item {
                        Text("CATEGORIES", color = Color(0xFF757780), fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 8.dp))
                    }
                    items(categoryRoot.childCategories.values.toList()) { category ->
                        CategoryTreeRow(category = category, onNodeSelected = onNodeSelected)
                    }
                }
            } else {
                // Filtered nodes flat list
                val filtered = searchResults.filter {
                    it.displayName.contains(searchTxt, ignoreCase = true) ||
                    it.className.contains(searchTxt, ignoreCase = true)
                }
                LazyColumn(modifier = Modifier.weight(1f)) {
                    items(filtered) { def ->
                        NodeTemplateListItem(def = def, onClick = { onNodeSelected(def) })
                    }
                }
            }
        }
    }
}

@Composable
fun CategoryTreeRow(category: CategoryNode, onNodeSelected: (NodeDefinition) -> Unit) {
    var expanded by remember { mutableStateOf(false) }

    Column(modifier = Modifier.padding(start = 8.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded }
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = if (expanded) Icons.Default.FolderOpen else Icons.Default.Folder,
                contentDescription = null,
                tint = Color(0xFF6750A4),
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(category.name.uppercase(), color = Color(0xFF1A1C1E), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Spacer(modifier = Modifier.weight(1f))
            Icon(
                imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                contentDescription = null,
                tint = Color(0xFF757780),
                modifier = Modifier.size(16.dp)
            )
        }

        if (expanded) {
            // Render Child Categories recursively
            category.childCategories.values.forEach { child ->
                CategoryTreeRow(category = child, onNodeSelected = onNodeSelected)
            }
            // Render actual Leaf Node definition templates inside this directory
            category.nodeDefinitions.forEach { def ->
                NodeTemplateListItem(def = def, onClick = { onNodeSelected(def) })
            }
        }
    }
}

@Composable
fun NodeTemplateListItem(def: NodeDefinition, onClick: () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(vertical = 4.dp, horizontal = 12.dp)
            .border(1.dp, Color(0xFFDEE2F1), RoundedCornerShape(12.dp)),
        colors = CardDefaults.cardColors(containerColor = Color.White)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(def.displayName, color = Color(0xFF1A1C1E), fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                Spacer(modifier = Modifier.width(8.dp))
                Text(def.className, color = Color(0xFF757780), fontSize = 10.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
            }
            if (def.description.isNotEmpty()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(def.description, color = Color(0xFF44474E), fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

// Simple styling text definitions
typealias TextStyle = androidx.compose.ui.text.TextStyle
