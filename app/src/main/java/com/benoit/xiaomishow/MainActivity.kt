package com.benoit.xiaomishow

import android.Manifest
import android.annotation.SuppressLint
import android.app.TimePickerDialog
import android.bluetooth.*
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.pm.PackageManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.*
import kotlin.concurrent.thread

class MainActivity : AppCompatActivity(), TextToSpeech.OnInitListener {

    private val xiaomiServiceUuid = UUID.fromString("ebe0ccb0-7a0a-4b0c-8a1a-6ff2997da3a6")
    private val xiaomiDataCharUuid = UUID.fromString("ebe0ccc1-7a0a-4b0c-8a1a-6ff2997da3a6")
    private val cccdUuid = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    private lateinit var tvClock: TextView
    private lateinit var tvDate: TextView
    private lateinit var tvTemp: TextView
    private lateinit var tvHum: TextView
    private lateinit var tvBleStatus: TextView
    private lateinit var btnBleConnect: Button
    private lateinit var btnAlarm: Button
    private lateinit var tempCurveView: TempCurveView
    private lateinit var sleepOverlay: View
    private lateinit var alarmBanner: LinearLayout
    private lateinit var tvAlarmBanner: TextView
    private lateinit var btnStopAlarm: Button

    private val handler = Handler(Looper.getMainLooper())
    private val clockFmt = SimpleDateFormat("HH:mm", Locale.FRANCE)
    private val dateFmt = SimpleDateFormat("EEEE d MMMM", Locale.FRANCE)

    private var alarmHour = -1
    private var alarmMinute = -1
    private var alarmTriggeredToday = false
    private var ringtone: Ringtone? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var isAwakeFromTap = false
    private var bluetoothGatt: BluetoothGatt? = null

    private val wakeTimeoutRunnable = Runnable {
        isAwakeFromTap = false
        updateNightMode()
    }

