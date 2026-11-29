package dev.freeyourcast.dlna

import android.util.Log
import dev.freeyourcast.protocol.Protocol

/**
 * Renderizador UPnP/DLNA — recebe push de mídia de apps da LAN e a
 * reprodução controlada remotamente (descoberta por SSDP).
 *
 * Hoje é um stub com a forma da interface real.
 *
 * TODO(docs/CONTRATO.md): implementar o responder SSDP em
 * 239.255.255.250:1900 (M-SEARCH/NOTIFY), o device description XML em HTTP e
 * o serviço de renderização (AVTransport, ConnectionManager, RenderingControl).
 * Nomes de serviço e a árvore XML estão no contrato.
 */
interface DlnaRenderer : Protocol {
    /** Porta HTTP do device description do renderizador. */
    val httpPort: Int
}

class DlnaRendererStub : DlnaRenderer {

    override val id: String = "dlna"
    override val httpPort: Int = 8008

    override var isRunning: Boolean = false
        private set

    override fun start() {
        isRunning = true
        Log.w(TAG, "DlnaRenderer não implementado — esqueleto apenas. Ver docs/CONTRATO.md")
    }

    override fun stop() {
        isRunning = false
    }

    private companion object {
        const val TAG = "DlnaRenderer"
    }
}
