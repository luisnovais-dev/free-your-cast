package dev.freeyourcast.miracast

import android.util.Log
import dev.freeyourcast.protocol.Protocol

/**
 * Endpoint Wi-Fi Display (Miracast) — o TV como sink do espelhamento de tela.
 *
 * Hoje é um stub com a forma da interface real. A mecânica de rádio que o
 * protocolo exige (grupo Wi-Fi Direct no canal do STA) já está implementada em
 * [dev.freeyourcast.p2p.P2pReceiver]; falta a negociação Wi-Fi Display em cima.
 *
 * TODO(docs/CONTRATO.md): sessão Wi-Fi Display (WFD IE negotiation, porta RTSP
 * 7236, codec/resolution/latency capabilities) e a dependência da permissão
 * privilegiada CONFIGURE_WIFI_DISPLAY (ver AndroidManifest.xml).
 */
interface MiracastSink : Protocol {

    /** Chave de espelhamento visível na UI (ConfigRepository.miracastDefaultSwitch). */
    var mirrorSwitchEnabled: Boolean

    /** Estado do endpoint Wi-Fi Display registrado no framework. */
    fun isDisplayRegistered(): Boolean
}

class MiracastSinkStub : MiracastSink {

    override val id: String = "miracast"
    override var isRunning: Boolean = false
        private set

    override var mirrorSwitchEnabled: Boolean = false

    override fun start() {
        isRunning = true
        Log.w(TAG, "MiracastSink não implementado — esqueleto apenas. Ver docs/CONTRATO.md")
    }

    override fun stop() {
        isRunning = false
    }

    override fun isDisplayRegistered(): Boolean = false

    private companion object {
        const val TAG = "MiracastSink"
    }
}
