package dev.freeyourcast.ui

import android.app.Activity
import android.os.Bundle
import android.view.View
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import dev.freeyourcast.R

/**
 * Confirmação de "Receptor deste app" (issue #18). Devolve RESULT_OK só quando o usuário escolhe
 * ativar; voltar ou "Manter o fabricante" devolve RESULT_CANCELED e o seletor continua desligado.
 */
class ConfirmReceiverActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_confirm_receiver)

        findViewById<View>(R.id.option_confirm).setOnClickListener {
            setResult(Activity.RESULT_OK)
            finish()
        }
        findViewById<View>(R.id.option_cancel).apply {
            setOnClickListener { cancel() }
            requestFocus()
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = cancel()
        })
    }

    private fun cancel() {
        setResult(Activity.RESULT_CANCELED)
        finish()
    }
}
