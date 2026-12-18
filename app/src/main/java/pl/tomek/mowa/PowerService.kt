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
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.RecognitionListener
import org.vosk.android.SpeechService
import java.io.File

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

/** Nasluch slowa wywolawczego (Vosk, offline). Dziala w tle takze przy zablokowanym ekranie. */
class PowerService : Service() {
    private var model: Model? = null
    private var recognizer: Recognizer? = null
    private var speech: SpeechService? = null
    private var wl: PowerManager.WakeLock? = null
    private var fired = false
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
        Thread {
            loadModel()
            main.post { startWake() }
        }.start()
    }

    private fun setError(msg: String) {
        getSharedPreferences("mowa", MODE_PRIVATE).edit().putString("wake_error", msg).apply()
    }

    private fun loadModel() {
        val dir = File(filesDir, "vosk")
        val root = if (File(dir, "am").exists()) dir
        else dir.listFiles()?.firstOrNull { File(it, "am").exists() }
        if (root == null) { setError("Brak modelu. Wczytaj model w aplikacji."); return }
        try {
            model = Model(root.absolutePath)
            setError("")
        } catch (e: Throwable) {
            setError("Model: ${e.message ?: e}")
        }
    }

    @Synchronized
    fun startWake() {
        if (speech != null) return
        val m = model ?: return
        val word = getSharedPreferences("mowa", MODE_PRIVATE)
            .getString("wake", "").orEmpty().trim().lowercase().ifEmpty { "asystent" }
        try {
            fired = false
            val rec = Recognizer(m, 16000f, "[\"$word\", \"[unk]\"]")
            recognizer = rec
            val sp = SpeechService(rec, 16000f)
            speech = sp
            sp.startListening(object : RecognitionListener {
                private fun check(json: String, key: String) {
                    if (fired) return
                    val t = try { JSONObject(json).optString(key) } catch (_: Exception) { "" }
                    if (t.contains(word)) {
                        fired = true
                        main.post { fire() }
                    }
                }
                override fun onPartialResult(hypothesis: String?) { hypothesis?.let { check(it, "partial") } }
                override fun onResult(hypothesis: String?) { hypothesis?.let { check(it, "text") } }
                override fun onFinalResult(hypothesis: String?) {}
                override fun onError(exception: Exception?) { setError("Mikrofon: ${exception?.message}") }
                override fun onTimeout() {}
            })
        } catch (e: Throwable) {
            speech = null
            setError("Nasłuch: ${e.message ?: e}")
        }
    }

    private fun fire() {
        stopWake()
        val i = Intent(applicationContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        try { startActivity(i) } catch (_: Exception) {}
    }

    @Synchronized
    fun stopWake() {
        try { speech?.stop(); speech?.shutdown() } catch (_: Throwable) {}
        try { recognizer?.close() } catch (_: Throwable) {}
        speech = null
        recognizer = null
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) = START_STICKY

    override fun onDestroy() {
        stopWake()
        try { model?.close() } catch (_: Throwable) {}
        try { if (wl?.isHeld == true) wl?.release() } catch (_: Throwable) {}
        instance = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        var instance: PowerService? = null
        /** Mikrofon moze miec naraz tylko jedna aplikacja: wstrzymaj nasluch na czas rozpoznawania. */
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
