package com.example.spectrum.shizuku

import android.annotation.SuppressLint
import android.content.AttributionSource
import android.content.Context
import android.content.ContextWrapper
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Binder
import android.os.Build
import android.os.HandlerThread
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.Process
import android.util.Log
import androidx.annotation.Keep
import androidx.annotation.RequiresApi
import org.lsposed.hiddenapibypass.HiddenApiBypass
import java.io.IOException
import kotlin.system.exitProcess

/**
 * Privileged Shizuku UserService (runs as shell UID 2000 or root UID 0).
 *
 * Uses Android's hidden `AudioPolicy` + `AudioMix` (`ROUTE_FLAG_LOOP_BACK_RENDER`) to capture
 * internal 16-bit stereo playback PCM *without* muting speakers/headphones and *without* requiring
 * a MediaProjection screen-recording consent prompt.
 *
 * Raw little-endian PCM bytes are streamed over a [ParcelFileDescriptor] pipe to eliminate
 * per-buffer Binder IPC overhead.
 */
@Keep
class ShizukuAudioUserService @Keep constructor(
    private val context: Context,
) : IShizukuAudioService.Stub() {

    private val lock = Any()
    private var audioPolicy: Any? = null
    private var audioManager: AudioManager? = null
    private var policyThread: HandlerThread? = null
    private var recorder: AudioRecord? = null
    private var writerThread: Thread? = null
    private var writePfd: ParcelFileDescriptor? = null

    @Volatile private var running = false
    @Volatile private var status = "idle"
    @Volatile private var actualRateHz = 48000

    init {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                HiddenApiBypass.addHiddenApiExemptions("Landroid/media/")
            } catch (t: Throwable) {
                Log.w(TAG, "HiddenApiBypass exemption failed", t)
            }
        }
    }

    @SuppressLint("MissingPermission")
    override fun startCapture(sampleRateHz: Int): ParcelFileDescriptor? {
        synchronized(lock) {
            stopCaptureLocked("restarting")

            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                status = "Shizuku loopback requires Android 10+"
                return null
            }

            val token = Binder.clearCallingIdentity()
            return try {
                // Shizuku UserService runs as shell UID 2000, but its system Context (and even
                // createPackageContext) inherits AttributionSource(packageName="android", UID 1000).
                // Wrap with ShellAttributionContext so AudioFlinger sees AttributionSource(uid=2000,
                // packageName="com.android.shell") — the exact same trick scrcpy uses!
                val baseCtx = try {
                    context.createPackageContext("com.android.shell", 0)
                } catch (_: Throwable) {
                    context
                }
                val shellCtx: Context = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    ShellAttributionContext(baseCtx)
                } else {
                    baseCtx
                }
                val am = shellCtx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                if (am == null) {
                    status = "AudioManager unavailable"
                    null
                } else {
                    val candidates = intArrayOf(sampleRateHz, 48000, 44100).distinct()
                    var lastErr = "no supported sample rate"
                    var started: ParcelFileDescriptor? = null
                    for (rate in candidates) {
                        try {
                            started = startWithRate(shellCtx, am, rate)
                            if (started != null) break
                        } catch (t: Throwable) {
                            val cause = t.cause ?: t
                            lastErr = "${cause.javaClass.simpleName}: ${cause.message}"
                            Log.w(TAG, "startWithRate($rate) failed: $lastErr", cause)
                            stopCaptureLocked("rate $rate failed")
                        }
                    }
                    if (started == null && !running) {
                        status = "AudioPolicy loopback failed ($lastErr)"
                    }
                    started
                }
            } finally {
                Binder.restoreCallingIdentity(token)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun startWithRate(shellCtx: Context, am: AudioManager, sampleRateHz: Int): ParcelFileDescriptor? {
        // 1. Build AudioMixingRule matching media, game, and unknown playback usages
        val ruleCls = Class.forName("android.media.audiopolicy.AudioMixingRule")
        val ruleBuilderCls = Class.forName("android.media.audiopolicy.AudioMixingRule\$Builder")
        val ruleMatchUsage = ruleCls.getField("RULE_MATCH_ATTRIBUTE_USAGE").getInt(null)
        val ruleBuilder = ruleBuilderCls.getDeclaredConstructor().newInstance()
        val addRule = ruleBuilderCls.getMethod("addRule", AudioAttributes::class.java, Int::class.javaPrimitiveType)

        for (usage in intArrayOf(
            AudioAttributes.USAGE_MEDIA,
            AudioAttributes.USAGE_GAME,
            AudioAttributes.USAGE_UNKNOWN,
        )) {
            val attrs = AudioAttributes.Builder().setUsage(usage).build()
            addRule.invoke(ruleBuilder, attrs, ruleMatchUsage)
        }

        // Note: Do NOT enable allowPrivilegedPlaybackCapture(true) — AOSP caps privileged capture
        // mixes to 16 kHz mono (Live Caption restriction) and rejects 44.1/48 kHz stereo PCM.
        val mixingRule = ruleBuilderCls.getMethod("build").invoke(ruleBuilder)

        // 2. Build AudioFormat (stereo 16-bit PCM)
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(sampleRateHz)
            .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
            .build()

        // 3. Build AudioMix with ROUTE_FLAG_LOOP_BACK_RENDER (0x3) so speakers/headphones stay active
        val mixCls = Class.forName("android.media.audiopolicy.AudioMix")
        val mixBuilderCls = Class.forName("android.media.audiopolicy.AudioMix\$Builder")
        val routeFlagRender = try {
            mixCls.getField("ROUTE_FLAG_LOOP_BACK_RENDER").getInt(null)
        } catch (_: Throwable) {
            // Do NOT fall back to ROUTE_FLAG_LOOP_BACK alone because that mutes device speakers!
            status = "ROUTE_FLAG_LOOP_BACK_RENDER unavailable on this Android build"
            return null
        }

        val mixBuilder = mixBuilderCls.getDeclaredConstructor(ruleCls).newInstance(mixingRule)
        mixBuilderCls.getMethod("setFormat", AudioFormat::class.java).invoke(mixBuilder, format)
        mixBuilderCls.getMethod("setRouteFlags", Int::class.javaPrimitiveType).invoke(mixBuilder, routeFlagRender)
        val audioMix = mixBuilderCls.getMethod("build").invoke(mixBuilder)

        // 4. Build and register AudioPolicy with shell package Context + valid Looper
        val policyCls = Class.forName("android.media.audiopolicy.AudioPolicy")
        val policyBuilderCls = Class.forName("android.media.audiopolicy.AudioPolicy\$Builder")
        val policyBuilder = policyBuilderCls.getDeclaredConstructor(Context::class.java).newInstance(shellCtx)
        policyBuilderCls.getMethod("addMix", mixCls).invoke(policyBuilder, audioMix)

        val looper = Looper.getMainLooper() ?: HandlerThread("PrysmAudioPolicy").also {
            it.start()
            policyThread = it
        }.looper
        policyBuilderCls.getMethod("setLooper", Looper::class.java).invoke(policyBuilder, looper)
        val policy = policyBuilderCls.getMethod("build").invoke(policyBuilder)

        val regResult = am.javaClass
            .getMethod("registerAudioPolicy", policyCls)
            .invoke(am, policy) as Int
        if (regResult != 0) {
            status = "registerAudioPolicy returned $regResult"
            policyThread?.quitSafely()
            policyThread = null
            return null
        }

        audioManager = am
        audioPolicy = policy

        // 5. Build AudioRecord bound to the loopback mix using shellCtx so AudioFlinger
        // sees AttributionSource{uid=2000, packageName="com.android.shell"} instead of "android".
        val registration = mixCls.getMethod("getRegistration").invoke(audioMix) as String
        val attrsBuilder = AudioAttributes.Builder()
        attrsBuilder.javaClass
            .getMethod("setInternalCapturePreset", Int::class.javaPrimitiveType)
            .invoke(attrsBuilder, MediaRecorder.AudioSource.REMOTE_SUBMIX)
        val addTag = attrsBuilder.javaClass.getMethod("addTag", String::class.java)
        addTag.invoke(attrsBuilder, "addr=$registration")
        addTag.invoke(attrsBuilder, "fixedVolume")
        val recAttrs = attrsBuilder.build()

        val minBuf = AudioRecord.getMinBufferSize(
            sampleRateHz,
            AudioFormat.CHANNEL_IN_STEREO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(4096)

        val recBuilder = AudioRecord.Builder()
            .setAudioFormat(format)
            .setBufferSizeInBytes(minBuf * 2)
        recBuilder.javaClass
            .getMethod("setAudioAttributes", AudioAttributes::class.java)
            .invoke(recBuilder, recAttrs)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            recBuilder.setContext(shellCtx)
        }
        val rec: AudioRecord = try {
            recBuilder.build()
        } catch (t: Throwable) {
            Log.w(TAG, "Direct shellCtx AudioRecord.Builder failed (pkg=${shellCtx.packageName})", t)
            unregisterPolicyLocked()
            throw t
        }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            try { rec.release() } catch (_: Exception) {}
            status = "AudioRecord sink failed to initialize"
            unregisterPolicyLocked()
            return null
        }

        rec.startRecording()
        val pipe = ParcelFileDescriptor.createPipe()
        val readEnd = pipe[0]
        val writeEnd = pipe[1]

        recorder = rec
        writePfd = writeEnd
        actualRateHz = rec.sampleRate.takeIf { it > 0 } ?: sampleRateHz
        running = true
        status = "capturing Shizuku 16-bit PCM ($actualRateHz Hz)"

        val outStream = ParcelFileDescriptor.AutoCloseOutputStream(writeEnd)
        writerThread = Thread({
            val shorts = ShortArray(2048)
            val bytes = ByteArray(shorts.size * 2)
            try {
                while (running) {
                    val n = try {
                        rec.read(shorts, 0, shorts.size)
                    } catch (e: Exception) {
                        Log.w(TAG, "AudioRecord.read failed", e)
                        -1
                    }
                    if (n > 0) {
                        var bi = 0
                        for (i in 0 until n) {
                            val s = shorts[i].toInt()
                            bytes[bi++] = (s and 0xFF).toByte()
                            bytes[bi++] = ((s ushr 8) and 0xFF).toByte()
                        }
                        outStream.write(bytes, 0, bi)
                    } else if (n < 0) {
                        break
                    }
                }
            } catch (_: IOException) {
                // Client closed pipe or died — trigger cleanup below
            } finally {
                try { outStream.close() } catch (_: Exception) {}
                if (running) {
                    val t = Binder.clearCallingIdentity()
                    try {
                        synchronized(lock) { stopCaptureLocked("pipe closed") }
                    } finally {
                        Binder.restoreCallingIdentity(t)
                    }
                }
            }
        }, "ShizukuPcmWriter").apply {
            isDaemon = true
            start()
        }

        return readEnd
    }

    override fun stopCapture() {
        val token = Binder.clearCallingIdentity()
        try {
            synchronized(lock) {
                stopCaptureLocked("stopped")
            }
        } finally {
            Binder.restoreCallingIdentity(token)
        }
    }

    override fun getStatus(): String = status

    override fun getActualSampleRate(): Int = actualRateHz

    override fun destroy() {
        val token = Binder.clearCallingIdentity()
        try {
            synchronized(lock) {
                stopCaptureLocked("destroyed")
            }
        } finally {
            Binder.restoreCallingIdentity(token)
        }
        exitProcess(0)
    }

    private fun stopCaptureLocked(reason: String) {
        running = false
        val rec = recorder
        recorder = null
        try { rec?.stop() } catch (_: Exception) {}

        val pfd = writePfd
        writePfd = null
        try { pfd?.close() } catch (_: Exception) {}

        val t = writerThread
        writerThread = null
        if (t != null && t !== Thread.currentThread()) {
            try { t.join(500) } catch (_: InterruptedException) {}
        }

        try { rec?.release() } catch (_: Exception) {}
        unregisterPolicyLocked()
        status = reason
    }

    private fun unregisterPolicyLocked() {
        val am = audioManager
        val policy = audioPolicy
        audioManager = null
        audioPolicy = null
        if (am != null && policy != null) {
            try {
                val policyCls = Class.forName("android.media.audiopolicy.AudioPolicy")
                am.javaClass.getMethod("unregisterAudioPolicy", policyCls).invoke(am, policy)
            } catch (t: Throwable) {
                Log.w(TAG, "unregisterAudioPolicy failed", t)
            }
        }
        val ht = policyThread
        policyThread = null
        try { ht?.quitSafely() } catch (_: Exception) {}
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private class ShellAttributionContext(base: Context) : ContextWrapper(base) {
        private val shellAttr: AttributionSource = AttributionSource.Builder(Process.myUid())
            .setPackageName(SHELL_PACKAGE)
            .build()

        override fun getPackageName(): String = SHELL_PACKAGE

        override fun getOpPackageName(): String = SHELL_PACKAGE

        override fun getAttributionSource(): AttributionSource = shellAttr
    }

    private companion object {
        const val TAG = "ShizukuAudioUserSvc"
        const val SHELL_PACKAGE = "com.android.shell"
    }
}
