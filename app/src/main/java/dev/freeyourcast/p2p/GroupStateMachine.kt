package dev.freeyourcast.p2p

/** Ação sobre o Wi-Fi Direct que o [P2pReceiver] executa. A máquina só decide. */
internal sealed interface GroupEffect {
    /** Criar grupo na frequência dada. O callback volta com [generation]. */
    data class CreateGroup(val generation: Int, val frequencyMhz: Int) : GroupEffect

    /** Remover o grupo do sistema. Ao terminar, chamar onRemoveDone. */
    data class RemoveGroup(val generation: Int) : GroupEffect

    /** Nova leitura do STA com backoff: chamar retryFired quando disparar. */
    data class ScheduleRetry(val delayMs: Long) : GroupEffect

    /** Confirmar o canal depois de uma criação: chamar a reavaliação quando disparar. */
    data class ScheduleSettle(val delayMs: Long) : GroupEffect

    /** Cancelar qualquer leitura agendada. */
    data object CancelTimers : GroupEffect

    /** Ler o grupo do sistema depois de BUSY. Chamar onOwnGroupSeen ou onForeignGroup. */
    data class RequestGroupInfo(val generation: Int, val frequencyMhz: Int?) : GroupEffect

    /** Mostrar erro no estado do receptor (null limpa). */
    data class Publish(val lastError: String?) : GroupEffect

    /**
     * Confirmar no sistema se o grupo próprio sumiu. Se sumiu, chamar onConnectionGone. Se existe,
     * não mexer: o broadcast sem grupo não prova que o grupo acabou (loop E2E de 30/11).
     */
    data class ConfirmGroupAbsent(val generation: Int) : GroupEffect

    /**
     * Remover o grupo alheio que ocupa o slot (ex.: do fabricante), por decisão D4 (b): só com o
     * modo "Receptor deste app". Ao terminar, chamar onRemoveDone.
     */
    data class RemoveForeignGroup(val generation: Int) : GroupEffect
}

/**
 * Estado do grupo próprio do receptor e as transições entre criar, manter, recriar e esperar.
 *
 * Regras:
 *  - no máximo uma operação em voo (criação ou remoção) por vez; enquanto houver uma, a
 *    reavaliação é ignorada e a conclusão reavalia de novo com a frequência atual;
 *  - callbacks de uma geração anterior (antes de stop/start) são descartados;
 *  - o backoff avança só quando o timer dispara ou quando uma criação falha, nunca em
 *    evento repetido (broadcast, callback de rede).
 *
 * Sem Android: testável com JUnit. O [P2pReceiver] traduz os efeitos em chamadas reais.
 */
internal class GroupStateMachine {

    /** Geração atual: incrementada em cada start e stop. */
    var generation = 0
        private set

    /** Frequência do grupo criado por este app, ou null se não há grupo próprio. */
    var ownFrequencyMhz: Int? = null
        private set

    /** Próxima posição do backoff; avança só quando o timer de nova leitura dispara (retryFired). */
    var waitAttempt = 0
        private set

    private var createInFlight = false
    private var removeInFlight = false
    private var retryScheduled = false
    /** O timer agendado é de espera por frequência do STA, não de backoff de falha (finding 3). */
    private var retryIsWait = false
    private var pendingFrequencyMhz: Int? = null
    private var foreignRetried = false
    private var foreignRemovals = 0
    private var foreignRemovalInFlight = false

    /** Remoção de grupo alheio ainda permitida: modo ativo e abaixo do limite anti-loop. */
    private fun canRemoveForeign(): Boolean = removeForeignAllowed && foreignRemovals < MAX_FOREIGN_REMOVALS

    /**
     * Decisão D4 (b): com o modo "Receptor deste app" ativo, grupo alheio no slot é removido.
     * Sem o modo, vale a regra F-L2: grupo alheio não é tocado.
     */
    var removeForeignAllowed = false

    fun start(): List<GroupEffect> {
        generation++
        resetState()
        return emptyList()
    }

    fun stop(): List<GroupEffect> {
        generation++
        resetState()
        return listOf(GroupEffect.CancelTimers)
    }

    /** O grupo próprio deixou de existir por motivo externo (modo desligado, conexão encerrada). */
    fun forgetOwnGroup(): List<GroupEffect> {
        // Nova geração: um sucesso de criação que chegar depois é descartado (N-H).
        generation++
        ownFrequencyMhz = null
        createInFlight = false
        removeInFlight = false
        foreignRemovalInFlight = false
        pendingFrequencyMhz = null
        return cancelRetry()
    }

