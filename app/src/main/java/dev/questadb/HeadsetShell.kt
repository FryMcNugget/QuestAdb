package dev.questadb

import android.content.Context
import com.flyfishxu.kadb.Kadb
import com.flyfishxu.kadb.cert.KadbCert
import okio.buffer
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit

/**
 * Runs commands as the shell user through the headset's own adbd, the way a computer would.
 *
 * Quest has no pairing screen. adbd in TCP mode (`adb tcpip 5555`) asks "Allow debugging?" for an
 * unknown key, and Wireless debugging then accepts that key too, so one prompt stands in for pairing.
 */
object HeadsetShell {
    private const val CERT_FILE = "adb-cert.pem"
    private const val KEY_FILE = "adb-key.pem"
    private const val PORT_FILE = "adb-port.txt"
    private const val TRUSTED_FILE = "adb-trusted"
    private const val LOOPBACK = "127.0.0.1"
    private const val TCP_PORT = 5555
    private val EPHEMERAL_PORTS = 32768..60999

    class Result(val exitCode: Int, val output: String)

    fun isTrusted(context: Context) = File(context.noBackupFilesDir, TRUSTED_FILE).isFile

    fun tcpPortOpen() = answers(LOOPBACK, TCP_PORT)

    /** Blocks until the headset's "Allow debugging?" prompt is answered or times out. */
    fun trust(context: Context) {
        loadOrCreateIdentity(context)
        Kadb.create(LOOPBACK, TCP_PORT, 2_000, 120_000).use { check(it.shell("true").exitCode == 0) { "The headset did not allow it" } }
        File(context.noBackupFilesDir, TRUSTED_FILE).writeText("")
    }

    fun forget(context: Context) {
        listOf(TRUSTED_FILE, PORT_FILE).forEach { File(context.noBackupFilesDir, it).delete() }
    }

    /** Wireless debugging's port as mDNS found it, tried before scanning. */
    @Volatile var hintPort: Int? = null

    fun quote(text: String) = "'" + text.replace("'", "'\\''") + "'"

    fun run(context: Context, command: String, timeoutMs: Int = 30_000): Result =
        withConnection(context, timeoutMs) { adb -> adb.shell(command).let { Result(it.exitCode, it.allOutput.trim()) } }

    /** Like [run], but a failed command throws with its output. */
    fun exec(context: Context, command: String, timeoutMs: Int = 30_000): String {
        val result = run(context, command, timeoutMs)
        check(result.exitCode == 0) { result.output.ifBlank { "The command failed (${result.exitCode})" } }
        return result.output
    }

    fun install(context: Context, apk: File) = withConnection(context) { adb -> adb.install(apk, "-r") }

    /** Restarts adbd listening on 5555 as well, like `adb tcpip 5555`; Wireless debugging moves to a new port. */
    fun listenOnTcpPort(context: Context): String = withConnection(context) { adb ->
        adb.open("tcpip:$TCP_PORT").use { it.source.buffer().readUtf8Line().orEmpty().trim() }
    }.also { File(context.noBackupFilesDir, PORT_FILE).delete() }

    private fun <T> withConnection(context: Context, timeoutMs: Int = 30_000, action: (Kadb) -> T): T {
        check(isTrusted(context)) { "Headset access is not set up" }
        loadOrCreateIdentity(context)
        val port = findPort(context) ?: error("The headset's adb did not answer. Turn wireless debugging on.")
        return Kadb.create(LOOPBACK, port, 2_000, timeoutMs).use(action)
    }

    @Synchronized
    private fun findPort(context: Context): Int? {
        val saved = File(context.noBackupFilesDir, PORT_FILE)
        val candidates = listOfNotNull(saved.takeIf(File::isFile)?.readText()?.trim()?.toIntOrNull(), hintPort, TCP_PORT).distinct()
        val port = candidates.firstOrNull { answers(LOOPBACK, it) && acceptsKey(it) } ?: scanLoopback()
        port?.let { saved.writeText(it.toString()) }
        return port
    }

    /** Apps can read neither service.adb.tls.port nor the socket table; closed loopback ports refuse at once. */
    private fun scanLoopback(): Int? {
        val open = ConcurrentLinkedQueue<Int>()
        val workers = 32
        (0 until workers).map { worker ->
            Thread {
                var port = EPHEMERAL_PORTS.first + worker
                while (port <= EPHEMERAL_PORTS.last) {
                    if (answers(LOOPBACK, port, 150)) open += port
                    port += workers
                }
            }.apply { start() }
        }.forEach { it.join() }
        return open.sorted().firstOrNull(::acceptsKey)
    }

    private fun acceptsKey(port: Int) =
        runCatching { Kadb.create(LOOPBACK, port, 1_000, 3_000).use { it.shell("true").exitCode == 0 } }.getOrDefault(false)

    private fun answers(host: String, port: Int, timeoutMs: Int = 500) =
        runCatching { Socket().use { it.connect(InetSocketAddress(host, port), timeoutMs) } }.isSuccess

    @Synchronized
    private fun loadOrCreateIdentity(context: Context) {
        val cert = File(context.noBackupFilesDir, CERT_FILE)
        val key = File(context.noBackupFilesDir, KEY_FILE)
        if (cert.isFile && key.isFile) return KadbCert.set(cert.readBytes(), key.readBytes())
        val identity = KadbCert.get(notAfter = System.currentTimeMillis() + TimeUnit.DAYS.toMillis(3650))
        KadbCert.set(identity.first, identity.second)
        cert.writeBytes(identity.first)
        key.writeBytes(identity.second)
    }
}
