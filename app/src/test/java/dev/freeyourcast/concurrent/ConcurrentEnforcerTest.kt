package dev.freeyourcast.concurrent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService

class ConcurrentEnforcerTest {

    /** Shell falso: respostas por comando, e registro de tudo o que foi executado. */
    private class FakeShell(
        private val enabled: String = "",
        private val failConnect: Boolean = false,
        private val disableExit: Int = 0,
    ) : AdbShell {
        val executed = mutableListOf<String>()

        override fun run(command: String): AdbResult {
            executed += command
            if (failConnect) throw java.io.IOException("sem conexão")
            return when {
                command == AdbCommands.LIST_ENABLED -> AdbResult(0, enabled)
                command.startsWith("pm disable-user") -> AdbResult(disableExit, "")
                else -> AdbResult(0, "")
            }
        }
    }

    /** Executor que nunca dispara: os testes chamam runOnce() diretamente. */
    private val idle: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor()

    private fun enforcer(
        shell: AdbShell,
        mode: ReceiverMode,
        audit: MutableList<String>,
    ) = ConcurrentEnforcer(
        shell = shell,
        modeProvider = { mode },
        audit = { audit += it },
        clock = { 123L },
        executor = idle,
    )

    @Test
    fun `modo fabricante nao executa nenhum comando de sistema`() {
        val shell = FakeShell(enabled = "package:com.hisilicon.miracast\n")
        val audit = mutableListOf<String>()
        enforcer(shell, ReceiverMode.FABRICANTE, audit).runOnce()
        assertTrue(shell.executed.isEmpty())
        assertTrue(audit.isEmpty())
    }

    @Test
    fun `modo receptor desativa os pacotes ativos da lista e registra cada acao`() {
        val shell = FakeShell(enabled = "package:com.hisilicon.miracast\npackage:com.outro.app\n")
        val audit = mutableListOf<String>()
        enforcer(shell, ReceiverMode.RECEPTOR_DESTE_APP, audit).runOnce()
        assertEquals(
            listOf(AdbCommands.LIST_ENABLED, "pm disable-user --user 0 com.hisilicon.miracast"),
            shell.executed,
        )
        assertEquals(1, audit.size)
        assertTrue(audit[0].contains("pacote=com.hisilicon.miracast"))
        assertTrue(audit[0].contains("resultado=desativado"))
    }

    @Test
    fun `falha ao desativar e registrada como falhou`() {
        val shell = FakeShell(enabled = "package:com.hisilicon.miracast\n", disableExit = 1)
        val audit = mutableListOf<String>()
        enforcer(shell, ReceiverMode.RECEPTOR_DESTE_APP, audit).runOnce()
        assertTrue(audit[0].contains("resultado=falhou"))
    }

    @Test
    fun `falha de conexao vira motivo curto sem detalhe tecnico e pede nova tentativa`() {
        val shell = FakeShell(failConnect = true)
        val audit = mutableListOf<String>()
        val e = enforcer(shell, ReceiverMode.RECEPTOR_DESTE_APP, audit)
        e.runOnce()
        assertEquals("conexão ADB local indisponível", e.lastError)
        assertEquals(2_000L, e.nextDelayMs)
        assertTrue(audit[0].contains("falha: IOException"))
        assertTrue(!audit[0].contains("sem conexão"))
    }

    @Test
    fun `antes de qualquer falha, a espera padrao e 2 s (sem zero)`() {
        val e = enforcer(FakeShell(), ReceiverMode.RECEPTOR_DESTE_APP, mutableListOf())
        assertEquals(2_000L, e.nextDelayMs)
    }

    @Test
    fun `sucesso limpa o erro`() {
        val audit = mutableListOf<String>()
        val failing = FakeShell(failConnect = true)
        val e = enforcer(failing, ReceiverMode.RECEPTOR_DESTE_APP, audit)
        e.runOnce()
        assertEquals("conexão ADB local indisponível", e.lastError)
        val ok = FakeShell(enabled = "")
        val e2 = enforcer(ok, ReceiverMode.RECEPTOR_DESTE_APP, audit)
        e2.runOnce()
        assertNull(e2.lastError)
    }
}
