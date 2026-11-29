package dev.freeyourcast.config

import dev.freeyourcast.p2p.RadioChannels

/**
 * Lê o canal de escuta salvo, qualquer que seja o tipo gravado.
 *
 * A UI (EditTextPreference) grava String; versões antigas podem ter gravado Int.
 * Valor ausente, inválido ou fora da faixa segue o canal do STA (0).
 */
object ListenChannelParser {

    fun parse(raw: Any?): Int {
        val channel = when (raw) {
            is Int -> raw
            is String -> raw.trim().toIntOrNull() ?: return ConfigRepository.CHANNEL_FOLLOW_STA
            else -> return ConfigRepository.CHANNEL_FOLLOW_STA
        }
        if (channel == ConfigRepository.CHANNEL_FOLLOW_STA) return ConfigRepository.CHANNEL_FOLLOW_STA
        return if (RadioChannels.channelToFrequencyMhz(channel) != null) channel
        else ConfigRepository.CHANNEL_FOLLOW_STA
    }
}
