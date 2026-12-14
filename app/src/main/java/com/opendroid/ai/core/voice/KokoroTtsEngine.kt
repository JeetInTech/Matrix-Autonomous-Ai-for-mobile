package com.opendroid.ai.core.voice

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream
import kotlin.math.roundToInt

/**
 * Standalone offline Kokoro-82M neural TTS engine running via ONNX Runtime Android.
 * Sole voice synthesis engine for Matrix One.
 */
class KokoroTtsEngine(private val context: Context) {

    companion object {
        private const val TAG = "KokoroTtsEngine"
        private const val SAMPLE_RATE = 24000
        const val DEFAULT_VOICE = "bm_george"
        const val MODEL_FILENAME = "kokoro-v1.0.onnx"
        const val VOICES_FILENAME = "voices-v1.0.bin"

        const val MODEL_DOWNLOAD_URL =
            "https://github.com/thewh1teagle/kokoro-onnx/releases/download/model-files-v1.1/kokoro-v1.0.onnx"
        const val VOICES_DOWNLOAD_URL =
            "https://github.com/thewh1teagle/kokoro-onnx/releases/download/model-files-v1.1/voices-v1.0.bin"

        // Exact Kokoro v1.0 phoneme character -> token ID vocabulary
        internal val VOCAB: Map<Char, Long> = mapOf(
            ';' to 1L, ':' to 2L, ',' to 3L, '.' to 4L, '!' to 5L, '?' to 6L,
            '—' to 9L, '…' to 10L, '"' to 11L, '(' to 12L, ')' to 13L, '“' to 14L, '”' to 15L,
            ' ' to 16L, '̃' to 17L, 'ʣ' to 18L, 'ʥ' to 19L, 'ʦ' to 20L, 'ʨ' to 21L,
            'ᵝ' to 22L, 'ꭧ' to 23L, 'A' to 24L, 'I' to 25L, 'O' to 31L, 'Q' to 33L,
            'S' to 35L, 'T' to 36L, 'W' to 39L, 'Y' to 41L, 'ᵊ' to 42L,
            'a' to 43L, 'b' to 44L, 'c' to 45L, 'd' to 46L, 'e' to 47L, 'f' to 48L,
            'h' to 50L, 'i' to 51L, 'j' to 52L, 'k' to 53L, 'l' to 54L, 'm' to 55L,
            'n' to 56L, 'o' to 57L, 'p' to 58L, 'q' to 59L, 'r' to 60L, 's' to 61L,
            't' to 62L, 'u' to 63L, 'v' to 64L, 'w' to 65L, 'x' to 66L, 'y' to 67L,
            'z' to 68L, 'ɑ' to 69L, 'ɐ' to 70L, 'ɒ' to 71L, 'æ' to 72L, 'β' to 75L,
            'ɔ' to 76L, 'ɕ' to 77L, 'ç' to 78L, 'ɖ' to 80L, 'ð' to 81L, 'ʤ' to 82L,
            'ə' to 83L, 'ɚ' to 85L, 'ɛ' to 86L, 'ɜ' to 87L, 'ɟ' to 90L, 'ɡ' to 92L,
            'ɥ' to 99L, 'ɨ' to 101L, 'ɪ' to 102L, 'ʝ' to 103L, 'ɯ' to 110L, 'ɰ' to 111L,
            'ŋ' to 112L, 'ɳ' to 113L, 'ɲ' to 114L, 'ɴ' to 115L, 'ø' to 116L, 'ɸ' to 118L,
            'θ' to 119L, 'œ' to 120L, 'ɹ' to 123L, 'ɾ' to 125L, 'ɻ' to 126L, 'ʁ' to 128L,
            'ɽ' to 129L, 'ʂ' to 130L, 'ʃ' to 131L, 'ʈ' to 132L, 'ʧ' to 133L, 'ʊ' to 135L,
            'ʋ' to 136L, 'ʌ' to 138L, 'ɣ' to 139L, 'ɤ' to 140L, 'χ' to 142L, 'ʎ' to 143L,
            'ʒ' to 147L, 'ʔ' to 148L, 'ˈ' to 156L, 'ˌ' to 157L, 'ː' to 158L, 'ʰ' to 162L,
            'ʲ' to 164L, '↓' to 169L, '→' to 171L, '↗' to 172L, '↘' to 173L, 'ᵻ' to 177L
        )

        private val WORD_IPA_LEXICON = mapOf(
            "sir" to "sˈɜː",
            "yes" to "jˈɛs",
            "ok" to "ˌoʊkˈeɪ",
            "okay" to "ˌoʊkˈeɪ",
            "right" to "ɹˈaɪt",
            "away" to "əwˈeɪ",
            "done" to "dˈʌn",
            "matrix" to "mˈeɪtɹɪks",
            "mat" to "mˈæt",
            "online" to "ˌɑːnlˈaɪn",
            "offline" to "ˌɔːflˈaɪn",
            "calling" to "kˈɔːlɪŋ",
            "opening" to "ˈoʊpənɪŋ",
            "closing" to "klˈoʊzɪŋ",
            "searching" to "sˈɜːʧɪŋ",
            "apologies" to "əpˈɑːləʤiz",
            "ready" to "ɹˈɛdi",
            "alarm" to "əlˈɑːɹm",
            "timer" to "tˈaɪmɚ",
            "wifi" to "wˈaɪfaɪ",
            "bluetooth" to "blˈuːtuːθ",
            "flashlight" to "flˈæʃlaɪt",
            "screenshot" to "skɹˈiːnʃɑːt",
            "whatsapp" to "wˈɑtsæp",
            "the" to "ðə",
            "to" to "tuː",
            "for" to "fɔːɹ",
            "you" to "juː",
            "your" to "jɔːɹ",
            "now" to "naʊ",
            "here" to "hɪɹ",
            "is" to "ɪz",
            "are" to "ɑːɹ",
            "i" to "aɪ",
            "it" to "ɪt",
            "am" to "æm",
            "and" to "ænd"
        )

        internal fun textToPhonemes(
            text: String,
            externalDict: Map<String, String>? = null
        ): String {
            val normalized = text
                .replace("°C", " degrees Celsius")
                .replace("°F", " degrees Fahrenheit")
                .replace("%", " percent")
                .replace("'", "")
                .replace("’", "")
                .replace(Regex("""[^a-zA-Z0-9\s.,!?;:\-]"""), " ")
                .trim()
            if (normalized.isEmpty()) return ""

            val out = StringBuilder()
            val tokens = normalized.split(Regex("""(?=[.,!?;:])|(?<=[.,!?;:])|\s+"""))
            for (tok in tokens) {
                val t = tok.trim()
                if (t.isEmpty()) continue
                if (t.length == 1 && t[0] in ".,!?;:") {
                    out.append(t[0]).append(' ')
                    continue
                }
                val word = t.lowercase()
                val dictHit = externalDict?.get(word) ?: WORD_IPA_LEXICON[word]
                if (dictHit != null) {
                    out.append(dictHit).append(' ')
                    continue
                }
                out.append(phonemizeWord(word)).append(' ')
            }
            return out.toString().trim()
        }

        private fun phonemizeWord(word: String): String {
            val sb = StringBuilder()
            var i = 0
            while (i < word.length) {
                val rem = word.substring(i)
                when {
                    rem.startsWith("tion") -> { sb.append("ʃən"); i += 4 }
                    rem.startsWith("sh") -> { sb.append("ʃ"); i += 2 }
                    rem.startsWith("ch") -> { sb.append("ʧ"); i += 2 }
                    rem.startsWith("th") -> { sb.append("θ"); i += 2 }
                    rem.startsWith("ng") -> { sb.append("ŋ"); i += 2 }
                    rem.startsWith("ph") -> { sb.append("f"); i += 2 }
                    rem.startsWith("ee") -> { sb.append("iː"); i += 2 }
                    rem.startsWith("oo") -> { sb.append("uː"); i += 2 }
                    rem.startsWith("er") -> { sb.append("ɚ"); i += 2 }
                    rem.startsWith("ar") -> { sb.append("ɑɹ"); i += 2 }
                    rem.startsWith("or") -> { sb.append("ɔɹ"); i += 2 }
                    rem.startsWith("ai") || rem.startsWith("ay") -> { sb.append("eɪ"); i += 2 }
                    rem.startsWith("ou") || rem.startsWith("ow") -> { sb.append("aʊ"); i += 2 }
                    else -> {
                        val c = word[i]
                        sb.append(
                            when (c) {
                                'a' -> "æ"
                                'c' -> "k"
                                'e' -> if (i == word.length - 1 && word.length > 2) "" else "ɛ"
                                'g' -> "ɡ"
                                'i' -> "ɪ"
                                'j' -> "ʤ"
                                'o' -> "ɑ"
                                'q' -> "k"
                                'r' -> "ɹ"
                                'u' -> "ʌ"
                                'x' -> "ks"
                                'y' -> if (i == word.length - 1) "i" else "j"
                                in '0'..'9' -> digitWord(c)
                                else -> c.toString()
                            }
                        )
                        i += 1
                    }
                }
            }
            return sb.toString()
        }

        private fun digitWord(d: Char): String = when (d) {
            '0' -> "zɪɹoʊ"
            '1' -> "wʌn"
            '2' -> "tuː"
            '3' -> "θɹiː"
            '4' -> "fɔːɹ"
            '5' -> "faɪv"
            '6' -> "sɪks"
            '7' -> "sɛvən"
            '8' -> "eɪt"
            '9' -> "naɪn"
            else -> ""
        }

        internal fun encodePhonemes(phonemes: String): LongArray {
            val ids = ArrayList<Long>(phonemes.length + 2)
            ids.add(0L) // BOS pad
            for (ch in phonemes) {
                val id = VOCAB[ch]
                if (id != null) {
                    ids.add(id)
                }
                if (ids.size >= 510) break
            }
            ids.add(0L) // EOS pad
            return ids.toLongArray()
        }
    }

