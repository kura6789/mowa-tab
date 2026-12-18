package pl.tomek.mowa

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.media.AudioManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/** Wspolny detektor dwukrotnego nacisniecia zasilania. */
class DoublePress(private val context: Context) {
    private var last = 0L
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, intent: Intent) {
            val now = SystemClock.elapsedRealtime()
            if (last != 0L && now - last < 1200L) {
                last = 0L
                val i = Intent(context, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                try { context.startActivity(i) } catch (_: Exception) {}
            } else {
                last = now
            }
        }
    }
    private var on = false
    fun start() {
        if (on) return
        on = true
        val f = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        context.registerReceiver(receiver, f)
    }
    fun stop() {
        if (!on) return
        on = false
        try { context.unregisterReceiver(receiver) } catch (_: Exception) {}
    }
}

/** Nasluch slowa wywolawczego: rozpoznawanie mowy Google w petli. Dziala w tle takze przy zablokowanym ekranie. */
class PowerService : Service() {
    private var recognizer: SpeechRecognizer? = null
    private var wl: PowerManager.WakeLock? = null
    private var active = false
    private var muted = false
    private val main = Handler(Looper.getMainLooper())

    override fun onCreate() {
        super.onCreate()
        val b = if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel("mowa", "Mowa HA", NotificationManager.IMPORTANCE_MIN)
            )
            Notification.Builder(this, "mowa")
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        val n = b
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Mowa HA nasłuchuje słowa wywoławczego")
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(1, n)
        }
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "mowa:wake").also { it.acquire() }
        instance = this
        getSharedPreferences("mowa", MODE_PRIVATE).edit().putString("wake_error", "").apply()
        startWake()
    }

    private fun word(): String =
        getSharedPreferences("mowa", MODE_PRIVATE)
            .getString("wake", "").orEmpty().trim().lowercase().ifEmpty { "asystent" }

    private fun setMute(on: Boolean) {
        if (muted == on) return
        muted = on
        try {
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            @Suppress("DEPRECATION")
            am.setStreamMute(AudioManager.STREAM_MUSIC, on)
        } catch (_: Throwable) {}
    }

    fun startWake() {
        if (active) return
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            getSharedPreferences("mowa", MODE_PRIVATE).edit()
                .putString("wake_error", "Brak usługi rozpoznawania mowy Google").apply()
            return
        }
        active = true
        setMute(true)
        listenOnce()
    }

    private fun listenOnce() {
        if (!active) return
        recognizer?.destroy()
        val r = SpeechRecognizer.createSpeechRecognizer(this)
        recognizer = r
        val w = word()
        fun hit(b: Bundle?): Boolean {
            val l = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
            return l.any { it.lowercase().contains(w) }
        }
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
            override fun onPartialResults(partialResults: Bundle?) {
                if (hit(partialResults)) fire()
            }
            override fun onResults(results: Bundle?) {
                if (hit(results)) fire() else again(150)
            }
            override fun onError(error: Int) {
                when (error) {
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> again(3000)
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> again(150)
                    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
                    SpeechRecognizer.ERROR_SERVER -> again(5000)
                    else -> again(1500)
                }
            }
        })
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pl-PL")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
        }
        try { r.startListening(i) } catch (_: Throwable) { again(2000) }
    }

    private fun again(delayMs: Long) {
        if (!active) return
        main.postDelayed({ listenOnce() }, delayMs)
    }

    private fun fire() {
        if (!active) return
        stopWake()
        val i = Intent(applicationContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        try { startActivity(i) } catch (_: Exception) {}
    }

    fun stopWake() {
        active = false
        main.removeCallbacksAndMessages(null)
        try { recognizer?.cancel(); recognizer?.destroy() } catch (_: Throwable) {}
        recognizer = null
        setMute(false)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) = START_STICKY

    override fun onDestroy() {
        stopWake()
        try { if (wl?.isHeld == true) wl?.release() } catch (_: Throwable) {}
        instance = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        var instance: PowerService? = null
        /** Mikrofon moze miec naraz tylko jedna aplikacja: wstrzymaj nasluch na czas rozpoznawania komendy. */
        fun pauseWake() { instance?.stopWake() }
        fun resumeWake() { instance?.startWake() }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val prefs = context.getSharedPreferences("mowa", Context.MODE_PRIVATE)
        if (prefs.getBoolean("power", false)) {
            startPowerService(context)
        }
    }
}

fun startPowerService(context: Context) {
    val i = Intent(context, PowerService::class.java)
    if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(i) else context.startService(i)
}
