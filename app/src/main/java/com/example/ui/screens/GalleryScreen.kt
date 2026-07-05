package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.example.ui.viewmodel.ComfyViewModel

@Composable
fun GalleryScreen(viewModel: ComfyViewModel, onNavigateToCanvas: () -> Unit) {
    val context = LocalContext.current
    val outputsMap by viewModel.generatedOutputs.collectAsState()

    // Flatten to list of pairs (nodeId, url)
    val outputs = remember(outputsMap) {
        outputsMap.flatMap { (nodeId, urls) -> urls.map { url -> Pair(nodeId, url) } }.reversed()
    }

    var selectedImagePair by remember { mutableStateOf<Pair<String, String>?>(null) } // nodeId, url

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
            .windowInsetsPadding(WindowInsets.safeDrawing)
    ) {
        Text(
            text = "Generated Outputs",
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold,
            color = Color(0xFF1A1C1E),
            modifier = Modifier.padding(bottom = 16.dp)
        )

        if (outputs.isEmpty()) {
            Box(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Default.PhotoLibrary, "No outputs", modifier = Modifier.size(64.dp), tint = Color(0xFF757780))
                    Spacer(modifier = Modifier.height(12.dp))
                    Text("No Generated Outputs Yet", color = Color(0xFF44474E), fontWeight = FontWeight.SemiBold)
                    Spacer(modifier = Modifier.height(4.dp))
                    Text("Trigger workflow generation inside the canvas editor", color = Color(0xFF757780), fontSize = 12.sp)
                }
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(110.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                items(outputs) { pair ->
                    Box(
                        modifier = Modifier
                            .aspectRatio(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { selectedImagePair = pair }
                    ) {
                        AsyncImage(
                            model = pair.second,
                            contentDescription = "Output Image",
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop
                        )
                    }
                }
            }
        }
    }

    // Fullscreen View Dialog
    if (selectedImagePair != null) {
        val (nodeId, url) = selectedImagePair!!
        Dialog(
            onDismissRequest = { selectedImagePair = null },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
            ) {
                AsyncImage(
                    model = url,
                    contentDescription = "Fullscreen Output",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Fit
                )

                // Close button top left
                IconButton(
                    onClick = { selectedImagePair = null },
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(16.dp)
                        .background(Color(0x7F000000), shape = RoundedCornerShape(8.dp))
                ) {
                    Icon(Icons.Default.ArrowBack, "Close", tint = Color.White)
                }

                // Controls Bottom Row
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(Color(0xE6FEF7FF))
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Browser view button
                    IconButton(onClick = {
                        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                        context.startActivity(intent)
                    }) {
                        Icon(Icons.Default.OpenInBrowser, "Open in Browser", tint = Color(0xFF6750A4))
                    }

                    // Share link
                    IconButton(onClick = {
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, url)
                        }
                        context.startActivity(Intent.createChooser(intent, "Share Image Link"))
                    }) {
                        Icon(Icons.Default.Share, "Share", tint = Color(0xFF44474E))
                    }

                    // Restore Workflow trigger
                    Button(
                        onClick = {
                            selectedImagePair = null
                            Toast.makeText(context, "Navigated to canvas node: $nodeId", Toast.LENGTH_SHORT).show()
                            onNavigateToCanvas()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF6750A4), contentColor = Color.White)
                    ) {
                        Icon(Icons.Default.Schema, "Restore")
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Show Canvas Node")
                    }
                }
            }
        }
    }
}
