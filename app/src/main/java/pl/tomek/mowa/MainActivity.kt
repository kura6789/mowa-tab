package pl.tomek.mowa

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private lateinit var prefs: SharedPreferences
    private lateinit var status: TextView
    private lateinit var answer: TextView
    private lateinit var settingsBox: LinearLayout
    private lateinit var urlField: EditText
    private lateinit var tokenField: EditText
    private lateinit var claudeField: EditText
    private lateinit var wakeField: EditText
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private val executor = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        window.addFlags(
            android.view.WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                android.view.WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        )
        prefs = getSharedPreferences("mowa", MODE_PRIVATE)
        tts = TextToSpeech(this) { code ->
            if (code == TextToSpeech.SUCCESS) tts?.setLanguage(Locale("pl", "PL"))
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 96, 48, 48)
        }
        status = TextView(this).apply { textSize = 22f; text = "Gotowy" }
        answer = TextView(this).apply { textSize = 18f; setPadding(0, 32, 0, 32) }
        val talk = Button(this).apply { text = "MÓW"; textSize = 24f; setOnClickListener { listen() } }
        val power = Button(this).apply {
            text = "Włącz słowo wywoławcze"
            setOnClickListener { enablePowerTrigger() }
        }
        val model = Button(this).apply {
            text = "Wczytaj model z Pobranych"
            setOnClickListener { importModel() }
        }
        val toggle = Button(this).apply {
            text = "Ustawienia"
            setOnClickListener {
                settingsBox.visibility =
                    if (settingsBox.visibility == View.GONE) View.VISIBLE else View.GONE
            }
        }
        urlField = EditText(this).apply {
            hint = "Adres HA, np. http://192.168.1.10:8123"
            setText(prefs.getString("url", ""))
        }
        tokenField = EditText(this).apply {
            hint = "Token długoterminowy HA"
            setText(prefs.getString("token", ""))
        }
        claudeField = EditText(this).apply {
            hint = "Agent Claude (puste = tylko komendy lokalne)"
            setText(prefs.getString("claude", "conversation.claude_most"))
        }
        wakeField = EditText(this).apply {
            hint = "Słowo wywoławcze (domyślnie: asystent)"
            setText(prefs.getString("wake", ""))
        }
        val save = Button(this).apply {
            text = "Zapisz"
            setOnClickListener {
                prefs.edit()
                    .putString("url", urlField.text.toString().trim())
                    .putString("token", tokenField.text.toString().trim())
                    .putString("claude", claudeField.text.toString().trim())
                    .putString("wake", wakeField.text.toString().trim().lowercase())
                    .apply()
                settingsBox.visibility = View.GONE
                status.text = "Zapisano"
            }
        }
        settingsBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (prefs.getString("token", "").isNullOrEmpty()) View.VISIBLE else View.GONE
            addView(urlField); addView(tokenField); addView(claudeField); addView(wakeField); addView(save)
        }
        root.addView(status); root.addView(answer); root.addView(talk); root.addView(power); root.addView(model)
        root.addView(toggle); root.addView(settingsBox)
        setContentView(root)

        if (!prefs.getString("token", "").isNullOrEmpty()) listen()
    }

    private fun enablePowerTrigger() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2)
        if (Build.VERSION.SDK_INT >= 23 && !android.provider.Settings.canDrawOverlays(this)) {
            status.text = "Zezwól na wyświetlanie nad innymi aplikacjami, potem dotknij przycisk ponownie"
            startActivity(
                Intent(
                    android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    android.net.Uri.parse("package:$packageName")
                )
            )
            return
        }
        prefs.edit().putBoolean("power", true).apply()
        startPowerService(this)
        status.text = "Słowo wywoławcze włączone. Jeśli nic się nie dzieje, sprawdź model (przycisk poniżej)."
        status.postDelayed({
            val err = prefs.getString("wake_error", "").orEmpty()
            if (err.isNotEmpty()) status.text = "Błąd: $err"
            else status.text = "Nasłuchuję słowa „${prefs.getString("wake", "").orEmpty().ifEmpty { "asystent" }}”"
        }, 6000)
    }

    private fun importModel() {
        status.text = "Wczytuję model (to potrwa chwilę)…"
        executor.execute {
            try {
                val zip = java.io.File(
                    android.os.Environment.getExternalStoragePublicDirectory(
                        android.os.Environment.DIRECTORY_DOWNLOADS
                    ),
                    "vosk-model-small-pl-0.22.zip"
                )
                if (!zip.exists()) throw Exception("Brak pliku ${zip.absolutePath}")
                val dir = java.io.File(filesDir, "vosk")
                dir.deleteRecursively()
                dir.mkdirs()
                java.util.zip.ZipInputStream(zip.inputStream().buffered()).use { zin ->
                    var e = zin.nextEntry
                    while (e != null) {
                        val out = java.io.File(dir, e.name)
                        if (!out.canonicalPath.startsWith(dir.canonicalPath)) throw Exception("Zły plik w zip")
                        if (e.isDirectory) out.mkdirs()
                        else {
                            out.parentFile?.mkdirs()
                            out.outputStream().use { zin.copyTo(it) }
                        }
                        e = zin.nextEntry
                    }
                }
                runOnUiThread {
                    status.text = "Model wczytany. Dotknij „Włącz słowo wywoławcze”."
                    stopService(Intent(this, PowerService::class.java))
                }
            } catch (e: Exception) {
                runOnUiThread { status.text = "Błąd modelu: ${e.message}" }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (!prefs.getString("token", "").isNullOrEmpty()) listen()
    }

    private fun listen() {
        PowerService.pauseWake()
        if (Build.VERSION.SDK_INT >= 23 &&
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            status.text = "Telefon nie ma usługi rozpoznawania mowy"
            PowerService.resumeWake()
            return
        }
        recognizer?.destroy()
        val r = SpeechRecognizer.createSpeechRecognizer(this)
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) { status.text = "Słucham…" }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() { status.text = "Przetwarzam…" }
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
            override fun onError(error: Int) {
                status.text = "Nie usłyszałem (kod $error). Dotknij MÓW."
                PowerService.resumeWake()
            }
            override fun onResults(results: Bundle?) {
                val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                PowerService.resumeWake()
                if (text.isNullOrBlank()) status.text = "Nic nie rozpoznano" else send(text)
            }
        })
        recognizer = r
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pl-PL")
        }
        r.startListening(intent)
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, perms, results)
        if (results.firstOrNull() == PackageManager.PERMISSION_GRANTED) listen()
        else status.text = "Bez zgody na mikrofon nie zadziała"
    }

    private fun send(text: String) {
        status.text = "„$text”"
        val base = prefs.getString("url", "").orEmpty().trimEnd('/')
        val token = prefs.getString("token", "").orEmpty()
        val claude = prefs.getString("claude", "").orEmpty()
        executor.execute {
            try {
                // Zawsze Claude; gdy pole agenta jest puste, uzyj wbudowanego asystenta HA.
                val agent = if (claude.isNotBlank()) claude else "conversation.home_assistant"
                val res = converse(base, token, agent, text)
                val speech = res.optJSONObject("response")
                    ?.optJSONObject("speech")?.optJSONObject("plain")?.optString("speech")
                    ?: "Brak odpowiedzi"
                runOnUiThread {
                    answer.text = speech
                    if (Build.VERSION.SDK_INT >= 21) {
                        tts?.speak(speech, TextToSpeech.QUEUE_FLUSH, null, "odp")
                    } else {
                        @Suppress("DEPRECATION")
                        tts?.speak(speech, TextToSpeech.QUEUE_FLUSH, null)
                    }
                }
            } catch (e: Exception) {
                runOnUiThread { status.text = "Błąd: ${e.message}" }
            }
        }
    }

    private fun converse(base: String, token: String, agent: String, text: String): JSONObject {
        val c = URL("$base/api/conversation/process").openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.connectTimeout = 5000
        c.readTimeout = 60000
        c.setRequestProperty("Authorization", "Bearer $token")
        c.setRequestProperty("Content-Type", "application/json")
        c.doOutput = true
        val body = JSONObject().put("text", text).put("language", "pl").put("agent_id", agent)
        c.outputStream.use { it.write(body.toString().toByteArray()) }
        if (c.responseCode !in 200..299) throw Exception("HTTP ${c.responseCode}")
        return JSONObject(c.inputStream.bufferedReader().readText())
    }

    override fun onDestroy() {
        PowerService.resumeWake()
        recognizer?.destroy()
        tts?.shutdown()
        super.onDestroy()
    }
}
