package dev.freeyourcast.discovery

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Log
import dev.freeyourcast.protocol.Protocol

/**
 * Anúncio mDNS/DNS-SD dos serviços do receptor na LAN.
 *
 * Usa o [NsdManager] do sistema (sem biblioteca extra): ele cuida de responder
 * aos queries na rede local com a interface que estiver ativa — inclusive a
 * interface P2P quando o grupo estiver formado.
 *
 * TODO(docs/CONTRATO.md): quais tipos de serviço anunciar por protocolo e com
 * quais registros TXT estão no contrato. Este stub expõe a estrutura sem
 * registrar serviço nenhum ainda.
 */
class MdnsAdvertiser(private val context: Context) : Protocol {

    override val id: String = "mdns"

    override var isRunning: Boolean = false
        private set

    private var nsdManager: NsdManager? = null
    private var registeredService: NsdServiceInfo? = null

    override fun start() {
        if (isRunning) return
        nsdManager = context.applicationContext.getSystemService(NsdManager::class.java)
        isRunning = true
        Log.w(TAG, "MdnsAdvertiser não implementado — nenhum serviço anunciado. Ver docs/CONTRATO.md")
        // registerService(NsdServiceInfo, NsdManager.PROTOCOL_DNS_SD, registrationListener)
    }

    override fun stop() {
        if (!isRunning) return
        isRunning = false
        registeredService?.let { info ->
            runCatching { nsdManager?.unregisterService(registrationListener) }
        }
        registeredService = null
        nsdManager = null
    }

    /**
     * Ainda não utilizado: entra em cena quando o stub virar implementação.
     * Mantido para fixar a forma do callback.
     */
    private val registrationListener = object : NsdManager.RegistrationListener {
        override fun onServiceRegistered(info: NsdServiceInfo) {
            registeredService = info
            Log.i(TAG, "serviço mDNS anunciado: ${info.serviceName}")
        }

        override fun onRegistrationFailed(info: NsdServiceInfo, errorCode: Int) {
            Log.e(TAG, "falha ao anunciar mDNS (errorCode=$errorCode)")
        }

        override fun onServiceUnregistered(info: NsdServiceInfo) {
            registeredService = null
        }

        override fun onUnregistrationFailed(info: NsdServiceInfo, errorCode: Int) {
            Log.w(TAG, "falha ao remover anúncio mDNS (errorCode=$errorCode)")
        }
    }

    private companion object {
        const val TAG = "MdnsAdvertiser"
    }
}
