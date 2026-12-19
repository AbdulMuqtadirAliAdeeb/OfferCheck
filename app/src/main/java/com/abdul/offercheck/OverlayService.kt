package com.abdul.offercheck

import android.animation.ValueAnimator
import android.app.*
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.Icon
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.*
import android.util.DisplayMetrics
import android.view.*
import android.widget.LinearLayout
import android.widget.TextView
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions

class OverlayService : Service() {
    private lateinit var wm: WindowManager
    private val handler = Handler(Looper.getMainLooper())
    private var projection: MediaProjection? = null
    private var reader: ImageReader? = null
    private var vd: VirtualDisplay? = null
    private var latest: Image? = null
    private val lock = Any()
    private var bubble: TextView? = null
    private var card: View? = null
    private var cross: View? = null
    private var captureOn = false
    private var sw = 1080
    private var sh = 2400
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    private val BLUE = "#5B9BE0"
    private val GREEN = "#5FA37D"
    private val GRAY = "#9A9AA6"
    private val AMBER = "#D4A24C"
    private val RED = "#C0605A"

    // Android ends screen capture whenever the screen locks. On unlock, ask for capture again.
    private val unlock = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) { if (!captureOn) { log("unlocked, asking for capture again"); restartCapture() } }
    }

    // Short event log shown on the app's main screen, so a vanished bubble can be explained afterwards.
    private fun log(msg: String) {
        try {
            val p = getSharedPreferences("p", MODE_PRIVATE)
            val line = java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.US).format(java.util.Date()) + "  " + msg
            val all = (line + "\n" + (p.getString("log", "") ?: "")).lines().filter { it.isNotBlank() }.take(15)
            p.edit().putString("log", all.joinToString("\n")).commit()
        } catch (_: Exception) {}
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        log("app removed from recents")
        super.onTaskRemoved(rootIntent)
    }

    override fun onCreate() {
        super.onCreate()
        log("service created")
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            log("CRASH " + e.toString().take(160))
            prev?.uncaughtException(t, e)
        }
        val f = IntentFilter(Intent.ACTION_USER_PRESENT)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(unlock, f, Context.RECEIVER_NOT_EXPORTED)
        else registerReceiver(unlock, f)
    }

    override fun onBind(i: Intent?): IBinder? = null

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun rm(v: View?) { try { if (v != null) wm.removeView(v) } catch (_: Exception) {} }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "STOP") { stopSelf(); return START_NOT_STICKY }

        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("c", "OfferCheck", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(
            this, 1, Intent(this, OverlayService::class.java).setAction("STOP"), PendingIntent.FLAG_IMMUTABLE
        )
        val n = Notification.Builder(this, "c")
            .setContentTitle("OfferCheck running")
            .setContentText("Tap the dollar bubble on an offer")
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel), "Stop", stop
                ).build()
            )
            .build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        else startForeground(1, n)

        val code = intent?.getIntExtra("code", 0) ?: 0
        val data: Intent? = if (Build.VERSION.SDK_INT >= 33) intent?.getParcelableExtra("data", Intent::class.java)
        else @Suppress("DEPRECATION") intent?.getParcelableExtra("data")
        if (data == null) {
            if (bubble == null) stopSelf()
            return START_NOT_STICKY
        }

        if (!::wm.isInitialized) wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        releaseCapture()
        val mpm = getSystemService(MediaProjectionManager::class.java)
        val p = mpm.getMediaProjection(code, data)
        projection = p
        p.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() { if (projection === p) captureLost() }
        }, handler)
        setupCapture()
        captureOn = true
        log("capture started")
        if (bubble == null) addBubble() else setBubbleState(true)
        return START_NOT_STICKY
    }

    private fun releaseCapture() {
        synchronized(lock) { latest?.close(); latest = null }
        try { vd?.release() } catch (_: Exception) {}
        try { reader?.close() } catch (_: Exception) {}
        vd = null; reader = null
        val old = projection
        projection = null
        try { old?.stop() } catch (_: Exception) {}
    }

    // Capture ended (system or user stopped it). Keep the bubble, dim it, and let a tap restart capture.
    private fun captureLost() {
        log("capture stopped (screen lock, status bar chip, or system)")
        releaseCapture()
        captureOn = false
        setBubbleState(false)
    }

    private fun setBubbleState(on: Boolean) {
        bubble?.apply {
            text = if (on) "\$" else "!"
            alpha = if (on) 1f else 0.75f
            (background as? GradientDrawable)?.setColor(Color.parseColor(if (on) "#CC5B4B9A" else "#CCB5833A"))
        }
    }

    private fun restartCapture() {
        try {
            startActivity(
                Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra("restart", true)
            )
        } catch (_: Exception) {}
    }

    private fun setupCapture() {
        val w: Int; val h: Int
        if (Build.VERSION.SDK_INT >= 30) {
            val b = wm.currentWindowMetrics.bounds; w = b.width(); h = b.height()
        } else {
            val m = DisplayMetrics()
            @Suppress("DEPRECATION") wm.defaultDisplay.getRealMetrics(m); w = m.widthPixels; h = m.heightPixels
        }
        sw = w; sh = h
        val dpi = resources.displayMetrics.densityDpi
        reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 3)
        reader!!.setOnImageAvailableListener({ r ->
            val img = try { r.acquireLatestImage() } catch (e: Exception) { null }
            if (img != null) synchronized(lock) { latest?.close(); latest = img }
        }, handler)
        vd = projection!!.createVirtualDisplay(
            "oc", w, h, dpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader!!.surface, null, handler
        )
    }

    private fun params(w: Int, h: Int, g: Int) = WindowManager.LayoutParams(
        w, h, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT
    ).apply { gravity = g }

    private fun inCloseZone(x: Float, y: Float): Boolean =
        Math.abs(x - sw / 2f) < dp(70) && y > sh - dp(200)

    private fun showCross() {
        if (cross != null) return
        val tv = TextView(this).apply {
            text = "✕"; textSize = 24f; gravity = Gravity.CENTER; setTextColor(Color.WHITE); alpha = 0.7f
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#E6303038"))
                setStroke(dp(2), Color.parseColor("#8C8C99"))
            }
        }
        val lp = params(dp(64), dp(64), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { y = dp(56) }
        cross = tv
        wm.addView(tv, lp)
    }

    private fun hideCross() {
        rm(cross)
        cross = null
    }

    private fun addBubble() {
        val size = dp(52)
        val tv = TextView(this).apply {
            text = "\$"; textSize = 22f; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.parseColor("#CC5B4B9A")) }
        }
        val lp = params(size, size, Gravity.TOP or Gravity.START).apply { x = 0; y = dp(240) }
        var dx = 0f; var dy = 0f; var sx = 0; var sy = 0; var moved = false; var inZone = false
        tv.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { dx = e.rawX; dy = e.rawY; sx = lp.x; sy = lp.y; moved = false; inZone = false }
                MotionEvent.ACTION_MOVE -> {
                    if (!moved && (Math.abs(e.rawX - dx) > dp(8) || Math.abs(e.rawY - dy) > dp(8))) {
                        moved = true; showCross()
                    }
                    if (moved) {
                        lp.x = sx + (e.rawX - dx).toInt(); lp.y = sy + (e.rawY - dy).toInt()
                        wm.updateViewLayout(tv, lp)
                        val z = inCloseZone(e.rawX, e.rawY)
                        if (z != inZone) {
                            inZone = z
                            cross?.apply {
                                alpha = if (z) 1f else 0.7f
                                scaleX = if (z) 1.25f else 1f
                                scaleY = if (z) 1.25f else 1f
                            }
                        }
                    }
                }
                MotionEvent.ACTION_UP -> {
                    hideCross()
                    if (!moved) { if (captureOn) snap() else restartCapture() }
                    else if (inZone) stopSelf()
                    else snapToEdge(tv, lp, size)
                }
                MotionEvent.ACTION_CANCEL -> hideCross()
            }
            true
        }
        bubble = tv
        wm.addView(tv, lp)
    }

    private val reads = ArrayList<Offer>()

    // After a drag, glide to whichever side is closer.
    private fun snapToEdge(v: View, lp: WindowManager.LayoutParams, size: Int) {
        val target = if (lp.x + size / 2 < sw / 2) 0 else sw - size
        ValueAnimator.ofInt(lp.x, target).apply {
            duration = 160
            addUpdateListener {
                lp.x = it.animatedValue as Int
                try { wm.updateViewLayout(v, lp) } catch (_: Exception) {}
            }
            start()
        }
    }

    private fun snap() {
        rm(card)
        card = null
        reads.clear()
        handler.postDelayed({ check(0) }, 250)
    }

    private fun frame(): Bitmap? = synchronized(lock) {
        val img = latest ?: return@synchronized null
        val pl = img.planes[0]
        val pad = pl.rowStride - pl.pixelStride * img.width
        pl.buffer.rewind()
        val full = Bitmap.createBitmap(img.width + pad / pl.pixelStride, img.height, Bitmap.Config.ARGB_8888)
        full.copyPixelsFromBuffer(pl.buffer)
        Bitmap.createBitmap(full, 0, 0, img.width, img.height)
    }

    // Pure black means the capture is not seeing the app (single app share on the wrong window).
    private fun isBlank(b: Bitmap): Boolean {
        var sum = 0L; var n = 0
        for (y in 1 until 20) for (x in 1 until 20) {
            val c = b.getPixel(b.width * x / 20, b.height * y / 20)
            sum += Color.red(c) + Color.green(c) + Color.blue(c); n++
        }
        return sum / n < 24
    }

    private fun done(f: () -> Unit) { bubble?.text = "\$"; f() }

    // Up to three reads (full frame, bottom 60% enlarged, bottom 60% from a fresh frame). Two identical reads win.
    private fun check(attempt: Int) {
        val full = frame()
        if (full == null) { showCard("NO FRAME", GRAY, emptyList(), "Nothing captured yet. Tap again."); return }
        if (attempt == 0 && isBlank(full)) {
            showCard("BLANK SCREEN", AMBER, emptyList(), "Capture sees nothing. Restart sharing, or share the entire screen.")
            return
        }
        val src = if (attempt == 0) full else {
            val top = (full.height * 0.4f).toInt()
            val c = Bitmap.createBitmap(full, 0, top, full.width, full.height - top)
            if (attempt == 1) Bitmap.createScaledBitmap(c, c.width * 3 / 2, c.height * 3 / 2, true) else c
        }
        bubble?.text = "…"
        recognizer.process(InputImage.fromBitmap(src, 0))
            .addOnSuccessListener {
                val o = Parser.parse(it.text)
                if (o != null) reads.add(o)
                val same = reads.firstOrNull { a ->
                    reads.count { b -> b.pay == a.pay && b.miles == a.miles && b.mins == a.mins } >= 2
                }
                when {
                    same != null -> done { evaluate(same) }
                    attempt < 2 -> handler.postDelayed({ check(attempt + 1) }, 80)
                    reads.isNotEmpty() -> done {
                        evaluate(reads.last(), if (reads.size >= 2) "Reads disagreed, check pay" else "Only one clean read, check pay")
                    }
                    else -> done { showCard("CAN'T READ OFFER", GRAY, emptyList(), it.text.replace("\n", " ").take(140)) }
                }
            }
            .addOnFailureListener {
                bubble?.text = "\$"
                showCard("OCR FAILED", RED, emptyList(), it.message ?: "")
            }
    }

    private fun ratio(v: Double, min: Double) = if (min <= 0) 9.9 else v / min

    private fun tier(r: Double): Pair<String, String> = when {
        r >= 1.30 -> Pair(BLUE, "▲▲")
        r >= 1.10 -> Pair(GREEN, "▲")
        r >= 0.95 -> Pair(GRAY, "●")
        r >= 0.80 -> Pair(AMBER, "▼")
        else -> Pair(RED, "▼")
    }

    private fun evaluate(o: Offer, warn: String? = null) {
        val p = getSharedPreferences("p", MODE_PRIVATE)
        fun g(k: String, d: Double) = p.getString(k, null)?.toDoubleOrNull() ?: d
        val minMpm = g("mpm", 1.2); val minMph = g("mph", 22.0)
        val maxMi = g("maxmi", 0.0)
        val acc = g("acc", 0.0); val accT = g("acct", 0.0)
        val perMile = o.pay / o.miles
        val perHour = o.pay / (o.mins / 60.0)
        val rMph = ratio(perHour, minMph)
        val rMpm = ratio(perMile, minMpm)
        val rMi = if (maxMi > 0) maxMi / o.miles else 9.9
        val worst = minOf(rMph, minOf(rMpm, rMi))

        val (title, tColor) = when {
            worst >= 1.30 -> "GREAT" to BLUE
            worst >= 0.95 -> "TAKE IT" to GREEN
            worst >= 0.80 -> "BORDERLINE" to AMBER
            else -> "SKIP" to RED
        }
        val rows = ArrayList<Pair<String, String>>()
        val a = tier(rMph); rows.add(Pair("%s  \$%.2f per hour".format(a.second, perHour), a.first))
        val b = tier(rMpm); rows.add(Pair("%s  \$%.2f per mile".format(b.second, perMile), b.first))
        if (maxMi > 0) { val d = tier(rMi); rows.add(Pair("%s  %.1f mi".format(d.second, o.miles), d.first)) }

        val m = o.mins.toInt()
        val time = if (m >= 60) "%d hr %d min".format(m / 60, m % 60) else "%d min".format(m)
        val stopsText = if (o.stops == 1) "1 stop" else "%d stops".format(o.stops)
        val info = "\$%.2f  |  %.1f mi  |  %s  |  %s".format(o.pay, o.miles, time, stopsText)

        val low = if (acc > 0 && accT > 0 && acc < accT)
            "Acceptance %.0f%%, target %.0f%%".format(acc, accT) + (if (title == "BORDERLINE") ". Borderline and rating is low." else "")
        else null
        showCard(title, tColor, rows, info, listOfNotNull(o.note, warn, low).joinToString("\n").ifEmpty { null })
    }

    private fun tv(t: String, size: Float, color: String, top: Int = 0) = TextView(this).apply {
        text = t; textSize = size; setTextColor(Color.parseColor(color)); setPadding(0, dp(top), 0, 0)
    }

    private fun showCard(title: String, tColor: String, rows: List<Pair<String, String>>, info: String, note: String? = null) {
        rm(card)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(14))
            background = GradientDrawable().apply { cornerRadius = dp(14).toFloat(); setColor(Color.parseColor("#F01B1B21")) }
        }
        box.addView(tv(title, 22f, tColor))
        for ((txt, col) in rows) box.addView(tv(txt, 18f, col, 6))
        box.addView(tv(info, 13f, "#8C8C99", 10))
        if (note != null) box.addView(tv(note, 13f, AMBER, 4))
        val lp = params(dp(320), WindowManager.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { y = dp(90) }
        box.setOnClickListener { rm(box); card = null }
        card = box
        wm.addView(box, lp)
        handler.postDelayed({ if (card === box) { rm(box); card = null } }, 12000)
    }

    override fun onDestroy() {
        rm(bubble)
        rm(card)
        bubble = null; card = null
        log("service destroyed")
        try { unregisterReceiver(unlock) } catch (_: Exception) {}
        hideCross()
        releaseCapture()
        super.onDestroy()
    }
}
