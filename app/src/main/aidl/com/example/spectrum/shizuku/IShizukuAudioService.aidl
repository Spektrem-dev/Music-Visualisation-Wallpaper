package com.example.spectrum.shizuku;

import android.os.ParcelFileDescriptor;

interface IShizukuAudioService {
    /**
     * Registers an AudioPolicy loopback mix (ROUTE_FLAG_LOOP_BACK_RENDER) and streams
     * little-endian stereo 16-bit PCM frames into the returned pipe read descriptor.
     * Returns null if capture could not start (inspect getStatus() for details).
     */
    ParcelFileDescriptor startCapture(int sampleRateHz) = 1;

    /** Stops AudioRecord, closes the pipe, and unregisters the AudioPolicy immediately. */
    void stopCapture() = 2;

    /** Human-readable status from the privileged shell process. */
    String getStatus() = 3;

    /** Actual granted sample rate in Hz (e.g. 48000 or 44100). */
    int getActualSampleRate() = 4;

    /** Required Shizuku UserService destroy transaction code. */
    void destroy() = 16777114;
}
