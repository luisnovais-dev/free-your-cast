package dev.freeyourcast.receiver

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import java.io.File
import java.util.concurrent.Executors
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import dev.freeyourcast.airplay.AirplayReceiverStub
import dev.freeyourcast.cast.CastReceiverStub
import dev.freeyourcast.concurrent.ConcurrentEnforcer
import dev.freeyourcast.concurrent.LocalAdb
import dev.freeyourcast.concurrent.ReceiverMode
import dev.freeyourcast.config.ConfigRepository
import dev.freeyourcast.discovery.MdnsAdvertiser
import dev.freeyourcast.dlna.DlnaRendererStub
import dev.freeyourcast.miracast.MiracastSinkStub
import dev.freeyourcast.p2p.P2pReceiver
import dev.freeyourcast.protocol.Protocol
import dev.freeyourcast.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Foreground service que mantém o receptor vivo enquanto a TV estiver ligada.
 *
 * Responsabilidades:
 *  * subir/derrubar o [P2pReceiver] (grupo Wi-Fi Direct em escuta no canal do STA);
 *  * carregar os protocolos habilitados no [ConfigRepository];
 *  * reagir a mudanças de configuração em runtime (troca de canal, modo, flags);
 *  * rodar em primeiro plano para não ser morto pelo sistema.
 *
 * Não expõe binder: a UI lê o estado pelo [ReceiverRuntime].
 */
class ReceiverService : Service() {

