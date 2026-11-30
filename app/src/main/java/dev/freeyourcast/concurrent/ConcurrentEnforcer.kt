package dev.freeyourcast.concurrent

import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/** Resultado de um comando no shell da TV. */
internal data class AdbResult(val exitCode: Int, val output: String)

/** Shell da TV. A implementação real usa o adbd local; os testes usam um falso. */
internal interface AdbShell {
    /** Executa um comando. Lança exceção se a conexão falhar. */
    fun run(command: String): AdbResult
}

/**
 * Aplica o modo escolhido: no modo receptor, desativa os pacotes da lista que estiverem
 * ativos, ao iniciar, a cada [PERIOD_MS] e depois de cada falha, com backoff.
 *
 * Nada é feito no modo fabricante. Cada ação gera uma linha de auditoria, sem caminhos
 * nem conteúdo de chave. Roda em um executor de fundo: a conexão ADB é bloqueante.
 */
internal class ConcurrentEnforcer(
    private val shell: AdbShell,
    private val modeProvider: () -> ReceiverMode,
    private val audit: (String) -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
    private val executor: ScheduledExecutorService,
) {
    /** Motivo curto da última falha, ou null se a última tentativa deu certo. */
    @Volatile
    var lastError: String? = null
        private set

    private var attempt = 0
    private var scheduled: ScheduledFuture<*>? = null

    /** Trava só do agendamento. Nunca é segurada durante a conexão ADB, para não bloquear a tela. */
    private val schedLock = Any()

    /** Próxima espera após a falha atual, em ms (para testes e diagnóstico). */
    val nextDelayMs: Long get() = EnforcementPolicy.retryDelayMs((attempt - 1).coerceAtLeast(0))

    fun start() = schedule(0L)

    /** Chamado quando o modo muda: reaplica já, sem esperar o período. Não bloqueia. */
    fun requestNow() = schedule(0L)

    /** Não bloqueia: só cancela o agendamento. Uma rodada em andamento termina sozinha. */
    fun stop() = synchronized(schedLock) {
        scheduled?.cancel(false)
        scheduled = null
    }

    private fun schedule(delayMs: Long) = synchronized(schedLock) {
        scheduled?.cancel(false)
        scheduled = executor.schedule({ runOnce() }, delayMs, TimeUnit.MILLISECONDS)
    }

    /**
     * Uma rodada: lê os pacotes ativos e desativa os da lista (no modo receptor).
     * Roda no executor de fundo e faz I/O de rede sem segurar a trava de agendamento.
     */
    internal fun runOnce() {
        val mode = modeProvider()
        if (mode != ReceiverMode.RECEPTOR_DESTE_APP) {
            attempt = 0
            lastError = null
            schedule(PERIOD_MS)
            return
        }
        try {
            val enabled = PackageStates.parse(shell.run(AdbCommands.LIST_ENABLED).output)
            for (action in EnforcementPolicy.actions(mode, enabled)) {
                val pkg = (action as EnforcementAction.Disable).packageName
                val result = shell.run(AdbCommands.disable(pkg))
                val outcome = if (result.exitCode == 0) "desativado" else "falhou"
                audit(AuditLog.line(clock(), mode, pkg, outcome))
            }
            attempt = 0
            lastError = null
            schedule(PERIOD_MS)
        } catch (e: Exception) {
            // Só o nome da classe vai para a tela e para o log: sem mensagem nem caminho.
            lastError = "conexão ADB local indisponível"
            audit(AuditLog.line(clock(), mode, "-", "falha: ${e.javaClass.simpleName}"))
            val delay = EnforcementPolicy.retryDelayMs(attempt)
            attempt++
            schedule(delay)
        }
    }

    companion object {
        const val PERIOD_MS = 60_000L
    }
}