    /** Reavaliação por evento: broadcast, callback de rede, config ou início. */
    fun reevaluate(desired: Int?): List<GroupEffect> {
        if (createInFlight || removeInFlight) return emptyList()
        return when (val decision = ChannelPolicy.decide(desired, ownFrequencyMhz)) {
            GroupDecision.Wait -> waitEffects()
            GroupDecision.Keep -> cancelRetry()
            // Com um retry agendado (falha recente), evento não cria: o timer decide, com o backoff.
            // Espera por frequência termina quando ela chega. Backoff de falha ainda bloqueia o evento.
            is GroupDecision.Create -> if (retryScheduled && !retryIsWait) emptyList() else create(decision.frequencyMhz)
            is GroupDecision.Recreate -> {
                val cancel = cancelRetry()
                removeInFlight = true
                cancel + GroupEffect.RemoveGroup(generation) + armWatchdog()
            }
        }
    }

    /** Timer de nova leitura disparou: avança o backoff e reavalia. */
    fun retryFired(desired: Int?): List<GroupEffect> {
        retryScheduled = false
        when {
            removeInFlight -> {
                // Watchdog de remoção (B2): o grupo pode ter saído ou não. Troca a geração para
                // descartar o callback tardio e esquece a frequência (N-F): a próxima decisão
                // cria, BUSY confirma o grupo e ele é removido e recriado.
                generation++
                removeInFlight = false
                foreignRemovalInFlight = false
                createInFlight = false
                pendingFrequencyMhz = null
                ownFrequencyMhz = null
            }
            createInFlight -> {
                // Watchdog de criação (B2): libera o estado, mas mantém a geração, para que um
                // sucesso tardio ainda seja aceito (N-G).
                createInFlight = false
                pendingFrequencyMhz = null
            }
            else -> waitAttempt++
        }
        return reevaluate(desired)
    }

    fun onCreateSucceeded(generationOfCall: Int, frequencyMhz: Int): List<GroupEffect> {
        if (generationOfCall != generation) return emptyList()
        createInFlight = false
        pendingFrequencyMhz = null
        ownFrequencyMhz = frequencyMhz
        waitAttempt = 0
        foreignRemovals = 0
        foreignRetried = false
        retryScheduled = false
        return listOf(GroupEffect.CancelTimers, GroupEffect.ScheduleSettle(SETTLE_MS))
    }

    /**
     * Falha de criação, com BUSY ou com ERROR. Antes de reagendar, lê o grupo do sistema: no boot,
     * o grupo do fabricante faz o createGroup responder ERROR (reason=0), não BUSY (E2E 1).
     * Sem grupo, a leitura cai no backoff de falha transitória ([onBusyWithoutGroup]).
     */
    fun onCreateFailed(generationOfCall: Int, reason: Int): List<GroupEffect> {
        if (generationOfCall != generation) return emptyList()
        createInFlight = false
        retryScheduled = false
        val frequency = pendingFrequencyMhz
        pendingFrequencyMhz = null
        // Prazo para a leitura do grupo (N-I): se o callback não voltar, o watchdog reavalia.
        return listOf(
            GroupEffect.Publish("createGroup falhou ($reason)"),
            GroupEffect.CancelTimers,
            GroupEffect.RequestGroupInfo(generationOfCall, frequency),
            armWatchdog(),
        )
    }

    /**
     * Canal Wi-Fi Direct perdido: o grupo próprio e as operações em voo ficam para trás. A geração
     * muda para descartar callbacks do canal antigo. Recria só depois do backoff, nunca na hora:
     * a recriação imediata fazia um loop de ~50 ms (canal fecha, reabre, cria, falha).
     */
    fun onChannelLost(): List<GroupEffect> {
        generation++
        ownFrequencyMhz = null
        createInFlight = false
        removeInFlight = false
        foreignRemovalInFlight = false
        pendingFrequencyMhz = null
        markRetry(wait = false)
        return listOf(GroupEffect.ScheduleRetry(ChannelPolicy.retryDelayMs(waitAttempt)))
    }

