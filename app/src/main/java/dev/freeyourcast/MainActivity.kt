package dev.freeyourcast

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.preference.EditTextPreference
import androidx.preference.SwitchPreferenceCompat
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceFragmentCompat
import dev.freeyourcast.concurrent.AdbCommands
import dev.freeyourcast.concurrent.ConcurrentReceivers
import dev.freeyourcast.concurrent.LocalAdb
import dev.freeyourcast.concurrent.PackageState
import dev.freeyourcast.concurrent.PackageStates
import dev.freeyourcast.config.ConfigRepository
import dev.freeyourcast.ui.ConfirmReceiverActivity
import java.io.File
import dev.freeyourcast.p2p.GroupCredentials
import dev.freeyourcast.p2p.RadioChannels
import dev.freeyourcast.receiver.ReceiverRuntime
import dev.freeyourcast.receiver.NotificationText
import dev.freeyourcast.receiver.ReceiverService
import kotlinx.coroutines.launch

/**
 * Tela de configuração do receptor (Leanback/TV).
 *
 * Objetivo: expor **tudo** que o contrato define como chave editável, com o
 * status do receptor ao vivo (grupo, canal, IP). Nada aqui depende de nuvem e
 * nada aqui é escondido em arquivo de texto.
 */
class MainActivity : AppCompatActivity() {

    private val config by lazy { ConfigRepository.getInstance(this) }

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
            val denied = results.filterValues { granted -> !granted }.keys
            if (denied.isNotEmpty()) {
                Log.w(TAG, "permissões negadas: $denied (algum protocolo não vai funcionar)")
                Toast.makeText(this, R.string.permission_denied, Toast.LENGTH_LONG).show()
            }
            // Android 11+ (API 30): ACCESS_BACKGROUND_LOCATION tem diálogo próprio e NÃO
            // pode ser pedido junto com a localização comum (é negado em silêncio). Só
            // depois de FINE concedido o sistema oferece "Permitir sempre" (issue #23).
            // Em API 29 o pedido não é feito (limitação declarada na PR).
            // O pedido depende só da localização comum concedida — se o NEARBY (API 33+)
            // for negado, o background ainda deve ser pedido.
            val fineGranted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.ACCESS_FINE_LOCATION,
            ) == PackageManager.PERMISSION_GRANTED
            if (fineGranted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                requestBackgroundLocation()
            }
        }

    private val backgroundLocationLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
            val granted = results.values.all { it }
            Log.i(TAG, "localização em background concedida=$granted")
            if (!granted) {
                // Sem localização em background o FGS do boot não acessa localização e o
                // createGroup falha (issue #23). O receptor funciona, mas não no boot.
                Toast.makeText(this, R.string.background_location_hint, Toast.LENGTH_LONG).show()
            }
        }

    /** Pede ACCESS_BACKGROUND_LOCATION em separado, após a localização comum. */
    private fun requestBackgroundLocation() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_BACKGROUND_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        ) return
        backgroundLocationLauncher.launch(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction()
                .replace(R.id.settings_container, SettingsFragment())
                .commit()
        }

        requestRuntimePermissions()

        // Garante que o receptor exista mesmo abrindo o app antes do boot-completed
        // (instalação manual, atualização, primeiro uso).
        ContextCompat.startForegroundService(
            this,
            Intent(this, ReceiverService::class.java),
        )
    }

    private fun requestRuntimePermissions() {
        val wanted = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // Operações Wi-Fi Direct exigem NEARBY_WIFI_DEVICES a partir do Android 13.
            wanted += Manifest.permission.NEARBY_WIFI_DEVICES
        }
        // A frequência do STA (SCC, C-11) e o próprio createGroup dependem de
        // localização nesta TV (API 34): sem acesso efetivo em background, o
        // createGroup do boot falha (issue #3/#23). ACCESS_BACKGROUND_LOCATION é
        // pedida em separado, no callback (ver requestBackgroundLocation).
        wanted += Manifest.permission.ACCESS_FINE_LOCATION
        val missing = wanted.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            permissionLauncher.launch(missing.toTypedArray())
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // Localização comum já concedida: pede a de background agora. Sem este
            // ramo o pedido nunca dispara quando FINE já está ok (bug de fluxo).
            requestBackgroundLocation()
        }
    }

    companion object {
        private const val TAG = "MainActivity"
    }
}

