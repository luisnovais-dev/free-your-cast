package dev.freeyourcast.p2p

/**
 * Conversão entre canal e frequência (MHz) do Wi-Fi — usado para colocar o
 * grupo Wi-Fi Direct no mesmo canal do STA (SCC) e para expor o canal ativo
 * na UI.
 *
 * Fórmulas do espectro IEEE 802.11:
 *  * 2,4 GHz: canal 1..13 = 2407 + 5*n MHz, canal 14 = 2484 MHz
 *  * 5 GHz:   canal = (MHz - 5000) / 5
 *  * 6 GHz:   canal = (MHz - 5950) / 5  (índice de canal do Wi-Fi 6E)
 */
object RadioChannels {

    fun frequencyMhzToChannel(frequencyMhz: Int): Int? = when {
        frequencyMhz in 2412..2472 -> (frequencyMhz - 2407) / 5
        frequencyMhz == 2484 -> 14
        frequencyMhz in 5170..5835 -> (frequencyMhz - 5000) / 5
        frequencyMhz in 5955..7115 -> (frequencyMhz - 5950) / 5
        else -> null
    }

    fun channelToFrequencyMhz(channel: Int): Int? = when {
        channel in 1..13 -> 2407 + channel * 5
        channel == 14 -> 2484
        channel in 36..177 -> 5000 + channel * 5
        else -> null
    }
}
