package com.opendroid.ai.core.crash

import android.content.Context
import android.os.Environment
import android.util.Log
import com.opendroid.ai.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.BufferedWriter
import java.io.File
import java.io.OutputStreamWriter
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Thread-safe persistent runtime diagnostic logger for voice, LLM, and service events.
 * Stores redacted entries in internal storage (`matrix_runtime_logs.txt`) so logs
 * are always visible inside the Logs screen, exportable to a PC, and streamed live
 * over Wi-Fi during debug testing when MATRIX_LOG_PC_HOST is set.
 */
object MatrixDiagnosticLogger {
    private const val FILE_NAME = "matrix_runtime_logs.txt"
    private const val MAX_LINES = 400
    private const val MAX_FILE_BYTES = 180_000L
    private const val STREAM_TCP_PORT = 9876
    private const val DISCOVERY_UDP_PORT = 9877

    private val lock = Any()
    private val timeFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    private var logFile: File? = null
    private val buffer = ArrayDeque<String>(MAX_LINES + 10)
    private val streamQueue = LinkedBlockingQueue<String>(500)
    private val streamerStarted = AtomicBoolean(false)

    private val _linesFlow = MutableStateFlow<List<String>>(emptyList())
    val linesFlow: StateFlow<List<String>> = _linesFlow.asStateFlow()

    fun init(context: Context) {
        synchronized(lock) {
            if (logFile != null) return
            val file = File(context.applicationContext.filesDir, FILE_NAME)
            logFile = file
            if (file.exists()) {
                runCatching {
                    val existing = file.readLines().takeLast(MAX_LINES)
                    buffer.clear()
                    buffer.addAll(existing)
                    _linesFlow.value = buffer.toList()
                }
            }
        }
        startPcStreamerIfEnabled(context.applicationContext)
        log("MatrixCore", "Matrix diagnostic logger ready")
    }

    fun log(tag: String, message: String, isError: Boolean = false) {
        val safeMsg = CrashLogRedactor.redact(message).replace("\n", " ")
        if (isError) {
            runCatching { Log.e(tag, safeMsg) }
        } else {
            runCatching { Log.i(tag, safeMsg) }
        }
        val entry = synchronized(lock) {
            val ts = timeFormat.format(Date())
            val line = "$ts [$tag] $safeMsg"
            buffer.addLast(line)
            while (buffer.size > MAX_LINES) {
                buffer.removeFirst()
            }
            _linesFlow.value = buffer.toList()
            val file = logFile
            if (file != null) {
                runCatching {
                    if (file.exists() && file.length() > MAX_FILE_BYTES) {
                        val trimmed = buffer.takeLast(MAX_LINES / 2).joinToString("\n") + "\n"
                        file.writeText(trimmed)
                    } else {
                        file.appendText("$line\n")
                    }
                }
            }
            line
        }
        if (streamerStarted.get()) {
            if (!streamQueue.offer(entry)) {
                streamQueue.poll()
                streamQueue.offer(entry)
            }
        }
    }

    private fun startPcStreamerIfEnabled(appContext: Context) {
        val isRobolectric = runCatching {
            android.os.Build.FINGERPRINT.contains("robolectric", ignoreCase = true)
        }.getOrDefault(false)
        val configuredHost = runCatching { BuildConfig.MATRIX_LOG_PC_HOST }.getOrDefault("").trim()
        if (!BuildConfig.DEBUG || isRobolectric || configuredHost.isBlank()) return
        if (!streamerStarted.compareAndSet(false, true)) return

        Thread({
            while (true) {
                var sock: Socket? = null
                try {
                    val host = discoverPcHost(configuredHost) ?: configuredHost
                    sock = Socket().apply {
                        connect(InetSocketAddress(host, STREAM_TCP_PORT), 2_000)
                    }
                    val writer = BufferedWriter(OutputStreamWriter(sock.getOutputStream(), Charsets.UTF_8))
                    writer.write("=== MATRIX LIVE STREAM STARTED (${android.os.Build.MODEL}, SDK ${android.os.Build.VERSION.SDK_INT}) ===\n")
                    val snapshot = synchronized(lock) { buffer.takeLast(30) }
                    for (prev in snapshot) {
                        writer.write("$prev\n")
                    }
                    val prefs = appContext.getSharedPreferences("matrix_speaker_voiceprint", Context.MODE_PRIVATE)
                    val vp = prefs.getString("voiceprint_embedding", "").orEmpty()
                    if (vp.isNotBlank()) {
                        writer.write("[Voiceprint] enrolled=true (vector redacted)\n")
                    }
                    writer.flush()

                    while (true) {
                        val line = streamQueue.take()
                        writer.write("$line\n")
                        while (true) {
                            val more = streamQueue.poll() ?: break
                            writer.write("$more\n")
                        }
                        writer.flush()
                    }
                } catch (_: Exception) {
                    runCatching { sock?.close() }
                    try {
                        Thread.sleep(3_000L)
                    } catch (_: InterruptedException) {
                        break
                    }
                }
            }
        }, "matrix-pc-log-streamer").apply {
            isDaemon = true
            start()
        }
    }