    private lateinit var config: ConfigRepository
    private var p2p: P2pReceiver? = null
    private var mdns: MdnsAdvertiser? = null
    private var enforcer: ConcurrentEnforcer? = null
    private val concurrentExecutor by lazy {
        Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "concurrent-adb").apply { isDaemon = true } }
    }

    private val protocols: List<Protocol> by lazy {
        listOf(
            MiracastSinkStub(),
            AirplayReceiverStub(),
            CastReceiverStub(),
            DlnaRendererStub(),
        )
    }

    private val preferenceListener =
        SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key != null) onConfigChanged(key)
        }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var stateJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        config = ConfigRepository.getInstance(this)

        startInForeground()

        p2p = P2pReceiver(this, config).also { it.start() }
        mdns = MdnsAdvertiser(this).also { if (config.advertiseMdns) it.start() }
        startEnabledProtocols()
        enforcer = ConcurrentEnforcer(
            shell = LocalAdb(File(filesDir, "adb")),
            modeProvider = {
                if (config.concurrentReceiver) ReceiverMode.RECEPTOR_DESTE_APP else ReceiverMode.FABRICANTE
            },
            audit = { appendAudit(it) },
            executor = concurrentExecutor,
        ).also { it.start() }

        config.addListener(preferenceListener)
        ReceiverRuntime.setServiceRunning(true)
        // A notificação segue o estado real do grupo (sobe, cai, muda), não só a configuração.
        stateJob = serviceScope.launch {
            ReceiverRuntime.p2pState.collect {
                updateNotification()
            }
        }
        Log.i(TAG, "receptor iniciado")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_RELOAD -> {
                Log.i(TAG, "reload solicitado pela UI")
                reloadAll()
            }
        }
        // Sticky: se o sistema matar o processo, o serviço volta (receptor é
        // permanente — abrir um app para ele ficar disponível é o problema).
        return START_STICKY
    }

    override fun onDestroy() {
        stateJob?.cancel()
        serviceScope.cancel()
        config.removeListener(preferenceListener)
        protocols.forEach { it.stop() }
        mdns?.stop()
        enforcer?.stop()
        concurrentExecutor.shutdownNow()
        p2p?.stop()
        ReceiverRuntime.setServiceRunning(false)
        Log.i(TAG, "receptor parado")
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    // ------------------------------------------------------------ reação à config

    private fun onConfigChanged(key: String) {
        when (key) {
            ConfigRepository.KEY_WIFI_P2P_ENABLE,
            ConfigRepository.KEY_P2P_LISTEN_CHANNEL,
            -> p2p?.applyConfiguration()

            ConfigRepository.KEY_CONCURRENT_RECEIVER -> enforcer?.requestNow()

            ConfigRepository.KEY_SUPPORT_MIRACAST,
            ConfigRepository.KEY_SUPPORT_AIRPLAY,
            ConfigRepository.KEY_SUPPORT_CAST,
            ConfigRepository.KEY_SUPPORT_DLNA,
            ConfigRepository.KEY_ADVERTISE_MDNS,
            -> {
                protocols.forEach { it.stop() }
                startEnabledProtocols()
            }
        }
        updateNotification()
    }

    private fun startEnabledProtocols() {
        protocols.forEach { protocol ->
            val enabled = when (protocol.id) {
                "miracast" -> config.supportMiracast
                "airplay" -> config.supportAirplay
                "cast" -> config.supportCast
                "dlna" -> config.supportDlna
                else -> true
            }
            if (enabled) protocol.start() else protocol.stop()
        }
        if (config.advertiseMdns && mdns?.isRunning != true) mdns?.start()
        if (!config.advertiseMdns) mdns?.stop()
    }

    /** Auditoria local (issue #18, Requisito 5): uma linha por ação, sem chaves nem caminhos. */
    private fun appendAudit(line: String) {
        Log.i(TAG, line)
        runCatching {
            val file = File(filesDir, AUDIT_FILE)
            file.appendText(line + "\n")
            // Limite de crescimento: com ADB indisponível, uma linha por minuto por pacote.
            if (file.length() > AUDIT_MAX_BYTES) {
                val kept = dev.freeyourcast.concurrent.AuditLog.trim(file.readLines(), AUDIT_KEEP_LINES)
                file.writeText(kept.joinToString("\n", postfix = "\n"))
            }
        }
    }

    private fun reloadAll() {
        p2p?.applyConfiguration()
        startEnabledProtocols()
        updateNotification()
    }

    // --------------------------------------------------------------- foreground

    private fun startInForeground() {
        val manager = getSystemService(NotificationManager::class.java)
        // Canal novo com importância padrão: a TV não mostra canais de baixa importância na
        // sombra de notificações, e a importância de um canal existente não pode ser mudada.
        manager.deleteNotificationChannel(LEGACY_CHANNEL_ID)
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_DEFAULT,
            ),
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_receiver)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(getString(R.string.notification_text_waiting))
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()

        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            notification,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
        )
    }

    /** Texto do estado: ativo mostra canal e endereço; os demais, a frase do estado. */
    private fun statusText(status: NotificationText): String {
        val state = ReceiverRuntime.p2pState.value
        return when (status) {
            NotificationText.ACTIVE -> {
                val channel = state.channel?.let { "canal $it" } ?: "canal —"
                getString(R.string.notification_text_active, channel, state.address ?: "—")
            }
            NotificationText.WAITING -> getString(R.string.notification_text_waiting)
            NotificationText.STOPPED -> getString(R.string.notification_text_stopped)
        }
    }


    private fun updateNotification() {
        val state = ReceiverRuntime.p2pState.value
        val text = statusText(NotificationText.of(state.running, state.groupActive))
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_receiver)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(text)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
        getSystemService(NotificationManager::class.java)
            .notify(NOTIFICATION_ID, notification)
    }

    companion object {
        private const val TAG = "ReceiverService"
        private const val CHANNEL_ID = "receiver_status"
        private const val LEGACY_CHANNEL_ID = "receiver"
        private const val NOTIFICATION_ID = 42

        const val ACTION_RELOAD = "dev.freeyourcast.action.RELOAD"
        private const val AUDIT_FILE = "concurrent-audit.log"
        private const val AUDIT_MAX_BYTES = 128_000L
        private const val AUDIT_KEEP_LINES = 500
    }
}
