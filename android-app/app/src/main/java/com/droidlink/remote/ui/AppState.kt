package com.droidlink.remote.ui

import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.droidlink.remote.BuildConfig
import com.droidlink.remote.network.UpdateInfo
import com.droidlink.remote.security.PinGenerator
import com.droidlink.remote.service.SavedDevice
import org.json.JSONObject

class RemoteFile(val name: String, val size: Long)

class ChatLine(val mine: Boolean, val text: String)

class MirroredNotif(val app: String, val title: String, val text: String, val time: String)

class IncomingFile(val name: String, val total: Int) {
    val chunks = arrayOfNulls<ByteArray>(total)
    var received by mutableStateOf(0)
}

class UiState {
    var role by mutableStateOf("controller")
    var pin by mutableStateOf(PinGenerator.generateComplexPin())
    var pinInput by mutableStateOf("")
    var status by mutableStateOf("Hazır · QR veya güvenlik kodu ile bağlanın")
    var roomActive by mutableStateOf(false)
    var peerConnected by mutableStateOf(false)
    var sharing by mutableStateOf(false)
    var a11yOn by mutableStateOf(false)
    var cameraGranted by mutableStateOf(false)
    var batteryOptIgnored by mutableStateOf(false)
    var notifAccessOn by mutableStateOf(false)
    var allFilesAccess by mutableStateOf(false)
    var appLockPin by mutableStateOf<String?>(null)
    var appLocked by mutableStateOf(false)
    var callProtectEnabled by mutableStateOf(true)
    var autoConnect by mutableStateOf(true)
    var wallpaperId by mutableStateOf(0)
    var accentId by mutableStateOf(0)
    var callProtected by mutableStateOf(false)
    var appVersion by mutableStateOf(BuildConfig.VERSION_NAME)
    var updateInfo by mutableStateOf<UpdateInfo?>(null)
    var updateProgress by mutableStateOf<Int?>(null)
    var updateChecking by mutableStateOf(false)
    var fullscreen by mutableStateOf(false)
    var keyboardOpen by mutableStateOf(false)
    var quality by mutableStateOf("MEDIUM")
    var streamMode by mutableStateOf<String?>(null)
    var battery by mutableStateOf<Int?>(null)
    var charging by mutableStateOf(false)
    var tempC by mutableStateOf<Float?>(null)
    var ramFreeMb by mutableStateOf<Long?>(null)
    var storageFreeGb by mutableStateOf<Float?>(null)
    var netType by mutableStateOf<String?>(null)
    var frame by mutableStateOf<Bitmap?>(null)
    var camPhoto by mutableStateOf<Bitmap?>(null)
    var camStreaming by mutableStateOf(false)
    var camFront by mutableStateOf(false)
    var latencyMs by mutableStateOf<Int?>(null)
    var fps by mutableStateOf(0)
    var savedDevices by mutableStateOf<List<SavedDevice>>(emptyList())
    var files by mutableStateOf<List<RemoteFile>>(emptyList())
    var incoming by mutableStateOf<IncomingFile?>(null)
    var downloading by mutableStateOf<String?>(null)
    var folderName by mutableStateOf<String?>(null)
    val chat = mutableStateListOf<ChatLine>()
    val notifications = mutableStateListOf<MirroredNotif>()

    var frameCounter = 0
    var lastPongAt = 0L
    var downloadRequestedAt = 0L

    fun resetSession() {
        peerConnected = false
        fullscreen = false
        frame = null
        camPhoto = null
        camStreaming = false
        battery = null
        tempC = null
        ramFreeMb = null
        storageFreeGb = null
        netType = null
        latencyMs = null
        fps = 0
        streamMode = null
        callProtected = false
        files = emptyList()
        incoming = null
        downloading = null
        frameCounter = 0
    }
}

interface Actions {
    fun send(type: String, qos: Int = 1, build: JSONObject.() -> Unit = {})
    fun startTarget()
    fun connectController(pin: String)
    fun scanQr()
    fun disconnect()
    fun requestScreenShare()
    fun stopScreenShare()
    fun requestCameraPermission()
    fun requestBatteryOptimizationExemption()
    fun openNotificationAccess()
    fun requestAllFilesAccess()
    fun openAccessibility()
    fun openAppSettings()
    fun stopRing()
    fun setQuality(profile: String)
    fun download(file: RemoteFile)
    fun pickFolder()
    fun saveDevice(name: String, pin: String)
    fun removeDevice(pin: String)
    fun regeneratePin()
    fun startCamStream(front: Boolean)
    fun stopCamStream()
    fun saveAppLock(pin: String?)
    fun setCallProtect(enabled: Boolean)
    fun setAutoConnect(enabled: Boolean)
    fun switchRole(newRole: String)
    fun setWallpaper(id: Int)
    fun setAccent(id: Int)
    fun checkForUpdates(manual: Boolean = true)
    fun installUpdate()
}
