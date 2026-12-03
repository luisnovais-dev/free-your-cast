package dev.freeyourcast.p2p

/**
 * Rajada de eventos do STA que adiam a reavaliação do grupo (F-L3, F-M1). Sem Android: o relógio
 * entra por parâmetro, para o teste em JUnit.
 *
 * Cada evento pede para agendar a reavaliação, até [maxDeferMs] desde o primeiro evento da rajada.
 * Depois disso, [onEvent] responde false e o runnable já agendado dispara sozinho. [reset] encerra
 * a rajada sempre que a reavaliação é cancelada ou executada.
 */
internal class SettleBurst(private val maxDeferMs: Long) {

    private var startMs: Long? = null

    /** true se o evento deve agendar (ou reagendar) a reavaliação. */
    fun onEvent(nowMs: Long): Boolean {
        val start = startMs ?: nowMs.also { startMs = it }
        return nowMs - start < maxDeferMs
    }

    fun reset() {
        startMs = null
    }
}
