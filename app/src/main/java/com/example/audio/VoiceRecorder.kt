package com.example.audio

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

class VoiceRecorder(private val context: Context) {

    private var recorder: MediaRecorder? = null
    private var outputFile: File? = null
    private var meteringJob: Job? = null

    private val _amplitude = MutableStateFlow(0f)
    val amplitude: StateFlow<Float> = _amplitude.asStateFlow()

    private val _elapsedSeconds = MutableStateFlow(0)
    val elapsedSeconds: StateFlow<Int> = _elapsedSeconds.asStateFlow()

    fun startRecording(scope: CoroutineScope): Result<Unit> {
        stopInternal(deleteFile = true)
        return try {
            val file = File(context.cacheDir, "remindme_voice_${System.currentTimeMillis()}.m4a")
            outputFile = file

            val mediaRecorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(context)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }

            mediaRecorder.apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioSamplingRate(16000)
                setAudioEncodingBitRate(64000)
                setOutputFile(file.absolutePath)
                prepare()
                start()
            }
            recorder = mediaRecorder

            val startMs = System.currentTimeMillis()
            meteringJob = scope.launch(Dispatchers.Default) {
                while (isActive && recorder != null) {
                    val maxAmp = try {
                        recorder?.maxAmplitude ?: 0
                    } catch (_: Exception) {
                        0
                    }
                    _amplitude.value = (maxAmp / 32767f).coerceIn(0.05f, 1f)
                    _elapsedSeconds.value = ((System.currentTimeMillis() - startMs) / 1000L).toInt()
                    delay(70L)
                }
            }
            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start audio recording", e)
            stopInternal(deleteFile = true)
            Result.failure(e)
        }
    }

    fun stopAndReadBytes(): Result<ByteArray> {
        return try {
            meteringJob?.cancel()
            meteringJob = null
            recorder?.apply {
                try {
                    stop()
                } catch (e: RuntimeException) {
                    Log.w(TAG, "MediaRecorder stop warning (very short audio)", e)
                }
                release()
            }
            recorder = null
            _amplitude.value = 0f
            _elapsedSeconds.value = 0

            val file = outputFile
            outputFile = null
            if (file != null && file.exists() && file.length() > 0L) {
                val bytes = file.readBytes()
                file.delete()
                Result.success(bytes)
            } else {
                file?.delete()
                Result.failure(IllegalStateException("Could not record audio. Please tap the mic and speak clearly."))
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed stopping audio recording", e)
            stopInternal(deleteFile = true)
            Result.failure(e)
        }
    }

    fun cancelRecording() {
        stopInternal(deleteFile = true)
    }

    private fun stopInternal(deleteFile: Boolean) {
        meteringJob?.cancel()
        meteringJob = null
        try {
            recorder?.stop()
        } catch (_: Exception) {
        }
        try {
            recorder?.release()
        } catch (_: Exception) {
        }
        recorder = null
        _amplitude.value = 0f
        _elapsedSeconds.value = 0
        if (deleteFile) {
            outputFile?.delete()
            outputFile = null
        }
    }

    private companion object {
        const val TAG = "VoiceRecorder"
    }
}
