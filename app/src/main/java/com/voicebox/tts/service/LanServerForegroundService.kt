package com.voicebox.tts.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.voicebox.tts.MainActivity
import com.voicebox.tts.R
import com.voicebox.tts.VoiceBoxApplication
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.net.Inet4Address
import java.net.NetworkInterface

data class LanServerRuntimeState(
    val running: Boolean = false,
    val hostIp: String = "127.0.0.1",
    val port: Int = 8765,
    val errorMessage: String? = null
) {
    val baseUrl: String
        get() = "http://$hostIp:$port"
}

class LanServerForegroundService : Service() {

    private var server: LanTtsHttpServer? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopServerInternal()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                val port = intent?.getIntExtra(EXTRA_PORT, 8765) ?: 8765
                startServerInternal(port)
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        stopServerInternal()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startServerInternal(port: Int) {
        if (server != null && _runtimeState.value.running) return
        val app = application as VoiceBoxApplication
        val container = app.container
        val ip = detectLocalIpv4()

        val notification = buildNotification("http://$ip:$port")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        runCatching {
            val httpServer = LanTtsHttpServer(
                port = port,
                configProvider = {
                    val settings = container.settingsRepository.currentSettings.value
                    val installed = container.hubRepository.installedModels.value.values.map { "${it.modelName} (${it.tier})" }
                    val voices = container.engineManager.getVoicesForModel(settings.serverDefaultModelId)
                        .map { it.id to it.name }
                    LanServerConfig(
                        authEnabled = settings.serverAuthEnabled,
                        pairingCode = settings.serverPairingCode,
                        defaultModelId = settings.serverDefaultModelId,
                        maxChars = settings.serverMaxChars,
                        availableModels = installed.ifEmpty { listOf("Kokoro-82M") },
                        availableVoices = voices
                    )
                },
                synthesizeDelegate = { req ->
                    val settings = container.settingsRepository.currentSettings.value
                    container.engineManager.synthesize(
                        req.copy(modelTier = settings.serverDefaultModelTier.takeIf { it.isNotBlank() }),
                        settings
                    )
                }
            )
            httpServer.start(15_000, false)
            server = httpServer
            _logsFlow.value = emptyList()
            activeServerRef = httpServer
            _runtimeState.value = LanServerRuntimeState(running = true, hostIp = ip, port = port)

            val pm = getSystemService(PowerManager::class.java)
            wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "VoiceBoxTTS:LanServer")?.apply {
                acquire(2 * 60 * 60 * 1000L)
            }
        }.onFailure { err ->
            _runtimeState.value = LanServerRuntimeState(
                running = false,
                hostIp = ip,
                port = port,
                errorMessage = "端口 $port 启动失败: ${err.message}"
            )
            stopSelf()
        }
    }

    private fun stopServerInternal() {
        runCatching { server?.stop() }
        server = null
        activeServerRef = null
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
        wakeLock = null
        _runtimeState.value = _runtimeState.value.copy(running = false)
    }

    private fun buildNotification(url: String): Notification {
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply { putExtra("navigate_to", "share") },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("声匣 TTS 共享服务运行中")
            .setContentText("局域网地址：$url")
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            nm?.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "局域网 TTS 共享服务",
                    NotificationManager.IMPORTANCE_LOW
                )
            )
        }
    }

    companion object {
        private const val CHANNEL_ID = "voicebox_lan_server"
        private const val NOTIFICATION_ID = 1002
        const val ACTION_START = "com.voicebox.tts.action.LAN_START"
        const val ACTION_STOP = "com.voicebox.tts.action.LAN_STOP"
        const val EXTRA_PORT = "port"

        private val _runtimeState = MutableStateFlow(LanServerRuntimeState(hostIp = detectLocalIpv4()))
        val runtimeState: StateFlow<LanServerRuntimeState> = _runtimeState.asStateFlow()

        private val _logsFlow = MutableStateFlow<List<ServerRequestLog>>(emptyList())
        @Volatile var activeServerRef: LanTtsHttpServer? = null

        fun start(context: Context, port: Int) {
            val intent = Intent(context, LanServerForegroundService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_PORT, port)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            runCatching {
                context.startService(
                    Intent(context, LanServerForegroundService::class.java).apply { action = ACTION_STOP }
                )
            }
        }

        fun refreshHostIp() {
            _runtimeState.value = _runtimeState.value.copy(hostIp = detectLocalIpv4())
        }

        fun detectLocalIpv4(): String {
            return runCatching {
                val interfaces = NetworkInterface.getNetworkInterfaces() ?: return "127.0.0.1"
                val candidates = mutableListOf<String>()
                for (intf in interfaces) {
                    if (!intf.isUp || intf.isLoopback) continue
                    for (addr in intf.inetAddresses) {
                        if (addr is Inet4Address && !addr.isLoopbackAddress) {
                            val ip = addr.hostAddress.orEmpty()
                            if (ip.startsWith("192.168.") || ip.startsWith("10.") || ip.startsWith("172.")) {
                                if (intf.name.startsWith("wlan", true)) return ip
                                candidates += ip
                            }
                        }
                    }
                }
                candidates.firstOrNull() ?: "127.0.0.1"
            }.getOrDefault("127.0.0.1")
        }
    }
}
