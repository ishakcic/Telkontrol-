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
 * Aynı Gmail + Hesap Şifresi ile giriş yapan Server ve Kontrol cihazlarının
 * birbirini otomatik ve anında keşfetmesini sağlayan şifreli MQTT dizin istemcisi.
 *
 * Çift katmanlı keşif (tüm tanımlı broker'larda):
 * 1. Retained varlık kaydı: droidlink/v217/acct/<hash>/servers/<serverId>
 * 2. Canlı keşif/yanıt: Kontrolcü .../discover konusuna WHO_IS_ONLINE atar,
 *    aktif Server'lar .../announce konusuna anında yanıt döner.
 */
class AccountDirectoryClient(
    email: String,
    password: String,
    private val role: String,
    private val onServersUpdated: ((List<DiscoveredServer>) -> Unit)? = null,
    private val onStatusLog: ((String) -> Unit)? = null,
    private val onRenameRequested: ((String) -> Unit)? = null,
    private val onWakeRequested: (() -> Unit)? = null
) {
    private val normalizedEmail = email.trim().lowercase(Locale.ROOT)
    private val accountPassword = password.trim()
    private val accountHash = computeAccountHash(normalizedEmail, accountPassword)
    private val closed = AtomicBoolean(false)
    private val executor = Executors.newCachedThreadPool()
    private val boxLock = Any()

    @Volatile private var box: CryptoBox? = null
    private val clients = ConcurrentHashMap<String, MqttClient>()
    private val connectedBrokers = ConcurrentHashMap.newKeySet<String>()
    private val servers = ConcurrentHashMap<String, DiscoveredServer>()
    private val localAliases = ConcurrentHashMap<String, String>()
    private val hiddenServerIds = ConcurrentHashMap.newKeySet<String>()

    // Server yayın durumu
    @Volatile private var serverId: String = ""
    @Volatile private var serverName: String = ""
    @Volatile private var deviceModel: String = ""
    @Volatile private var serverPin: String = ""
    @Volatile private var serverBrokerUrl: String = SignalingClient.DEFAULT_BROKER

    private fun baseTopic() = "droidlink/v217/acct/$accountHash"
    private fun discoverTopic() = "${baseTopic()}/discover"
    private fun announceTopic() = "${baseTopic()}/announce"
    private fun serverRetainedTopic(sid: String) = "${baseTopic()}/servers/$sid"

    private fun getOrCreateBox(): CryptoBox {
        box?.let { return it }
        synchronized(boxLock) {
            box?.let { return it }
            val created = CryptoBox("acct:$normalizedEmail:$accountPassword")
            box = created
            return created
        }
    }

    private fun allTargetBrokers(preferred: String): List<String> =
        (SignalingClient.BROKERS.map { it.url } + preferred.trim())
            .filter { it.isNotEmpty() }
            .distinct()

    private fun emitDirectoryStatus(prefix: String) {
        if (connectedBrokers.isEmpty()) {
            onStatusLog?.invoke("$prefix (bağlanılıyor...)")
        } else {
            val labels = connectedBrokers.map { SignalingClient.brokerLabel(it) }.sorted().joinToString(", ")
            onStatusLog?.invoke("$prefix ($labels)")
        }
    }

    // ------------------------------------------------------------------ Controller

    fun startController(preferredBroker: String = SignalingClient.DEFAULT_BROKER) {
        if (closed.get() || normalizedEmail.isEmpty() || accountPassword.length < 6 || role != "controller") return
        emitDirectoryStatus("Dizin bağlanıyor")
        allTargetBrokers(preferredBroker).forEach { brokerUrl ->
            connectControllerBroker(brokerUrl)
        }
    }

    fun refreshController(preferredBroker: String = SignalingClient.DEFAULT_BROKER) {
        if (closed.get() || normalizedEmail.isEmpty() || accountPassword.length < 6 || role != "controller") return
        allTargetBrokers(preferredBroker).forEach { brokerUrl ->
            val existing = clients[brokerUrl]
            if (existing == null || !existing.isConnected) {
                connectControllerBroker(brokerUrl)
            } else {
                executor.execute { sendDiscoverPing(existing) }
            }
        }
        emitSortedServers()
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
                connectedBrokers.remove(brokerUrl)
                val cryptoBox = getOrCreateBox()
                val cid = "dlacct_c_${UUID.randomUUID().toString().take(8)}"
                val subServers = "${baseTopic()}/servers/+"
                val subAnnounce = announceTopic()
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
                        connectedBrokers.add(brokerUrl)
                        emitDirectoryStatus("Dizin aktif")
                        executor.execute {
                            if (closed.get()) return@execute
                            try {
                                client.subscribe(arrayOf(subServers, subAnnounce), intArrayOf(1, 1))
                                sendDiscoverPing(client)
                            } catch (e: Exception) {
                                Log.w(TAG, "Subscribe failed on $brokerUrl: ${e.message}")
                            }
                        }
                    }

                    override fun connectionLost(cause: Throwable?) {
                        connectedBrokers.remove(brokerUrl)
                        if (!closed.get()) emitDirectoryStatus("Dizin yenileniyor")
                    }

                    override fun messageArrived(topic: String?, message: MqttMessage?) {
                        if (closed.get()) return
                        val bytes = message?.payload ?: return
                        if (bytes.isEmpty()) {
                            val removedId = topic?.substringAfterLast("/servers/", "")?.trim().orEmpty()
                            if (removedId.isNotEmpty() && servers.remove(removedId) != null) {
                                emitSortedServers()
                            }
                            return
                        }
                        try {
                            val json = JSONObject(String(cryptoBox.decrypt(bytes), Charsets.UTF_8))
                            val sid = json.optString("serverId").trim()
                            val sName = json.optString("serverName").trim()
                            val pin = json.optString("pin").trim()
                            if (sid.isEmpty() || pin.length < 8) return
                            if (hiddenServerIds.contains(sid)) return
                            val effectiveName = localAliases[sid]?.takeIf { it.isNotBlank() }
                                ?: sName.ifEmpty { json.optString("deviceModel", "Server") }
                            val item = DiscoveredServer(
                                serverId = sid,
                                serverName = effectiveName,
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
                connectedBrokers.remove(brokerUrl)
                Log.w(TAG, "Controller directory connect error ($brokerUrl): ${e.message}")
                if (connectedBrokers.isEmpty()) {
                    onStatusLog?.invoke("Dizin bağlantı hatası: ${e.message ?: "Erişilemedi"}")
                }
            }
        }
    }

    private fun sendDiscoverPing(client: MqttClient) {
        try {
            if (!client.isConnected) return
            val cryptoBox = getOrCreateBox()
            val payload = JSONObject()
                .put("type", "WHO_IS_ONLINE")
                .put("ts", System.currentTimeMillis())
                .toString()
                .toByteArray(Charsets.UTF_8)
            val msg = MqttMessage(cryptoBox.encrypt(payload)).apply {
                qos = 1
                isRetained = false
            }
            client.publish(discoverTopic(), msg)
        } catch (_: Exception) {
        }
    }

    fun applyLocalAliases(aliases: Map<String, String>) {
        localAliases.clear()
        aliases.forEach { (k, v) ->
            if (k.isNotBlank() && v.isNotBlank()) localAliases[k.trim()] = v.trim()
        }
        servers.entries.forEach { entry ->
            val alias = localAliases[entry.key]
            if (!alias.isNullOrBlank() && entry.value.serverName != alias) {
                servers[entry.key] = entry.value.copy(serverName = alias)
            }
        }
        emitSortedServers()
    }

    fun applyHiddenServerIds(ids: Set<String>) {
        hiddenServerIds.clear()
        ids.forEach { id ->
            val clean = id.trim()
            if (clean.isNotEmpty()) {
                hiddenServerIds.add(clean)
                servers.remove(clean)
            }
        }
        emitSortedServers()
    }

    fun renameServerFromController(targetServerId: String, newName: String) {
        val sid = targetServerId.trim()
        val cleanName = newName.trim()
        if (closed.get() || sid.isEmpty() || cleanName.isEmpty()) return
        localAliases[sid] = cleanName
        servers[sid]?.let { prev ->
            servers[sid] = prev.copy(serverName = cleanName)
        }
        emitSortedServers()
        val payload = JSONObject()
            .put("type", "RENAME_SERVER")
            .put("serverId", sid)
            .put("serverName", cleanName)
            .put("ts", System.currentTimeMillis())
            .toString()
            .toByteArray(Charsets.UTF_8)
        clients.values.forEach { client ->
            if (client.isConnected) {
                executor.execute {
                    try {
                        val enc = getOrCreateBox().encrypt(payload)
                        client.publish(discoverTopic(), MqttMessage(enc).apply {
                            qos = 1
                            isRetained = false
                        })
                    } catch (_: Exception) {}
                }
            }
        }
    }

    fun deleteServerFromController(targetServerId: String) {
        val sid = targetServerId.trim()
        if (closed.get() || sid.isEmpty()) return
        hiddenServerIds.add(sid)
        localAliases.remove(sid)
        servers.remove(sid)
        emitSortedServers()
        clients.values.forEach { client ->
            if (client.isConnected) {
                executor.execute {
                    try {
                        client.publish(serverRetainedTopic(sid), MqttMessage(ByteArray(0)).apply {
                            qos = 1
                            isRetained = true
                        })
                    } catch (_: Exception) {}
                }
            }
        }
    }

    fun sendWakeSignal(targetServerId: String) {
        val sid = targetServerId.trim()
        if (closed.get() || sid.isEmpty()) return
        val payload = JSONObject()
            .put("type", "WAKE_SERVER")
            .put("serverId", sid)
            .put("ts", System.currentTimeMillis())
            .toString()
            .toByteArray(Charsets.UTF_8)
        clients.values.forEach { client ->
            if (client.isConnected) {
                executor.execute {
                    try {
                        val enc = getOrCreateBox().encrypt(payload)
                        client.publish(discoverTopic(), MqttMessage(enc).apply {
                            qos = 1
                            isRetained = false
                        })
                    } catch (_: Exception) {}
                }
            }
        }
    }

    private fun emitSortedServers() {
        val now = System.currentTimeMillis()
        val sorted = servers.values
            .filterNot { hiddenServerIds.contains(it.serverId) }
            .map { srv ->
                val alias = localAliases[srv.serverId]
                val named = if (!alias.isNullOrBlank()) srv.copy(serverName = alias) else srv
                if (named.online && named.updatedAt > 0L && now - named.updatedAt > 90_000L) {
                    named.copy(online = false)
                } else {
                    named
                }
            }.sortedWith(
            compareByDescending<DiscoveredServer> { it.online }
                .thenBy { it.serverName.lowercase(Locale.ROOT) }
        )
        onServersUpdated?.invoke(sorted)
    }

    // ------------------------------------------------------------------ Server

    fun startOrUpdateServer(
        id: String,
        name: String,
        model: String,
        pin: String,
        brokerUrl: String
    ) {
        if (closed.get() || normalizedEmail.isEmpty() || accountPassword.length < 6 || role != "target") return
        serverId = id
        serverName = name.trim().ifEmpty { model.ifBlank { "Android Server" } }
        deviceModel = model
        serverPin = pin
        serverBrokerUrl = brokerUrl.trim().ifEmpty { SignalingClient.DEFAULT_BROKER }

        allTargetBrokers(serverBrokerUrl).forEach { targetUrl ->
            val existing = clients[targetUrl]
            if (existing != null && existing.isConnected) {
                executor.execute {
                    publishPresenceOnClient(existing, online = true, alsoAnnounce = true)
                }
            } else {
                connectServerBroker(targetUrl)
            }
        }
    }

    fun refreshServerPresence() {
        if (closed.get() || normalizedEmail.isEmpty() || accountPassword.length < 6 || role != "target") return
        allTargetBrokers(serverBrokerUrl).forEach { targetUrl ->
            val client = clients[targetUrl]
            if (client != null && client.isConnected) {
                executor.execute {
                    publishPresenceOnClient(client, online = true, alsoAnnounce = false)
                }
            } else {
                connectServerBroker(targetUrl)
            }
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
                connectedBrokers.remove(brokerUrl)
                val cryptoBox = getOrCreateBox()
                val cid = "dlacct_s_${UUID.randomUUID().toString().take(8)}"
                val rTopic = serverRetainedTopic(serverId)
                val dTopic = discoverTopic()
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
                    setWill(rTopic, lwtBytes, 1, true)
                }

                client.setCallback(object : MqttCallbackExtended {
                    override fun connectComplete(reconnect: Boolean, serverURI: String?) {
                        if (closed.get()) return
                        connectedBrokers.add(brokerUrl)
                        executor.execute {
                            if (!closed.get()) {
                                try {
                                    client.subscribe(dTopic, 1)
                                } catch (_: Exception) {}
                                publishPresenceOnClient(client, online = true, alsoAnnounce = true)
                                emitDirectoryStatus("Yayında: $serverName")
                            }
                        }
                    }

                    override fun connectionLost(cause: Throwable?) {
                        connectedBrokers.remove(brokerUrl)
                        if (!closed.get()) emitDirectoryStatus("Dizin yenileniyor")
                    }

                    override fun messageArrived(topic: String?, message: MqttMessage?) {
                        if (closed.get()) return
                        val bytes = message?.payload ?: return
                        try {
                            val json = JSONObject(String(cryptoBox.decrypt(bytes), Charsets.UTF_8))
                            when (json.optString("type")) {
                                "WHO_IS_ONLINE" -> {
                                    executor.execute {
                                        if (!closed.get()) {
                                            publishPresenceOnClient(client, online = true, alsoAnnounce = true)
                                        }
                                    }
                                }
                                "RENAME_SERVER" -> {
                                    val targetId = json.optString("serverId").trim()
                                    val nextName = json.optString("serverName").trim()
                                    if (targetId == serverId && nextName.isNotEmpty()) {
                                        serverName = nextName
                                        onRenameRequested?.invoke(nextName)
                                        executor.execute {
                                            if (!closed.get()) {
                                                publishPresenceOnClient(client, online = true, alsoAnnounce = true)
                                            }
                                        }
                                    }
                                }
                                "WAKE_SERVER" -> {
                                    val targetId = json.optString("serverId").trim()
                                    if (targetId.isEmpty() || targetId == serverId) {
                                        onWakeRequested?.invoke()
                                        executor.execute {
                                            if (!closed.get()) {
                                                publishPresenceOnClient(client, online = true, alsoAnnounce = true)
                                            }
                                        }
                                    }
                                }
                            }
                        } catch (_: Exception) {
                        }
                    }

                    override fun deliveryComplete(token: IMqttDeliveryToken?) {}
                })

                client.connect(opts)
            } catch (e: Exception) {
                connectedBrokers.remove(brokerUrl)
                Log.w(TAG, "Server directory connect error ($brokerUrl): ${e.message}")
                if (connectedBrokers.isEmpty()) {
                    onStatusLog?.invoke("Dizin bağlantı hatası: ${e.message ?: "Erişilemedi"}")
                }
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

    private fun publishPresenceOnClient(client: MqttClient, online: Boolean, alsoAnnounce: Boolean) {
        if (serverId.isEmpty() || serverPin.length < 8) return
        try {
            if (!client.isConnected) return
            val cryptoBox = getOrCreateBox()
            val bytes = cryptoBox.encrypt(
                buildPresenceJson(online).toString().toByteArray(Charsets.UTF_8)
            )
            client.publish(
                serverRetainedTopic(serverId),
                MqttMessage(bytes).apply {
                    qos = 1
                    isRetained = true
                }
            )
            if (alsoAnnounce) {
                client.publish(
                    announceTopic(),
                    MqttMessage(bytes).apply {
                        qos = 1
                        isRetained = false
                    }
                )
            }
        } catch (_: Exception) {
        }
    }

    fun close(publishOffline: Boolean = false) {
        if (!closed.compareAndSet(false, true)) return
        val snapshot = clients.values.toList()
        clients.clear()
        connectedBrokers.clear()
        Thread {
            snapshot.forEach { c ->
                try {
                    if (publishOffline && role == "target" && c.isConnected) {
                        publishPresenceOnClient(c, online = false, alsoAnnounce = true)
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

        fun computeAccountHash(normalizedEmail: String, password: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest("droidlink-v220-acct:$normalizedEmail:$password".toByteArray(Charsets.UTF_8))
            return digest.take(16).joinToString("") { "%02x".format(it) }
        }
    }
}
