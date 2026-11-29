package dev.freeyourcast.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ConfigMigrationTest {

    @Test
    fun `remove a chave legada discoveryMode gravada por versoes anteriores`() {
        val keys = listOf("wifiP2PEnable", ConfigRepository.KEY_DISCOVERY_MODE, "p2pListenChannel")
        assertEquals(setOf(ConfigRepository.KEY_DISCOVERY_MODE), ConfigMigration.legacyKeysToRemove(keys))
    }

    @Test
    fun `sem chave legada nao remove nada`() {
        assertTrue(ConfigMigration.legacyKeysToRemove(listOf("wifiP2PEnable", "p2pListenChannel")).isEmpty())
    }
}