    /**
     * BUSY e o grupo no sistema tem as nossas credenciais. Se a frequência própria é
     * conhecida, reavalia. Se não é, não chuta a frequência pedida: espera.
     */
    fun onOwnGroupSeen(generationOfCall: Int, desired: Int?): List<GroupEffect> {
        if (generationOfCall != generation) return emptyList()
        if (ownFrequencyMhz == null) {
            // Grupo com as nossas credenciais e frequência desconhecida: não dá para confiar nele.
            // Remove só este grupo (não o de outro processo) e recria na frequência certa.
            if (removeInFlight || createInFlight) return emptyList()
            val cancel = cancelRetry()
            removeInFlight = true
            return cancel + GroupEffect.RemoveGroup(generationOfCall) + armWatchdog()
        }
        return reevaluate(desired)
    }

    /**
     * Leitura do sistema voltou sem grupo. Se o broadcast de conexão já mostrou um grupo alheio
     * ativo, trata como grupo alheio: o requestGroupInfo não expõe grupo criado por outro cliente
     * (visto em 1 dez, com o grupo do fabricante em 2412 MHz). Senão, é falha transitória.
     */
    fun onNoGroupVisible(generationOfCall: Int, foreignSeenByBroadcast: Boolean): List<GroupEffect> {
        if (generationOfCall != generation) return emptyList()
        // Com o modo ativo, tenta remover mesmo sem grupo visível: o do fabricante pode estar oculto (1 dez).
        if (foreignSeenByBroadcast || canRemoveForeign()) return onOtherGroup(generationOfCall)
        return onBusyWithoutGroup(generationOfCall)
    }

    /** BUSY sem grupo visível no sistema: falha transitória, tenta de novo com o backoff. */
    fun onBusyWithoutGroup(generationOfCall: Int): List<GroupEffect> {
        if (generationOfCall != generation) return emptyList()
        val delay = ChannelPolicy.retryDelayMs(waitAttempt)
        markRetry(wait = false)
        return listOf(GroupEffect.ScheduleRetry(delay))
    }

    /** Sem canal ou sem permissão: não há o que tentar agora. Cancela a leitura pendente. */
    fun onUnavailable(): List<GroupEffect> {
        markRetry(wait = false)
        return listOf(GroupEffect.ScheduleRetry(ChannelPolicy.WAIT_INTERVAL_MS))
    }

    /**
     * BUSY e o grupo no sistema não é nosso nem de outro processo deste app (ex.: o do
     * fabricante). Não removemos: agenda nova leitura na cadência de espera (60 s).
     */
    fun onOtherGroup(generationOfCall: Int): List<GroupEffect> {
        if (generationOfCall != generation) return emptyList()
        if (canRemoveForeign()) {
            removeInFlight = true
            foreignRemovalInFlight = true
            return listOf(GroupEffect.RemoveForeignGroup(generation), armWatchdog())
        }
        markRetry(wait = false)
        return listOf(
            GroupEffect.Publish("outro grupo Wi-Fi Direct ativo"),
            GroupEffect.ScheduleRetry(ChannelPolicy.WAIT_INTERVAL_MS),
        )
    }

    /** O sistema tem um grupo de outro processo deste app. Remove uma vez; depois, só informa. */
    fun onForeignGroup(generationOfCall: Int): List<GroupEffect> {
        if (generationOfCall != generation) return emptyList()
        if (foreignRetried) return onOtherGroup(generationOfCall)
        foreignRetried = true
        removeInFlight = true
        return listOf(GroupEffect.RemoveGroup(generationOfCall), armWatchdog())
    }

    /**
     * A remoção foi pulada porque o grupo do sistema não é nosso (N-E). Não removemos o grupo
     * alheio: esperamos e tentamos de novo na cadência de 60 s, sem assumir grupo próprio.
     */
    fun onRemoveSkipped(generationOfCall: Int): List<GroupEffect> {
        if (generationOfCall != generation) return emptyList()
        removeInFlight = false
        ownFrequencyMhz = null
        return onOtherGroup(generationOfCall)
    }