    private fun discoverPcHost(fallbackHost: String): String? {
        // 1. Try configured PC host first if directly reachable on current Wi-Fi.
        try {
            Socket().use { probe ->
                probe.connect(InetSocketAddress(fallbackHost, STREAM_TCP_PORT), 700)
                return fallbackHost
            }
        } catch (_: Exception) {
        }

        // 2. Fall back to UDP LAN broadcast discovery (works across Wi-Fi/hotspot IP changes).
        return try {
            DatagramSocket().use { udp ->
                udp.broadcast = true
                udp.soTimeout = 1_200
                val payload = "MATRIX_DISCOVER".toByteArray(Charsets.UTF_8)
                val targets = linkedSetOf<InetAddress>()
                runCatching { targets += InetAddress.getByName("255.255.255.255") }
                runCatching {
                    val ifaces = NetworkInterface.getNetworkInterfaces()
                    while (ifaces.hasMoreElements()) {
                        val iface = ifaces.nextElement()
                        if (!iface.isUp || iface.isLoopback) continue
                        iface.interfaceAddresses.forEach { ia ->
                            ia.broadcast?.let { targets += it }
                        }
                    }
                }
                for (addr in targets) {
                    runCatching {
                        udp.send(DatagramPacket(payload, payload.size, addr, DISCOVERY_UDP_PORT))
                    }
                }
                val replyBuf = ByteArray(128)
                val reply = DatagramPacket(replyBuf, replyBuf.size)
                udp.receive(reply)
                val text = String(reply.data, 0, reply.length, Charsets.UTF_8)
                if (text.startsWith("MATRIX_PC_READY")) reply.address.hostAddress else null
            }
        } catch (_: Exception) {
            null
        }
    }

    fun clear() {
        synchronized(lock) {
            buffer.clear()
            _linesFlow.value = emptyList()
            runCatching { logFile?.writeText("") }
        }
    }

    fun buildReportText(context: Context): String {
        val lines = synchronized(lock) { buffer.toList() }
        val prefs = context.getSharedPreferences("matrix_speaker_voiceprint", Context.MODE_PRIVATE)
        val vpEnabled = prefs.getBoolean("voiceprint_enabled", false)
        val vpCount = prefs.getInt("voiceprint_sample_count", 0)
        val vpVec = prefs.getString("voiceprint_embedding", "").orEmpty()

        return buildString {
            appendLine("=== MATRIX DIAGNOSTIC REPORT ===")
            appendLine("Generated: ${Date()}")
            appendLine("Device: ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL} (SDK ${android.os.Build.VERSION.SDK_INT})")
            appendLine("VoiceLock: enabled=$vpEnabled samples=$vpCount")
            if (vpVec.isNotBlank()) {
                appendLine("VoiceprintEmbedding: enrolled (redacted)")
            }
            appendLine()
            appendLine("--- RUNTIME LOGS (${lines.size} lines) ---")
            if (lines.isEmpty()) {
                appendLine("(no runtime log lines recorded)")
            } else {
                lines.forEach { appendLine(it) }
            }
        }
    }

    /**
     * Writes `matrix_logs_report.txt` to Downloads (or app external files dir) and returns the saved path.
     */
    fun exportReportFile(context: Context): File? {
        val report = buildReportText(context)
        val candidates = buildList {
            runCatching {
                val dl = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                if (dl != null) add(File(dl, "matrix_logs_report.txt"))
            }
            context.getExternalFilesDir(null)?.let { add(File(it, "matrix_logs_report.txt")) }
            add(File(context.filesDir, "matrix_logs_report.txt"))
        }
        for (target in candidates) {
            val saved = runCatching {
                target.parentFile?.mkdirs()
                target.writeText(report)
                target
            }.getOrNull()
            if (saved != null) return saved
        }
        return null
    }
}
