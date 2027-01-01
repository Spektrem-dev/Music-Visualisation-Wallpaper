package com.example.spectrum

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast

/**
 * Transparent consent launcher for optional 16-bit [PlaybackCaptureService].
 * Requests [Manifest.permission.RECORD_AUDIO] if missing, then shows Android's MediaProjection dialog.
 */
class PlaybackCaptureActivity : Activity() {
    companion object {
        private const val REQ_AUDIO = 41
        private const val REQ_PROJECTION = 42
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            Toast.makeText(this, "16-bit playback capture requires Android 10 or newer.", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_AUDIO)
        } else {
            requestProjection()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        if (requestCode == REQ_AUDIO) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                requestProjection()
            } else {
                Toast.makeText(this, "Audio permission is required for 16-bit playback capture.", Toast.LENGTH_SHORT).show()
                finish()
            }
        }
    }

    private fun requestProjection() {
        val mgr = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        @Suppress("DEPRECATION")
        startActivityForResult(mgr.createScreenCaptureIntent(), REQ_PROJECTION)
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_PROJECTION) {
            if (resultCode == RESULT_OK && data != null) {
                val svc = Intent(this, PlaybackCaptureService::class.java)
                    .setAction(PlaybackCaptureService.ACTION_START)
                    .putExtra(PlaybackCaptureService.EXTRA_RESULT_CODE, resultCode)
                    .putExtra(PlaybackCaptureService.EXTRA_RESULT_DATA, data)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startForegroundService(svc)
                } else {
                    startService(svc)
                }
                Toast.makeText(this, "16-bit playback capture enabled.", Toast.LENGTH_SHORT).show()
            } else {
                PlaybackCaptureHub.markStopped("playback capture permission cancelled")
            }
            finish()
        }
    }
}