    private var env: OrtEnvironment? = null
    private var session: OrtSession? = null
    private val voiceCache = HashMap<String, FloatArray>()
    @Volatile private var ipaDictionary: Map<String, String>? = null
    private val assetExtractLock = Any()
    @Volatile private var activeTrack: AudioTrack? = null
    @Volatile private var stopped = false

    fun kokoroDir(): File {
        val base = context.getExternalFilesDir(null) ?: context.filesDir
        return File(base, "models/kokoro").also { if (!it.exists()) it.mkdirs() }
    }

    fun modelFile(): File = File(kokoroDir(), MODEL_FILENAME)
    fun voicesFile(): File = File(kokoroDir(), VOICES_FILENAME)

    fun isReady(): Boolean = modelFile().let { it.exists() && it.length() > 1_000_000L } &&
        voicesFile().let { it.exists() && it.length() > 100_000L }

    /**
     * Ensures the bundled Kokoro-82M voice pack inside APK assets is extracted
     * to app storage so offline neural speech works immediately out of the box.
     */
    fun ensureBundledAssetsReady(): Boolean {
        if (isReady()) return true
        synchronized(assetExtractLock) {
            if (isReady()) return true
            return try {
                com.opendroid.ai.core.crash.MatrixDiagnosticLogger.log(TAG, "Extracting bundled Kokoro voice assets...")
                extractAssetIfMissing("models/kokoro/$VOICES_FILENAME", voicesFile(), 100_000L)
                extractAssetIfMissing("models/kokoro/$MODEL_FILENAME", modelFile(), 1_000_000L)
                val ready = isReady()
                com.opendroid.ai.core.crash.MatrixDiagnosticLogger.log(TAG, "Kokoro assets ready=$ready")
                ready
            } catch (e: Exception) {
                Log.w(TAG, "Bundled Kokoro assets unavailable: ${e.message}")
                com.opendroid.ai.core.crash.MatrixDiagnosticLogger.log(TAG, "Kokoro asset extract failed: ${e.message}", isError = true)
                false
            }
        }
    }

