package dev.freeyourcast.config

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.core.content.edit
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * Modo de descoberta de peers Wi-Fi Direct.
 *
 * Único modo: PASSIVE. O grupo é criado no canal do STA e o receptor fica em
 *   escuta passiva. Nenhum scan de peers é disparado — o remetente é quem
 *   inicia a conexão, então o scan só desperdiça rádio e pode derrubar a
 *   associação do STA em SoCs de rádio único. A descoberta ativa temporária é
 *   ticket próprio (#6), e não é um modo persistido.
 */
enum class DiscoveryMode {
    PASSIVE;

    companion object {
        /** A descoberta ativa não é mais um modo persistido: qualquer valor salvo volta a passivo. */
        fun fromRaw(@Suppress("UNUSED_PARAMETER") raw: String?): DiscoveryMode = PASSIVE
    }
}

/**
 * Repositório único das configurações do receptor.
 *
 * Todas as chaves do contrato ficam aqui: editáveis, persistidas e observáveis.
 * A UI ([dev.freeyourcast.MainActivity]) escreve direto no mesmo
 * SharedPreferences (mesmo nome de arquivo), então não há camada de cache para
 * dessincronizar.
 *
 * TODO(docs/CONTRATO.md): se o contrato ganhar novas chaves, adicione a constante
 * correspondente aqui + entrada em res/xml/preferences.xml + string.
 */
class ConfigRepository private constructor(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _changes = MutableSharedFlow<String>(
        replay = 0,
        extraBufferCapacity = 16,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    /** Emite a chave alterada a cada persistência (para o serviço reagir). */
    val changes: Flow<String> = _changes.asSharedFlow()

    // O SharedPreferences mantém apenas referência fraca ao listener: precisa de
    // referência forte na instância, senão ele é coletado e para de receber eventos.
    private val changeListener =
        SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key != null) _changes.tryEmit(key)
        }

    init {
        prefs.registerOnSharedPreferenceChangeListener(changeListener)
        // Versões anteriores gravavam o modo ativo; ele nunca volta sozinho.
        val legacy = ConfigMigration.legacyKeysToRemove(prefs.all.keys)
        if (legacy.isNotEmpty()) prefs.edit { legacy.forEach { remove(it) } }
    }

    /** Registro manual (o serviço registra/desregistra junto com o ciclo de vida). */
    fun addListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        prefs.registerOnSharedPreferenceChangeListener(listener)
    }

    fun removeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        prefs.unregisterOnSharedPreferenceChangeListener(listener)
    }

    // ---------------------------------------------------------------- Wi-Fi Direct

    /** Liga/desliga a criação do grupo Wi-Fi Direct em escuta passiva. */
    var wifiP2PEnable: Boolean
        get() = prefs.getBoolean(KEY_WIFI_P2P_ENABLE, true)
        set(value) = prefs.edit { putBoolean(KEY_WIFI_P2P_ENABLE, value) }

    /**
     * Canal de escuta do grupo. 0 = automático (segue o canal do STA — SCC).
     * Qualquer valor fixo é convertido em frequência antes de criar o grupo.
     * Lido pelo [ListenChannelParser]: aceita String (gravada pela UI) e Int; nunca `getInt` direto.
     */
    var p2pListenChannel: Int
        get() {
            val raw = prefs.all[KEY_P2P_LISTEN_CHANNEL]
            val channel = ListenChannelParser.parse(raw)
            if (raw != null && channel == CHANNEL_FOLLOW_STA && raw.toString().trim() != "0") {
                Log.w(TAG, "canal de escuta inválido ($raw); seguindo o canal do STA")
            }
            return channel
        }
        set(value) = prefs.edit { putString(KEY_P2P_LISTEN_CHANNEL, value.toString()) }

    /** Receptor deste app: desativa os receptores concorrentes do fabricante (issue #18). Padrão: desligado. */
    var concurrentReceiver: Boolean
        get() = prefs.getBoolean(KEY_CONCURRENT_RECEIVER, false)
        set(value) = prefs.edit().putBoolean(KEY_CONCURRENT_RECEIVER, value).apply()

    // ---------------------------------------------------------------- Protocolos

    var supportMiracast: Boolean
        get() = prefs.getBoolean(KEY_SUPPORT_MIRACAST, true)
        set(value) = prefs.edit { putBoolean(KEY_SUPPORT_MIRACAST, value) }

    /** Mostra a chave (switch) de espelhamento do protocolo Miracast na UI. */
    var miracastDefaultSwitch: Boolean
        get() = prefs.getBoolean(KEY_MIRACAST_DEFAULT_SWITCH, true)
        set(value) = prefs.edit { putBoolean(KEY_MIRACAST_DEFAULT_SWITCH, value) }

    var supportAirplay: Boolean
        get() = prefs.getBoolean(KEY_SUPPORT_AIRPLAY, true)
        set(value) = prefs.edit { putBoolean(KEY_SUPPORT_AIRPLAY, value) }

    var supportCast: Boolean
        get() = prefs.getBoolean(KEY_SUPPORT_CAST, true)
        set(value) = prefs.edit { putBoolean(KEY_SUPPORT_CAST, value) }

    var supportDlna: Boolean
        get() = prefs.getBoolean(KEY_SUPPORT_DLNA, true)
        set(value) = prefs.edit { putBoolean(KEY_SUPPORT_DLNA, value) }

    /** Anuncia os serviços do receptor via mDNS/DNS-SD na LAN. */
    var advertiseMdns: Boolean
        get() = prefs.getBoolean(KEY_ADVERTISE_MDNS, true)
        set(value) = prefs.edit { putBoolean(KEY_ADVERTISE_MDNS, value) }

    companion object {
        private const val TAG = "ConfigRepository"
        const val PREFS_NAME = "receiver_config"

        const val KEY_WIFI_P2P_ENABLE = "wifiP2PEnable"
        const val KEY_P2P_LISTEN_CHANNEL = "p2pListenChannel"
        const val KEY_DISCOVERY_MODE = "discoveryMode"
        const val KEY_SUPPORT_MIRACAST = "supportMiracast"
        const val KEY_MIRACAST_DEFAULT_SWITCH = "miracastDefaultSwitch"
        const val KEY_SUPPORT_AIRPLAY = "supportAirplay"
        const val KEY_SUPPORT_CAST = "supportCast"
        const val KEY_SUPPORT_DLNA = "supportDlna"
        const val KEY_ADVERTISE_MDNS = "advertiseMdns"
        const val KEY_CONCURRENT_RECEIVER = "concurrentReceiver"

        /** Valor de [p2pListenChannel] que significa "seguir o canal do STA". */
        const val CHANNEL_FOLLOW_STA = 0

        @Volatile
        private var instance: ConfigRepository? = null

        /** Instância única: o listener interno só existe uma vez por processo. */
        fun getInstance(context: Context): ConfigRepository =
            instance ?: synchronized(this) {
                instance ?: ConfigRepository(context).also { instance = it }
            }
    }
}

/** Chaves gravadas por versões anteriores que nunca voltam a ser lidas. Pura, para teste. */
object ConfigMigration {
    fun legacyKeysToRemove(present: Collection<String>): Set<String> =
        present.filter { it == ConfigRepository.KEY_DISCOVERY_MODE }.toSet()
}
