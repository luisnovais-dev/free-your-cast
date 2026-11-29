package dev.freeyourcast.p2p

import dev.freeyourcast.config.ConfigRepository

/** Uma entrada do último scan do sistema: BSSID do AP e frequência (MHz). */
internal data class StaScanEntry(val bssid: String, val frequencyMhz: Int)

/**
 * Leitura do STA feita pelo receptor. `networkId == -1` significa sem associação;
 * `connectedMhz == 0` significa frequência desconhecida.
 */
internal data class StaSnapshot(
    val networkId: Int,
    val bssid: String?,
    val connectedMhz: Int,
    val scanResults: List<StaScanEntry>,
)

internal enum class FrequencySource(val label: String) {
    MANUAL("manual"),
    STA("sta"),
    SCAN("scan"),
    UNKNOWN("desconhecida"),
}

/** Frequência escolhida para o grupo (null = não há frequência conhecida) e de onde veio. */
internal data class OperatingChoice(val frequencyMhz: Int?, val source: FrequencySource)

/** O que fazer com o grupo, dado o estado atual. */
internal sealed interface GroupDecision {
    /** Sem frequência: não criar com canal do driver; agendar nova leitura. */
    data object Wait : GroupDecision

    /** Não há grupo próprio: criar na frequência dada. */
    data class Create(val frequencyMhz: Int) : GroupDecision

    /** Grupo próprio já está na frequência certa: não fazer nada. */
    data object Keep : GroupDecision

    /** Grupo próprio está em outra frequência: remover e criar na nova. */
    data class Recreate(val frequencyMhz: Int) : GroupDecision
}

/**
 * Regras puras do canal do grupo P2P (SCC). Sem Android: testáveis com JUnit.
 *
 * Nenhuma função daqui dispara scan. A ordem de prioridade está em [operatingChoice].
 */
internal object ChannelPolicy {

    private val BACKOFF_MS = longArrayOf(2_000L, 4_000L, 8_000L, 16_000L)

    /** Intervalo entre leituras depois de esgotado o backoff (decisão D1). */
    const val WAIT_INTERVAL_MS = 60_000L

    /**
     * Ordem: canal manual válido; frequência do STA associado; frequência do scan com o
     * mesmo BSSID; desconhecida.
     */
    fun operatingChoice(manualChannel: Int, sta: StaSnapshot): OperatingChoice {
        if (manualChannel != ConfigRepository.CHANNEL_FOLLOW_STA) {
            RadioChannels.channelToFrequencyMhz(manualChannel)?.let {
                return OperatingChoice(it, FrequencySource.MANUAL)
            }
        }
        if (sta.networkId != -1 && sta.connectedMhz > 0) {
            return OperatingChoice(sta.connectedMhz, FrequencySource.STA)
        }
        val scanned = sta.bssid?.let { target ->
            sta.scanResults.firstOrNull { it.bssid == target && it.frequencyMhz > 0 }
        }
        if (scanned != null) return OperatingChoice(scanned.frequencyMhz, FrequencySource.SCAN)
        return OperatingChoice(null, FrequencySource.UNKNOWN)
    }

    /** Texto para log: só a origem, nunca BSSID, SSID ou senha. */
    fun describeSource(choice: OperatingChoice): String = "origem=${choice.source.label}"

    /** Atraso até a próxima leitura do STA. `attempt` começa em 0. */
    fun retryDelayMs(attempt: Int): Long =
        if (attempt < BACKOFF_MS.size) BACKOFF_MS[attempt] else WAIT_INTERVAL_MS

    /** Decide a ação sobre o grupo a partir da frequência desejada e do grupo próprio. */
    fun decide(frequencyMhz: Int?, ownFrequencyMhz: Int?): GroupDecision = when {
        frequencyMhz == null -> GroupDecision.Wait
        ownFrequencyMhz == null -> GroupDecision.Create(frequencyMhz)
        ownFrequencyMhz == frequencyMhz -> GroupDecision.Keep
        else -> GroupDecision.Recreate(frequencyMhz)
    }
}

/** Trava de criação: um pedido de `createGroup` por vez (I2). */
internal class CreateGate {
    private var pending = false

    /** Devolve true se o pedido pode seguir; false se já há um pendente. */
    fun tryAcquire(): Boolean {
        if (pending) return false
        pending = true
        return true
    }

    fun release() {
        pending = false
    }
}
