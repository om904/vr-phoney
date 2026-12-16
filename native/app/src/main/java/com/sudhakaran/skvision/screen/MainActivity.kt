package com.sudhakaran.skvision.screen

import android.app.Activity
import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.concurrent.Executors
import kotlin.math.hypot
import rikka.shizuku.Shizuku

/** SurfaceView that keeps a 16:9 shape inside whatever space it is given. */
class AspectSurfaceView(c: Context) : SurfaceView(c) {
    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val mw = MeasureSpec.getSize(widthSpec)
        val mh = MeasureSpec.getSize(heightSpec)
        var w = mw
        var h = mw * 9 / 16
        if (h > mh) { h = mh; w = mh * 16 / 9 }
        setMeasuredDimension(w, h)
    }
}

class MainActivity : Activity() {

    private val W = 1280
    private val H = 720
    private val DPI = 320

    private lateinit var surfaceView: AspectSurfaceView
    private lateinit var logView: TextView
    private lateinit var logScroll: ScrollView
    private lateinit var pkgInput: EditText

    private var surface: Surface? = null
    private var vd: VirtualDisplay? = null
    private var displayId = -1
    private val io = Executors.newSingleThreadExecutor()
    private var warnedNoShizuku = false

    private val permListener = Shizuku.OnRequestPermissionResultListener { _, result ->
        log(if (result == PackageManager.PERMISSION_GRANTED) "Shizuku permission granted" else "Shizuku permission denied")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        buildUi()
        try { Shizuku.addRequestPermissionResultListener(permListener) } catch (_: Throwable) {}
        log("1) Tap 'Create screen'.\n2) Tap 'Launch app'.\nClose Steam Link on your main screen first.")
    }

    override fun onDestroy() {
        try { Shizuku.removeRequestPermissionResultListener(permListener) } catch (_: Throwable) {}
        vd?.release(); vd = null
        super.onDestroy()
    }

