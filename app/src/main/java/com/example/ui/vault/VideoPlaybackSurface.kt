package com.example.ui.vault

import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView

@Composable
fun VideoPlaybackSurface(player: AudioTimelinePlayer) {
    DisposableEffect(player) { onDispose { player.setVideoSurface(null) } }
    key(player) { AndroidView(factory = { context -> SurfaceView(context).apply {
        holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) { player.setVideoSurface(holder.surface) }
            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) { player.setVideoSurface(holder.surface) }
            override fun surfaceDestroyed(holder: SurfaceHolder) { player.setVideoSurface(null) }
        })
    } }, modifier = Modifier.fillMaxWidth().height(220.dp).testTag("video_playback")) }
}
