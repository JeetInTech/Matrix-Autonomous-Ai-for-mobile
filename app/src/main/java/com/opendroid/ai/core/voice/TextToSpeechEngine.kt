package com.opendroid.ai.core.voice

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.opendroid.ai.data.repository.SettingsRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.launch
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * Single-voice output engine for Matrix One using offline Kokoro-82M ONNX exclusively.
 */
class TextToSpeechEngine(
    context: Context,
    @Suppress("UNUSED_PARAMETER") settingsRepository: SettingsRepository,
    dispatcher: CoroutineDispatcher = Executors.newSingleThreadExecutor { r ->
        Thread(r, "MatrixKokoroWorker").apply { isDaemon = true }
    }.asCoroutineDispatcher()
) {
    private val kokoroEngine = KokoroTtsEngine(context)
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val mainHandler = Handler(Looper.getMainLooper())

    private val generation = AtomicLong()
    private val speakLock = Any()

    /** Called on the main thread with the id speak() returned, when that utterance ends. */
    var onCompletionListener: ((utteranceId: String) -> Unit)? = null

    fun prewarmKokoroAsync() {
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            runCatching { kokoroEngine.prewarmSession() }
        }
    }

    /**
     * Speaks [text] via Kokoro ONNX and invokes [onCompletionListener] with [utteranceId] once done.
     */
    fun speak(text: String, utteranceId: String = UUID.randomUUID().toString()): String {
        val speechGeneration = synchronized(speakLock) {
            val next = generation.incrementAndGet()
            kokoroEngine.stop()
            next
        }
        scope.launch {
            kokoroEngine.ensureBundledAssetsReady()
            if (kokoroEngine.isReady() && generation.get() == speechGeneration) {
                kokoroEngine.speakBlocking(text)
            }
            if (generation.get() == speechGeneration) {
                mainHandler.post { onCompletionListener?.invoke(utteranceId) }
            }
        }
        return utteranceId
    }

    fun isKokoroReady(): Boolean = kokoroEngine.isReady()

    fun downloadKokoroVoicePack(onProgress: (Int, String) -> Unit): Boolean =
        kokoroEngine.downloadVoicePack(onProgress)

    /** Silences Kokoro playback in progress. */
    fun stop() {
        generation.incrementAndGet()
        scope.coroutineContext.cancelChildren()
        kokoroEngine.stop()
    }

    fun destroy() {
        generation.incrementAndGet()
        scope.cancel()
        kokoroEngine.release()
    }
}