/**
 * Fragmento de preferências: chaves do contrato + status do receptor.
 *
 * Usa o mesmo arquivo de SharedPreferences do [ConfigRepository]
 * (`receiver_config`), então o que a UI grava é imediatamente lido pelo serviço
 * e vice-versa.
 */
class SettingsFragment : PreferenceFragmentCompat() {

    private var pendingReceiverPref: SwitchPreferenceCompat? = null

    private val confirmLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) pendingReceiverPref?.isChecked = true
        pendingReceiverPref = null
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        preferenceManager.sharedPreferencesName = ConfigRepository.PREFS_NAME
        setPreferencesFromResource(R.xml.preferences, rootKey)

        // SSID e senha do grupo: a senha precisa estar visível para o usuário conectar o celular.
        // Tocar na senha copia para a área de transferência.
        val credentials = GroupCredentials.current
        findPreference<Preference>("groupNetworkName")?.summary = credentials.networkName
        findPreference<Preference>("groupPassphrase")?.apply {
            summary = credentials.passphrase
            setOnPreferenceClickListener {
                val clipboard = requireContext().getSystemService(ClipboardManager::class.java)
                clipboard.setPrimaryClip(ClipData.newPlainText(title, credentials.passphrase))
                Toast.makeText(requireContext(), R.string.pref_passphrase_copied, Toast.LENGTH_SHORT).show()
                true
            }
        }

        // Receptores concorrentes (issue #18): ao escolher o modo do app, pede confirmação antes.
        val concurrentCategory = findPreference<PreferenceCategory>("concurrentCategory")
        ConcurrentReceivers.ALL.forEach { receiver ->
            concurrentCategory?.addPreference(
                Preference(requireContext()).apply {
                    key = "concurrentStatus.${receiver.packageName}"
                    title = receiver.label
                    summary = getString(R.string.status_unknown)
                    isPersistent = false
                    isSelectable = false
                },
            )
        }
        findPreference<SwitchPreferenceCompat>(ConfigRepository.KEY_CONCURRENT_RECEIVER)?.setOnPreferenceChangeListener { pref, newValue ->
            if (newValue == true) {
                // Ligar pede confirmação na tela própria; o seletor só liga se ela devolver "Ativar".
                pendingReceiverPref = pref as SwitchPreferenceCompat
                confirmLauncher.launch(Intent(requireContext(), ConfirmReceiverActivity::class.java))
                false
            } else {
                true
            }
        }

        // Canal de escuta: só aceita número válido (0 = seguir o canal do STA).
        findPreference<EditTextPreference>(ConfigRepository.KEY_P2P_LISTEN_CHANNEL)
            ?.apply {
                summaryProvider = Preference.SummaryProvider<EditTextPreference> { pref ->
                    val value = pref.text?.trim()
                    if (value.isNullOrEmpty() || value == "0") {
                        getString(R.string.pref_channel_follow_sta)
                    } else {
                        value
                    }
                }
                setOnPreferenceChangeListener { _, newValue ->
                    val channel = (newValue as? String)?.trim()?.toIntOrNull()
                        ?: ConfigRepository.CHANNEL_FOLLOW_STA
                    if (channel != ConfigRepository.CHANNEL_FOLLOW_STA &&
                        RadioChannels.channelToFrequencyMhz(channel) == null
                    ) {
                        Toast.makeText(
                            requireContext(),
                            getString(R.string.pref_channel_invalid, channel),
                            Toast.LENGTH_SHORT,
                        ).show()
                        false
                    } else {
                        true
                    }
                }
            }
    }

    override fun onResume() {
        super.onResume()
        refreshConcurrentStatus()
        render(ReceiverRuntime.p2pState.value)
        viewLifecycleOwner.lifecycleScope.launch {
            ReceiverRuntime.p2pState.collect { render(it) }
        }
    }

    /** Estado de cada pacote, lido do adbd local em segundo plano. Falha vira texto curto. */
    private fun refreshConcurrentStatus() {
        val context = requireContext().applicationContext
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        // Só o contexto da aplicação na thread de fundo: a Fragment não é usada fora da thread principal.
        val appContext = context
        val byApp = ConfigRepository.getInstance(context).concurrentReceiver
        Thread({
            val result: Map<String, String> = runCatching {
                val adb = LocalAdb(File(context.filesDir, "adb"))
                val enabled = adb.run(AdbCommands.LIST_ENABLED).output
                val disabled = adb.run(AdbCommands.LIST_DISABLED).output
                ConcurrentReceivers.ALL.associate { receiver ->
                    val label = when (PackageStates.stateOf(receiver.packageName, enabled, disabled)) {
                        PackageState.ENABLED -> appContext.getString(R.string.pref_concurrent_state_enabled)
                        // "pelo app" só quando o seletor está ligado: no modo Fabricante o app não desativa nada.
                        PackageState.DISABLED -> appContext.getString(
                            if (byApp) R.string.pref_concurrent_state_disabled_by_app else R.string.pref_concurrent_state_disabled,
                        )
                        PackageState.MISSING -> appContext.getString(R.string.pref_concurrent_state_missing)
                    }
                    receiver.packageName to label
                }
            }.getOrElse {
                val unavailable = appContext.getString(R.string.pref_concurrent_state_unavailable)
                ConcurrentReceivers.ALL.associate { it.packageName to unavailable }
            }
            main.post {
                if (!isAdded || view == null) return@post
                result.forEach { (pkg, text) ->
                    findPreference<Preference>("concurrentStatus.$pkg")?.summary = text
                }
            }
        }, "concurrent-status").apply { isDaemon = true }.start()
    }

    private var lastStatus: NotificationText? = null
    private var lastToastAt = 0L

    private fun render(state: ReceiverRuntime.P2pState) {
        // Aviso na tela quando o estado do grupo muda (a TV não desenha balões de notificação
        // deste app; o aviso aparece enquanto a tela de Configurações estiver aberta).
        val status = NotificationText.of(state.running, state.groupActive)
        val previous = lastStatus
        lastStatus = status
        val now = android.os.SystemClock.elapsedRealtime()
        if (previous != null && previous != status && now - lastToastAt > TOAST_MIN_INTERVAL_MS) {
            lastToastAt = now
            val message = when (status) {
                NotificationText.ACTIVE -> getString(R.string.toast_group_active)
                NotificationText.WAITING -> getString(R.string.notification_text_waiting)
                NotificationText.STOPPED -> getString(R.string.notification_text_stopped)
            }
            Toast.makeText(requireContext(), message, Toast.LENGTH_SHORT).show()
        }
        findPreference<Preference>(KEY_STATUS_GROUP)?.summary = when {
            !state.running -> getString(R.string.status_group_off)
            state.groupActive -> getString(R.string.status_group_active, state.networkName ?: "?")
            else -> getString(R.string.status_group_waiting)
        }
        findPreference<Preference>(KEY_STATUS_CHANNEL)?.summary = when {
            state.channel != null ->
                getString(
                    R.string.status_channel_value,
                    state.channel,
                    state.frequencyMhz ?: 0,
                )
            else -> getString(R.string.status_unknown)
        }
        findPreference<Preference>(KEY_STATUS_ADDRESS)?.summary =
            state.address ?: getString(R.string.status_unknown)
        findPreference<Preference>(KEY_STATUS_ERROR)?.summary =
            state.lastError ?: getString(R.string.status_ok)
    }

    private companion object {
        const val TOAST_MIN_INTERVAL_MS = 4_000L
        const val KEY_STATUS_GROUP = "statusGroup"
        const val KEY_STATUS_CHANNEL = "statusChannel"
        const val KEY_STATUS_ADDRESS = "statusAddress"
        const val KEY_STATUS_ERROR = "statusError"
    }
}
