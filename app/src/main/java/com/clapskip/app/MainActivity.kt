package com.clapskip.app

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView

class MainActivity : Activity() {

    private val bg = Color.parseColor("#111318")
    private val card = Color.parseColor("#1C1F26")
    private val accent = Color.parseColor("#FFB547")
    private val fg = Color.parseColor("#F2F2F2")
    private val dim = Color.parseColor("#9AA0AA")

    private lateinit var status: TextView
    private lateinit var toggle: Button
    private lateinit var meter: ProgressBar
    private lateinit var counts: TextView
    private val handler = Handler(Looper.getMainLooper())

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private val gap get() = dp(24) // one spacing value everywhere (isometric)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = bg
        window.navigationBarColor = bg
        val prefs = getSharedPreferences(ClapService.PREFS, Context.MODE_PRIVATE)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
            setPadding(gap, gap * 2, gap, gap)
        }

        root.addView(TextView(this).apply {
            this.text = "Clapskip"
            setTextColor(fg); textSize = 32f
            typeface = Typeface.DEFAULT_BOLD
        })
        status = TextView(this).apply { setTextColor(dim); textSize = 16f }
        root.addView(status, lp())

        // Card: level meter + counters
        val meterCard = cardView()
        meterCard.addView(label("Ένταση μικροφώνου"))
        meter = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progressTintList = android.content.res.ColorStateList.valueOf(accent)
        }
        meterCard.addView(meter, lp())
        counts = TextView(this).apply { setTextColor(fg); textSize = 16f }
        meterCard.addView(counts, lp())
        root.addView(meterCard, lp())

        // Card: settings
        val setCard = cardView()
        val sensLabel = label("")
        setCard.addView(sensLabel)
        val sens = SeekBar(this).apply {
            max = 9
            progress = prefs.getInt("sensitivity", 6) - 1
            progressTintList = android.content.res.ColorStateList.valueOf(accent)
            thumbTintList = android.content.res.ColorStateList.valueOf(accent)
        }
        fun updSens() { sensLabel.text = "Ευαισθησία: ${sens.progress + 1}/10" }
        updSens()
        sens.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                updSens()
                prefs.edit().putInt("sensitivity", p + 1).apply()
                ClapService.detector?.sensitivity = p + 1
            }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
        setCard.addView(sens, lp())
        val vib = Switch(this).apply {
            this.text = "Δόνηση όταν αλλάζει κομμάτι"
            setTextColor(fg); textSize = 16f
            isChecked = prefs.getBoolean("vibrate", true)
            setOnCheckedChangeListener { _, c -> prefs.edit().putBoolean("vibrate", c).apply() }
        }
        setCard.addView(vib, lp())
        root.addView(setCard, lp())

        root.addView(TextView(this).apply {
            this.text = "Βάλε μουσική (Spotify, YouTube Music κ.λπ.) και κάνε 2 γρήγορα παλαμάκια. " +
                "Αν αλλάζει μόνο του από τη μουσική, χαμήλωσε την ευαισθησία· αν δεν πιάνει, ανέβασέ την."
            setTextColor(dim); textSize = 14f
        }, lp())

        // Tests the skip path alone (no clap needed)
        root.addView(Button(this).apply {
            this.text = "Δοκιμή: επόμενο κομμάτι"
            textSize = 16f
            isAllCaps = false
            setTextColor(accent)
            background = GradientDrawable().apply {
                cornerRadius = dp(16).toFloat(); setColor(card)
            }
            setOnClickListener { ClapService.sendNext(this@MainActivity) }
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(56)
        ).apply { topMargin = gap })

        val spacer = View(this)
        root.addView(spacer, LinearLayout.LayoutParams(1, 0, 1f))

        toggle = Button(this).apply {
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            isAllCaps = false
            setTextColor(bg)
            background = GradientDrawable().apply { cornerRadius = dp(16).toFloat(); setColor(accent) }
            setOnClickListener { onToggle() }
        }
        root.addView(toggle, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(64)
        ).apply { topMargin = gap })

        setContentView(root)
    }

    private fun lp() = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
    ).apply { topMargin = gap }

    private fun cardView() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(gap, 0, gap, gap) // children add top gap → equal gaps inside
        background = GradientDrawable().apply { cornerRadius = dp(16).toFloat(); setColor(card) }
    }

    private fun label(s: String) = TextView(this).apply {
        this.text = s; setTextColor(fg); textSize = 16f
        layoutParams = lp()
    }

    private fun onToggle() {
        if (ClapService.running) {
            startService(Intent(this, ClapService::class.java).setAction(ClapService.ACTION_STOP))
            return
        }
        val need = mutableListOf<String>()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            need += Manifest.permission.RECORD_AUDIO
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            need += Manifest.permission.POST_NOTIFICATIONS
        if (need.isNotEmpty()) requestPermissions(need.toTypedArray(), 1) else startClap()
    }

    override fun onRequestPermissionsResult(rc: Int, perms: Array<out String>, res: IntArray) {
        super.onRequestPermissionsResult(rc, perms, res)
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            startClap()
        } else {
            status.text = "Χρειάζεται άδεια μικροφώνου για να ακούει παλαμάκια."
        }
    }

    private fun startClap() {
        val i = Intent(this, ClapService::class.java)
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
    }

    private val tick = object : Runnable {
        override fun run() {
            meter.progress = ((ClapService.detector?.level ?: 0f) * 100).toInt()
            handler.postDelayed(this, 50)
        }
    }

    private fun refresh() {
        val on = ClapService.running
        status.text = if (on) "● Ακούει — 2 γρήγορα παλαμάκια = επόμενο" else "Σταματημένο"
        status.setTextColor(if (on) accent else dim)
        toggle.text = if (on) "Σταμάτα" else "Ξεκίνα"
        counts.text = "Παλαμάκια: ${ClapService.claps}   ·   Αλλαγές: ${ClapService.skips}"
    }

    override fun onResume() {
        super.onResume()
        ClapService.listener = { refresh() }
        refresh()
        handler.post(tick)
    }

    override fun onPause() {
        ClapService.listener = null
        handler.removeCallbacks(tick)
        super.onPause()
    }
}
