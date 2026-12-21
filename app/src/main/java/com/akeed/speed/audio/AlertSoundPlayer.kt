package com.akeed.speed.audio

import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Handler
import android.os.Looper

class AlertSoundPlayer {

    private val handler = Handler(Looper.getMainLooper())
    private val toneGenerator: ToneGenerator? = runCatching {
        ToneGenerator(AudioManager.STREAM_ALARM, 100)
    }.getOrNull()
    private var remainingBeeps = 0

    private val beepRunnable = object : Runnable {
        override fun run() {
            if (remainingBeeps <= 0) return
            remainingBeeps -= 1
            toneGenerator?.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 450)
            handler.postDelayed(this, 560L)
        }
    }

    fun playAlarm() {
        handler.removeCallbacks(beepRunnable)
        toneGenerator?.stopTone()
        remainingBeeps = 3
        handler.post(beepRunnable)
    }

    fun stop() {
        remainingBeeps = 0
        handler.removeCallbacks(beepRunnable)
        toneGenerator?.stopTone()
    }

    fun release() {
        stop()
        toneGenerator?.release()
    }
}