    /**
     * Fim da remoção. Com sucesso, o grupo próprio não existe mais e a reavaliação decide
     * com a frequência atual. Com falha, o grupo pode continuar no ar na frequência antiga:
     * a frequência é mantida e a remoção é tentada de novo com backoff.
     */
    fun onRemoveDone(generationOfCall: Int, desired: Int?, success: Boolean = true): List<GroupEffect> {
        if (generationOfCall != generation) return emptyList()
        removeInFlight = false
        // O limite conta só remoções de grupo alheio que deram certo (uma falha não é um grupo removido).
        if (foreignRemovalInFlight) {
            foreignRemovalInFlight = false
            if (success) foreignRemovals++
        }
        if (!success) {
            waitAttempt++
            markRetry(wait = false)
            return listOf(
                GroupEffect.Publish("removeGroup falhou"),
                GroupEffect.ScheduleRetry(ChannelPolicy.retryDelayMs(waitAttempt)),
            )
        }
        ownFrequencyMhz = null
        return cancelRetry() + reevaluate(desired)
    }

    /**
     * Broadcast de conexão sem grupo. Sem grupo próprio, reavalia. Com grupo próprio, só pede
     * confirmação no sistema e mantém a frequência, para não recriar um grupo que ainda existe.
     */
    fun onNoGroupBroadcast(generationNow: Int, desired: Int?): List<GroupEffect> {
        if (generationNow != generation) return emptyList()
        if (ownFrequencyMhz == null) return reevaluate(desired)
        return listOf(GroupEffect.ConfirmGroupAbsent(generation))
    }

    /**
     * Grupo de outro cliente visto no broadcast. Com um rádio só, o grupo próprio não existe mais:
     * libera a frequência e reavalia, para que a criação dispare a remoção do grupo alheio (F-R2).
     */
    fun onForeignGroupSeen(generationNow: Int, desired: Int?): List<GroupEffect> {
        if (generationNow != generation) return emptyList()
        ownFrequencyMhz = null
        return reevaluate(desired)
    }

    fun onConnectionGone(generationOfCall: Int, desired: Int?): List<GroupEffect> {
        if (generationOfCall != generation) return emptyList()
        ownFrequencyMhz = null
        return reevaluate(desired)
    }

    private fun create(frequencyMhz: Int): List<GroupEffect> {
        val cancel = cancelRetry()
        createInFlight = true
        pendingFrequencyMhz = frequencyMhz
        return cancel + GroupEffect.CreateGroup(generation, frequencyMhz) + armWatchdog()
    }

    /** Timer de segurança: se o callback da operação não chegar, o retryFired o descarta. */
    private fun armWatchdog(): GroupEffect {
        markRetry(wait = false)
        return GroupEffect.ScheduleRetry(WATCHDOG_MS)
    }

    private fun waitEffects(): List<GroupEffect> {
        if (retryScheduled) {
            // Timer já agendado (espera ou backoff de falha): mantém o timer, mas mostra o estado
            // atual, para o aviso não ficar preso na falha anterior (NB-1).
            return listOf(GroupEffect.Publish(MSG_AGUARDANDO))
        }
        markRetry(wait = true)
        return listOf(
            GroupEffect.Publish(MSG_AGUARDANDO),
            GroupEffect.ScheduleRetry(ChannelPolicy.retryDelayMs(waitAttempt)),
        )
    }

    private fun markRetry(wait: Boolean) {
        retryScheduled = true
        retryIsWait = wait
    }

    private fun cancelRetry(): List<GroupEffect> {
        if (!retryScheduled) return emptyList()
        retryScheduled = false
        return listOf(GroupEffect.CancelTimers)
    }

    private fun resetState() {
        ownFrequencyMhz = null
        waitAttempt = 0
        createInFlight = false
        removeInFlight = false
        retryScheduled = false
        pendingFrequencyMhz = null
        foreignRetried = false
        foreignRemovals = 0
        foreignRemovalInFlight = false
    }

    companion object {
        /** Remoções seguidas de grupo alheio, sem criação bem-sucedida entre elas (anti-loop). */
        const val MAX_FOREIGN_REMOVALS = 3

        /** Espera depois de uma criação ou de um evento do STA, antes de reler (reassociação). */
        const val SETTLE_MS = 1_000L

        /** Prazo para o callback de criação ou remoção; depois disso a operação é descartada. */
        const val WATCHDOG_MS = 30_000L

        /** Teto para o adiamento da reavaliação por eventos contínuos do STA (F-L3). */
        const val MAX_SETTLE_DEFER_MS = 10_000L

        /** Mensagem da espera por frequência do STA (decisão D1). */
        const val MSG_AGUARDANDO = "aguardando Wi-Fi da TV"
    }
}
