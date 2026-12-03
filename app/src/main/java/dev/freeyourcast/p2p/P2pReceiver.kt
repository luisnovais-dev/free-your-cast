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
import android.net.wifi.SupplicantState
import android.net.wifi.WifiManager
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pGroup
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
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
 * ## Divisão de responsabilidades
 *
 * - [ChannelPolicy] decide a frequência desejada, a partir do estado lido do STA.
 * - [GroupStateMachine] decide o que fazer com o grupo (criar, manter, recriar, esperar,
 *   remover). Não tem Android.
 * - Esta classe lê o sistema, executa os efeitos da máquina e repassa os callbacks.
 *
 * Nenhum `discoverPeers` nem `startScan`: quem conecta é o remetente. A descoberta ativa,
 * quando existir, é ticket próprio (#6).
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
    private var staCallback: ConnectivityManager.NetworkCallback? = null

    /**
     * Nome do grupo alheio ativo, visto no broadcast de conexão (grupo de outro cliente, ex.: o do
     * fabricante). requestGroupInfo não o expõe (visto em 1 dez), então o broadcast é a evidência.
     * Limpo quando o broadcast deixa de mostrar grupo, ou quando a remoção termina.
     */
    private var foreignGroupName: String? = null

    /** Única porta de agendamento da reavaliação, com a rajada do STA (F-L3, F-M1). */
    private val settle = SettleTimer(
        HandlerDelayedAction(),
        SettleBurst(GroupStateMachine.MAX_SETTLE_DEFER_MS),
    ) { decide(retry = false) }

    private val machine = GroupStateMachine()
    private val handler = Handler(Looper.getMainLooper())
    private val retryRunnable = Runnable { decide(retry = true) }

    private val intentFilter = IntentFilter().apply {
        addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION)
        addAction(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION)
        addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
        addAction(WifiP2pManager.WIFI_P2P_THIS_DEVICE_CHANGED_ACTION)
    }

    private val channelListener = object : WifiP2pManager.ChannelListener {
        override fun onChannelDisconnected() {
            Log.w(TAG, "canal Wi-Fi Direct desconectado; recriando com backoff")
            channel = null
            publish { it.copy(groupActive = false, lastError = "canal perdido; recriando") }
            // Sem recriação imediata: a máquina agenda a nova tentativa com backoff (loop de ~50 ms).
            if (running) execute(machine.onChannelLost())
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
        execute(machine.start())
        ensureChannel()
        registerReceiver()
        registerStaCallback()
        applyConfiguration()
    }

    /** Reaplica as preferências sem reiniciar o serviço (chamado ao mudar config). */
    fun applyConfiguration() {
        // D4 (b): só com o modo "Receptor deste app" o grupo alheio é removido.
        machine.removeForeignAllowed = config.concurrentReceiver
        if (!running) return
        if (!config.wifiP2PEnable) {
            execute(machine.forgetOwnGroup())
            removeOwnGroup(channel)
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
        decide(retry = false)
    }

    fun stop() {
        if (!running) return
        running = false
        execute(machine.stop())
        unregisterStaCallback()
        settle.cancel()
        unregisterReceiver()
        // O canal só fecha depois que a remoção do próprio grupo termina (a checagem é assíncrona).
        val closing = channel
        channel = null
        if (closing != null) {
            // Prazo de segurança (F-L4): se o sistema não responder, o canal fecha mesmo assim.
            var closed = false
            val closeOnce = {
                if (!closed) {
                    closed = true
                    closing.close()
                }
            }
            handler.postDelayed({ closeOnce() }, GroupStateMachine.WATCHDOG_MS)
            removeOwnGroup(closing) { closeOnce() }
        }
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
        // networkId é -1 para apps (redigido pelo sistema); o estado do supplicant é o sinal confiável.
        return StaSnapshot(
            associated = info?.supplicantState == SupplicantState.COMPLETED,
            bssid = info?.bssid,
            connectedMhz = info?.frequency ?: 0,
            scanResults = scans,
        )
    }

    /** Canal e permissão disponíveis para operar. Tenta reinicializar o canal se estiver nulo. */
    private fun operable(): Boolean {
        if (channel == null) ensureChannel()
        return channel != null && hasP2pPermission()
    }

    /** Conexão encerrada: mesmas guardas de canal e permissão que o caminho de config (N-D). */
    private fun connectionGone() {
        if (!running || !config.wifiP2PEnable) return
        if (!operable()) {
            execute(machine.onUnavailable())
            return
        }
        execute(machine.onConnectionGone(machine.generation, desiredFrequency()))
    }

    /** Broadcast sem grupo: só zera o grupo próprio depois que o sistema confirmar a ausência. */
    private fun noGroupBroadcast() {
        if (!running || !config.wifiP2PEnable) return
        if (!operable()) {
            execute(machine.onUnavailable())
            return
        }
        execute(machine.onNoGroupBroadcast(machine.generation, desiredFrequency()))
    }

    /** Consulta o sistema: só se o grupo sumiu é que a máquina esquece o grupo próprio. */
    @Suppress("MissingPermission")
    private fun confirmGroupAbsent(effect: GroupEffect.ConfirmGroupAbsent) {
        val ch = channel ?: return
        if (!hasP2pPermission()) return
        p2pManager.requestGroupInfo(ch) { group ->
            if (effect.generation != machine.generation) return@requestGroupInfo
            if (group == null) {
                Log.i(TAG, "grupo próprio não existe mais no sistema")
                execute(machine.onConnectionGone(effect.generation, desiredFrequency()))
            }
        }
    }

    /**
     * Remove o grupo que ocupa o slot, seja de quem for (D4 b). Confere antes se ainda existe
     * grupo, para não remover à toa.
     */
    @Suppress("MissingPermission")
    private fun removeForeignGroup(effect: GroupEffect.RemoveForeignGroup) {
        val ch = channel ?: run {
            execute(machine.onUnavailable())
            return
        }
        if (!hasP2pPermission()) return
        // Sem requestGroupInfo aqui: ele não expõe o grupo de outro cliente (1 dez). removeGroup
        // remove o grupo ativo do sistema. Se não havia grupo, a falha cai no backoff e a criação segue.
        Log.w(TAG, "removendo grupo alheio ${foreignGroupName ?: "(sem nome)"} do slot (modo Receptor deste app)")
        p2pManager.removeGroup(ch, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                Log.i(TAG, "grupo alheio removido")
                foreignGroupName = null
                execute(machine.onRemoveDone(effect.generation, desiredFrequency(), success = true))
            }

            override fun onFailure(reason: Int) {
                Log.w(TAG, "remoção do grupo alheio falhou (reason=$reason)")
                execute(machine.onRemoveDone(effect.generation, desiredFrequency(), success = false))
            }
        })
    }

    /** Frequência desejada agora, pela política de canal. Null = sem frequência conhecida. */
    private fun desiredFrequency(): Int? =
        ChannelPolicy.operatingChoice(config.p2pListenChannel, readSta()).frequencyMhz

    /**
     * Pede à máquina uma decisão sobre o grupo. Retry e evento usam o mesmo caminho,
     * mas só o timer avança o backoff.
     */
    private fun decide(retry: Boolean) {
        if (!running || !config.wifiP2PEnable) return
        if (channel == null) {
            // Nova tentativa também reinicializa o canal (N-C): sem isso, um canal nulo no start nunca volta.
            ensureChannel()
            if (channel == null) {
                execute(machine.onUnavailable())
                publish { it.copy(lastError = "canal Wi-Fi Direct indisponível") }
                return
            }
        }
        if (!hasP2pPermission()) {
            Log.e(TAG, "permissão Wi-Fi Direct ausente; grupo não criado")
            execute(machine.onUnavailable())
            publish { it.copy(lastError = "permissão Wi-Fi Direct ausente") }
            return
        }
        val desired = desiredFrequency()
        Log.d(TAG, "decisão: retry=$retry desired=$desired")
        execute(if (retry) machine.retryFired(desired) else machine.reevaluate(desired))
    }

    /** Traduz os efeitos da máquina em chamadas ao sistema e aos timers. */
    private fun execute(effects: List<GroupEffect>) {
        effects.forEach { effect ->
            when (effect) {
                is GroupEffect.CreateGroup -> createOnSystem(effect)
                is GroupEffect.RemoveGroup -> removeThenDecide(effect.generation)
                is GroupEffect.ScheduleRetry -> {
                    handler.removeCallbacks(retryRunnable)
                    handler.postDelayed(retryRunnable, effect.delayMs)
                }
                is GroupEffect.ScheduleSettle -> settle.scheduleSettle(effect.delayMs)
                GroupEffect.CancelTimers -> {
                    handler.removeCallbacks(retryRunnable)
                    settle.cancel()
                }
                is GroupEffect.RequestGroupInfo -> requestGroupInfo(effect)
                is GroupEffect.ConfirmGroupAbsent -> confirmGroupAbsent(effect)
                is GroupEffect.RemoveForeignGroup -> removeForeignGroup(effect)
                is GroupEffect.Publish -> publish { it.copy(lastError = effect.lastError) }
            }
        }
    }

    @Suppress("DEPRECATION", "MissingPermission")
    private fun createOnSystem(effect: GroupEffect.CreateGroup) {
        val ch = channel ?: run {
            execute(machine.onUnavailable())
            return
        }
        Log.i(TAG, "criando grupo na frequência ${effect.frequencyMhz} MHz")
        // minSdk 29: frequência explícita => canal do grupo = canal do STA (C-11). Sem endereço
        // de peer, o Builder exige nome de rede e senha: o próprio grupo define essas
        // credenciais (geradas uma vez por processo, nunca logadas).
        val wifiConfig = buildGroupConfig(groupCredentials, effect.frequencyMhz)
        p2pManager.createGroup(ch, wifiConfig, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                if (effect.generation != machine.generation) {
                    // Sucesso que chegou depois de desligar ou de uma troca de geração: não pode ficar no ar.
                    Log.w(TAG, "grupo criado após desligar; removendo")
                    removeOwnGroup(ch)
                    return
                }
                val channelNumber = RadioChannels.frequencyMhzToChannel(effect.frequencyMhz)
                Log.i(TAG, "createGroup ok: canal=$channelNumber freq=${effect.frequencyMhz}MHz")
                publish {
                    it.copy(
                        running = true,
                        groupActive = true,
                        channel = channelNumber,
                        frequencyMhz = effect.frequencyMhz,
                        lastError = null,
                    )
                }
                execute(machine.onCreateSucceeded(effect.generation, effect.frequencyMhz))
            }

            override fun onFailure(reason: Int) {
                Log.e(TAG, "createGroup falhou (reason=$reason)")
                execute(machine.onCreateFailed(effect.generation, reason))
            }
        })
    }

    /**
     * Falha de criação (BUSY ou ERROR): pergunta qual grupo existe antes de agir:
     *  - grupo com as nossas credenciais: só registra o estado, sem remover (não derruba
     *    um celular conectado);
     *  - grupo de outro processo deste app: remove uma vez e reavalia;
     *  - grupo de outro (ex.: o do fabricante): com o modo "Receptor deste app", é removido (D4 b);
     *    sem o modo, não é tocado e a leitura é repetida depois.
     */
    @Suppress("MissingPermission") // permissão checada em decide() antes da chamada
    private fun requestGroupInfo(effect: GroupEffect.RequestGroupInfo) {
        val ch = channel
        if (ch == null || !hasP2pPermission()) {
            execute(machine.onUnavailable())
            return
        }
        p2pManager.requestGroupInfo(ch) { group ->
            if (effect.generation != machine.generation) return@requestGroupInfo
            Log.i(TAG, "grupo do sistema após falha de criação: ${group?.networkName ?: "nenhum"}")
            val name = group?.networkName
            val ours = group != null && name == groupCredentials.networkName
            val foreign = group != null && !ours && OWN_GROUP_SSID.matches(name ?: "")
            when {
                ours -> {
                    publish { it.copy(groupActive = true, lastError = null) }
                    execute(machine.onOwnGroupSeen(effect.generation, desiredFrequency()))
                }

                foreign -> {
                    Log.w(TAG, "grupo de outro processo no sistema")
                    execute(machine.onForeignGroup(effect.generation))
                }

                group == null -> execute(
                    machine.onNoGroupVisible(effect.generation, foreignSeenByBroadcast = foreignGroupName != null),
                )

                else -> {
                    // Grupo alheio (ex.: do fabricante) ocupa o lugar: não removemos, tentamos de novo depois.
                    publish { it.copy(groupActive = true) }
                    execute(machine.onOtherGroup(effect.generation))
                }
            }
        }
    }

    /** Remove o grupo do sistema e, em qualquer resultado, reavalia com a frequência atual. */
    @Suppress("MissingPermission") // permissão checada em operable() antes da chamada
    private fun removeThenDecide(generation: Int) {
        if (!operable()) {
            execute(machine.onUnavailable())
            return
        }
        val ch = channel ?: return
        // A API remove o grupo ativo no momento da chamada. Antes de remover, confirma que é o nosso.
        p2pManager.requestGroupInfo(ch) { group ->
            if (generation != machine.generation) return@requestGroupInfo
            val ours = group?.networkName == groupCredentials.networkName
            when {
                group == null -> execute(machine.onRemoveDone(generation, desiredFrequency(), success = true))
                !ours -> {
                    Log.w(TAG, "grupo alheio no sistema; não removido")
                    execute(machine.onRemoveSkipped(generation))
                }
                else -> p2pManager.removeGroup(ch, object : WifiP2pManager.ActionListener {
                    override fun onSuccess() {
                        Log.i(TAG, "grupo removido para reavaliar o canal")
                        execute(machine.onRemoveDone(generation, desiredFrequency(), success = true))
                    }

                    override fun onFailure(reason: Int) {
                        Log.w(TAG, "removeGroup falhou (reason=$reason)")
                        execute(machine.onRemoveDone(generation, desiredFrequency(), success = false))
                    }
                })
            }
        }
    }

    /**
     * Remove o grupo do sistema só se for o nosso (mesmas credenciais), sem tocar em grupo alheio
     * como o do fabricante (F-L2). Chama [then] ao terminar, mesmo quando nada foi removido.
     */
    @Suppress("MissingPermission")
    private fun removeOwnGroup(ch: WifiP2pManager.Channel?, then: () -> Unit = {}) {
        if (ch == null || !hasP2pPermission()) {
            then()
            return
        }
        p2pManager.requestGroupInfo(ch) { group ->
            if (group?.networkName != groupCredentials.networkName) {
                Log.i(TAG, "nenhum grupo próprio para remover")
                then()
                return@requestGroupInfo
            }
            p2pManager.removeGroup(ch, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    Log.i(TAG, "grupo removido")
                    then()
                }

                override fun onFailure(reason: Int) {
                    Log.w(TAG, "removeGroup falhou (reason=$reason)")
                    then()
                }
            })
        }
    }

    // -------------------------------------------------- acompanhar o STA (C-06)

    /**
     * Acompanha o STA com um [ConnectivityManager.NetworkCallback] de Wi-Fi. Cada evento só
     * agenda uma releitura com atraso, porque o STA precisa terminar a reassociação. A
     * frequência vem de [readSta] (WifiManager), não do transporte do callback.
     */
    private fun registerStaCallback() {
        if (staCallback != null) return
        val cm = appContext.getSystemService(ConnectivityManager::class.java) ?: return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = scheduleSettleFromEvent()

            override fun onCapabilitiesChanged(
                network: Network,
                networkCapabilities: NetworkCapabilities,
            ) = scheduleSettleFromEvent()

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

    /**
     * O callback chega na thread do ConnectivityManager. O estado do SettleBurst e do SettleTimer
     * só é tocado na thread principal, por isso o evento é postado no Handler. Depois de stop,
     * um evento já postado não agenda nada.
     */
    private fun scheduleSettleFromEvent() {
        handler.post {
            if (!running) return@post
            settle.onEvent(SystemClock.elapsedRealtime())
        }
    }

    /** Runnable único do [SettleTimer] sobre o Handler principal. */
    private inner class HandlerDelayedAction : DelayedAction {
        private var pending: Runnable? = null

        override fun replace(delayMs: Long, action: () -> Unit) {
            cancelPending()
            val runnable = Runnable {
                pending = null
                action()
            }
            pending = runnable
            handler.postDelayed(runnable, delayMs)
        }

        override fun cancelPending() {
            pending?.let { handler.removeCallbacks(it) }
            pending = null
        }
    }

    private fun unregisterStaCallback() {
        val callback = staCallback ?: return
        staCallback = null
        runCatching {
            appContext.getSystemService(ConnectivityManager::class.java)
                ?.unregisterNetworkCallback(callback)
        }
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
            if (group.networkName == groupCredentials.networkName) {
                foreignGroupName = null
                publish {
                    it.copy(
                        groupActive = true,
                        networkName = group.networkName,
                        address = p2pIpv4Address(),
                    )
                }
            } else {
                // Grupo de outro cliente (ex.: o do fabricante): não é o nosso, não aparece como nosso.
                foreignGroupName = group.networkName
                publish { it.copy(groupActive = false, networkName = null, address = null) }
                // Um rádio só: grupo alheio no ar significa que o nosso já não existe (F-R2).
                if (running && config.wifiP2PEnable) {
                    execute(machine.onForeignGroupSeen(machine.generation, desiredFrequency()))
                }
            }
        } else if (group != null) {
            // Papel de cliente não é esperado nesta arquitetura (o TV é o alvo).
            Log.w(TAG, "grupo em papel de cliente — inesperado; recriando como owner")
            publish { it.copy(groupActive = false, lastError = "grupo em papel de cliente") }
            if (running && config.wifiP2PEnable) {
                connectionGone()
            }
        } else {
            // Sem conexão: volta a escutar no canal do STA. O grupo próprio não existe mais.
            Log.i(TAG, "broadcast de conexão sem grupo")
            foreignGroupName = null
            publish { it.copy(groupActive = false, address = null) }
            if (running && config.wifiP2PEnable) {
                noGroupBroadcast()
            }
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
    }
}
