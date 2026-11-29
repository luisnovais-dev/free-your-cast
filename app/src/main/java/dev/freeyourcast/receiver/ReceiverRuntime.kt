package dev.freeyourcast.receiver

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Estado global do receptor, compartilhado entre o serviço, o P2P e a UI.
 *
 * Objeto simples de propósito: a UI precisa ler o estado mesmo quando o
 * serviço ainda não subiu (mostra "aguardando"), e o serviço precisa publicar
 * sem segurar referência à Activity (que morre e renasce a cada troca de tela).
 */
object ReceiverRuntime {

    data class P2pState(
        /** O serviço tentou subir o receptor Wi-Fi Direct. */
        val running: Boolean = false,
        /** Grupo Wi-Fi Direct formado e em escuta. */
        val groupActive: Boolean = false,
        val networkName: String? = null,
        /** Canal operacional atual (null quando desconhecido). */
        val channel: Int? = null,
        val frequencyMhz: Int? = null,
        /** Endereço IPv4 da interface P2P (para exibir ao usuário). */
        val address: String? = null,
        val lastError: String? = null,
    )

    private val _p2pState = MutableStateFlow(P2pState())
    val p2pState: StateFlow<P2pState> = _p2pState.asStateFlow()

    private val _serviceRunning = MutableStateFlow(false)
    val serviceRunning: StateFlow<Boolean> = _serviceRunning.asStateFlow()

    fun updateP2p(transform: (P2pState) -> P2pState) {
        _p2pState.value = transform(_p2pState.value)
    }

    fun setP2pState(state: P2pState) {
        _p2pState.value = state
    }

    fun setServiceRunning(running: Boolean) {
        _serviceRunning.value = running
    }
}
