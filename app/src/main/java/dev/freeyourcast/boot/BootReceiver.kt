package dev.freeyourcast.boot

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat
import dev.freeyourcast.receiver.ReceiverService

/**
 * Sobe o receptor quando a TV liga.
 *
 * Comportamento a replicar: o receptor Wi-Fi Direct precisa estar em escuta
 * passiva **antes** de o usuário tentar espelhar — abrir um app para o receptor
 * ficar disponível é exatamente o problema que este projeto resolve. Por isso
 * o grupo em escuta é criado já no boot, no canal do STA, sem scan ativo.
 *
 * Nota (targetSdk 34): o start de foreground service a partir de receiver é
 * aceito para BOOT_COMPLETED; se algum fabricante restringir, o fallback é
 * iniciar serviço comum e promover a foreground quando a Activity abrir.
 * Validar em device (ver docs/COMPATIBILIDADE.md).
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != ACTION_LOCKED_BOOT_COMPLETED) {
            return
        }
        Log.i(TAG, "boot recebido ($action); subindo o receptor")
        val serviceIntent = Intent(context, ReceiverService::class.java)
        runCatching { ContextCompat.startForegroundService(context, serviceIntent) }
            .onFailure { Log.e(TAG, "falha ao iniciar o serviço no boot: $it") }
    }

    private companion object {
        const val TAG = "BootReceiver"
        const val ACTION_LOCKED_BOOT_COMPLETED = "android.intent.action.LOCKED_BOOT_COMPLETED"
    }
}
