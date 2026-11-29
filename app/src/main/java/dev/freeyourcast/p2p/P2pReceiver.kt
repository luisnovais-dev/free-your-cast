package dev.freeyourcast.p2p

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pGroup
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import dev.freeyourcast.config.ConfigRepository
import dev.freeyourcast.receiver.ReceiverRuntime
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * Config do grupo: frequência explícita (SCC) com credenciais próprias. Sem endereço de peer,
 * o Builder exige nome de rede e senha (sem eles, `build()` lança IllegalStateException).
 */
internal fun buildGroupConfig(credentials: GroupCredentials, frequencyMhz: Int): WifiP2pConfig =
    WifiP2pConfig.Builder()
        .setNetworkName(credentials.networkName)
        .setPassphrase(credentials.passphrase)
        .setGroupOperatingFrequency(frequencyMhz)
        .build()

/** SSID de grupos criados por este app: DIRECT-xxxx-FreeYourCast. */
internal val OWN_GROUP_SSID = Regex("DIRECT-[A-Za-z0-9]{4}-FreeYourCast")

/** Credenciais do grupo criado pelo receptor: SSID `DIRECT-…` e senha WPA2 aleatórias. */
internal class GroupCredentials(val networkName: String, val passphrase: String) {
    override fun toString(): String = "GroupCredentials(networkName=$networkName, passphrase=***)"

    companion object {
        /** Credenciais do processo: a UI e o grupo usam o mesmo par. */
        val current: GroupCredentials by lazy { generate() }

        private const val ALPHABET = "abcdefghijkmnpqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789"

        /** SSID com prefixo DIRECT- (exigido pelo Wi-Fi Direct) e 4 caracteres aleatórios. */
        fun generate(random: java.security.SecureRandom = java.security.SecureRandom()): GroupCredentials {
            val suffix = randomString(random, 4)
            val passphrase = randomString(random, 16)
            return GroupCredentials("DIRECT-$suffix-FreeYourCast", passphrase)
        }

        private fun randomString(random: java.security.SecureRandom, length: Int): String =
            buildString(length) { repeat(length) { append(ALPHABET[random.nextInt(ALPHABET.length)]) } }
    }
}

/**
 * Cria e mantém um grupo Wi-Fi Direct em escuta passiva — o coração do receptor.
 *
 * ## Por que "mesmo canal do STA"
 *
 * Nas TVs Android de baixo custo o SoC tem **uma única rádio**: a interface STA
 * (Wi-Fi de infraestrutura) e a interface P2P compartilham o mesmo rádio. Se o
 * grupo Wi-Fi Direct operar em um canal diferente do canal em que o STA está
 * associado, o driver tem de saltar entre canais (MCC) e a conexão de rede cai
 * no meio do espelhamento. O padrão correto é **SCC (Single Channel
 * Concurrency)**: ler a frequência atual do STA e criar o grupo exatamente
 * nela.
 *
 * Fluxo:
 *  1. Ler `WifiInfo.frequency` do STA (sem disparar scan).
 *  2. Converter frequência → canal (ver [RadioChannels]).
 *  3. `WifiP2pConfig.Builder.setGroupOperatingFrequency(frequência)` (minSdk 29).
 *  4. Ficar em escuta passiva: **nenhum `discoverPeers`** — quem conecta é o
 *     remetente. A descoberta ativa, quando existir, é ticket próprio (#6).
 *
 * TODO(docs/CONTRATO.md): comportamento exato a replicar (nome do grupo,
 * passphrase, timeout de inatividade, serviço de provisionamento) está no
 * contrato. Este arquivo cobre a mecânica de rádio; o resto depende dele.
 */
