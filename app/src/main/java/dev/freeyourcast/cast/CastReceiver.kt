package dev.freeyourcast.cast

import android.util.Log
import dev.freeyourcast.protocol.Protocol

/**
 * Receptor Google Cast — recebe áudio/vídeo/ambient mode de iOS, Android e
 * desktop.
 *
 * Hoje é um stub com a forma da interface real.
 *
 * Ideia registrada para a implementação:
 *  1. Um endpoint local na porta 8009 + anúncio mDNS `_googlecast._tcp` com
 *     os registros TXT que os apps de origem esperam.
 *  2. A lógica de sessão do receptor Cast roda no próprio aparelho.
 *  3. Alternativa pragmática: carregar o **web receiver** numa WebView de tela
 *     cheia, com os scripts locais servidos por um servidor HTTP embutido —
 *     mantém tudo na LAN, sem depender de nuvem, desde que o web receiver seja
 *     carregado de forma local/offline.
 *
 * TODO(docs/CONTRATO.md): porta, tipos de serviço mDNS, autenticação (identidade
 * de app do ecossistema Cast) e o que fazer quando o web receiver exige rede.
 * Ver também docs/COMPATIBILIDADE.md para o custo de renderização na WebView
 * em SoCs baratos.
 */
interface CastReceiver : Protocol {
    /** Porta do endpoint do receptor Cast. */
    val receiverPort: Int
}

class CastReceiverStub : CastReceiver {

    override val id: String = "cast"
    override val receiverPort: Int = 8009

    override var isRunning: Boolean = false
        private set

    override fun start() {
        isRunning = true
        Log.w(TAG, "CastReceiver não implementado — esqueleto apenas. Ver docs/CONTRATO.md")
    }

    override fun stop() {
        isRunning = false
    }

    private companion object {
        const val TAG = "CastReceiver"
    }
}
