package com.nuvio.tv

import android.app.Activity
import android.os.*
import android.view.*
import android.widget.TextView
import androidx.compose.runtime.mutableStateOf
import coil3.imageLoader
import kotlinx.coroutines.flow.first

internal class BurstDetector {
    private var last = -1L
    private var axis = 0
    fun press(horizontal: Boolean, time: Long, repeat: Int): Boolean {
        val current = if (horizontal) 1 else 2
        val burst = repeat > 0 || (current == axis && time-last in 0..145)
        last = time
        axis = current
        return burst
    }
}

// Main-thread only. Never consumes directional input or changes player settings.
internal object CanvasMotion {
    // Only optional work waits. Cached content, focus and playback stay available.
    var constrained = false
        private set

    fun configure(lowRam: Boolean) {
        constrained = lowRam
    }

    private val keys = BurstDetector()
    private val main by lazy { Handler(Looper.getMainLooper()) }
    val rapid = mutableStateOf(false)
    val showMeter = mutableStateOf(false)
    private val end = Runnable { rapid.value = false }
    fun observe(event: KeyEvent) {
        if (event.action != KeyEvent.ACTION_DOWN) return
        val horizontal = when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> true
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> false
            else -> return
        }
        if (keys.press(horizontal,event.eventTime,event.repeatCount) || rapid.value) {
            rapid.value = true
            main.removeCallbacks(end)
            main.postDelayed(end, if (constrained) 300L else 200L)
        }
    }
    suspend fun awaitIdle() {
        if (rapid.value) {
            androidx.compose.runtime.snapshotFlow { rapid.value }.first { !it }
        }
    }
    private var meter: Meter? = null
    fun toggle(activity: Activity) {
        if (meter != null) detach() else {
            meter = Meter(activity)
            showMeter.value = true
        }
    }
    fun detach() {
        meter?.close()
        meter = null
        showMeter.value = false
    }

    private class Meter(val activity:Activity) {
        val mainHandler = Handler(Looper.getMainLooper())
        val view = TextView(activity).apply {
            setTextColor(0xff83ffe1.toInt())
            setBackgroundColor(0xde0b1322.toInt())
            setPadding(16,6,16,6)
            textSize = 12f
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val parent = activity.window.decorView as ViewGroup
        var frames=0
        var slow=0
        var total=0L
        var since=SystemClock.elapsedRealtime()
        val budget=1e9/(parent.display?.refreshRate ?: 60f).coerceAtLeast(1f)
        val listener=Window.OnFrameMetricsAvailableListener { _,metrics,_ ->
            val ns=metrics.getMetric(FrameMetrics.TOTAL_DURATION)
            if(ns>0) { frames++; total+=ns; if(ns>budget) slow++ }
        }
        val tick=object:Runnable {
            override fun run() {
                val now=SystemClock.elapsedRealtime()
                val fps=frames*1000L/(now-since).coerceAtLeast(1)
                val ms=total/frames.coerceAtLeast(1)/1000000
                val heap=Runtime.getRuntime().let { (it.totalMemory()-it.freeMemory()) shr 20 }
                val cache=activity.applicationContext.imageLoader.memoryCache
                val mode=if(rapid.value) "FAST" else "NORMAL"
                view.text="Canvas V2  $mode   $fps fps   $ms ms avg   $slow slow/$frames   heap $heap MiB   images ${(cache?.size ?: 0L) shr 20}/${(cache?.maxSize ?: 0L) shr 20} MiB"
                frames=0; slow=0; total=0L; since=now
                mainHandler.postDelayed(this,1000)
            }
        }
        init {
            parent.addView(view,android.widget.FrameLayout.LayoutParams(-2,-2,Gravity.TOP or Gravity.END))
            activity.window.addOnFrameMetricsAvailableListener(listener,mainHandler)
            mainHandler.post(tick)
        }
        fun close(){
            mainHandler.removeCallbacks(tick)
            activity.window.removeOnFrameMetricsAvailableListener(listener)
            parent.removeView(view)
        }
    }
}
