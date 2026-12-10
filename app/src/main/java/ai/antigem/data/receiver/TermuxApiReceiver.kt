package ai.antigem.data.receiver

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.speech.tts.TextToSpeech
import android.util.Log
import android.view.Gravity
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import ai.antigem.R
import java.io.File
import java.io.FileOutputStream
import java.net.Socket
import java.util.Locale
import ai.antigem.i18n.L

class TermuxApiReceiver : BroadcastReceiver() {

    companion object {
        /**
         * The termux-api methods handled in [onReceive] (the names the termux-* commands send). The dispatcher script
         * (LocalEnvironmentManager.ensureTermuxApiDispatcher) sends only these here: keep both in step.
         */
        val BUILT_IN_METHODS = listOf(
            "Toast", "Vibrate", "Clipboard", "Torch", "TextToSpeech", "Notification", "NotificationRemove", "Volume", "BatteryStatus"
        )

        private const val TAG = "TermuxApiReceiver"
        private const val API_NOTIFICATION_CHANNEL_ID = "antigem_termux_api_notifications"
        private var ttsInstance: TextToSpeech? = null
        private var ttsReady = false
        // the latest text sent while the engine is still starting (QUEUE_FLUSH: a newer text replaces it)
        private var ttsPendingText: String? = null
    }

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent == null) return
        val apiMethod = intent.getStringExtra("api_method")
            ?: intent.getStringExtra("method")
            ?: intent.action?.substringAfterLast('.')
            ?: return

        Log.d(TAG, "Termux:API call received: $apiMethod")

        when (apiMethod.lowercase()) {
            "toast" -> handleToast(context, intent)
            "vibrate" -> handleVibrate(context, intent)
            "clipboard" -> {
                val isSet = intent.getBooleanExtra("set", false) || intent.hasExtra("text") || intent.hasExtra("clip")
                if (isSet) {
                    handleClipboardSet(context, intent)
                } else {
                    handleClipboardGet(context, intent)
                }
            }
            "clipboardset", "clipboard-set" -> handleClipboardSet(context, intent)
            "clipboardget", "clipboard-get" -> handleClipboardGet(context, intent)
            "torch" -> handleTorch(context, intent)
            "tts", "texttospeech", "tts-speak" -> handleTts(context, intent)
            "notification" -> handleNotification(context, intent)
            "notification-remove", "notificationremove" -> handleNotificationRemove(context, intent)
            "volume" -> handleVolume(context, intent)
            "batterystatus", "battery-status" -> handleBatteryStatus(context, intent)
            else -> {
                Log.w(TAG, "Unhandled Termux:API method: $apiMethod")
            }
        }
    }

    private fun handleToast(context: Context, intent: Intent) {
        val text = intent.getStringExtra("text") ?: intent.getStringExtra("message") ?: intent.getStringExtra("content") ?: return
        val isShort = intent.getBooleanExtra("short", false)
        val duration = if (isShort) Toast.LENGTH_SHORT else Toast.LENGTH_LONG
        // termux-toast -b / -c / -g, with Termux:API's defaults (gray, white, middle); a bad color falls back to the default
        val background = toastColor(intent.getStringExtra("background"), Color.GRAY)
        val textColor = toastColor(intent.getStringExtra("text_color"), Color.WHITE)
        val gravity = when (intent.getStringExtra("gravity")?.trim()?.lowercase()) {
            "top" -> Gravity.TOP
            "bottom" -> Gravity.BOTTOM
            else -> Gravity.CENTER
        }
        Handler(Looper.getMainLooper()).post {
            val toast = Toast.makeText(context, text, duration)
            // styled like Termux:API does it (the app targets SDK 28, so the toast's own view is there on every Android)
            @Suppress("DEPRECATION")
            toast.view?.let { v ->
                v.background?.mutate()?.colorFilter = PorterDuffColorFilter(background, PorterDuff.Mode.SRC_IN)
                v.findViewById<TextView>(android.R.id.message)?.setTextColor(textColor)
            }
            toast.setGravity(gravity, 0, 0)
            toast.show()
        }
    }

    private fun toastColor(value: String?, default: Int): Int =
        value?.trim()?.takeIf { it.isNotEmpty() }?.let { runCatching { Color.parseColor(it) }.getOrNull() } ?: default

    private fun handleVibrate(context: Context, intent: Intent) {
        val durationMs = intent.getIntExtra("duration_ms", intent.getIntExtra("duration", 1000)).toLong()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vibratorManager = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                val vibrator = vibratorManager?.defaultVibrator
                vibrator?.vibrate(VibrationEffect.createOneShot(durationMs, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vibrator?.vibrate(VibrationEffect.createOneShot(durationMs, VibrationEffect.DEFAULT_AMPLITUDE))
                } else {
                    @Suppress("DEPRECATION")
                    vibrator?.vibrate(durationMs)
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed vibrating: ${e.message}")
        }
    }

    private fun handleClipboardSet(context: Context, intent: Intent) {
        val text = intent.getStringExtra("text") ?: intent.getStringExtra("clip") ?: return
        Handler(Looper.getMainLooper()).post {
            try {
                val targetContext = ai.antigem.MainActivity.currentInstance ?: context
                // too big for the clipboard: SafeClipboard shows the error and nothing is copied
                ai.antigem.data.clipboard.SafeClipboard.copy(targetContext, "Termux Clipboard", text)
            } catch (e: Exception) {
                Log.w(TAG, "Failed setting clipboard: ${e.message}")
            }
        }
    }

    private fun handleClipboardGet(context: Context, intent: Intent) {
        Handler(Looper.getMainLooper()).post {
            try {
                val targetContext = ai.antigem.MainActivity.currentInstance ?: context
                val clipboard = targetContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                val clip = clipboard?.primaryClip
                // a secret copied from Private Space: the terminal (and any agent in it) gets nothing
                val text = if (ai.antigem.data.privatespace.PrivateSpace.isPrivateClip(clip?.description)) {
                    ""
                } else if (clip != null && clip.itemCount > 0) {
                    clip.getItemAt(0)?.coerceToText(targetContext)?.toString() ?: ""
                } else {
                    ""
                }
                sendSocketResponse(intent, text)
            } catch (e: Exception) {
                Log.w(TAG, "Failed getting clipboard: ${e.message}")
                sendSocketResponse(intent, "")
            }
        }
    }

    private fun handleTorch(context: Context, intent: Intent) {
        val enabled = intent.getBooleanExtra("enabled", true)
        try {
            val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager ?: return
            val cameraId = cameraManager.cameraIdList.firstOrNull { id ->
                val chars = cameraManager.getCameraCharacteristics(id)
                val flashAvailable = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                val facing = chars.get(CameraCharacteristics.LENS_FACING)
                flashAvailable && facing == CameraCharacteristics.LENS_FACING_BACK
            } ?: cameraManager.cameraIdList.firstOrNull()

            if (cameraId != null) {
                cameraManager.setTorchMode(cameraId, enabled)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed controlling torch: ${e.message}")
        }
    }

    private fun handleTts(context: Context, intent: Intent) {
        val text = intent.getStringExtra("text") ?: intent.getStringExtra("message") ?: return
        Handler(Looper.getMainLooper()).post {
            if (ttsInstance == null) {
                ttsPendingText = text
                var initFailed = false
                val engine = TextToSpeech(context.applicationContext) { status ->
                    val pending = ttsPendingText
                    ttsPendingText = null
                    if (status == TextToSpeech.SUCCESS) {
                        ttsReady = true
                        val locale = ai.antigem.i18n.LanguageManager.currentLocale()
                        val result = ttsInstance?.setLanguage(locale)
                        if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                            ttsInstance?.language = Locale.ENGLISH
                        }
                        pending?.let { ttsInstance?.speak(it, TextToSpeech.QUEUE_FLUSH, null, "termux_tts") }
                    } else {
                        initFailed = true
                        // drop the failed engine so the next call starts a new one
                        runCatching { ttsInstance?.shutdown() }
                        ttsInstance = null
                    }
                }
                // with no TTS engine installed, onInit(ERROR) runs inside the constructor, before ttsInstance is set:
                // shut that engine down here instead of keeping a dead instance
                if (initFailed) runCatching { engine.shutdown() } else ttsInstance = engine
            } else if (!ttsReady) {
                ttsPendingText = text
            } else {
                val locale = ai.antigem.i18n.LanguageManager.currentLocale()
                val result = ttsInstance?.setLanguage(locale)
                if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                    ttsInstance?.language = Locale.ENGLISH
                }
                ttsInstance?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "termux_tts")
            }
        }
    }

    private fun handleNotification(context: Context, intent: Intent) {
        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val id = intent.getIntExtra("id", 4242)
        val title = intent.getStringExtra("title") ?: L.receiver.termuxApiReceiver.termuxNotification
        val content = intent.getStringExtra("content") ?: intent.getStringExtra("text") ?: ""

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                API_NOTIFICATION_CHANNEL_ID,
                "Termux API Notifications",
                NotificationManager.IMPORTANCE_DEFAULT
            )
            notificationManager.createNotificationChannel(channel)
        }

        val notification = NotificationCompat.Builder(context, API_NOTIFICATION_CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(content)
            .setSmallIcon(R.drawable.ic_notif_antigem)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()

        notificationManager.notify(id, notification)
    }

    private fun handleNotificationRemove(context: Context, intent: Intent) {
        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val id = intent.getIntExtra("id", 4242)
        notificationManager.cancel(id)
    }

    private fun handleVolume(context: Context, intent: Intent) {
        val streamName = intent.getStringExtra("stream")?.lowercase() ?: "music"
        val volume = intent.getIntExtra("volume", -1)
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return

        val streamType = when (streamName) {
            "alarm" -> AudioManager.STREAM_ALARM
            "ring" -> AudioManager.STREAM_RING
            "notification" -> AudioManager.STREAM_NOTIFICATION
            "voice_call", "call" -> AudioManager.STREAM_VOICE_CALL
            "system" -> AudioManager.STREAM_SYSTEM
            else -> AudioManager.STREAM_MUSIC
        }

        if (volume >= 0) {
            audioManager.setStreamVolume(streamType, volume, AudioManager.FLAG_SHOW_UI)
        }
    }

    private fun handleBatteryStatus(context: Context, intent: Intent) {
        try {
            val ifilter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
            val batteryStatus = context.registerReceiver(null, ifilter)

            val level = batteryStatus?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = batteryStatus?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
            val batteryPct = if (level >= 0 && scale > 0) (level * 100 / scale.toFloat()) else -1f
            val status = batteryStatus?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
            val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
            val plugged = batteryStatus?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
            val temperature = (batteryStatus?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10.0

            val result = """{"percentage":$batteryPct,"is_charging":$isCharging,"plugged":$plugged,"temperature":$temperature}"""
            sendSocketResponse(intent, result)
        } catch (e: Exception) {
            Log.w(TAG, "Failed reading battery status: ${e.message}")
        }
    }

    private fun sendSocketResponse(intent: Intent, data: String) {
        val socketOutput = intent.getStringExtra("socket_output")
            ?: intent.getStringExtra("output")
            ?: intent.getStringExtra("result_file")

        if (socketOutput != null) {
            try {
                if (socketOutput.startsWith("/")) {
                    val file = File(socketOutput)
                    file.parentFile?.mkdirs()
                    FileOutputStream(file).use { it.write(data.toByteArray(Charsets.UTF_8)) }
                } else if (socketOutput.contains(":")) {
                    val host = socketOutput.substringBefore(":")
                    val port = socketOutput.substringAfter(":").toIntOrNull() ?: return
                    Socket(host, port).use { sock ->
                        sock.getOutputStream().write(data.toByteArray(Charsets.UTF_8))
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed to write API response to $socketOutput: ${e.message}")
            }
        }
    }
}
