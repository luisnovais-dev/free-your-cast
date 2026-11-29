package dev.freeyourcast.concurrent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

class ConcurrentDomainTest {

    // ------------------------------------------------ lista versionada (P3)

    @Test
    fun `lista tem os tres pacotes do fabricante`() {
        assertEquals(
            listOf(
                "com.maxhub.screenshare.server.tv",
                "com.screenshare.platform",
                "com.hisilicon.miracast",
            ),
            ConcurrentReceivers.ALL.map { it.packageName },
        )
    }

    @Test
    fun `pacote fora da lista nao e encontrado`() {
        assertNull(ConcurrentReceivers.find("com.example.outro"))
        assertEquals("MaxShare", ConcurrentReceivers.find("com.maxhub.screenshare.server.tv")?.label)
    }

    // ------------------------------------------------ comandos validados (Req 2, 3)

    @Test
    fun `comando de desativar sai so da lista`() {
        assertEquals(
            "pm disable-user --user 0 com.hisilicon.miracast",
            AdbCommands.disable("com.hisilicon.miracast"),
        )
        assertEquals("pm enable com.hisilicon.miracast", AdbCommands.enable("com.hisilicon.miracast"))
    }

    @Test
    fun `nome fora da lista e recusado, inclusive com caracteres de shell`() {
        val hostile = listOf(
            "com.example.outro",
            "com.hisilicon.miracast; reboot",
            "com.hisilicon.miracast && rm -rf /",
            "",
        )
        for (name in hostile) {
            try {
                AdbCommands.disable(name)
                throw AssertionError("deveria recusar: $name")
            } catch (e: IllegalArgumentException) {
                // esperado
            }
            try {
                AdbCommands.enable(name)
                throw AssertionError("deveria recusar: $name")
            } catch (e: IllegalArgumentException) {
                // esperado
            }
        }
    }

    @Test
    fun `comandos de leitura sao fixos`() {
        assertEquals("pm list packages -d", AdbCommands.LIST_DISABLED)
        assertEquals("pm list packages -e", AdbCommands.LIST_ENABLED)
    }

    // ------------------------------------------------ estado dos pacotes (critério 3)

    @Test
    fun `parse de pm list packages le so as linhas package`() {
        val output = "package:com.hisilicon.miracast\npackage:com.screenshare.platform\n\nWARNING: x\n"
        assertEquals(
            setOf("com.hisilicon.miracast", "com.screenshare.platform"),
            PackageStates.parse(output),
        )
    }

    @Test
    fun `estado vem de desativados, ativos ou ausente`() {
        val enabled = "package:com.screenshare.platform\n"
        val disabled = "package:com.hisilicon.miracast\n"
        assertEquals(PackageState.ENABLED, PackageStates.stateOf("com.screenshare.platform", enabled, disabled))
        assertEquals(PackageState.DISABLED, PackageStates.stateOf("com.hisilicon.miracast", enabled, disabled))
        assertEquals(PackageState.MISSING, PackageStates.stateOf("com.maxhub.screenshare.server.tv", enabled, disabled))
    }

    // ------------------------------------------------ política (critérios 1, 2, reaplicação)

    @Test
    fun `modo fabricante nao altera nenhum pacote`() {
        val actions = EnforcementPolicy.actions(
            ReceiverMode.FABRICANTE,
            setOf("com.maxhub.screenshare.server.tv", "com.hisilicon.miracast"),
        )
        assertTrue(actions.isEmpty())
    }

    @Test
    fun `modo receptor desativa so os pacotes da lista que estao ativos`() {
        val actions = EnforcementPolicy.actions(
            ReceiverMode.RECEPTOR_DESTE_APP,
            setOf("com.hisilicon.miracast", "com.example.outro"),
        )
        assertEquals(listOf(EnforcementAction.Disable("com.hisilicon.miracast")), actions)
    }

    @Test
    fun `modo padrao e fabricante e modo desconhecido cai no padrao`() {
        assertEquals(ReceiverMode.FABRICANTE, ReceiverMode.fromRaw(null))
        assertEquals(ReceiverMode.FABRICANTE, ReceiverMode.fromRaw("qualquer"))
        assertEquals(ReceiverMode.RECEPTOR_DESTE_APP, ReceiverMode.fromRaw("RECEPTOR_DESTE_APP"))
    }

    @Test
    fun `backoff de reaplicacao dobra e para em 60 s`() {
        assertEquals(2_000L, EnforcementPolicy.retryDelayMs(0))
        assertEquals(4_000L, EnforcementPolicy.retryDelayMs(1))
        assertEquals(8_000L, EnforcementPolicy.retryDelayMs(2))
        assertEquals(60_000L, EnforcementPolicy.retryDelayMs(10))
    }

    // ------------------------------------------------ log de auditoria (Req 1, critério 6)

    @Test
    fun `linha de auditoria tem modo, pacote e resultado e nao tem segredo`() {
        val line = AuditLog.line(
            timestampMs = 0L,
            mode = ReceiverMode.RECEPTOR_DESTE_APP,
            packageName = "com.hisilicon.miracast",
            result = "desativado",
        )
        assertTrue(line.contains("modo=RECEPTOR_DESTE_APP"))
        assertTrue(line.contains("pacote=com.hisilicon.miracast"))
        assertTrue(line.contains("resultado=desativado"))
        assertFalse(line.contains("BEGIN"))
        assertFalse(line.contains("PRIVATE"))
    }

    @Test
    fun `auditoria mantem so as ultimas linhas (limite de crescimento)`() {
        val lines = (1..10).map { "linha $it" }
        assertEquals(listOf("linha 8", "linha 9", "linha 10"), AuditLog.trim(lines, 3))
        assertEquals(lines, AuditLog.trim(lines, 50))
    }
}