    // ---------------------------------------------------------------- UI
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun btn(text: String, onClick: () -> Unit) = Button(this).apply {
        this.text = text
        isAllCaps = false
        setOnClickListener { onClick() }
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Color.BLACK)
        }

        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        panel.addView(TextView(this).apply {
            text = "SK Screen Test"; setTextColor(Color.WHITE); textSize = 16f
        })
        panel.addView(btn("1. Create screen") { createDisplay() })
        pkgInput = EditText(this).apply {
            setText("com.valvesoftware.steamlink")
            setTextColor(Color.WHITE); setHintTextColor(Color.GRAY)
            textSize = 12f; setSingleLine(true)
        }
        panel.addView(pkgInput)
        panel.addView(btn("2. Launch app") { launchApp() })
        panel.addView(btn("Shizuku permission") { askShizuku() })
        panel.addView(btn("Stop") { stopDisplay() })

        logView = TextView(this).apply { setTextColor(Color.LTGRAY); textSize = 11f }
        logScroll = ScrollView(this).apply { addView(logView) }
        panel.addView(logScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        root.addView(panel, LinearLayout.LayoutParams(dp(250), ViewGroup.LayoutParams.MATCH_PARENT))

        val holderFrame = FrameLayout(this)
        surfaceView = AspectSurfaceView(this)
        holderFrame.addView(surfaceView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER))
        root.addView(holderFrame, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        setContentView(root)

        surfaceView.holder.setFixedSize(W, H)
        surfaceView.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(h: SurfaceHolder) { surface = h.surface; vd?.surface = h.surface }
            override fun surfaceChanged(h: SurfaceHolder, f: Int, w: Int, hh: Int) {}
            override fun surfaceDestroyed(h: SurfaceHolder) { vd?.surface = null; surface = null }
        })

        var downX = 0f; var downY = 0f; var downT = 0L
        surfaceView.setOnTouchListener { v: View, e: MotionEvent ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = e.x; downY = e.y; downT = e.eventTime }
                MotionEvent.ACTION_UP -> {
                    if (displayId >= 0 && v.width > 0 && v.height > 0) {
                        val x1 = (downX / v.width * W).toInt().coerceIn(0, W - 1)
                        val y1 = (downY / v.height * H).toInt().coerceIn(0, H - 1)
                        val x2 = (e.x / v.width * W).toInt().coerceIn(0, W - 1)
                        val y2 = (e.y / v.height * H).toInt().coerceIn(0, H - 1)
                        val moved = hypot(e.x - downX, e.y - downY)
                        val ms = (e.eventTime - downT).coerceIn(80L, 800L)
                        val cmd = if (moved < 25f) "input touchscreen -d $displayId tap $x1 $y1"
                                  else "input touchscreen -d $displayId swipe $x1 $y1 $x2 $y2 $ms"
                        io.execute { shell(cmd) }
                    }
                }
            }
            true
        }
    }

    private fun log(msg: String) = runOnUiThread {
        logView.append(msg + "\n")
        logScroll.post { logScroll.fullScroll(View.FOCUS_DOWN) }
    }

    // ---------------------------------------------------------------- display
    private fun createDisplay() {
        if (vd != null) { log("Screen already exists (display $displayId)"); return }
        val s = surface ?: run { log("Surface not ready yet, try again"); return }
        try {
            val dm = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
            val flags = DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC or
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY
            val d = dm.createVirtualDisplay("SKVision", W, H, DPI, s, flags)
            vd = d
            displayId = d.display.displayId
            log("Screen created: display $displayId (${W}x$H)")
        } catch (t: Throwable) {
            log("Create failed: ${t.javaClass.simpleName}: ${t.message}")
        }
    }

    private fun stopDisplay() {
        vd?.release(); vd = null; displayId = -1
        log("Screen stopped")
    }

    private fun launchApp() {
        if (vd == null || displayId < 0) { log("Create the screen first"); return }
        val pkg = pkgInput.text.toString().trim()
        val intent = packageManager.getLaunchIntentForPackage(pkg)
        if (intent == null) { log("App not found: $pkg"); return }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
        try {
            val opts = ActivityOptions.makeBasic().setLaunchDisplayId(displayId)
            startActivity(intent, opts.toBundle())
            log("Launched $pkg on display $displayId")
            return
        } catch (t: Throwable) {
            log("Direct launch failed: ${t.javaClass.simpleName}: ${t.message}")
        }
        val comp = intent.component?.flattenToShortString() ?: run { log("No launch activity"); return }
        val cmd = "am start --user 0 --display $displayId -n $comp"
        if (!shizukuReady()) {
            log("Shizuku not ready. From your PC run:\nadb shell $cmd")
            return
        }
        io.execute { log("Shizuku: " + shell(cmd)) }
    }

    // ---------------------------------------------------------------- shizuku
    private fun shizukuReady(): Boolean = try {
        Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (_: Throwable) { false }

    private fun askShizuku() {
        try {
            if (!Shizuku.pingBinder()) { log("Shizuku is not running. Open Shizuku and tap Start."); return }
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) { log("Shizuku already allowed"); return }
            Shizuku.requestPermission(100)
        } catch (t: Throwable) { log("Shizuku error: ${t.message}") }
    }

    private fun shell(cmd: String): String {
        if (!shizukuReady()) {
            if (!warnedNoShizuku) { warnedNoShizuku = true; log("Touch needs Shizuku: tap 'Shizuku permission'") }
            return "no shizuku"
        }
        return try {
            val m = Shizuku::class.java.getDeclaredMethod(
                "newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java)
            m.isAccessible = true
            val p = m.invoke(null, arrayOf("sh", "-c", cmd), null, null) as Process
            val out = p.inputStream.bufferedReader().readText() + p.errorStream.bufferedReader().readText()
            p.waitFor()
            out.trim()
        } catch (t: Throwable) {
            "error: ${t.javaClass.simpleName}: ${t.message}"
        }
    }
}
