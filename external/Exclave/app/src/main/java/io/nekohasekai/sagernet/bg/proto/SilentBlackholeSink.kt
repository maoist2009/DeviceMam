package io.nekohasekai.sagernet.bg.proto

import io.nekohasekai.sagernet.ktx.Logs
import java.io.Closeable
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.StandardSocketOptions
import java.nio.ByteBuffer
import java.nio.channels.DatagramChannel
import java.nio.channels.SelectionKey
import java.nio.channels.Selector
import java.nio.channels.ServerSocketChannel
import java.nio.channels.SocketChannel
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Local loopback sink for TAG_BLOCK traffic when Exclave's built-in V2Ray `blackhole`
 * (which closes links immediately and triggers FIN/RST SDK retry storms) is replaced
 * with a silent timeout sink (`freedom` -> `127.0.0.1:<port>`).
 *
 * Accepts TCP connections and receives UDP datagrams purely on 127.0.0.1, drains incoming
 * bytes into a shared discard buffer, and sends zero bytes back so callers experience a
 * natural silent network timeout without waking Wi-Fi/cellular radios or leaking packets.
 */
class SilentBlackholeSink private constructor(
    val port: Int,
    private val selector: Selector,
    private val tcpServer: ServerSocketChannel,
    private val udpChannel: DatagramChannel?,
) : Closeable {

    val redirectAddress: String = "127.0.0.1:$port"

    private val running = AtomicBoolean(true)
    private val heldConnections = LinkedHashMap<SocketChannel, Long>(64)

    private val workerThread = Thread(
        { runEventLoop() },
        "Exclave-SilentBlackhole-$port",
    ).apply {
        isDaemon = true
        start()
    }

    private fun runEventLoop() {
        val discardBuffer = ByteBuffer.allocate(DISCARD_BUFFER_BYTES)
        var lastSweepMs = System.currentTimeMillis()
        try {
            while (running.get() && selector.isOpen) {
                selector.select(SWEEP_INTERVAL_MS)
                if (!running.get()) break

                val iterator = selector.selectedKeys().iterator()
                while (iterator.hasNext()) {
                    val key = iterator.next()
                    iterator.remove()
                    if (!key.isValid) continue
                    when {
                        key.isAcceptable -> acceptSilentTcp()
                        key.isReadable -> {
                            val ch = key.channel()
                            if (ch is DatagramChannel) {
                                drainUdp(ch, discardBuffer)
                            } else if (ch is SocketChannel) {
                                drainTcp(ch, key, discardBuffer)
                            }
                        }
                    }
                }

                val now = System.currentTimeMillis()
                if (now - lastSweepMs >= SWEEP_INTERVAL_MS) {
                    sweepExpiredConnections(now)
                    lastSweepMs = now
                }
            }
        } catch (t: Throwable) {
            if (running.get()) {
                Logs.w("SilentBlackholeSink loop error", t)
            }
        } finally {
            cleanupResources()
        }
    }

    private fun acceptSilentTcp() {
        while (running.get()) {
            val client = runCatching { tcpServer.accept() }.getOrNull() ?: break
            runCatching {
                client.configureBlocking(false)
                client.setOption(StandardSocketOptions.TCP_NODELAY, false)
                evictOverflowConnections()
                heldConnections[client] = System.currentTimeMillis()
                client.register(selector, SelectionKey.OP_READ)
            }.onFailure {
                runCatching { client.close() }
                heldConnections.remove(client)
            }
        }
    }

    private fun drainTcp(channel: SocketChannel, key: SelectionKey, buffer: ByteBuffer) {
        try {
            while (true) {
                buffer.clear()
                val read = channel.read(buffer)
                if (read < 0) {
                    // Peer closed or timed out from its side; release fd cleanly.
                    closeClientChannel(channel, key)
                    break
                }
                if (read == 0) break
            }
        } catch (_: Throwable) {
            closeClientChannel(channel, key)
        }
    }

    private fun drainUdp(channel: DatagramChannel, buffer: ByteBuffer) {
        try {
            while (true) {
                buffer.clear()
                val sender = channel.receive(buffer) ?: break
            }
        } catch (_: Throwable) {
        }
    }

    private fun evictOverflowConnections() {
        while (heldConnections.size >= MAX_HELD_CONNECTIONS) {
            val eldest = heldConnections.entries.firstOrNull()?.key ?: break
            closeClientChannel(eldest, eldest.keyFor(selector))
        }
    }

    private fun sweepExpiredConnections(nowMs: Long) {
        val it = heldConnections.entries.iterator()
        while (it.hasNext()) {
            val entry = it.next()
            if (nowMs - entry.value >= MAX_HOLD_MS) {
                val ch = entry.key
                it.remove()
                runCatching { ch.keyFor(selector)?.cancel() }
                runCatching { ch.close() }
            }
        }
    }

    private fun closeClientChannel(channel: SocketChannel, key: SelectionKey?) {
        heldConnections.remove(channel)
        runCatching { key?.cancel() }
        runCatching { channel.close() }
    }

    private fun cleanupResources() {
        heldConnections.keys.toList().forEach { ch ->
            runCatching { ch.close() }
        }
        heldConnections.clear()
        runCatching { tcpServer.close() }
        runCatching { udpChannel?.close() }
        runCatching { selector.close() }
    }

    override fun close() {
        if (!running.compareAndSet(true, false)) return
        runCatching { selector.wakeup() }
        runCatching {
            if (Thread.currentThread() !== workerThread) {
                workerThread.join(1_000L)
            }
        }
        cleanupResources()
    }

    companion object {
        private const val DISCARD_BUFFER_BYTES = 4096
        private const val MAX_HELD_CONNECTIONS = 256
        private const val MAX_HOLD_MS = 60_000L
        private const val SWEEP_INTERVAL_MS = 5_000L
        private const val BIND_RETRY_ATTEMPTS = 16

        fun start(): SilentBlackholeSink? {
            val loopback = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
            var fallbackTcp: ServerSocketChannel? = null

            for (attempt in 0 until BIND_RETRY_ATTEMPTS) {
                val tcp = runCatching {
                    ServerSocketChannel.open().apply {
                        configureBlocking(false)
                        socket().bind(InetSocketAddress(loopback, 0), 128)
                    }
                }.getOrNull() ?: continue

                val boundPort = tcp.socket().localPort
                val udp = runCatching {
                    DatagramChannel.open().apply {
                        configureBlocking(false)
                        socket().bind(InetSocketAddress(loopback, boundPort))
                    }
                }.getOrNull()

                if (udp != null) {
                    runCatching { fallbackTcp?.close() }
                    return createFromChannels(boundPort, tcp, udp)
                }

                if (fallbackTcp == null) {
                    fallbackTcp = tcp
                } else {
                    runCatching { tcp.close() }
                }
            }

            return fallbackTcp?.let { tcp ->
                createFromChannels(tcp.socket().localPort, tcp, null)
            }
        }

        private fun createFromChannels(
            port: Int,
            tcp: ServerSocketChannel,
            udp: DatagramChannel?,
        ): SilentBlackholeSink? {
            return runCatching {
                val selector = Selector.open()
                tcp.register(selector, SelectionKey.OP_ACCEPT)
                udp?.register(selector, SelectionKey.OP_READ)
                SilentBlackholeSink(port, selector, tcp, udp)
            }.onFailure {
                runCatching { tcp.close() }
                runCatching { udp?.close() }
            }.getOrNull()
        }
    }
}
