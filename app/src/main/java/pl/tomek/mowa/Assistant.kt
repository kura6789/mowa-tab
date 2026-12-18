package pl.tomek.mowa

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import android.speech.RecognitionService
import android.speech.SpeechRecognizer

/** Pozwala wybrac aplikacje jako domyslnego asystenta (dlugi przycisk zasilania, takze na ekranie blokady). */
class MowaInteractionService : VoiceInteractionService() {
    private var detector: DoublePress? = null

    override fun onReady() {
        super.onReady()
        val prefs = getSharedPreferences("mowa", MODE_PRIVATE)
        if (prefs.getBoolean("doublepress", false)) {
            detector = DoublePress(applicationContext).also { it.start() }
        }
    }

    override fun onShutdown() {
        detector?.stop()
        detector = null
        super.onShutdown()
    }
}

class MowaSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession = MowaSession(this)
}

class MowaSession(context: Context) : VoiceInteractionSession(context) {
    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        try {
            startAssistantActivity(intent)
        } catch (e: Throwable) {
            context.startActivity(intent)
        }
        finish()
    }
}

/** Atrapa wymagana przez deklaracje asystenta; nie jest uzywana do rozpoznawania mowy. */
class MowaRecognitionService : RecognitionService() {
    override fun onStartListening(recognizerIntent: Intent?, listener: Callback?) {
        listener?.error(SpeechRecognizer.ERROR_CLIENT)
    }
    override fun onCancel(listener: Callback?) {}
    override fun onStopListening(listener: Callback?) {}
}
