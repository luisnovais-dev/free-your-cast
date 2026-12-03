package dev.freeyourcast.p2p

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GroupStateMachineTest {

    private val busyCode = 2
    private val errorCode = 0

    private fun GroupStateMachine.startAndCreateAt(freq: Int): Int {
        start()
        val create = reevaluate(freq).filterIsInstance<GroupEffect.CreateGroup>().single()
        return create.generation
    }

    // ------------------------------------------------ espera sem frequência (T2, F4)

    @Test
    fun `sem frequencia agenda nova leitura e nao chama o driver`() {
        val m = GroupStateMachine().apply { start() }
        val effects = m.reevaluate(null)
        assertEquals(
            listOf(GroupEffect.Publish("aguardando Wi-Fi da TV"), GroupEffect.ScheduleRetry(2_000L)),
            effects,
        )
    }

    @Test
    fun `broadcasts repetidos sem frequencia nao consomem o backoff (F4)`() {
        val m = GroupStateMachine().apply { start() }
        m.reevaluate(null)
        // Só repete a mensagem de espera: nenhum timer novo, nenhum avanço do backoff.
        repeat(4) {
            assertEquals(listOf(GroupEffect.Publish("aguardando Wi-Fi da TV")), m.reevaluate(null))
        }
        assertEquals(0, m.waitAttempt)
    }

    @Test
    fun `sem frequencia publica aguardando Wi-Fi da TV (D1, finding 1)`() {
        val m = GroupStateMachine().apply { start() }

        val effects = m.reevaluate(null)

        assertTrue(effects.contains(GroupEffect.Publish("aguardando Wi-Fi da TV")))
    }

    @Test
    fun `STA sem frequencia com backoff de falha pendente ainda publica aguardando (NB-1)`() {
        val m = GroupStateMachine().apply { start() }
        val gen = m.startAndCreateAt(2412)
        m.onCreateFailed(gen, errorCode)
        m.onNoGroupVisible(gen, foreignSeenByBroadcast = false)

        val effects = m.reevaluate(null)

        assertTrue(effects.contains(GroupEffect.Publish("aguardando Wi-Fi da TV")))
        assertTrue(effects.none { it is GroupEffect.ScheduleRetry })
    }

    @Test
    fun `falhas de criacao sem grupo seguem 2, 4, 8 e 16 s sem pular degrau (finding 2)`() {
        val m = GroupStateMachine().apply { start() }
        val delays = mutableListOf<Long>()
        repeat(4) {
            m.reevaluate(2412)
            val gen = m.generation
            m.onCreateFailed(gen, errorCode)
            delays += m.onNoGroupVisible(gen, foreignSeenByBroadcast = false)
                .filterIsInstance<GroupEffect.ScheduleRetry>().single().delayMs
            m.retryFired(2412)
        }
        assertEquals(listOf(2_000L, 4_000L, 8_000L, 16_000L), delays)
    }

    @Test
    fun `frequencia que chega durante a espera cria na hora, sem esperar o timer (finding 3)`() {
        val m = GroupStateMachine().apply { start() }
        m.reevaluate(null)

        val effects = m.reevaluate(2412)

        assertTrue(effects.any { it is GroupEffect.CreateGroup })
    }

    @Test
    fun `tres broadcasts sem grupo com criacao em voo geram uma unica criacao (AC4, I2)`() {
        val m = GroupStateMachine().apply { start() }
        val effects = mutableListOf<GroupEffect>()
        effects += m.reevaluate(2412)
        repeat(3) { effects += m.onNoGroupBroadcast(m.generation, desired = 2412) }

        assertEquals(1, effects.filterIsInstance<GroupEffect.CreateGroup>().size)
    }

    @Test
    fun `backoff segue 2, 4, 8, 16 e depois 60 segundos`() {
        val m = GroupStateMachine().apply { start() }
        val delays = mutableListOf<Long>()
        repeat(5) {
            val retry = m.retryFired(null).filterIsInstance<GroupEffect.ScheduleRetry>().single()
            delays += retry.delayMs
        }
        assertEquals(listOf(4_000L, 8_000L, 16_000L, 60_000L, 60_000L), delays)
    }

    // ------------------------------------------------ criação (T1, I2)

    @Test
    fun `sem grupo proprio cria na frequencia do STA`() {
        val m = GroupStateMachine().apply { start() }
        val effects = m.reevaluate(2412)
        assertTrue(effects.contains(GroupEffect.CreateGroup(m.generation, 2412)))
    }

    @Test
    fun `pedidos repetidos com criacao em voo geram uma unica criacao (I2)`() {
        val m = GroupStateMachine().apply { start() }
        m.reevaluate(2412)
        assertEquals(emptyList<GroupEffect>(), m.reevaluate(2412))
        assertEquals(emptyList<GroupEffect>(), m.reevaluate(2437))
    }

    @Test
    fun `sucesso guarda a frequencia do grupo e agenda confirmacao`() {
        val m = GroupStateMachine().apply { start() }
        val gen = m.startAndCreateAt(2412).let { m.generation }
        val effects = m.onCreateSucceeded(gen, 2412)
        assertTrue(effects.contains(GroupEffect.ScheduleSettle(1_000L)))
        assertEquals(2412, m.ownFrequencyMhz)
        assertEquals(0, m.waitAttempt)
    }

    // ------------------------------------------------ falhas (F1)

    @Test
    fun `falha que nao e BUSY agenda nova tentativa (F1)`() {
        val m = GroupStateMachine()
        val gen = m.startAndCreateAt(2412)
        val effects = m.onCreateFailed(gen, errorCode)
        assertTrue(effects.any { it is GroupEffect.ScheduleRetry })
        assertTrue(effects.any { it is GroupEffect.Publish })
        // depois da falha, o timer deve disparar uma nova criação, sem canal do driver
        val retried = m.retryFired(2412)
        assertTrue(retried.contains(GroupEffect.CreateGroup(m.generation, 2412)))
    }

    @Test
    fun `falha BUSY pede o grupo do sistema em vez de reagendar cegamente`() {
        val m = GroupStateMachine()
        val gen = m.startAndCreateAt(2412)
        val effects = m.onCreateFailed(gen, busyCode)
        assertTrue(effects.contains(GroupEffect.RequestGroupInfo(gen, 2412)))
    }

    // ------------------------------------------------ troca de canal (T3, C-06)

    @Test
    fun `troca de frequencia com grupo proprio remove e recria na nova`() {
        val m = GroupStateMachine()
        val gen = m.startAndCreateAt(2412)
        m.onCreateSucceeded(gen, 2412)
        assertTrue(m.reevaluate(2437).contains(GroupEffect.RemoveGroup(gen)))
        assertTrue(
            m.onRemoveDone(gen, desired = 2437).contains(GroupEffect.CreateGroup(gen, 2437)),
        )
    }

    @Test
    fun `reavaliacao durante remocao em voo nao emite outra remocao (F2)`() {
        val m = GroupStateMachine()
        val gen = m.startAndCreateAt(2412)
        m.onCreateSucceeded(gen, 2412)
        m.reevaluate(2437) // remoção em voo
        assertEquals(emptyList<GroupEffect>(), m.reevaluate(2437))
        assertEquals(emptyList<GroupEffect>(), m.reevaluate(2412))
    }

    @Test
    fun `remocao concluida decide com a frequencia atual do STA (F2)`() {
        val m = GroupStateMachine()
        val gen = m.startAndCreateAt(2412)
        m.onCreateSucceeded(gen, 2412)
        m.reevaluate(2437)
        // o STA voltou ao canal original antes da remoção terminar
        assertTrue(m.onRemoveDone(gen, desired = 2412).contains(GroupEffect.CreateGroup(gen, 2412)))
    }

    @Test
    fun `grupo proprio na mesma frequencia fica como esta`() {
        val m = GroupStateMachine()
        val gen = m.startAndCreateAt(2412)
        m.onCreateSucceeded(gen, 2412)
        assertEquals(emptyList<GroupEffect>(), m.reevaluate(2412))
    }

    // ------------------------------------------------ geração (F3)

    @Test
    fun `callback de geracao anterior e ignorado depois de stop e start (F3)`() {
        val m = GroupStateMachine()
        val oldGen = m.startAndCreateAt(2412)
        m.stop()
        val genAfterStop = m.generation
        m.start()
        // callback antigo não pode liberar a trava do pedido novo
        assertEquals(emptyList<GroupEffect>(), m.onCreateSucceeded(oldGen, 2412))
        assertEquals(emptyList<GroupEffect>(), m.onCreateFailed(oldGen, errorCode))
        // A geração muda em stop() e em start(): sem o incremento de start(), o
        // callback antigo valeria para a geração nova (invariante F3).
        assertNotEquals(genAfterStop, m.generation)
        val fresh = m.reevaluate(2412)
        assertEquals(1, fresh.filterIsInstance<GroupEffect.CreateGroup>().size)
        assertEquals(emptyList<GroupEffect>(), m.reevaluate(2412))
    }

    @Test
    fun `remocao de geracao anterior nao reavalia a atual (F3)`() {
        val m = GroupStateMachine()
        val oldGen = m.startAndCreateAt(2412)
        m.onCreateSucceeded(oldGen, 2412)
        m.reevaluate(2437) // remoção em voo na geração antiga
        m.stop()
        m.start()
        assertEquals(emptyList<GroupEffect>(), m.onRemoveDone(oldGen, desired = 2437))
    }

    // ------------------------------------------------ conexão e grupo alheio

    @Test
    fun `conexao encerrada recria o grupo proprio na frequencia do STA (F4)`() {
        val m = GroupStateMachine()
        val gen = m.startAndCreateAt(2412)
        m.onCreateSucceeded(gen, 2412)
        assertTrue(m.onConnectionGone(gen, desired = 2412).contains(GroupEffect.CreateGroup(gen, 2412)))
    }

    @Test
    fun `BUSY com grupo proprio sem frequencia conhecida remove o nosso grupo e recria (B1)`() {
        val m = GroupStateMachine()
        val gen = m.startAndCreateAt(2412)
        m.onCreateFailed(gen, busyCode)
        val effects = m.onOwnGroupSeen(gen, desired = 2412)
        assertEquals(null, m.ownFrequencyMhz)
        assertTrue(effects.contains(GroupEffect.RemoveGroup(gen)))
        assertTrue(m.onRemoveDone(gen, desired = 2412).contains(GroupEffect.CreateGroup(gen, 2412)))
    }

    @Test
    fun `remocao que falha mantem a frequencia do grupo e agenda nova tentativa (N1)`() {
        val m = GroupStateMachine()
        val gen = m.startAndCreateAt(2412)
        m.onCreateSucceeded(gen, 2412)
        m.reevaluate(2437)
        val effects = m.onRemoveDone(gen, desired = 2437, success = false)
        assertEquals(2412, m.ownFrequencyMhz)
        assertTrue(effects.any { it is GroupEffect.ScheduleRetry })
    }

    // ------------------------------------------------ BUSY sem grupo, sem ambiente (N2, N4)

    @Test
    fun `BUSY sem grupo visivel tenta de novo em 2 s, como falha transitoria (N2)`() {
        val m = GroupStateMachine()
        val gen = m.startAndCreateAt(2412)
        m.onCreateFailed(gen, busyCode)
        assertEquals(listOf(GroupEffect.ScheduleRetry(2_000L)), m.onBusyWithoutGroup(gen))
    }

    @Test
    fun `ambiente indisponivel agenda nova leitura em 60 s e nao fica preso (N4, B3)`() {
        val m = GroupStateMachine().apply { start() }
        assertEquals(listOf(GroupEffect.ScheduleRetry(60_000L)), m.onUnavailable())
        // o timer disparou e ainda não há canal: tem que agendar de novo (N-A)
        assertEquals(listOf(GroupEffect.ScheduleRetry(60_000L)), m.onUnavailable())
        // Sem canal, o aviso aparece, mas o timer já agendado não é trocado.
        assertEquals(listOf(GroupEffect.Publish("aguardando Wi-Fi da TV")), m.reevaluate(null))
    }

    @Test
    fun `remocao de grupo alheio tem watchdog (N-B)`() {
        val m = GroupStateMachine()
        val gen = m.startAndCreateAt(2412)
        m.onCreateFailed(gen, busyCode)
        val effects = m.onForeignGroup(gen)
        assertTrue(effects.contains(GroupEffect.ScheduleRetry(30_000L)))
    }

    // ------------------------------------------------ operação sem retorno (B2)

    @Test
    fun `watchdog de criacao reenfileira sem trocar a geracao e aceita sucesso tardio (B2, N-G)`() {
        val m = GroupStateMachine().apply { start() }
        m.reevaluate(2412)
        val gen = m.generation
        val after = m.retryFired(2412)
        assertEquals(gen, m.generation)
        assertTrue(after.any { it is GroupEffect.CreateGroup })
        m.onCreateSucceeded(gen, 2412)
        assertEquals(2412, m.ownFrequencyMhz)
    }

    @Test
    fun `watchdog de remocao troca a geracao e invalida a frequencia do grupo (N-F)`() {
        val m = GroupStateMachine()
        val gen = m.startAndCreateAt(2412)
        m.onCreateSucceeded(gen, 2412)
        m.reevaluate(2437)
        m.retryFired(2437)
        assertTrue(m.generation != gen)
        assertEquals(null, m.ownFrequencyMhz)
    }

    @Test
    fun `remocao pulada por grupo alheio nao reavalia com grupo proprio (N-E)`() {
        val m = GroupStateMachine()
        val gen = m.startAndCreateAt(2412)
        m.onCreateSucceeded(gen, 2412)
        m.reevaluate(2437)
        val effects = m.onRemoveSkipped(gen)
        assertTrue(effects.contains(GroupEffect.ScheduleRetry(60_000L)))
        assertEquals(null, m.ownFrequencyMhz)
    }

    @Test
    fun `desligar descarta criacao em voo e o sucesso tardio e ignorado (N-H)`() {
        val m = GroupStateMachine()
        val gen = m.startAndCreateAt(2412)
        m.forgetOwnGroup()
        assertEquals(emptyList<GroupEffect>(), m.onCreateSucceeded(gen, 2412))
    }

    @Test
    fun `BUSY arma prazo para a leitura do grupo (N-I)`() {
        val m = GroupStateMachine()
        val gen = m.startAndCreateAt(2412)
        val effects = m.onCreateFailed(gen, busyCode)
        assertTrue(effects.contains(GroupEffect.ScheduleRetry(30_000L)))
    }

    @Test
    fun `grupo alheio so e removido uma vez`() {
        val m = GroupStateMachine()
        val gen = m.startAndCreateAt(2412)
        m.onCreateFailed(gen, busyCode)
        assertTrue(m.onForeignGroup(gen).contains(GroupEffect.RemoveGroup(gen)))
        m.onRemoveDone(gen, desired = 2412) // recria; a criação falha de novo com BUSY
        m.onCreateFailed(gen, busyCode)
        val second = m.onForeignGroup(gen)
        assertTrue(second.contains(GroupEffect.ScheduleRetry(60_000L)))
        assertTrue(second.none { it is GroupEffect.RemoveGroup })
    }

    @Test
    fun `BUSY por grupo alheio agenda nova leitura em 60 s e nao remove o grupo (liveness)`() {
        val m = GroupStateMachine()
        val gen = m.startAndCreateAt(2412)
        m.onCreateFailed(gen, busyCode)
        val effects = m.onOtherGroup(gen)
        assertEquals(listOf(GroupEffect.ScheduleRetry(60_000L), GroupEffect.Publish("outro grupo Wi-Fi Direct ativo")).toSet(), effects.toSet())
        assertTrue(effects.none { it is GroupEffect.RemoveGroup })
    }

    // ------------------------------------------------ ERROR no boot: ler o grupo do sistema (E2E 1)

    @Test
    fun `ERROR na criacao le o grupo do sistema antes de reagendar (boot, grupo do fabricante)`() {
        val m = GroupStateMachine()
        val gen = m.startAndCreateAt(2412)
        val effects = m.onCreateFailed(gen, errorCode)
        assertTrue(effects.contains(GroupEffect.RequestGroupInfo(gen, 2412)))
    }

    @Test
    fun `ERROR com grupo alheio e modo ativo remove o grupo do fabricante (boot, D4 b)`() {
        val m = GroupStateMachine().apply { removeForeignAllowed = true }
        val gen = m.startAndCreateAt(2412)
        m.onCreateFailed(gen, errorCode)
        assertTrue(m.onOtherGroup(gen).contains(GroupEffect.RemoveForeignGroup(gen)))
    }

    @Test
    fun `ERROR sem grupo no sistema segue o backoff da falha transitoria`() {
        val m = GroupStateMachine()
        val gen = m.startAndCreateAt(2412)
        m.onCreateFailed(gen, errorCode)
        assertEquals(listOf(GroupEffect.ScheduleRetry(2_000L)), m.onBusyWithoutGroup(gen))
    }

    // ------------------------------------------------ canal perdido (loop de ~50 ms, pré-existente)

    @Test
    fun `canal perdido nao recria na hora e agenda com backoff`() {
        val m = GroupStateMachine()
        m.startAndCreateAt(2412)
        val effects = m.onChannelLost()
        assertEquals(listOf(GroupEffect.ScheduleRetry(ChannelPolicy.retryDelayMs(0))), effects)
    }

    @Test
    fun `callback de criacao do canal antigo e descartado depois da perda do canal`() {
        val m = GroupStateMachine()
        val gen = m.startAndCreateAt(2412)
        m.onChannelLost()
        assertTrue(m.onCreateSucceeded(gen, 2412).isEmpty())
        assertEquals(null, m.ownFrequencyMhz)
    }

    // ------------------------------------------------ leitura vazia, grupo alheio visto no broadcast (1 dez)

    @Test
    fun `leitura sem grupo mas com grupo alheio no broadcast remove o grupo do fabricante (D4 b)`() {
        // Em 1 dez o requestGroupInfo voltou vazio com o grupo do fabricante ativo em 2412 MHz.
        val m = GroupStateMachine().apply { removeForeignAllowed = true }
        val gen = m.startAndCreateAt(2412)
        m.onCreateFailed(gen, busyCode)
        val effects = m.onNoGroupVisible(gen, foreignSeenByBroadcast = true)
        assertTrue(effects.contains(GroupEffect.RemoveForeignGroup(gen)))
    }

    @Test
    fun `leitura sem grupo e sem grupo alheio no broadcast segue o backoff (N2)`() {
        val m = GroupStateMachine()
        val gen = m.startAndCreateAt(2412)
        m.onCreateFailed(gen, busyCode)
        assertEquals(listOf(GroupEffect.ScheduleRetry(2_000L)), m.onNoGroupVisible(gen, foreignSeenByBroadcast = false))
    }

    @Test
    fun `broadcast sem grupo durante o backoff nao cria antes do timer (loop de 0,5 s em 1 dez)`() {
        // Renovar o canal gera broadcast sem grupo. Sem esta guarda, cada broadcast criava de novo.
        val m = GroupStateMachine()
        val gen = m.startAndCreateAt(2412)
        m.onCreateFailed(gen, errorCode)
        m.onNoGroupVisible(gen, foreignSeenByBroadcast = false)
        val effects = m.onNoGroupBroadcast(m.generation, desired = 2412)
        assertTrue(effects.none { it is GroupEffect.CreateGroup })
    }

    @Test
    fun `leitura vazia sem broadcast com modo ativo remove o grupo invisivel do fabricante (1 dez)`() {
        // Em 1 dez o grupo do fabricante estava ativo, mas requestGroupInfo e o broadcast não o mostravam.
        val m = GroupStateMachine().apply { removeForeignAllowed = true }
        val gen = m.startAndCreateAt(2412)
        m.onCreateFailed(gen, errorCode)
        val effects = m.onNoGroupVisible(gen, foreignSeenByBroadcast = false)
        assertTrue(effects.contains(GroupEffect.RemoveForeignGroup(gen)))
    }

    @Test
    fun `remocao que falha nao conta para o limite de remocoes`() {
        val m = GroupStateMachine().apply { removeForeignAllowed = true }
        val gen = m.startAndCreateAt(2412)
        repeat(GroupStateMachine.MAX_FOREIGN_REMOVALS + 1) {
            assertTrue(m.onOtherGroup(gen).any { it is GroupEffect.RemoveForeignGroup })
            m.onRemoveDone(gen, desired = 2412, success = false)
        }
    }

    @Test
    fun `leitura sem grupo com grupo alheio no broadcast e sem modo ativo espera 60 s (F-L2)`() {
        val m = GroupStateMachine()
        val gen = m.startAndCreateAt(2412)
        m.onCreateFailed(gen, busyCode)
        val effects = m.onNoGroupVisible(gen, foreignSeenByBroadcast = true)
        assertTrue(effects.none { it is GroupEffect.RemoveForeignGroup })
        assertTrue(effects.contains(GroupEffect.ScheduleRetry(60_000L)))
    }

    // ------------------------------------------------ F-R2: grupo alheio com grupo próprio ativo

    @Test
    fun `grupo alheio visto com grupo proprio ativo libera o slot e cria de novo (F-R2)`() {
        val m = GroupStateMachine().apply { removeForeignAllowed = true }
        val gen = m.startAndCreateAt(2412)
        m.onCreateSucceeded(gen, 2412)
        val effects = m.onForeignGroupSeen(m.generation, desired = 2412)
        assertEquals(null, m.ownFrequencyMhz)
        assertTrue(effects.any { it is GroupEffect.CreateGroup })
    }

    // ------------------------------------------------ F-R3 e F-R4: flag de remoção de grupo alheio

    /** Depois de uma remoção própria, o limite de remoções de grupo alheio tem de estar intacto. */
    private fun assertForeignLimitIntact(m: GroupStateMachine) {
        repeat(GroupStateMachine.MAX_FOREIGN_REMOVALS) {
            assertTrue(m.onOtherGroup(m.generation).any { it is GroupEffect.RemoveForeignGroup })
            m.onRemoveDone(m.generation, desired = 2412, success = true)
        }
    }

    @Test
    fun `watchdog de remocao nao deixa a flag de grupo alheio viva (F-R3)`() {
        val m = GroupStateMachine().apply { removeForeignAllowed = true }
        m.startAndCreateAt(2412)
        m.onCreateSucceeded(m.generation, 2412)
        m.onOtherGroup(m.generation)
        m.retryFired(2412)
        m.reevaluate(2412)
        m.onCreateSucceeded(m.generation, 2412)
        m.onRemoveDone(m.generation, desired = 2414, success = true)
        assertForeignLimitIntact(m)
    }

    @Test
    fun `desligar o grupo proprio nao deixa a flag de grupo alheio viva (F-R3)`() {
        val m = GroupStateMachine().apply { removeForeignAllowed = true }
        m.startAndCreateAt(2412)
        m.onOtherGroup(m.generation)
        m.forgetOwnGroup()
        m.reevaluate(2412)
        m.onCreateSucceeded(m.generation, 2412)
        m.onRemoveDone(m.generation, desired = 2414, success = true)
        assertForeignLimitIntact(m)
    }

    @Test
    fun `perda do canal nao deixa a flag de grupo alheio viva (F-R4)`() {
        val m = GroupStateMachine().apply { removeForeignAllowed = true }
        m.startAndCreateAt(2412)
        m.onOtherGroup(m.generation)
        m.onChannelLost()
        m.reevaluate(2412)
        m.onCreateSucceeded(m.generation, 2412)
        m.onRemoveDone(m.generation, desired = 2414, success = true)
        assertForeignLimitIntact(m)
    }
}
