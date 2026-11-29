package dev.freeyourcast

import android.Manifest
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
import androidx.preference.ListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import dev.freeyourcast.config.ConfigRepository
import dev.freeyourcast.config.DiscoveryMode
import dev.freeyourcast.p2p.RadioChannels
import dev.freeyourcast.receiver.ReceiverRuntime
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
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction()
                .replace(android.R.id.content, SettingsFragment())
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
            // Localização só quando a descoberta ativa varre peers (modo PASSIVE
            // não dispara scan nenhum e não usa localização).
            if (config.discoveryMode == DiscoveryMode.ACTIVE) {
                wanted += Manifest.permission.ACCESS_FINE_LOCATION
            }
        } else {
            // Até o Android 12 o Wi-Fi Direct exige localização para operar.
            wanted += Manifest.permission.ACCESS_FINE_LOCATION
        }
        val missing = wanted.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) permissionLauncher.launch(missing.toTypedArray())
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

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        preferenceManager.sharedPreferencesName = ConfigRepository.PREFS_NAME
        setPreferencesFromResource(R.xml.preferences, rootKey)

        // Lista: mostra a opção selecionada no resumo.
        findPreference<ListPreference>(ConfigRepository.KEY_DISCOVERY_MODE)
            ?.summaryProvider = ListPreference.SimpleSummaryProvider.getInstance()

        // Canal de escuta: só aceita número válido (0 = seguir o canal do STA).
        findPreference<EditTextPreference>(ConfigRepository.KEY_P2P_LISTEN_CHANNEL)
            ?.apply {
                summaryProvider = EditTextPreference.SimpleSummaryProvider.getInstance()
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
        render(ReceiverRuntime.p2pState.value)
        viewLifecycleOwner.lifecycleScope.launch {
            ReceiverRuntime.p2pState.collect { render(it) }
        }
    }

    private fun render(state: ReceiverRuntime.P2pState) {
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
        const val KEY_STATUS_GROUP = "statusGroup"
        const val KEY_STATUS_CHANNEL = "statusChannel"
        const val KEY_STATUS_ADDRESS = "statusAddress"
        const val KEY_STATUS_ERROR = "statusError"
    }
}
