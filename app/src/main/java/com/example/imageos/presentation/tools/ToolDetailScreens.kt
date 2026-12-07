package com.example.imageos.presentation.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GenericToolScreen(
    title: String,
    description: String,
    onNavigateBack: () -> Unit,
    onProcess: (String) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                        )
                    }
                },
            )
        },
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.headlineMedium,
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = description,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(32.dp))

            Button(
                onClick = { onProcess(title) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
            ) {
                Text("Process & View Result")
            }
        }
    }
}

@Composable
fun ImagesToPdfScreen(
    onNavigateBack: () -> Unit,
    onProcess: (String) -> Unit,
) {
    GenericToolScreen(
        title = "Images to PDF",
        description = "Select images to convert into a single PDF document.",
        onNavigateBack = onNavigateBack,
        onProcess = onProcess,
    )
}

@Composable
fun PdfToImagesScreen(
    onNavigateBack: () -> Unit,
    onProcess: (String) -> Unit,
) {
    GenericToolScreen(
        title = "PDF to Images",
        description = "Select a PDF file to extract images from each page.",
        onNavigateBack = onNavigateBack,
        onProcess = onProcess,
    )
}

@Composable
fun CompressPdfScreen(
    onNavigateBack: () -> Unit,
    onProcess: (String) -> Unit,
) {
    GenericToolScreen(
        title = "Compress PDF",
        description = "Reduce the file size of your PDF documents.",
        onNavigateBack = onNavigateBack,
        onProcess = onProcess,
    )
}

@Composable
fun CompressImageScreen(
    onNavigateBack: () -> Unit,
    onProcess: (String) -> Unit,
) {
    GenericToolScreen(
        title = "Compress Image",
        description = "Reduce image size while retaining maximum quality.",
        onNavigateBack = onNavigateBack,
        onProcess = onProcess,
    )
}

@Composable
fun RemoveBgScreen(
    onNavigateBack: () -> Unit,
    onProcess: (String) -> Unit,
) {
    GenericToolScreen(
        title = "Remove BG",
        description = "Automatically remove background from your images.",
        onNavigateBack = onNavigateBack,
        onProcess = onProcess,
    )
}

@Composable
fun ExtractAudioScreen(
    onNavigateBack: () -> Unit,
    onProcess: (String) -> Unit,
) {
    GenericToolScreen(
        title = "Extract Audio",
        description = "Extract high-quality audio files from video clips.",
        onNavigateBack = onNavigateBack,
        onProcess = onProcess,
    )
}
