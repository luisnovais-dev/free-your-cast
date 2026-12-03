package dev.freeyourcast.p2p

/** Agendador com um único runnable pendente. O Android implementa com o Handler; o teste, com um fake. */
internal interface DelayedAction {
    /** Substitui o pendente por [action] daqui a [delayMs]. */
    fun replace(delayMs: Long, action: () -> Unit)

    /** Cancela o pendente, se houver. */
    fun cancelPending()
}

/**
 * Única porta para agendar, cancelar e disparar a reavaliação do grupo (F-M1-T). O [SettleBurst]
 * fica sempre junto do agendamento: qualquer cancelamento zera a rajada.
 */
internal class SettleTimer(
    private val delayed: DelayedAction,
    private val burst: SettleBurst,
    private val onFire: () -> Unit,
) {

    /** Evento do STA: agenda a reavaliação, até o teto da rajada (F-L3). */
    fun onEvent(nowMs: Long) {
        if (burst.onEvent(nowMs)) delayed.replace(GroupStateMachine.SETTLE_MS, ::fire)
    }

    /** Efeito ScheduleSettle da máquina: confirma o canal depois de uma criação. */
    fun scheduleSettle(delayMs: Long) {
        burst.reset()
        delayed.replace(delayMs, ::fire)
    }

    /** Efeito CancelTimers, stop e desligamento: cancela e zera a rajada (F-M1). */
    fun cancel() {
        burst.reset()
        delayed.cancelPending()
    }

    private fun fire() {
        burst.reset()
        onFire()
    }
}
