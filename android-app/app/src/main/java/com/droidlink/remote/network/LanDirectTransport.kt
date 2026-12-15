package com.droidlink.remote.network

import com.droidlink.remote.security.CryptoBox
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Aynı Wi-Fi veya Mobil Hotspot ağında düşük gecikmeli (<15ms),
 * AES-256-GCM şifreli doğrudan TCP (LAN P2P) taşıma katmanı.
 */
class LanDirectTransport(
    private val box: CryptoBox,
    private val onMessage: (JSONObject) -> Unit,
    private val onStateChange: (connected: Boolean, peerIp: String?) -> Unit
) {
    private val closed = AtomicBoolean(false)
    private val frameQueued = AtomicBoolean(false)
    private val sendLock = Any()

    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var activeSocket: Socket? = null
    @Volatile private var outStream: DataOutputStream? = null
    @Volatile var localPort: Int = 0
        private set
    @Volatile var connectedPeerIp: String? = null
        private set

    private val acceptExecutor = Executors.newSingleThreadExecutor()
    private val readExecutor = Executors.newSingleThreadExecutor()
    private val controlWriteExecutor = Executors.newSingleThreadExecutor()
    private val frameWriteExecutor = Executors.newSingleThreadExecutor()
    private val connectExecutor = Executors.newSingleThreadExecutor()

    fun isConnected(): Boolean {
        val s = activeSocket
        return !closed.get() && s != null && s.isConnected && !s.isClosed
    }

    fun startServer() {
        if (closed.get() || acceptExecutor.isShutdown) return
        acceptExecutor.execute {
            if (closed.get()) return@execute
            try {
                val ss = try {
                    ServerSocket(DEFAULT_PORT).apply { reuseAddress = true }
                } catch (_: Exception) {
                    ServerSocket(0).apply { reuseAddress = true }
                }
                serverSocket = ss
                localPort = ss.localPort
                while (!closed.get() && !ss.isClosed) {
                    val client = try {
                        ss.accept()
                    } catch (_: Exception) {
                        break
                    }
                    if (closed.get()) {
                        try { client.close() } catch (_: Exception) {}
                        break
                    }
                    attachSocket(client, isServer = true)
                }
            } catch (_: Exception) {
            }
        }
    }

    fun connectToPeer(ips: List<String>, port: Int) {
        if (closed.get() || port <= 0 || ips.isEmpty() || connectExecutor.isShutdown) return
        if (isConnected()) return
        connectExecutor.execute {
            if (closed.get() || isConnected()) return@execute
            for (ip in ips) {
                if (closed.get() || isConnected()) break
                val cleanIp = ip.trim()
                if (cleanIp.isEmpty()) continue
                var sock: Socket? = null
                try {
                    sock = Socket()
                    sock.tcpNoDelay = true
                    sock.soTimeout = SOCKET_TIMEOUT_MS
                    sock.connect(InetSocketAddress(cleanIp, port), CONNECT_TIMEOUT_MS)
                    attachSocket(sock, isServer = false)
                    break
                } catch (_: Exception) {
                    try { sock?.close() } catch (_: Exception) {}
                }
            }
        }
    }

    private fun attachSocket(socket: Socket, isServer: Boolean) {
        closeActiveSocket(notify = false)
        try {
            socket.tcpNoDelay = true
            socket.soTimeout = SOCKET_TIMEOUT_MS
            val dis = DataInputStream(BufferedInputStream(socket.getInputStream(), 32 * 1024))
            val dos = DataOutputStream(BufferedOutputStream(socket.getOutputStream(), 32 * 1024))
            activeSocket = socket
            outStream = dos
            val peerIp = socket.inetAddress?.hostAddress
            connectedPeerIp = peerIp
            onStateChange(true, peerIp)

            if (!isServer) {
                sendBlocking(JSONObject().apply {
                    put("type", "LAN_HELLO")
                    put("ts", System.currentTimeMillis())
                })
            }

            if (!readExecutor.isShutdown) {
                readExecutor.execute { readLoop(socket, dis) }
            }
        } catch (_: Exception) {
            closeActiveSocket(notify = true)
        }
    }

    private fun readLoop(socket: Socket, dis: DataInputStream) {
        try {
            while (!closed.get() && activeSocket === socket && !socket.isClosed) {
                val len = dis.readInt()
                if (len <= 0 || len > MAX_PACKET_BYTES) break
                val encrypted = ByteArray(len)
                dis.readFully(encrypted)
                val plain = try {
                    box.decrypt(encrypted)
                } catch (_: Exception) {
                    // Yanlış PIN veya bozuk paket -> bağlantıyı kapat
                    break
                }
                val json = try {
                    JSONObject(String(plain, Charsets.UTF_8))
                } catch (_: Exception) {
                    continue
                }
                if (json.optString("type") == "LAN_HELLO") {
                    sendBlocking(JSONObject().put("type", "LAN_ACK"))
                    continue
                }
                if (json.optString("type") == "LAN_ACK") {
                    continue
                }
                onMessage(json)
            }
        } catch (_: Exception) {
        } finally {
            if (activeSocket === socket) {
                closeActiveSocket(notify = true)
            }
        }
    }

    fun sendBlocking(payload: JSONObject): Boolean {
        if (closed.get()) return false
        val dos = outStream ?: return false
        val sock = activeSocket ?: return false
        if (sock.isClosed || !sock.isConnected) return false
        return try {
            val encrypted = box.encrypt(payload.toString().toByteArray(Charsets.UTF_8))
            if (encrypted.size > MAX_PACKET_BYTES) return false
            synchronized(sendLock) {
                if (activeSocket !== sock || sock.isClosed) return false
                dos.writeInt(encrypted.size)
                dos.write(encrypted)
                dos.flush()
            }
            true
        } catch (_: Exception) {
            if (activeSocket === sock) closeActiveSocket(notify = true)
            false
        }
    }

    fun sendAsync(payload: JSONObject, isFrame: Boolean) {
        if (closed.get() || !isConnected()) return
        if (isFrame) {
            if (frameWriteExecutor.isShutdown || !frameQueued.compareAndSet(false, true)) return
            try {
                frameWriteExecutor.execute {
                    try {
                        if (!closed.get()) sendBlocking(payload)
                    } finally {
                        frameQueued.set(false)
                    }
                }
            } catch (_: Exception) {
                frameQueued.set(false)
            }
        } else {
            if (controlWriteExecutor.isShutdown) return
            try {
                controlWriteExecutor.execute {
                    if (!closed.get()) sendBlocking(payload)
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun closeActiveSocket(notify: Boolean) {
        val old = activeSocket
        activeSocket = null
        outStream = null
        connectedPeerIp = null
        frameQueued.set(false)
        if (old != null) {
            try { old.close() } catch (_: Exception) {}
            if (notify) onStateChange(false, null)
        }
    }

    fun close() {
        if (!closed.compareAndSet(false, true)) return
        try { serverSocket?.close() } catch (_: Exception) {}
        serverSocket = null
        closeActiveSocket(notify = false)
        acceptExecutor.shutdownNow()
        readExecutor.shutdownNow()
        controlWriteExecutor.shutdownNow()
        frameWriteExecutor.shutdownNow()
        connectExecutor.shutdownNow()
    }

    companion object {
        const val DEFAULT_PORT = 39481
        private const val CONNECT_TIMEOUT_MS = 1800
        private const val SOCKET_TIMEOUT_MS = 15_000
        private const val MAX_PACKET_BYTES = 8 * 1024 * 1024

        fun getLocalIpv4Addresses(): JSONArray {
            val preferred = mutableListOf<String>()
            val others = mutableListOf<String>()
            try {
                val ifaces = NetworkInterface.getNetworkInterfaces() ?: return JSONArray()
                while (ifaces.hasMoreElements()) {
                    val iface = ifaces.nextElement()
                    if (!iface.isUp || iface.isLoopback) continue
                    val name = iface.name.lowercase()
                    val addrs = iface.inetAddresses
                    while (addrs.hasMoreElements()) {
                        val addr = addrs.nextElement()
                        if (addr is Inet4Address && !addr.isLoopbackAddress) {
                            val ip = addr.hostAddress ?: continue
                            if (ip.startsWith("127.")) continue
                            if (name.startsWith("wlan") || name.startsWith("ap") || name.startsWith("swlan") || name.startsWith("eth")) {
                                preferred.add(ip)
                            } else {
                                others.add(ip)
                            }
                        }
                    }
                }
            } catch (_: Exception) {
            }
            val arr = JSONArray()
            (preferred + others).distinct().take(4).forEach { arr.put(it) }
            return arr
        }
    }
}
