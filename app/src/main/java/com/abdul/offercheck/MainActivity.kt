package com.abdul.offercheck

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.widget.*

class MainActivity : Activity() {
    private val REQ = 42
    private val fields = LinkedHashMap<String, EditText>()
    private var logView: TextView? = null

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val p = getSharedPreferences("p", MODE_PRIVATE)
        val scroll = ScrollView(this).apply { setBackgroundColor(Color.parseColor("#1B1B21")) }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(48), dp(24), dp(32))
        }
        scroll.addView(root)
        fun label(t: String, size: Float, color: String) = TextView(this).apply {
            text = t; textSize = size; setTextColor(Color.parseColor(color))
        }
        root.addView(label("OfferCheck", 26f, "#B7A9E6"))
        root.addView(label("Tap the bubble on an offer. To close it, drag the bubble onto the X at the bottom.", 14f, "#8C8C99"))
        val defs = listOf(
            Triple("mpm", "Min dollars per mile", "1.2"),
            Triple("mph", "Min dollars per hour", "22"),
            Triple("maxmi", "Max total miles (0 = off)", "0"),
            Triple("acc", "Current acceptance rating, percent (0 = off)", "0"),
            Triple("acct", "Target acceptance rating, percent (0 = off)", "0")
        )
        for ((k, name, def) in defs) {
            root.addView(label(name, 13f, "#8C8C99").apply { setPadding(0, dp(16), 0, 0) })
            val e = EditText(this).apply {
                inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
                setText(p.getString(k, def)); setTextColor(Color.WHITE)
                setBackgroundColor(Color.parseColor("#2A2A33")); setPadding(dp(12), dp(10), dp(12), dp(10))
            }
            fields[k] = e; root.addView(e)
        }
        fun btn(t: String, bg: String, click: () -> Unit) = Button(this).apply {
            text = t; setTextColor(Color.WHITE); setBackgroundColor(Color.parseColor(bg))
            setOnClickListener { click() }
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) }
        }
        root.addView(btn("Start bubble", "#5B4B9A") { start() })
        root.addView(btn("Stop", "#3A3A45") {
            startService(Intent(this, OverlayService::class.java).setAction("STOP"))
        })
        root.addView(label("Recent events (useful when reporting a problem)", 13f, "#8C8C99").apply { setPadding(0, dp(28), 0, 0) })
        logView = label("", 11f, "#9A9AA6")
        root.addView(logView)
        setContentView(scroll)
        handleRestart(intent)
    }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        setIntent(i)
        handleRestart(i)
    }

    private fun handleRestart(i: Intent?) {
        if (i != null && i.getBooleanExtra("restart", false)) {
            i.removeExtra("restart")
            start()
        }
    }

    override fun onResume() {
        super.onResume()
        logView?.text = getSharedPreferences("p", MODE_PRIVATE).getString("log", null) ?: "none yet"
    }

    override fun onPause() {
        save()
        super.onPause()
    }

    private fun save() {
        val e = getSharedPreferences("p", MODE_PRIVATE).edit()
        for ((k, v) in fields) e.putString(k, v.text.toString().ifBlank { "0" })
        e.apply()
    }

    private fun start() {
        save()
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Allow display over other apps, then tap Start again", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            return
        }
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 1)
        val mpm = getSystemService(MediaProjectionManager::class.java)
        startActivityForResult(mpm.createScreenCaptureIntent(), REQ)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (req == REQ && res == RESULT_OK && data != null) {
            val i = Intent(this, OverlayService::class.java).putExtra("code", res).putExtra("data", data)
            startForegroundService(i)
            moveTaskToBack(true)
        }
    }
}
