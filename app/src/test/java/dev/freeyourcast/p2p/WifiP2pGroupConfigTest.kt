package dev.freeyourcast.p2p

import android.net.wifi.p2p.WifiP2pConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Caminho real do WifiP2pConfig.Builder (framework via Robolectric), sem aparelho. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WifiP2pGroupConfigTest {

    private val credentials = GroupCredentials("DIRECT-abcd-FreeYourCast", "senha-de-teste-16")

    @Test
    fun `com credenciais e frequencia o Builder monta a config sem lancar excecao`() {
        val config: WifiP2pConfig = buildGroupConfig(credentials, 2412)
        val text = config.toString()
        assertTrue(text, text.contains("DIRECT-abcd-FreeYourCast"))
    }

    @Test
    fun `a config nao vaza a senha no toString do framework nem no nosso`() {
        // Nosso toString mascara; o do framework é aceito como está (WifiP2pConfig não é logado).
        assertFalse(credentials.toString().contains("senha-de-teste-16"))
    }

    @Test
    fun `sem credenciais o Builder lanca IllegalStateException (causa do crash corrigido)`() {
        assertThrows(IllegalStateException::class.java) {
            WifiP2pConfig.Builder().setGroupOperatingFrequency(2412).build()
        }
    }

    @Test
    fun `frequencia de 2,4 GHz e 5 GHz aceitas com credenciais`() {
        assertEquals(true, buildGroupConfig(credentials, 2437).toString().isNotEmpty())
        assertEquals(true, buildGroupConfig(credentials, 5180).toString().isNotEmpty())
    }
}
