package com.example.service

import android.media.AudioManager
import android.media.ToneGenerator
import kotlinx.coroutines.delay

/** Local sound only. Starting a tone cannot prove that the remote participant heard it. */
internal interface CallNoticePlayer {
    suspend fun playLocalNotice(onStarted: () -> Unit)
}

internal class DeviceCallNoticePlayer : CallNoticePlayer {
    override suspend fun playLocalNotice(onStarted: () -> Unit) {
        val tone = ToneGenerator(AudioManager.STREAM_MUSIC, 70)
        try {
            check(tone.startTone(ToneGenerator.TONE_PROP_BEEP, 600)) { "Android did not start local notice generation." }
            onStarted()
            delay(650)
        } finally {
            try { tone.stopTone() } finally { tone.release() }
        }
    }
}
