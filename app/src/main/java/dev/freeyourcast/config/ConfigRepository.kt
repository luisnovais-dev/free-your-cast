package dev.freeyourcast.config

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * Modo de descoberta de peers Wi-Fi Direct.
 *
 * PASSIVE (padrão): o grupo é criado no canal do STA e o receptor fica em
 *   escuta passiva. Nenhum scan de peers é disparado — o remetente é quem
 *   inicia a conexão, então o scan ativo só desperdiça rádio e pode derrubar
 *   a associação do STA em SoCs de rádio único.
 * ACTIVE: além do grupo, o receptor dispara descoberta de peers de tempos em
 *   tempos. Exige localização concedida em versões antigas do Android.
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
        if (prefs.contains(KEY_DISCOVERY_MODE)) prefs.edit().remove(KEY_DISCOVERY_MODE).apply()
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
        set(value) = prefs.edit().putBoolean(KEY_WIFI_P2P_ENABLE, value).apply()

    /**
     * Canal de escuta do grupo. 0 = automático (segue o canal do STA — SCC).
     * Qualquer valor fixo é convertido em frequência antes de criar o grupo.
     */
    /** Lido pelo parser: aceita String (gravada pela UI) e Int (versões antigas). Nunca getInt direto. */
    var p2pListenChannel: Int
        get() = ListenChannelParser.parse(prefs.all[KEY_P2P_LISTEN_CHANNEL])
        set(value) = prefs.edit().putString(KEY_P2P_LISTEN_CHANNEL, value.toString()).apply()


    // ---------------------------------------------------------------- Protocolos

    var supportMiracast: Boolean
        get() = prefs.getBoolean(KEY_SUPPORT_MIRACAST, true)
        set(value) = prefs.edit().putBoolean(KEY_SUPPORT_MIRACAST, value).apply()

    /** Mostra a chave (switch) de espelhamento do protocolo Miracast na UI. */
    var miracastDefaultSwitch: Boolean
        get() = prefs.getBoolean(KEY_MIRACAST_DEFAULT_SWITCH, true)
        set(value) = prefs.edit().putBoolean(KEY_MIRACAST_DEFAULT_SWITCH, value).apply()

    var supportAirplay: Boolean
        get() = prefs.getBoolean(KEY_SUPPORT_AIRPLAY, true)
        set(value) = prefs.edit().putBoolean(KEY_SUPPORT_AIRPLAY, value).apply()

    var supportCast: Boolean
        get() = prefs.getBoolean(KEY_SUPPORT_CAST, true)
        set(value) = prefs.edit().putBoolean(KEY_SUPPORT_CAST, value).apply()

    var supportDlna: Boolean
        get() = prefs.getBoolean(KEY_SUPPORT_DLNA, true)
        set(value) = prefs.edit().putBoolean(KEY_SUPPORT_DLNA, value).apply()

    /** Anuncia os serviços do receptor via mDNS/DNS-SD na LAN. */
    var advertiseMdns: Boolean
        get() = prefs.getBoolean(KEY_ADVERTISE_MDNS, true)
        set(value) = prefs.edit().putBoolean(KEY_ADVERTISE_MDNS, value).apply()

    companion object {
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
