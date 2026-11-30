package br.com.meuclarinete

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.Color
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.log10
import kotlin.math.sqrt

class MainActivity : Activity() {
    private val requestAudio = 41
    private val goalSeconds = 20 * 60
    private val prefs by lazy { getSharedPreferences("practice", MODE_PRIVATE) }
    private val handler = Handler(Looper.getMainLooper())
    private var recorder: AudioRecord? = null
    @Volatile private var listening = false
    @Volatile private var soundDetected = false
    @Volatile private var dbThreshold = -38.0
    private var totalSeconds = 0
    private var activeWindows = 0
    private var quietWindows = 0
    private var started = false
    private lateinit var timerText: TextView
    private lateinit var statusText: TextView
    private lateinit var progress: ProgressBar
    private lateinit var detailText: TextView
    private lateinit var startButton: Button
    private lateinit var historyText: TextView

    private val uiTick = object : Runnable {
        override fun run() {
            if (!started) return
            if (soundDetected) totalSeconds++
            saveToday()
            updateUi()
            if (totalSeconds >= goalSeconds) {
                stopPractice()
                statusText.text = "Meta alcançada! Parabéns! 🎉"
                Toast.makeText(this@MainActivity, "20 minutos de clarinete! Muito bem!", Toast.LENGTH_LONG).show()
                startButton.text = "Praticar novamente"
                return
            }
            handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        totalSeconds = prefs.getInt(todayKey(), 0).coerceAtLeast(0)
        buildScreen()
        updateUi()
    }

    private fun buildScreen() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(28, 34, 28, 24)
            setBackgroundColor(Color.rgb(247, 249, 252))
        }
        fun label(text: String, size: Float, color: Int = Color.rgb(30, 41, 59), bold: Boolean = false): TextView {
            return TextView(this).apply {
                this.text = text; textSize = size; setTextColor(color)
                gravity = Gravity.CENTER
                if (bold) setTypeface(null, android.graphics.Typeface.BOLD)
            }
        }
        root.addView(label("🎵  MEU CLARINETE", 23f, Color.rgb(31, 78, 121), true), match())
        root.addView(label("Cada minuto de prática faz diferença!", 15f, Color.DKGRAY), margin(0, 10, 0, 26))
        timerText = label("00:00", 54f, Color.rgb(25, 94, 65), true)
        root.addView(timerText, margin(0, 6, 0, 4))
        root.addView(label("TEMPO REALMENTE TOCADO", 12f, Color.GRAY, true), margin(0, 0, 0, 20))
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = goalSeconds; progressTintList = android.content.res.ColorStateList.valueOf(Color.rgb(36, 160, 104)) }
        root.addView(progress, LinearLayout.LayoutParams(-1, 18).apply { bottomMargin = 10 })
        detailText = label("0 de 20 minutos", 14f, Color.DKGRAY)
        root.addView(detailText, margin(0, 0, 0, 22))
        statusText = label("Pronto para começar", 17f, Color.rgb(31, 78, 121), true)
        root.addView(statusText, margin(0, 0, 0, 20))
        startButton = Button(this).apply {
            text = "COMEÇAR A PRATICAR"
            setOnClickListener { if (started) stopPractice() else beginPractice() }
        }
        root.addView(startButton, LinearLayout.LayoutParams(-1, 58).apply { bottomMargin = 22 })
        root.addView(label("Como usar", 18f, Color.rgb(31, 78, 121), true), margin(0, 4, 0, 8))
        root.addView(label("Deixe o celular a 1 ou 2 metros. Fique em silêncio nos primeiros 2 segundos para calibrar. Depois toque normalmente: o contador avança ao detectar som e pausa no silêncio.", 14f, Color.DKGRAY), margin(0, 0, 0, 20))
        root.addView(label("ÚLTIMOS 7 DIAS", 15f, Color.rgb(31, 78, 121), true), margin(0, 0, 0, 8))
        historyText = label("", 13f, Color.DKGRAY)
        root.addView(historyText, match())
        setContentView(root)
        updateHistory()
    }

    private fun match() = LinearLayout.LayoutParams(-1, -2)
    private fun margin(l: Int, t: Int, r: Int, b: Int) = LinearLayout.LayoutParams(-1, -2).apply { setMargins(l, t, r, b) }

    private fun beginPractice() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), requestAudio); return
        }
        val min = AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) { Toast.makeText(this, "Não foi possível iniciar o microfone neste aparelho.", Toast.LENGTH_LONG).show(); return }
        try {
            recorder = AudioRecord(MediaRecorder.AudioSource.MIC, 16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 4096))
            recorder?.startRecording()
            listening = true; started = true; soundDetected = false; activeWindows = 0; quietWindows = 0
            startButton.text = "ENCERRAR PRÁTICA"
            statusText.text = "Escutando... toque seu clarinete"
            Thread { listenLoop() }.start()
            handler.postDelayed(uiTick, 1000)
        } catch (e: Exception) {
            listening = false; started = false
            Toast.makeText(this, "Erro ao acessar o microfone: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun listenLoop() {
        val buffer = ShortArray(1024)
        var baselineSum = 0.0; var baselineCount = 0
        val calibrationStart = System.currentTimeMillis()
        while (listening) {
            val n = try { recorder?.read(buffer, 0, buffer.size) ?: -1 } catch (_: Exception) { -1 }
            if (n <= 0) continue
            var sum = 0.0
            for (i in 0 until n) { val v = buffer[i].toDouble() / 32768.0; sum += v * v }
            val rms = sqrt(sum / n)
            val db = 20.0 * log10(rms.coerceAtLeast(0.000001))
            if (System.currentTimeMillis() - calibrationStart < 1800) {
                baselineSum += db; baselineCount++
                dbThreshold = -38.0
            } else if (baselineCount > 0) {
                dbThreshold = maxOf(-39.0, (baselineSum / baselineCount) + 11.0)
            }
            val detected = db > dbThreshold
            if (detected) { activeWindows++; quietWindows = 0 } else { quietWindows++; activeWindows = 0 }
            if (activeWindows >= 2) soundDetected = true
            if (quietWindows >= 3) soundDetected = false
            runOnUiThread {
                if (started) statusText.text = if (soundDetected) "🎶 Clarinete detectado!" else "Aguardando o som do clarinete..."
            }
        }
    }

    private fun stopPractice() {
        started = false; listening = false; soundDetected = false
        handler.removeCallbacks(uiTick)
        try { recorder?.stop() } catch (_: Exception) {}
        recorder?.release(); recorder = null
        startButton.text = "COMEÇAR A PRATICAR"
        if (totalSeconds < goalSeconds) statusText.text = "Prática pausada. Você pode continuar depois."
        updateUi(); saveToday(); updateHistory()
    }

    private fun updateUi() {
        val mins = totalSeconds / 60; val secs = totalSeconds % 60
        timerText.text = String.format(Locale.getDefault(), "%02d:%02d", mins, secs)
        progress.progress = totalSeconds.coerceAtMost(goalSeconds)
        detailText.text = "${(totalSeconds / 60)} de 20 minutos • ${(totalSeconds * 100 / goalSeconds).coerceAtMost(100)}%"
        if (totalSeconds >= goalSeconds && !started) statusText.text = "Meta alcançada! Parabéns! 🎉"
        updateHistory()
    }

    private fun todayKey(): String = "day_" + SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
    private fun saveToday() { prefs.edit().putInt(todayKey(), totalSeconds).apply() }
    private fun updateHistory() {
        if (!::historyText.isInitialized) return
        val sdf = SimpleDateFormat("yyyyMMdd", Locale.US)
        val lines = (0..6).map { offset ->
            val cal = java.util.Calendar.getInstance(); cal.add(java.util.Calendar.DAY_OF_YEAR, -offset)
            val key = "day_" + sdf.format(cal.time)
            val seconds = if (offset == 0) totalSeconds else prefs.getInt(key, 0)
            val day = SimpleDateFormat("EEE", Locale("pt", "BR")).format(cal.time)
            "$day: ${seconds / 60} min${if (seconds >= goalSeconds) " ✓" else ""}"
        }
        historyText.text = lines.reversed().joinToString("     •     ")
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == requestAudio && grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) beginPractice()
        else Toast.makeText(this, "O microfone é necessário para contar o tempo tocado.", Toast.LENGTH_LONG).show()
    }

    override fun onDestroy() { if (started) stopPractice(); super.onDestroy() }
}
