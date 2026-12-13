package com.clapskip.app

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.KeyEvent

class ClapService : Service() {

    companion object {
        const val ACTION_STOP = "com.clapskip.app.STOP"
        const val PREFS = "clapskip"
        private const val CHANNEL = "clapskip"
        private const val NOTIF_ID = 7

        @Volatile var running = false
        @Volatile var detector: ClapDetector? = null
        @Volatile var skips = 0
        @Volatile var claps = 0
        var listener: (() -> Unit)? = null

        fun sendNext(ctx: Context) {
            val am = ctx.getSystemService(AudioManager::class.java)
            val t = SystemClock.uptimeMillis()
            am.dispatchMediaKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_NEXT, 0))
            am.dispatchMediaKeyEvent(KeyEvent(t, t + 20, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_NEXT, 0))
        }
    }

    private var thread: Thread? = null
    @Volatile private var active = false
    private val main = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            stopSelf()
            return START_NOT_STICKY
        }
        startInForeground()
        if (!active) startListening()
        return START_STICKY
    }

    private fun startInForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Clapskip", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, ClapService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val n: Notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle("Clapskip ακούει")
            .setContentText("2 γρήγορα παλαμάκια = επόμενο κομμάτι")
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_launcher), "Σταμάτα", stop).build())
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIF_ID, n)
        }
    }

    private fun startListening() {
        val rate = 44100
        val frame = 1024 // ~23 ms
        val minBuf = AudioRecord.getMinBufferSize(
            rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        // Raw-ish sources first: normal MIC applies noise suppression that can eat claps.
        val sources = intArrayOf(
            MediaRecorder.AudioSource.UNPROCESSED,
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.MIC,
        )
        var found: AudioRecord? = null
        for (src in sources) {
            val r = try {
                AudioRecord(src, rate, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuf, frame * 4))
            } catch (e: Exception) { null } ?: continue
            if (r.state == AudioRecord.STATE_INITIALIZED) { found = r; break }
            r.release()
        }
        val record = found ?: run { stopSelf(); return }

        val prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val det = ClapDetector(
            rate,
            onClap = { claps++; notifyUi() },
            onDoubleClap = { main.post { skipTrack() } },
        )
        det.sensitivity = prefs.getInt("sensitivity", 6)
        detector = det

        active = true
        running = true
        notifyUi()
        thread = Thread {
            val buf = ShortArray(frame)
            try {
                record.startRecording()
                while (active) {
                    val n = record.read(buf, 0, frame)
                    if (n > 0) det.process(buf, n)
                }
            } catch (_: Exception) {
            } finally {
                try { record.stop() } catch (_: Exception) {}
                record.release()
            }
        }.apply { name = "clap-listener"; start() }
    }

    private fun skipTrack() {
        sendNext(this)
        skips++
        buzz()
        notifyUi()
    }

    private fun buzz() {
        if (!getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("vibrate", true)) return
        val v: Vibrator = if (Build.VERSION.SDK_INT >= 31) {
            getSystemService(VibratorManager::class.java).defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }
        v.vibrate(VibrationEffect.createOneShot(60, VibrationEffect.DEFAULT_AMPLITUDE))
    }

    private fun notifyUi() {
        main.post { listener?.invoke() }
    }

    override fun onDestroy() {
        active = false
        running = false
        detector = null
        thread = null
        notifyUi()
        super.onDestroy()
    }
}