    private fun extractAssetIfMissing(assetPath: String, dest: File, minBytes: Long) {
        if (dest.exists() && dest.length() > minBytes) return
        val tmp = File(dest.parentFile, "${dest.name}.part")
        context.assets.open(assetPath).use { input ->
            FileOutputStream(tmp).use { fos ->
                val buf = ByteArray(65536)
                while (true) {
                    val r = input.read(buf)
                    if (r <= 0) break
                    fos.write(buf, 0, r)
                }
            }
        }
        if (dest.exists()) dest.delete()
        if (!tmp.renameTo(dest)) throw IllegalStateException("Failed renaming ${tmp.name}")
    }

    /** Downloads Kokoro ONNX (~325 MB) + voices pack (~28 MB) cleanly for 100% offline use. */
    fun downloadVoicePack(onProgress: (percent: Int, status: String) -> Unit): Boolean {
        val client = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .build()
        return try {
            onProgress(0, "Downloading Kokoro voices...")
            downloadFile(client, VOICES_DOWNLOAD_URL, voicesFile()) { pct ->
                onProgress((pct * 0.10).roundToInt(), "Downloading voices ($pct%)...")
            }
            onProgress(10, "Downloading Kokoro-82M neural model...")
            downloadFile(client, MODEL_DOWNLOAD_URL, modelFile()) { pct ->
                onProgress(10 + (pct * 0.90).roundToInt(), "Downloading Kokoro model ($pct%)...")
            }
            onProgress(100, "Kokoro offline voice ready")
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed downloading Kokoro voice pack", e)
            false
        }
    }