class P2pReceiver(
    private val context: Context,
    private val config: ConfigRepository,
) {

    private val appContext = context.applicationContext

    @Suppress("DEPRECATION")
    private val wifiManager =
        appContext.getSystemService(Context.WIFI_SERVICE) as WifiManager

    @Suppress("DEPRECATION")
    private val p2pManager =
        appContext.getSystemService(Context.WIFI_P2P_SERVICE) as WifiP2pManager

    private val groupCredentials: GroupCredentials get() = GroupCredentials.current

    private var channel: WifiP2pManager.Channel? = null
    private var running = false
    private var receiverRegistered = false
    private var staleGroupRetried = false

    /** Frequência do grupo criado por este app, ou null se não há grupo próprio no ar. */
    private var ownFrequencyMhz: Int? = null
    private var waitAttempt = 0
    private var staCallback: ConnectivityManager.NetworkCallback? = null
    private val createGate = CreateGate()
    private val handler = Handler(Looper.getMainLooper())
    private val reevaluateRunnable = Runnable { reevaluate() }

    private val intentFilter = IntentFilter().apply {
        addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION)
        addAction(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION)
        addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
        addAction(WifiP2pManager.WIFI_P2P_THIS_DEVICE_CHANGED_ACTION)
    }

    private val channelListener = object : WifiP2pManager.ChannelListener {
        override fun onChannelDisconnected() {
            Log.w(TAG, "canal Wi-Fi Direct desconectado; recriando")
            channel = null
            publish { it.copy(groupActive = false, lastError = "canal perdido; recriando") }
            if (running) ensureChannel()
        }
    }

    private val broadcastReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            when (intent.action) {
                WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION -> {
                    val state = intent.getIntExtra(
                        WifiP2pManager.EXTRA_WIFI_STATE,
                        WifiP2pManager.WIFI_P2P_STATE_DISABLED,
                    )
                    Log.i(TAG, "estado do Wi-Fi Direct: $state")
                }

                WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION ->
                    handleConnectionChanged(intent)

                WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION ->
                    Log.d(TAG, "lista de peers atualizada (modo ativo)")

                WifiP2pManager.WIFI_P2P_THIS_DEVICE_CHANGED_ACTION ->
                    Log.d(TAG, "nome do dispositivo P2P alterado")
            }
        }
    }

    // ------------------------------------------------------------------ ciclo

    /** Sobe o canal, registra o broadcast e aplica o modo configurado. */
    fun start() {
        if (running) return
        running = true
        staleGroupRetried = false
        waitAttempt = 0
        ensureChannel()
        registerReceiver()
        registerStaCallback()
        applyConfiguration()
    }

    /** Reaplica as preferências sem reiniciar o serviço (chamado ao mudar config). */
    fun applyConfiguration() {
        if (!running) return
        if (!config.wifiP2PEnable) {
            removeGroup()
            publish {
                it.copy(
                    running = false,
                    groupActive = false,
                    networkName = null,
                    address = null,
                    lastError = null,
                )
            }
            return
        }
        publish { it.copy(running = true, lastError = null) }
        createGroup()
    }

    fun stop() {
        if (!running) return
        running = false
        handler.removeCallbacks(reevaluateRunnable)
        unregisterStaCallback()
        createGate.release()
        waitAttempt = 0
        removeGroup()
        unregisterReceiver()
        channel?.let { ch ->
            ch.close()
        }
        channel = null
        publish {
            it.copy(
                running = false,
                groupActive = false,
                networkName = null,
                channel = null,
                frequencyMhz = null,
                address = null,
            )
        }
    }

    // ------------------------------------------------------------ Wi-Fi Direct

    private fun ensureChannel() {
        if (channel != null) return
        channel = p2pManager.initialize(appContext, appContext.mainLooper, channelListener)
        if (channel == null) {
            Log.e(TAG, "WifiP2pManager.initialize devolveu canal nulo")
            publish { it.copy(lastError = "sem canal Wi-Fi Direct") }
        }
    }

    private fun registerReceiver() {
        if (receiverRegistered) return
        // Broadcasts do sistema: NOT_EXPORTED continua recebendo-os (API 34+ exige
        // a escolha explícita de exportação).
        ContextCompat.registerReceiver(
            appContext,
            broadcastReceiver,
            intentFilter,
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        receiverRegistered = true
    }

    private fun unregisterReceiver() {
        if (!receiverRegistered) return
        runCatching { appContext.unregisterReceiver(broadcastReceiver) }
        receiverRegistered = false
    }

    /**
     * Leitura do STA para a política de canal. Só lê o estado corrente e a última
     * varredura do sistema: **não dispara `startScan`** (C-04).
     */
    @Suppress("DEPRECATION", "MissingPermission")
    private fun readSta(): StaSnapshot {
        val info = wifiManager.connectionInfo
        val scans = runCatching { wifiManager.scanResults }
            .getOrDefault(emptyList())
            .map { StaScanEntry(it.BSSID, it.frequency) }
        return StaSnapshot(
            networkId = info?.networkId ?: -1,
            bssid = info?.bssid,
            connectedMhz = info?.frequency ?: 0,
            scanResults = scans,
        )
    }

    /**
     * Cria o grupo na frequência escolhida pela [ChannelPolicy]. Nunca chama o driver
     * sem frequência (decisão D1): sem frequência, agenda nova leitura do STA.
     * Uma criação por vez (I2): se já há uma pendente, o pedido é ignorado.
     */
    @Suppress("DEPRECATION", "MissingPermission")
    private fun createGroup() {
        if (!createGate.tryAcquire()) {
            Log.d(TAG, "criação de grupo já pendente; pedido ignorado")
            return
        }
        val ch = channel ?: run {
            createGate.release()
            publish { it.copy(lastError = "canal Wi-Fi Direct indisponível") }
            return
        }
        if (!hasP2pPermission()) {
            createGate.release()
            Log.e(TAG, "permissão Wi-Fi Direct ausente; grupo não criado")
            publish { it.copy(lastError = "permissão Wi-Fi Direct ausente") }
            return
        }

        val choice = ChannelPolicy.operatingChoice(config.p2pListenChannel, readSta())
        val frequency = choice.frequencyMhz
        if (frequency == null) {
            createGate.release()
            Log.w(TAG, "frequência do STA ainda desconhecida; nova leitura em breve")
            publish { it.copy(groupActive = false, lastError = "aguardando Wi-Fi da TV") }
            scheduleWaitForSta()
            return
        }

        waitAttempt = 0
        // minSdk 29: frequência explícita no config => canal do grupo = canal do STA (C-11).
        // Sem endereço de peer, o Builder exige nome de rede e senha: o próprio grupo
        // define essas credenciais (geradas uma vez por processo, nunca logadas).
        val listener = actionListener("createGroup", choice)
        p2pManager.createGroup(ch, buildGroupConfig(groupCredentials, frequency), listener)
    }

    /** Agenda a próxima leitura do STA com o backoff da [ChannelPolicy]. */
    private fun scheduleWaitForSta() {
        val delay = ChannelPolicy.retryDelayMs(waitAttempt)
        waitAttempt++
        scheduleReevaluate(delay)
    }

    private fun scheduleReevaluate(delayMs: Long) {
        handler.removeCallbacks(reevaluateRunnable)
        handler.postDelayed(reevaluateRunnable, delayMs)
    }

    /**
     * Relê o STA e aplica a decisão: cria, mantém, recria na nova frequência ou aguarda.
     * Roda na thread principal (pelo [handler]).
     */
    private fun reevaluate() {
        if (!running || !config.wifiP2PEnable) return
        val choice = ChannelPolicy.operatingChoice(config.p2pListenChannel, readSta())
        when (ChannelPolicy.decide(choice.frequencyMhz, ownFrequencyMhz)) {
            GroupDecision.Wait -> scheduleWaitForSta()
            GroupDecision.Keep -> Log.d(TAG, "grupo já está na frequência do STA")
            is GroupDecision.Create -> createGroup()
            is GroupDecision.Recreate -> {
                Log.i(TAG, "canal do STA mudou; recriando grupo (${ChannelPolicy.describeSource(choice)})")
                removeGroupThen { createGroup() }
            }
        }
    }

    /**
     * Acompanha o STA com um [ConnectivityManager.NetworkCallback] de Wi-Fi. Cada evento
     * só agenda uma releitura com atraso (o STA precisa terminar a reassociação).
     * A frequência vem de [readSta], não do transporte do callback: não há flag de local.
     */
    private fun registerStaCallback() {
        if (staCallback != null) return
        val cm = appContext.getSystemService(ConnectivityManager::class.java) ?: return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = scheduleReevaluate(STA_SETTLE_MS)

            override fun onCapabilitiesChanged(
                network: Network,
                networkCapabilities: NetworkCapabilities,
            ) = scheduleReevaluate(STA_SETTLE_MS)

            override fun onLost(network: Network) {
                Log.i(TAG, "STA sem rede; aguardando reassociação")
            }
        }
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .build()
        cm.registerNetworkCallback(request, callback)
        staCallback = callback
    }

    private fun unregisterStaCallback() {
        val callback = staCallback ?: return
        staCallback = null
        runCatching {
            appContext.getSystemService(ConnectivityManager::class.java)
                ?.unregisterNetworkCallback(callback)
        }
    }

    private fun actionListener(op: String, choice: OperatingChoice) =
        object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                createGate.release()
                val frequency = choice.frequencyMhz
                val channelNumber = frequency?.let { RadioChannels.frequencyMhzToChannel(it) }
                ownFrequencyMhz = frequency
                Log.i(TAG, "$op ok: canal=$channelNumber freq=${frequency}MHz ${ChannelPolicy.describeSource(choice)}")
                publish {
                    staleGroupRetried = false
                    it.copy(
                        running = true,
                        groupActive = true,
                        channel = channelNumber,
                        frequencyMhz = frequency,
                        lastError = null,
                    )
                }
                // O STA pode ter mudado durante a criação: confere logo depois.
                scheduleReevaluate(STA_SETTLE_MS)
            }

            override fun onFailure(reason: Int) {
                createGate.release()
                // BUSY no createGroup: sobrou um grupo do processo anterior, com outras
                // credenciais. Remove e recria uma vez; sem essa limpeza, a UI mostraria
                // SSID e senha que não batem com o grupo real.
                if (op == "createGroup" && reason == WifiP2pManager.BUSY) {
                    onGroupBusy()
                    return
                }
                Log.e(TAG, "$op falhou (reason=$reason)")
                publish { it.copy(groupActive = false, lastError = "createGroup falhou ($reason)") }
            }
        }

    /**
     * BUSY no createGroup: já existe um grupo no sistema. Pergunta qual é antes de agir:
     *  - grupo com as nossas credenciais: está ativo, só sincroniza o estado (sem remover,
     *    para não derrubar um celular conectado);
     *  - grupo de outro processo (credenciais antigas): remove e recria uma vez.
     */
    @Suppress("MissingPermission") // permissão checada em hasP2pPermission() antes da chamada
    private fun onGroupBusy() {
        val ch = channel ?: return
        if (!hasP2pPermission()) return
        p2pManager.requestGroupInfo(ch) { group ->
            // Só grupos deste app (padrão DIRECT-…-FreeYourCast) de outro processo. Outros grupos
            // do sistema (ex.: o da própria TV) não são nossos e não são removidos.
            val stale = group != null &&
                group.networkName != groupCredentials.networkName &&
                OWN_GROUP_SSID.matches(group.networkName ?: "")
            if (stale && !staleGroupRetried) {
                staleGroupRetried = true
                Log.w(TAG, "grupo de outro processo no sistema; removendo e recriando")
                removeGroupThen { createGroup() }
            } else if (stale) {
                // Grupo de outro processo continua no sistema: não é o nosso grupo.
                Log.w(TAG, "grupo de outro processo ainda ativo; receptor não está no grupo")
                publish { it.copy(groupActive = false, lastError = "outro grupo Wi-Fi Direct ativo") }
            } else {
                publish { it.copy(groupActive = group != null) }
            }
        }
    }

    /** Remove o grupo do sistema e executa [next] em qualquer resultado. */
    private fun removeGroupThen(next: () -> Unit) {
        val ch = channel ?: return
        p2pManager.removeGroup(ch, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                ownFrequencyMhz = null
                next()
            }
            override fun onFailure(reason: Int) {
                Log.w(TAG, "removeGroup antes de recriar falhou (reason=$reason)")
                ownFrequencyMhz = null
                next()
            }
        })
    }

    private fun removeGroup() {
        val ch = channel ?: return
        if (!hasP2pPermission()) return
        p2pManager.removeGroup(ch, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                ownFrequencyMhz = null
                Log.i(TAG, "grupo removido")
            }
            override fun onFailure(reason: Int) {
                Log.w(TAG, "removeGroup falhou (reason=$reason)")
            }
        })
    }

    // ------------------------------------------------------------- conexões

    private fun handleConnectionChanged(intent: Intent) {
        @Suppress("DEPRECATION")
        val group: WifiP2pGroup? =
            intent.getParcelableExtra(WifiP2pManager.EXTRA_WIFI_P2P_GROUP)
        if (group != null && group.isGroupOwner) {
            Log.i(
                TAG,
                "grupo ativo: ${group.networkName} (${group.clientList.size} cliente(s))",
            )
            publish {
                it.copy(
                    groupActive = true,
                    networkName = group.networkName,
                    address = p2pIpv4Address(),
                )
            }
        } else if (group != null) {
            // Papel de cliente não é esperado nesta arquitetura (o TV é o alvo).
            Log.w(TAG, "grupo em papel de cliente — inesperado; recriando como owner")
            publish { it.copy(groupActive = false, lastError = "grupo em papel de cliente") }
            if (running && config.wifiP2PEnable) createGroup()
        } else {
            // Sem conexão: volta a escutar no canal do STA. O grupo próprio não existe mais.
            Log.i(TAG, "conexão P2P encerrada; recriando grupo passivo")
            ownFrequencyMhz = null
            publish { it.copy(groupActive = false, address = null) }
            if (running && config.wifiP2PEnable) createGroup()
        }
    }

    /** Endereço IPv4 da interface P2P (p2p0 / p2p-p2p0-0 / ap0 em alguns SoCs). */
    private fun p2pIpv4Address(): String? = runCatching {
        NetworkInterface.getNetworkInterfaces()
            ?.toList()
            .orEmpty()
            .filter { it.isUp && (it.name.startsWith("p2p") || it.name.startsWith("swlan") || it.name.startsWith("ap")) }
            .flatMap { iface -> iface.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>()
            .firstOrNull { !it.isLoopbackAddress }
            ?.hostAddress
    }.getOrNull()

    private fun hasP2pPermission(): Boolean {
        val required = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.NEARBY_WIFI_DEVICES
        } else {
            Manifest.permission.ACCESS_FINE_LOCATION
        }
        return ContextCompat.checkSelfPermission(appContext, required) ==
            PackageManager.PERMISSION_GRANTED
    }

    private fun publish(transform: (ReceiverRuntime.P2pState) -> ReceiverRuntime.P2pState) {
        ReceiverRuntime.updateP2p(transform)
    }

    companion object {
        private const val TAG = "P2pReceiver"

        /** Espera após um evento do STA antes de reler: a reassociação ainda não terminou. */
        private const val STA_SETTLE_MS = 1_000L
    }
}
