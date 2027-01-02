package com.example.spectrum.shizuku

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.util.Log
import com.example.spectrum.PlaybackCaptureHub
import rikka.shizuku.Shizuku
import java.io.IOException

/**
 * App-process client managing optional Shizuku-powered 16-bit internal loopback audio capture.
 *
 * Streams raw stereo PCM from [ShizukuAudioUserService] over a kernel pipe directly into
 * [PlaybackCaptureHub] so both Spectrum and Aurora automatically switch to 16-bit dynamics and
 * release `Visualizer(0)` without any screen-recording dialog or foreground notification.
 *
 * Automatically falls back to `Visualizer(0)` if Shizuku isn't running, isn't permitted, or fails.
 */
object ShizukuAudioClient {
    private const val TAG = "ShizukuAudioClient"
    private const val REQ_SHIZUKU_PERM = 5101
    private const val DEFAULT_SAMPLE_RATE = 48000

    private val lock = Any()
    private var service: IShizukuAudioService? = null
    private var readerThread: Thread? = null
    private var readPfd: ParcelFileDescriptor? = null
    private var boundArgs: Shizuku.UserServiceArgs? = null
    private var listenerRegistered = false

    @Volatile private var running = false
    @Volatile private var pendingStartAppContext: Context? = null
    @Volatile var shizukuActive: Boolean = false
        private set

