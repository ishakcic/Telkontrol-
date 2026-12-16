package com.droidlink.remote.network

import android.util.Log
import com.droidlink.remote.BuildConfig
import com.droidlink.remote.security.CryptoBox
import org.eclipse.paho.client.mqttv3.IMqttDeliveryToken
import org.eclipse.paho.client.mqttv3.MqttCallbackExtended
import org.eclipse.paho.client.mqttv3.MqttClient
import org.eclipse.paho.client.mqttv3.MqttConnectOptions
import org.eclipse.paho.client.mqttv3.MqttMessage
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence
import org.json.JSONObject
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

data class DiscoveredServer(
    val serverId: String,
    val serverName: String,
    val deviceModel: String,
    val pin: String,
    val brokerUrl: String,
    val appVersion: String,
    val online: Boolean,
    val updatedAt: Long
)

/**
 * Aynı Gmail hesabıyla giriş yapan Server ve Kontrol cihazlarının
 * birbirini otomatik keşfetmesini sağlayan şifreli MQTT dizin istemcisi.
 *
 * - Konu: droidlink/v217/acct/<accountHash>/servers/<serverId>
 * - Tüm payload'lar hesap e-postasından türetilen AES-256-GCM anahtarıyla şifrelenir.
 * - Server tarafı retained=true ve LWT (online=false) ile varlık yayınlar.
 * - Kontrol tarafı tüm tanımlı broker'ları dinleyerek sunucunun hangi kanalda olduğunu otomatik bulur.
 */