    private val tickRunnable = object : Runnable {
        override fun run() {
            val now = Calendar.getInstance()
            tvClock.text = clockFmt.format(now.time)
            tvDate.text = dateFmt.format(now.time)

            val hour = now.get(Calendar.HOUR_OF_DAY)
            val minute = now.get(Calendar.MINUTE)
            if (hour == 0 && minute == 0) alarmTriggeredToday = false

            if (alarmHour == hour && alarmMinute == minute && !alarmTriggeredToday) {
                alarmTriggeredToday = true
                triggerAlarm()
            }

            updateNightMode()
            handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_main)

        tvClock = findViewById(R.id.tvClock)
        tvDate = findViewById(R.id.tvDate)
        tvTemp = findViewById(R.id.tvTemp)
        tvHum = findViewById(R.id.tvHum)
        tvBleStatus = findViewById(R.id.tvBleStatus)
        btnBleConnect = findViewById(R.id.btnBleConnect)
        btnAlarm = findViewById(R.id.btnAlarm)
        tempCurveView = findViewById(R.id.tempCurveView)
        sleepOverlay = findViewById(R.id.sleepOverlay)
        alarmBanner = findViewById(R.id.alarmBanner)
        tvAlarmBanner = findViewById(R.id.tvAlarmBanner)
        btnStopAlarm = findViewById(R.id.btnStopAlarm)

        val prefs = getSharedPreferences("echo_show", MODE_PRIVATE)
        alarmHour = prefs.getInt("alarm_h", -1)
        alarmMinute = prefs.getInt("alarm_m", -1)
        updateAlarmButtonText()

        tts = TextToSpeech(this, this)

        // Tap sur l'écran noir -> réveille pendant 30 secondes
        sleepOverlay.setOnClickListener {
            isAwakeFromTap = true
            sleepOverlay.visibility = View.GONE
            setScreenBrightness(-1f)
            handler.removeCallbacks(wakeTimeoutRunnable)
            handler.postDelayed(wakeTimeoutRunnable, 30_000L)
        }

        btnAlarm.setOnClickListener {
            val cal = Calendar.getInstance()
            val h = if (alarmHour >= 0) alarmHour else cal.get(Calendar.HOUR_OF_DAY)
            val m = if (alarmMinute >= 0) alarmMinute else cal.get(Calendar.MINUTE)
            TimePickerDialog(this, { _, pickedH, pickedM ->
                alarmHour = pickedH
                alarmMinute = pickedM
                alarmTriggeredToday = false
                prefs.edit().putInt("alarm_h", pickedH).putInt("alarm_m", pickedM).apply()
                updateAlarmButtonText()
            }, h, m, true).show()
        }

        btnStopAlarm.setOnClickListener {
            ringtone?.stop()
            alarmBanner.visibility = View.GONE
            playMorningNews()
        }

        btnBleConnect.setOnClickListener { startBleScan() }

        hideSystemUI()
        handler.post(tickRunnable)
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale.FRANCE
            ttsReady = true
        }
    }

    private fun updateAlarmButtonText() {
        btnAlarm.text = if (alarmHour >= 0) {
            String.format(Locale.FRANCE, "Alarme : %02d:%02d", alarmHour, alarmMinute)
        } else {
            "Alarme : --:--"
        }
    }

    private fun updateNightMode() {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val isNight = hour in 0..5
        if (isNight && !isAwakeFromTap && alarmBanner.visibility != View.VISIBLE) {
            sleepOverlay.visibility = View.VISIBLE
            setScreenBrightness(0.01f)
        } else {
            sleepOverlay.visibility = View.GONE
            setScreenBrightness(-1f)
        }
    }

    private fun setScreenBrightness(value: Float) {
        val params = window.attributes
        if (params.screenBrightness != value) {
            params.screenBrightness = value
            window.attributes = params
        }
    }

    private fun triggerAlarm() {
        isAwakeFromTap = true
        sleepOverlay.visibility = View.GONE
        setScreenBrightness(-1f)
        tvAlarmBanner.text = String.format(Locale.FRANCE, "Alarme %02d:%02d", alarmHour, alarmMinute)
        alarmBanner.visibility = View.VISIBLE
        val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
        ringtone = RingtoneManager.getRingtone(this, uri)
        ringtone?.play()
    }

    private fun playMorningNews() {
        if (!ttsReady) return
        tts?.speak("Bonjour. Voici votre résumé des actualités du matin.", TextToSpeech.QUEUE_FLUSH, null, "intro")
        thread {
            val headlines = fetchRssHeadlines("https://www.francetvinfo.fr/titres.rss", 14)
            runOnUiThread {
                if (headlines.isEmpty()) {
                    tts?.speak("Impossible de récupérer les actualités pour le moment.", TextToSpeech.QUEUE_ADD, null, "err")
                } else {
                    headlines.forEachIndexed { idx, line ->
                        tts?.speak(line, TextToSpeech.QUEUE_ADD, null, "news_$idx")
                    }
                    tts?.speak("Fin du résumé des actualités. Bonne journée !", TextToSpeech.QUEUE_ADD, null, "outro")
                }
            }
        }
    }

    private fun fetchRssHeadlines(rssUrl: String, maxItems: Int): List<String> {
        val items = mutableListOf<String>()
        try {
            val conn = URL(rssUrl).openConnection() as HttpURLConnection
            conn.connectTimeout = 5000
            conn.readTimeout = 5000
            val parser = XmlPullParserFactory.newInstance().newPullParser()
            parser.setInput(conn.inputStream, "UTF-8")
            var inItem = false
            var tag = ""
            var title = ""
            var desc = ""
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT && items.size < maxItems) {
                when (event) {
                    XmlPullParser.START_TAG -> {
                        tag = parser.name
                        if (tag == "item") {
                            inItem = true; title = ""; desc = ""
                        }
                    }
                    XmlPullParser.TEXT -> {
                        if (inItem) {
                            when (tag) {
                                "title" -> title += parser.text
                                "description" -> desc += parser.text
                            }
                        }
                    }
                    XmlPullParser.END_TAG -> {
                        if (parser.name == "item" && inItem) {
                            val cleanDesc = desc.replace(Regex("<[^>]*>"), "").trim()
                            val summary = if (cleanDesc.isNotEmpty()) "$title. $cleanDesc" else title
                            if (summary.isNotBlank()) items.add(summary)
                            inItem = false
                        }
                        tag = ""
                    }
                }
                event = parser.next()
            }
        } catch (_: Exception) {}
        return items
    }

    @SuppressLint("MissingPermission")
    private fun startBleScan() {
        val perms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        if (perms.any { ActivityCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }) {
            ActivityCompat.requestPermissions(this, perms, 100)
            return
        }
        val adapter = (getSystemService(BLUETOOTH_SERVICE) as BluetoothManager).adapter
        val scanner = adapter?.bluetoothLeScanner ?: return
        tvBleStatus.text = "BLE : Recherche LYWSD03MMC…"
        scanner.startScan(object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val name = result.device.name ?: return
                if (name.startsWith("LYWSD03MMC")) {
                    scanner.stopScan(this)
                    tvBleStatus.text = "BLE : Connexion à $name…"
                    bluetoothGatt = result.device.connectGatt(this@MainActivity, true, gattCallback)
                }
            }
        })
    }

    private val gattCallback = object : BluetoothGattCallback() {
        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                runOnUiThread { tvBleStatus.text = "BLE : Connecté" }
                gatt.discoverServices()
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                runOnUiThread { tvBleStatus.text = "BLE : Déconnecté" }
            }
        }

        @SuppressLint("MissingPermission")
        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            val ch = gatt.getService(xiaomiServiceUuid)?.getCharacteristic(xiaomiDataCharUuid) ?: return
            gatt.setCharacteristicNotification(ch, true)
            val desc = ch.getDescriptor(cccdUuid)
            if (desc != null) {
                desc.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                gatt.writeDescriptor(desc)
            }
        }

        override fun onCharacteristicChanged(gatt: BluetoothGatt, ch: BluetoothGattCharacteristic) {
            val bytes = ch.value ?: return
            if (bytes.size >= 3) {
                val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
                val temp = bb.short / 100f
                val hum = bytes[2].toInt() and 0xFF
                runOnUiThread {
                    tvTemp.text = String.format(Locale.FRANCE, "%.1f°C", temp)
                    tvHum.text = "$hum%"
                    tempCurveView.addPoint(temp)
                }
            }
        }
    }

    private fun hideSystemUI() {
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
        )
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacksAndMessages(null)
        tts?.shutdown()
        ringtone?.stop()
    }
}