    private fun downloadFile(
        client: OkHttpClient,
        url: String,
        dest: File,
        onProgress: (Int) -> Unit
    ) {
        if (dest.exists() && dest.length() > 100_000L) {
            onProgress(100)
            return
        }
        val tmp = File(dest.parentFile, "${dest.name}.part")
        val req = Request.Builder().url(url).build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code} for $url")
            val body = resp.body
            val total = body.contentLength()
            var copied = 0L
            val buf = ByteArray(16384)
            FileOutputStream(tmp).use { fos ->
                body.byteStream().use { input ->
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        fos.write(buf, 0, read)
                        copied += read
                        if (total > 0) {
                            onProgress(((copied * 100) / total).toInt().coerceIn(0, 100))
                        }
                    }
                }
            }
        }
        if (dest.exists()) dest.delete()
        if (!tmp.renameTo(dest)) throw IllegalStateException("Failed renaming ${tmp.name}")
    }

    fun prewarmSession(): Boolean {
        if (!ensureBundledAssetsReady()) return false
        ensureIpaDictionaryLoaded()
        return ensureSession() != null && loadVoiceMatrix(DEFAULT_VOICE) != null
    }

    @Synchronized
    private fun ensureIpaDictionaryLoaded(): Map<String, String> {
        ipaDictionary?.let { return it }
        val loaded = HashMap<String, String>(22000)
        runCatching {
            context.assets.open("models/kokoro/ipa_dict.txt").bufferedReader().useLines { lines ->
                for (line in lines) {
                    val tab = line.indexOf('\t')
                    if (tab > 0 && tab < line.length - 1) {
                        loaded[line.substring(0, tab)] = line.substring(tab + 1)
                    }
                }
            }
        }
        ipaDictionary = loaded
        return loaded
    }

    @Synchronized
    private fun ensureSession(): OrtSession? {
        if (!isReady()) return null
        if (session != null) return session
        return try {
            val ortEnv = OrtEnvironment.getEnvironment()
            env = ortEnv
            val opts = OrtSession.SessionOptions().apply {
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                setIntraOpNumThreads(Runtime.getRuntime().availableProcessors().coerceIn(2, 4))
            }
            session = ortEnv.createSession(modelFile().absolutePath, opts)
            session
        } catch (e: Exception) {
            Log.e(TAG, "Failed loading Kokoro ONNX session", e)
            null
        }
    }

    private fun loadVoiceMatrix(voiceName: String): FloatArray? {
        voiceCache[voiceName]?.let { return it }
        val vf = voicesFile()
        if (!vf.exists()) return null
        return try {
            ZipInputStream(vf.inputStream().buffered()).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    val base = entry.name.substringBeforeLast(".npy")
                    if (base == voiceName || voiceCache.isEmpty() && entry.name.endsWith(".npy")) {
                        val rawBytes = readAllBytes(zis)
                        val floats = parseNpyFloat32(rawBytes)
                        if (base == voiceName) {
                            voiceCache[voiceName] = floats
                            return floats
                        }
                    }
                    entry = zis.nextEntry
                }
            }
            null
        } catch (e: Exception) {
            Log.e(TAG, "Failed loading voice vector $voiceName", e)
            null
        }
    }

    private fun readAllBytes(zis: ZipInputStream): ByteArray {
        val baos = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (true) {
            val r = zis.read(buf)
            if (r <= 0) break
            baos.write(buf, 0, r)
        }
        return baos.toByteArray()
    }

    private fun parseNpyFloat32(bytes: ByteArray): FloatArray {
        // NumPy .npy v1/v2 header: magic(6) + major(1) + minor(1) + headerLen(2 or 4) + header
        val major = bytes[6].toInt() and 0xFF
        val headerLen = if (major >= 2) {
            ByteBuffer.wrap(bytes, 8, 4).order(ByteOrder.LITTLE_ENDIAN).int
        } else {
            ByteBuffer.wrap(bytes, 8, 2).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xFFFF
        }
        val offset = (if (major >= 2) 12 else 10) + headerLen
        val count = (bytes.size - offset) / 4
        val out = FloatArray(count)
        ByteBuffer.wrap(bytes, offset, count * 4).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(out)
        return out
    }

    /**
     * Synthesizes [text] offline via Kokoro-82M ONNX and plays it via AudioTrack.
     * Long replies are split by sentence boundaries so nothing is clipped by the 510-token window.
     */
    fun speakBlocking(text: String, voice: String = DEFAULT_VOICE, speed: Float = 1.06f): Boolean {
        stopped = false
        ensureBundledAssetsReady()
        val dict = ensureIpaDictionaryLoaded()
        val ortSession = ensureSession() ?: return false
        val ortEnv = env ?: return false
        val voiceData = loadVoiceMatrix(voice) ?: loadVoiceMatrix("af_heart") ?: return false

        val chunks = splitIntoSpeechChunks(text)
        if (chunks.isEmpty()) return false

        val totalSynthStart = System.currentTimeMillis()
        var spokeAny = false
        for (chunk in chunks) {
            if (stopped) break
            val samples = synthesizeChunkSamples(chunk, dict, ortSession, ortEnv, voiceData, speed) ?: continue
            if (stopped) break
            spokeAny = true
            playFloatAudio(samples)
        }
        if (spokeAny && !stopped) {
            val totalMs = System.currentTimeMillis() - totalSynthStart
            com.opendroid.ai.core.crash.MatrixDiagnosticLogger.log(
                "VoiceOut",
                "Kokoro \"$text\" (total=${totalMs}ms, chunks=${chunks.size})"
            )
        }
        return spokeAny
    }

    private fun splitIntoSpeechChunks(text: String): List<String> {
        val clean = text.trim()
        if (clean.isEmpty()) return emptyList()
        if (clean.length <= 160) return listOf(clean)

        val sentences = clean.split(Regex("""(?<=[.!?])\s+"""))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (sentences.isEmpty()) return listOf(clean)

        val merged = mutableListOf<String>()
        val buf = StringBuilder()
        for (s in sentences) {
            if (buf.isNotEmpty() && buf.length + s.length + 1 > 180) {
                merged.add(buf.toString().trim())
                buf.clear()
            }
            if (buf.isNotEmpty()) buf.append(' ')
            buf.append(s)
        }
        if (buf.isNotEmpty()) merged.add(buf.toString().trim())
        return merged
    }

    private fun synthesizeChunkSamples(
        text: String,
        dict: Map<String, String>,
        ortSession: OrtSession,
        ortEnv: OrtEnvironment,
        voiceData: FloatArray,
        speed: Float
    ): FloatArray? {
        val phonemes = textToPhonemes(text, dict)
        if (phonemes.isEmpty()) return null
        val tokens = encodePhonemes(phonemes)
        val styleIndex = (tokens.size - 2).coerceIn(0, 509)
        val styleSlice = FloatArray(256)
        val startOffset = styleIndex * 256
        if (startOffset + 256 <= voiceData.size) {
            System.arraycopy(voiceData, startOffset, styleSlice, 0, 256)
        }

        val tokenInputName = if ("input_ids" in ortSession.inputNames) "input_ids" else "tokens"
        var tokensTensor: OnnxTensor? = null
        var styleTensor: OnnxTensor? = null
        var speedTensor: OnnxTensor? = null
        return try {
            tokensTensor = OnnxTensor.createTensor(
                ortEnv,
                LongBuffer.wrap(tokens),
                longArrayOf(1L, tokens.size.toLong())
            )
            styleTensor = OnnxTensor.createTensor(
                ortEnv,
                FloatBuffer.wrap(styleSlice),
                longArrayOf(1L, 256L)
            )
            speedTensor = OnnxTensor.createTensor(
                ortEnv,
                FloatBuffer.wrap(floatArrayOf(speed)),
                longArrayOf(1L)
            )
            val inputs = mapOf(
                tokenInputName to tokensTensor,
                "style" to styleTensor,
                "speed" to speedTensor
            )
            ortSession.run(inputs).use { results ->
                when (val rawOut = results[0].value) {
                    is FloatArray -> rawOut
                    is Array<*> -> rawOut.firstOrNull() as? FloatArray
                    else -> null
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Kokoro ONNX synthesis failed", e)
            null
        } finally {
            runCatching { tokensTensor?.close() }
            runCatching { styleTensor?.close() }
            runCatching { speedTensor?.close() }
        }
    }

    private fun playFloatAudio(samples: FloatArray) {
        if (samples.isEmpty() || stopped) return
        val leadSilence = 480   // 20ms lead-in avoids cold-start clip
        val tailSilence = 4800  // 200ms tail ensures final syllable isn't clipped by track.stop()
        val totalSamples = leadSilence + samples.size + tailSilence
        val pcm = ByteArray(totalSamples * 2)
        val bb = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until leadSilence) bb.putShort(0)
        for (s in samples) {
            val clamped = s.coerceIn(-1f, 1f)
            bb.putShort((clamped * 32767f).roundToInt().toShort())
        }
        for (i in 0 until tailSilence) bb.putShort(0)

        val minBuf = AudioTrack.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4800)

        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes((minBuf * 2).coerceAtLeast(9600))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        activeTrack = track
        try {
            track.play()
            var offset = 0
            while (offset < pcm.size && !stopped) {
                val chunk = minOf(minBuf, pcm.size - offset)
                val written = track.write(pcm, offset, chunk)
                if (written <= 0) break
                offset += written
            }
            if (!stopped) {
                // Drain dynamically for the full audio duration so longer sentences never get cut off.
                val audioDurationMs = (totalSamples.toLong() * 1000L) / SAMPLE_RATE
                val deadline = System.currentTimeMillis() + audioDurationMs + 2000L
                while (!stopped && track.playbackHeadPosition < totalSamples - 240 && System.currentTimeMillis() < deadline) {
                    Thread.sleep(25)
                }
            }
        } finally {
            activeTrack = null
            runCatching {
                track.stop()
                track.release()
            }
        }
    }

    fun stop() {
        stopped = true
        runCatching {
            activeTrack?.pause()
            activeTrack?.flush()
            activeTrack?.stop()
        }
    }

    fun release() {
        stop()
        runCatching { session?.close() }
        session = null
    }
}