class AccountDirectoryClient(
    email: String,
    private val role: String,
    private val onServersUpdated: ((List<DiscoveredServer>) -> Unit)? = null,
    private val onStatusLog: ((String) -> Unit)? = null
) {
    private val normalizedEmail = email.trim().lowercase(Locale.ROOT)
    private val accountHash = computeAccountHash(normalizedEmail)
    private val closed = AtomicBoolean(false)
    private val executor = Executors.newCachedThreadPool()

    @Volatile private var box: CryptoBox? = null
    private val clients = ConcurrentHashMap<String, MqttClient>()
    private val servers = ConcurrentHashMap<String, DiscoveredServer>()

    // Server yayın durumu
    @Volatile private var serverId: String = ""
    @Volatile private var serverName: String = ""
    @Volatile private var deviceModel: String = ""
    @Volatile private var serverPin: String = ""
    @Volatile private var serverBrokerUrl: String = SignalingClient.DEFAULT_BROKER

    private fun getOrCreateBox(): CryptoBox {
        box?.let { return it }
        val created = CryptoBox("acct:$normalizedEmail")
        box = created
        return created
    }

    fun startController(preferredBroker: String = SignalingClient.DEFAULT_BROKER) {
        if (closed.get() || normalizedEmail.isEmpty() || role != "controller") return
        val targets = (SignalingClient.BROKERS.map { it.url } + preferredBroker.trim())
            .filter { it.isNotEmpty() }
            .distinct()
        targets.forEach { brokerUrl ->
            connectControllerBroker(brokerUrl)
        }
    }

    fun refreshController(preferredBroker: String = SignalingClient.DEFAULT_BROKER) {
        if (closed.get() || normalizedEmail.isEmpty() || role != "controller") return
        val targets = (SignalingClient.BROKERS.map { it.url } + preferredBroker.trim())
            .filter { it.isNotEmpty() }
            .distinct()
        targets.forEach { brokerUrl ->
            val existing = clients[brokerUrl]
            if (existing == null || !existing.isConnected) {
                connectControllerBroker(brokerUrl)
            }
        }
    }

    private fun connectControllerBroker(brokerUrl: String) {
        if (closed.get() || executor.isShutdown) return
        executor.execute {
            if (closed.get()) return@execute
            try {
                clients.remove(brokerUrl)?.let { old ->
                    try { if (old.isConnected) old.disconnectForcibly(150, 150) } catch (_: Exception) {}
                    try { old.close(true) } catch (_: Exception) {}
                }
                val cryptoBox = getOrCreateBox()
                val cid = "dlacct_c_${UUID.randomUUID().toString().take(8)}"
                val subTopic = "droidlink/v217/acct/$accountHash/servers/+"
                val client = MqttClient(brokerUrl, cid, MemoryPersistence())
                clients[brokerUrl] = client

                val opts = MqttConnectOptions().apply {
                    isCleanSession = true
                    isAutomaticReconnect = true
                    connectionTimeout = 8
                    keepAliveInterval = 20
                }
                client.setCallback(object : MqttCallbackExtended {
                    override fun connectComplete(reconnect: Boolean, serverURI: String?) {
                        if (closed.get()) return
                        executor.execute {
                            if (closed.get()) return@execute
                            try {
                                client.subscribe(subTopic, 1)
                            } catch (e: Exception) {
                                Log.w(TAG, "Subscribe failed on $brokerUrl: ${e.message}")
                            }
                        }
                    }

                    override fun connectionLost(cause: Throwable?) {}

                    override fun messageArrived(topic: String?, message: MqttMessage?) {
                        if (closed.get()) return
                        val bytes = message?.payload ?: return
                        if (bytes.isEmpty()) return
                        try {
                            val json = JSONObject(String(cryptoBox.decrypt(bytes), Charsets.UTF_8))
                            val sid = json.optString("serverId").trim()
                            val sName = json.optString("serverName").trim()
                            val pin = json.optString("pin").trim()
                            if (sid.isEmpty() || pin.length < 8) return
                            val item = DiscoveredServer(
                                serverId = sid,
                                serverName = sName.ifEmpty { json.optString("deviceModel", "Server") },
                                deviceModel = json.optString("deviceModel", ""),
                                pin = pin,
                                brokerUrl = json.optString("brokerUrl", brokerUrl).ifEmpty { brokerUrl },
                                appVersion = json.optString("appVersion", ""),
                                online = json.optBoolean("online", false),
                                updatedAt = json.optLong("updatedAt", 0L)
                            )
                            val prev = servers[sid]
                            val shouldReplace = prev == null ||
                                item.updatedAt > prev.updatedAt ||
                                (item.updatedAt == prev.updatedAt && item.online && !prev.online)
                            if (shouldReplace) {
                                servers[sid] = item
                                emitSortedServers()
                            }
                        } catch (_: Exception) {
                        }
                    }

                    override fun deliveryComplete(token: IMqttDeliveryToken?) {}
                })

                client.connect(opts)
            } catch (e: Exception) {
                Log.w(TAG, "Controller directory connect error ($brokerUrl): ${e.message}")
            }
        }
    }

    private fun emitSortedServers() {
        val sorted = servers.values.sortedWith(
            compareByDescending<DiscoveredServer> { it.online }
                .thenBy { it.serverName.lowercase(Locale.ROOT) }
        )
        onServersUpdated?.invoke(sorted)
    }

    fun startOrUpdateServer(
        id: String,
        name: String,
        model: String,
        pin: String,
        brokerUrl: String
    ) {
        if (closed.get() || normalizedEmail.isEmpty() || role != "target") return
        val brokerChanged = serverBrokerUrl != brokerUrl && clients.containsKey(serverBrokerUrl)
        serverId = id
        serverName = name.trim().ifEmpty { model.ifBlank { "Android Server" } }
        deviceModel = model
        serverPin = pin
        serverBrokerUrl = brokerUrl.trim().ifEmpty { SignalingClient.DEFAULT_BROKER }

        if (brokerChanged) {
            // Eski broker'da çevrimdışı bırak, yenisine bağlan
            val oldBrokers = clients.keys.filter { it != serverBrokerUrl }
            oldBrokers.forEach { oldUrl ->
                clients.remove(oldUrl)?.let { oldClient ->
                    executor.execute {
                        try {
                            if (oldClient.isConnected) {
                                publishPresenceOnClient(oldClient, online = false)
                                oldClient.disconnectForcibly(150, 150)
                            }
                            oldClient.close(true)
                        } catch (_: Exception) {}
                    }
                }
            }
        }

        val existing = clients[serverBrokerUrl]
        if (existing != null && existing.isConnected) {
            executor.execute {
                publishPresenceOnClient(existing, online = true)
            }
        } else {
            connectServerBroker(serverBrokerUrl)
        }
    }

    fun refreshServerPresence() {
        if (closed.get() || normalizedEmail.isEmpty() || role != "target") return
        val client = clients[serverBrokerUrl]
        if (client != null && client.isConnected) {
            executor.execute {
                publishPresenceOnClient(client, online = true)
            }
        } else {
            connectServerBroker(serverBrokerUrl)
        }
    }

    private fun connectServerBroker(brokerUrl: String) {
        if (closed.get() || executor.isShutdown || serverId.isEmpty() || serverPin.length < 8) return
        executor.execute {
            if (closed.get()) return@execute
            try {
                clients.remove(brokerUrl)?.let { old ->
                    try { if (old.isConnected) old.disconnectForcibly(150, 150) } catch (_: Exception) {}
                    try { old.close(true) } catch (_: Exception) {}
                }
                val cryptoBox = getOrCreateBox()
                val cid = "dlacct_s_${UUID.randomUUID().toString().take(8)}"
                val topic = "droidlink/v217/acct/$accountHash/servers/$serverId"
                val client = MqttClient(brokerUrl, cid, MemoryPersistence())
                clients[brokerUrl] = client

                val lwtBytes = cryptoBox.encrypt(
                    buildPresenceJson(online = false).toString().toByteArray(Charsets.UTF_8)
                )
                val opts = MqttConnectOptions().apply {
                    isCleanSession = true
                    isAutomaticReconnect = true
                    connectionTimeout = 8
                    keepAliveInterval = 20
                    setWill(topic, lwtBytes, 1, true)
                }

                client.setCallback(object : MqttCallbackExtended {
                    override fun connectComplete(reconnect: Boolean, serverURI: String?) {
                        if (closed.get()) return
                        executor.execute {
                            if (!closed.get()) {
                                publishPresenceOnClient(client, online = true)
                                onStatusLog?.invoke("Gmail dizini aktif ($serverName)")
                            }
                        }
                    }

                    override fun connectionLost(cause: Throwable?) {}
                    override fun messageArrived(topic: String?, message: MqttMessage?) {}
                    override fun deliveryComplete(token: IMqttDeliveryToken?) {}
                })

                client.connect(opts)
            } catch (e: Exception) {
                Log.w(TAG, "Server directory connect error ($brokerUrl): ${e.message}")
            }
        }
    }

    private fun buildPresenceJson(online: Boolean): JSONObject =
        JSONObject().apply {
            put("serverId", serverId)
            put("serverName", serverName)
            put("deviceModel", deviceModel)
            put("pin", serverPin)
            put("brokerUrl", serverBrokerUrl)
            put("appVersion", BuildConfig.VERSION_NAME)
            put("online", online)
            put("updatedAt", System.currentTimeMillis())
        }

    private fun publishPresenceOnClient(client: MqttClient, online: Boolean) {
        if (serverId.isEmpty() || serverPin.length < 8) return
        try {
            if (!client.isConnected) return
            val cryptoBox = getOrCreateBox()
            val topic = "droidlink/v217/acct/$accountHash/servers/$serverId"
            val bytes = cryptoBox.encrypt(
                buildPresenceJson(online).toString().toByteArray(Charsets.UTF_8)
            )
            val msg = MqttMessage(bytes).apply {
                qos = 1
                isRetained = true
            }
            client.publish(topic, msg)
        } catch (_: Exception) {
        }
    }

    fun close(publishOffline: Boolean = false) {
        if (!closed.compareAndSet(false, true)) return
        val snapshot = clients.values.toList()
        clients.clear()
        Thread {
            snapshot.forEach { c ->
                try {
                    if (publishOffline && role == "target" && c.isConnected) {
                        publishPresenceOnClient(c, online = false)
                    }
                } catch (_: Exception) {}
                try { if (c.isConnected) c.disconnectForcibly(150, 150) } catch (_: Exception) {}
                try { c.close(true) } catch (_: Exception) {}
            }
            executor.shutdownNow()
        }.start()
    }

    companion object {
        private const val TAG = "AccountDirectoryClient"

        fun computeAccountHash(normalizedEmail: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest("droidlink-v217-acct:$normalizedEmail".toByteArray(Charsets.UTF_8))
            return digest.take(16).joinToString("") { "%02x".format(it) }
        }
    }
}
