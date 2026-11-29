package dev.freeyourcast.concurrent

/** Pacote do fabricante que disputa o grupo Wi-Fi Direct e as portas de rede (issue #18, P3). */
internal data class ConcurrentReceiver(val packageName: String, val label: String)

/** Lista versionada no código. Nada fora dela é tocado. */
internal object ConcurrentReceivers {
    val ALL: List<ConcurrentReceiver> = listOf(
        ConcurrentReceiver("com.maxhub.screenshare.server.tv", "MaxShare"),
        ConcurrentReceiver("com.screenshare.platform", "Plataforma de espelhamento"),
        ConcurrentReceiver("com.hisilicon.miracast", "Kindlink"),
    )

    fun find(packageName: String): ConcurrentReceiver? =
        ALL.firstOrNull { it.packageName == packageName }
}

/**
 * Comandos de shell para o adbd da TV. Só montados a partir da lista versionada: qualquer
 * outro nome é recusado antes de virar texto de comando (Requisitos de Segurança 2 e 3).
 */
internal object AdbCommands {
    const val LIST_DISABLED = "pm list packages -d"
    const val LIST_ENABLED = "pm list packages -e"

    fun disable(packageName: String): String =
        "pm disable-user --user 0 ${checked(packageName)}"

    fun enable(packageName: String): String =
        "pm enable ${checked(packageName)}"

    private fun checked(packageName: String): String {
        require(ConcurrentReceivers.find(packageName) != null) { "pacote fora da lista versionada" }
        return packageName
    }
}

/** Estado de um pacote da lista na TV. */
internal enum class PackageState { ENABLED, DISABLED, MISSING }

internal object PackageStates {
    /** Lê as linhas `package:<nome>` da saída de `pm list packages`. */
    fun parse(output: String): Set<String> =
        output.lines()
            .map { it.trim() }
            .filter { it.startsWith("package:") }
            .map { it.removePrefix("package:").trim() }
            .toSet()

    fun stateOf(packageName: String, enabledOutput: String, disabledOutput: String): PackageState {
        if (packageName in parse(disabledOutput)) return PackageState.DISABLED
        if (packageName in parse(enabledOutput)) return PackageState.ENABLED
        return PackageState.MISSING
    }
}

/** Modo escolhido pelo usuário. O padrão é o do fabricante: o app não mexe em nada. */
internal enum class ReceiverMode {
    FABRICANTE,
    RECEPTOR_DESTE_APP;

    companion object {
        fun fromRaw(raw: String?): ReceiverMode =
            entries.firstOrNull { it.name == raw } ?: FABRICANTE
    }
}

internal sealed interface EnforcementAction {
    data class Disable(val packageName: String) : EnforcementAction
}

internal object EnforcementPolicy {
    /**
     * Modo fabricante: nenhuma ação. Modo receptor: desativa os pacotes da lista que estão
     * ativos agora. Nomes fora da lista são ignorados.
     */
    fun actions(mode: ReceiverMode, enabledPackages: Set<String>): List<EnforcementAction> {
        if (mode != ReceiverMode.RECEPTOR_DESTE_APP) return emptyList()
        return ConcurrentReceivers.ALL
            .map { it.packageName }
            .filter { it in enabledPackages }
            .map { EnforcementAction.Disable(it) }
    }

    /** Espera antes de reaplicar: 2 s, dobrando, até 60 s. `attempt` começa em 0. */
    fun retryDelayMs(attempt: Int): Long {
        val shift = attempt.coerceAtMost(5)
        return (2_000L shl shift).coerceAtMost(60_000L)
    }
}

/** Linha de auditoria: quem (modo), quando, o quê e o resultado. Sem chaves nem caminhos. */
internal object AuditLog {
    fun line(timestampMs: Long, mode: ReceiverMode, packageName: String, result: String): String =
        "ts=$timestampMs modo=${mode.name} pacote=$packageName resultado=$result"

    /** Mantém só as últimas [max] linhas, para o arquivo não crescer sem limite. */
    fun trim(lines: List<String>, max: Int): List<String> =
        if (lines.size <= max) lines else lines.subList(lines.size - max, lines.size)
}
