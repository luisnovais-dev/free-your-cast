package dev.freeyourcast.airplay

import android.util.Log
import dev.freeyourcast.protocol.Protocol

/**
 * Receptor AirPlay (espelhamento de tela e áudio de iOS/macOS).
 *
 * Hoje é um stub com a forma da interface real.
 *
 * TODO(docs/CONTRATO.md): implementar o controle RTSP (porta 7000), o paring
 * (pair-verify/PAIR) e o stream (H.264/ALAC), mais o anúncio mDNS
 * `_airplay._tcp` e `_raop._tcp` (RAOP) — quais tipos de serviço e quais
 * portas exatamente estão no contrato. A recepção é local, na LAN.
 */
interface AirplayReceiver : Protocol {
    /** Porta RTSP de controle anunciada para os pares na LAN. */
    val controlPort: Int
}

class AirplayReceiverStub : AirplayReceiver {

    override val id: String = "airplay"
    override val controlPort: Int = 7000

    override var isRunning: Boolean = false
        private set

    override fun start() {
        isRunning = true
        Log.w(TAG, "AirplayReceiver não implementado — esqueleto apenas. Ver docs/CONTRATO.md")
    }

    override fun stop() {
        isRunning = false
    }

    private companion object {
        const val TAG = "AirplayReceiver"
    }
}
