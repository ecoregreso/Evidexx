package com.example.ui.recorder

import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.recorder.ForensicRecorderEngine

@Composable
fun CameraRecordingPreview(engine: ForensicRecorderEngine) {
    val flow = engine.videoPreview ?: return
    val preview by flow.collectAsState()
    preview?.let { Image(it.asImageBitmap(), "Live camera preview", contentScale = ContentScale.Fit,
        modifier = Modifier.fillMaxWidth().height(220.dp).testTag("camera_preview")) }
}
