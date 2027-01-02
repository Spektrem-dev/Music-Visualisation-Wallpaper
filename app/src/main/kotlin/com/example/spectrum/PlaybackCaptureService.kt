package com.example.spectrum

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log

/**
 * Optional foreground service (Android 10+) capturing 16-bit device playback PCM via [AudioPlaybackCaptureConfiguration].
 * Off by default — started only after explicit user consent in [PlaybackCaptureActivity], and stopped cleanly via
 * the notification "Stop" action or Settings/Help toggles.
 *
 * Some apps opt out (`ALLOW_CAPTURE_BY_NONE`), in which case Android delivers silence for those streams.
 */
class PlaybackCaptureService : Service() {

    companion object {
        const val ACTION_START = "com.example.spectrum.action.PLAYBACK_START"
        const val ACTION_STOP = "com.example.spectrum.action.PLAYBACK_STOP"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        private const val CHANNEL_ID = "playback_capture"
        private const val NOTIF_ID = 4201
        private const val SAMPLE_RATE = 44100
        private const val TAG = "PlaybackCaptureService"

        fun stop(context: Context) {
            try {
                context.stopService(Intent(context, PlaybackCaptureService::class.java))
            } catch (_: Exception) {
            }
            PlaybackCaptureHub.markStopped()
        }
    }

    private var projection: MediaProjection? = null
    private var recorder: AudioRecord? = null
    private var reader: Thread? = null
    @Volatile private var running = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopCapture("stopped by user (using 8-bit Visualizer)")
            stopSelf()
            return START_NOT_STICKY
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            PlaybackCaptureHub.markStopped("16-bit playback capture requires Android 10+")
            stopSelf()
            return START_NOT_STICKY
        }

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        @Suppress("DEPRECATION")
        val data: Intent? = if (Build.VERSION.SDK_INT >= 33) {
            intent?.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        }
        if (resultCode == 0 || data == null) {
            PlaybackCaptureHub.markStopped("playback capture cancelled")
            stopSelf()
            return START_NOT_STICKY
        }

        startForegroundCompat()
        startCapture(resultCode, data)
        return START_NOT_STICKY
    }

    private fun startForegroundCompat() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        val ch = NotificationChannel(CHANNEL_ID, "16-bit Audio Capture", NotificationManager.IMPORTANCE_LOW).apply {
            description = "Active while Prysm uses optional 16-bit playback audio capture."
            setShowBadge(false)
        }
        nm.createNotificationChannel(ch)
        val stopIntent = PendingIntent.getService(
            this,
            0,
            Intent(this, PlaybackCaptureService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val openIntent = PendingIntent.getActivity(
            this,
            1,
            ChooserActivity.createIntent(this, ChooserActivity.TAB_SYSTEM),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notif = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("Prysm 16-bit audio capture")
            .setContentText("Reading playback audio for true quiet-vs-loud dynamics.")
            .setContentIntent(openIntent)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Stop", stopIntent).build())
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    private fun startCapture(resultCode: Int, data: Intent) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            PlaybackCaptureHub.markStopped("RECORD_AUDIO permission not granted")
            stopSelf()
            return
        }
        stopCapture()
        try {
            val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val proj = mgr.getMediaProjection(resultCode, data)
            if (proj == null) {
                PlaybackCaptureHub.markStopped("MediaProjection unavailable")
                stopSelf()
                return
            }
            proj.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    stopCapture("playback capture stopped by system")
                    stopSelf()
                }
            }, Handler(Looper.getMainLooper()))

            val cfg = AudioPlaybackCaptureConfiguration.Builder(proj)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .build()

            val fmt = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                .build()

            val minBuf = AudioRecord.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_STEREO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(4096)

            val rec = AudioRecord.Builder()
                .setAudioFormat(fmt)
                .setBufferSizeInBytes(minBuf * 2)
                .setAudioPlaybackCaptureConfig(cfg)
                .build()

            rec.startRecording()
            projection = proj
            recorder = rec
            running = true
            PlaybackCaptureHub.markStarted(SAMPLE_RATE)

            reader = Thread({
                val buf = ShortArray(2048)
                while (running) {
                    val n = try {
                        rec.read(buf, 0, buf.size)
                    } catch (e: Exception) {
                        Log.w(TAG, "AudioRecord.read failed", e)
                        -1
                    }
                    if (n > 0) {
                        PlaybackCaptureHub.pushStereoPcm16(buf, n)
                    } else if (n < 0) {
                        break
                    }
                }
            }, "PlaybackCaptureReader").also { it.start() }
        } catch (t: Throwable) {
            com.example.spectrum.aurora.gl.AuroraDiagnostics.error("PlaybackCaptureService failed to start", t)
            stopCapture("playback capture failed: ${t.javaClass.simpleName}")
            stopSelf()
        }
    }

    private fun stopCapture(reason: String = "off (using 8-bit Visualizer)") {
        running = false
        // Stop first so any blocking read() wakes immediately, join reader, then release native AudioRecord safely
        val rec = recorder
        recorder = null
        try { rec?.stop() } catch (_: Exception) {}
        val t = reader
        reader = null
        if (t != null && t !== Thread.currentThread()) {
            try { t.join(500) } catch (_: InterruptedException) {}
        }
        try { rec?.release() } catch (_: Exception) {}
        try { projection?.stop() } catch (_: Exception) {}
        projection = null
        PlaybackCaptureHub.markStopped(reason)
    }

    override fun onDestroy() {
        stopCapture()
        super.onDestroy()
    }
}