    private val permissionListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode == REQ_SHIZUKU_PERM) {
            val ctx = pendingStartAppContext
            pendingStartAppContext = null
            if (grantResult == PackageManager.PERMISSION_GRANTED && ctx != null) {
                bindAndStart(ctx)
            } else {
                PlaybackCaptureHub.markStopped("Shizuku permission denied (using 8-bit Visualizer)")
            }
        }
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        Log.w(TAG, "Shizuku binder died — falling back to Visualizer(0)")
        stopInternal("Shizuku stopped (using 8-bit Visualizer)", unbind = false)
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val svc = IShizukuAudioService.Stub.asInterface(binder)
            synchronized(lock) { service = svc }
            if (svc == null) {
                stopInternal("Shizuku service unavailable (using 8-bit Visualizer)", unbind = true)
                return
            }
            // Start AudioPolicy loopback on a background thread so UI never stalls
            Thread({
                startStreaming(svc)
            }, "ShizukuAudioStart").apply {
                isDaemon = true
                start()
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            val wasActive = running || shizukuActive
            if (wasActive) {
                stopInternal("Shizuku disconnected (using 8-bit Visualizer)", unbind = false)
            } else {
                synchronized(lock) { service = null }
            }
        }
    }

    /** True when the Shizuku service binder is running and reachable on this device. */
    fun isShizukuRunning(): Boolean = try {
        Shizuku.pingBinder()
    } catch (_: Throwable) {
        false
    }

    /** True when Shizuku is running and already granted permission to Prysm. */
    fun hasPermission(): Boolean = try {
        Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (_: Throwable) {
        false
    }

    /** Human-readable availability string for System & Health. */
    fun availabilityLabel(): String = when {
        shizukuActive -> "Active (no screen-recording prompt)"
        !isShizukuRunning() -> "Shizuku not running"
        !hasPermission() -> "Shizuku ready · tap to authorize"
        else -> "Shizuku ready · no prompt needed"
    }

    /**
     * Starts Shizuku 16-bit loopback capture. If Shizuku permission hasn't been granted yet,
     * requests it and starts automatically once approved.
     *
     * Returns false only when Shizuku isn't running at all.
     */
    fun start(context: Context): Boolean {
        val app = context.applicationContext
        ensureListeners()
        if (!isShizukuRunning()) {
            PlaybackCaptureHub.markStopped("Shizuku not running (using 8-bit Visualizer)")
            return false
        }
        return try {
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                bindAndStart(app)
            } else {
                pendingStartAppContext = app
                Shizuku.requestPermission(REQ_SHIZUKU_PERM)
            }
            true
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to request/start Shizuku capture", t)
            PlaybackCaptureHub.markStopped("Shizuku failed: ${t.javaClass.simpleName}")
            false
        }
    }

    fun stop() {
        pendingStartAppContext = null
        stopInternal("off (using 8-bit Visualizer)", unbind = true)
    }

    private fun ensureListeners() {
        synchronized(lock) {
            if (listenerRegistered) return
            try {
                Shizuku.addRequestPermissionResultListener(permissionListener)
                Shizuku.addBinderDeadListener(binderDeadListener)
                listenerRegistered = true
            } catch (t: Throwable) {
                Log.w(TAG, "Could not register Shizuku listeners", t)
            }
        }
    }

    private fun bindAndStart(app: Context) {
        synchronized(lock) {
            val existing = service
            if (existing != null) {
                Thread({ startStreaming(existing) }, "ShizukuAudioRestart").apply {
                    isDaemon = true
                    start()
                }
                return
            }
            val args = Shizuku.UserServiceArgs(ComponentName(app, ShizukuAudioUserService::class.java))
                .daemon(false)
                .processNameSuffix("shizuku_audio")
                .debuggable(false)
                .version(1)
            boundArgs = args
            try {
                Shizuku.bindUserService(args, serviceConnection)
            } catch (t: Throwable) {
                Log.w(TAG, "bindUserService failed", t)
                PlaybackCaptureHub.markStopped("Shizuku bind failed: ${t.javaClass.simpleName}")
            }
        }
    }

    private fun startStreaming(svc: IShizukuAudioService) {
        val pfd = try {
            svc.startCapture(DEFAULT_SAMPLE_RATE)
        } catch (t: Throwable) {
            Log.w(TAG, "startCapture IPC failed", t)
            stopInternal("Shizuku error: ${t.javaClass.simpleName}", unbind = true)
            return
        }
        if (pfd == null) {
            val remoteStatus = try { svc.status } catch (_: Throwable) { "unknown error" }
            stopInternal("Shizuku unavailable: $remoteStatus", unbind = true)
            return
        }

        val rate = try { svc.actualSampleRate.takeIf { it > 0 } ?: DEFAULT_SAMPLE_RATE } catch (_: Throwable) {
            DEFAULT_SAMPLE_RATE
        }

        synchronized(lock) {
            stopReaderLocked()
            readPfd = pfd
            running = true
            shizukuActive = true
        }
        PlaybackCaptureHub.markStarted(rate, label = "capturing Shizuku 16-bit PCM ($rate Hz)")

        val input = ParcelFileDescriptor.AutoCloseInputStream(pfd)
        val t = Thread({
            val rawBytes = ByteArray(4096)
            val shorts = ShortArray(2048)
            val decoder = Pcm16PipeDecoder()
            try {
                while (running) {
                    val n = input.read(rawBytes)
                    if (n <= 0) break
                    val sampleCount = decoder.decode(rawBytes, n, shorts)
                    if (sampleCount > 0) {
                        PlaybackCaptureHub.pushStereoPcm16(shorts, sampleCount)
                    }
                }
            } catch (_: IOException) {
                // Pipe closed on stop
            } finally {
                try { input.close() } catch (_: Exception) {}
                if (running) {
                    stopInternal("Shizuku stream ended (using 8-bit Visualizer)", unbind = true)
                }
            }
        }, "ShizukuPcmReader").apply {
            isDaemon = true
            start()
        }
        synchronized(lock) { readerThread = t }
    }

    private fun stopInternal(reason: String, unbind: Boolean) {
        val svcToStop: IShizukuAudioService?
        val argsToUnbind: Shizuku.UserServiceArgs?
        synchronized(lock) {
            running = false
            shizukuActive = false
            svcToStop = service
            if (unbind) {
                service = null
                argsToUnbind = boundArgs
                boundArgs = null
            } else {
                argsToUnbind = null
            }
            stopReaderLocked()
        }

        if (svcToStop != null) {
            Thread({
                try { svcToStop.stopCapture() } catch (_: Throwable) {}
                if (argsToUnbind != null) {
                    try { Shizuku.unbindUserService(argsToUnbind, serviceConnection, true) } catch (_: Throwable) {}
                }
            }, "ShizukuAudioStop").apply {
                isDaemon = true
                start()
            }
        }
        PlaybackCaptureHub.markStopped(reason)
    }

    private fun stopReaderLocked() {
        val pfd = readPfd
        readPfd = null
        try { pfd?.close() } catch (_: Exception) {}
        val t = readerThread
        readerThread = null
        if (t != null && t !== Thread.currentThread()) {
            try { t.join(300) } catch (_: InterruptedException) {}
        }
    }
}
