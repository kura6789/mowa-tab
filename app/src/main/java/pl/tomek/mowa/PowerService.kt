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

/** Wykrywa dwukrotne szybkie nacisniecie zasilania (wygaszenie + wlaczenie ekranu) i otwiera Mowa HA. */
class PowerService : Service() {
    private var last = 0L

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val now = SystemClock.elapsedRealtime()
            if (last != 0L && now - last < WINDOW_MS) {
                last = 0L
                val i = Intent(context, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                try { context.startActivity(i) } catch (_: Exception) {}
            } else {
                last = now
            }
        }
    }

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
            .setContentTitle("Mowa HA: 2x zasilanie włączone")
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(1, n)
        }
        val f = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        registerReceiver(receiver, f)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) = START_STICKY

    override fun onDestroy() {
        unregisterReceiver(receiver)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object { const val WINDOW_MS = 1200L }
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
