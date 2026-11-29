package dev.freeyourcast.concurrent

import dadb.AdbKeyPair
import dadb.Dadb
import java.io.File

/**
 * Shell do próprio adbd da TV, em 127.0.0.1 (issue #18, P1). Sem root e sem permissão de sistema.
 *
 * A chave fica no armazenamento privado do app, criada uma vez. Ela precisa estar autorizada no
 * adbd (pré-requisito do usuário, documentado). A chave nunca é logada.
 */
internal class LocalAdb(
    private val keyDir: File,
    private val port: Int = DEFAULT_PORT,
) : AdbShell {

    override fun run(command: String): AdbResult {
        val response = Dadb.create(HOST, port, keyPair()).use { it.shell(command) }
        return AdbResult(response.exitCode, response.allOutput)
    }

    private fun keyPair(): AdbKeyPair {
        val priv = File(keyDir, PRIVATE_KEY_NAME)
        val pub = File(keyDir, PUBLIC_KEY_NAME)
        if (!priv.exists() || !pub.exists()) {
            keyDir.mkdirs()
            AdbKeyPair.generate(priv, pub)
        }
        return AdbKeyPair.read(priv, pub)
    }

    companion object {
        const val HOST = "127.0.0.1"
        const val DEFAULT_PORT = 5555
        private const val PRIVATE_KEY_NAME = "adbkey"
        private const val PUBLIC_KEY_NAME = "adbkey.pub"
    }
}
