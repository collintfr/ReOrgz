package com.collintfr.reorgz.alarm

import android.annotation.SuppressLint
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.VibratorManager
import com.collintfr.reorgz.R
import com.collintfr.reorgz.app

/** Plays the alarm sound at the phone's alarm volume, and shows the alarm screen until the alarm stops. */
class RingService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private var playing: String? = null
    private val vibrator by lazy { getSystemService(VibratorManager::class.java).defaultVibrator }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val ring = app.alarms.data.state.ringing
        startForeground(Notifications.RINGING_ID, Notifications.ringing(this, ring), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        if (ring == null) { stopSelf(); return START_NOT_STICKY }
        isRunning = true
        val quiet = intent?.getIntExtra(QUIET, 0) ?: 0
        if (quiet > 0) {
            // The user holds the phone to scan something, so play softly and don't shake it.
            handler.removeCallbacksAndMessages(null)
            player?.setVolume(SOFT, SOFT)
            vibrator.cancel()
            handler.postDelayed({ player?.setVolume(1f, 1f); vibrate() }, quiet * 1000L)
        } else if (playing != ring.key() || player == null) {
            silence()
            play(ring.sound)
            playing = ring.key()
        }
        return START_STICKY
    }

    private fun play(sound: String) {
        player = open(sound) ?: open(DEFAULT_SOUND)
        player?.start()
        vibrate()
    }

    private fun vibrate() {
        val pattern = VibrationEffect.createWaveform(longArrayOf(0, 600, 900), 0)
        if (Build.VERSION.SDK_INT >= 33) vibrator.vibrate(pattern, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM))
        else @Suppress("DEPRECATION") vibrator.vibrate(pattern, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
    }

    private fun open(sound: String): MediaPlayer? = runCatching {
        MediaPlayer().apply {
            setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            setWakeMode(this@RingService, PowerManager.PARTIAL_WAKE_LOCK)
            val id = SOUNDS[sound]
            if (id != null) resources.openRawResourceFd(id).use { setDataSource(it.fileDescriptor, it.startOffset, it.length) }
            else setDataSource(this@RingService, Uri.parse(sound))
            isLooping = true
            prepare()
        }
    }.getOrNull()

    private fun silence() {
        handler.removeCallbacksAndMessages(null)
        player?.release()
        player = null
        vibrator.cancel()
    }

    override fun onDestroy() {
        silence()
        isRunning = false
        super.onDestroy()
    }

    companion object {
        private const val QUIET = "quiet"
        private const val SOFT = 0.1f
        const val DEFAULT_SOUND = "gentle_guitar"
        val SOUNDS = linkedMapOf(
            "gentle_guitar" to R.raw.gentle_guitar, "kalimba" to R.raw.kalimba, "classic_alarm" to R.raw.classic_alarm,
            "alarm_clock" to R.raw.alarm_clock, "air_horn" to R.raw.air_horn, "rooster" to R.raw.rooster,
        )

        @SuppressLint("StaticFieldLeak")
        @Volatile var isRunning = false
            private set

        fun start(context: Context) { context.startForegroundService(Intent(context, RingService::class.java)) }
        fun quiet(context: Context, seconds: Int) { context.startForegroundService(Intent(context, RingService::class.java).putExtra(QUIET, seconds)) }
        fun stop(context: Context) { context.stopService(Intent(context, RingService::class.java)) }
    }
}
