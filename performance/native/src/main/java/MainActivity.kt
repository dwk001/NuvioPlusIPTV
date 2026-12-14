package com.dwk001.performance_native

import android.app.Activity
import android.graphics.*
import android.os.Bundle
import android.os.SystemClock
import android.view.*
import android.util.LruCache
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private lateinit var home: ShelfView
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        home = ShelfView(this)
        setContentView(home)
    }
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && home.move(event.keyCode)) return true
        return super.dispatchKeyEvent(event)
    }
}

private class ShelfView(activity: Activity) : View(activity) {
    private val columns = IntArray(24)
    private var row = 0
    private val selected get() = row*40 + columns[row]
    private var hero = 0
    private var previous = -1
    private var changed = 0L
    private val settled = Runnable { hero = selected; invalidate() }
    private val pool = Executors.newFixedThreadPool(2)
    private val cache = LruCache<Int, Bitmap>(96)
    private val loading = mutableSetOf<Int>()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val rect = RectF()
    private val src = Rect()

    fun move(code: Int): Boolean {
        val old = selected
        when(code) {
            KeyEvent.KEYCODE_DPAD_RIGHT -> columns[row] = minOf(39, columns[row]+1)
            KeyEvent.KEYCODE_DPAD_LEFT -> columns[row] = maxOf(0, columns[row]-1)
            KeyEvent.KEYCODE_DPAD_UP -> row = maxOf(0,row-1)
            KeyEvent.KEYCODE_DPAD_DOWN -> row = minOf(23,row+1)
            else -> return false
        }
        previous = old
        changed = SystemClock.uptimeMillis()
        removeCallbacks(settled)
        postDelayed(settled,150)
        invalidate()
        android.util.Log.i("Lab","LAB $selected")
        return true
    }

    private fun art(c: Canvas, id: Int, large: Boolean = false) {
        val index = id % 96
        val key = index + if (large) 96 else 0
        val image = cache.get(key)
        if (image == null) {
            if (loading.add(key)) pool.execute {
                val decoded = context.assets.open("$index.jpg").use {
                    BitmapFactory.decodeStream(it,null,if(large) null else BitmapFactory.Options().apply { inSampleSize = 2 })
                }
                post {
                    loading.remove(key)
                    if (decoded != null) cache.put(key,decoded)
                    invalidate()
                }
            }
            paint.color = 0xff1a2b40.toInt()
            c.drawRect(rect,paint)
        } else {
            val inset = if (large) 52 else 0
            src.set(0,inset,image.width,image.height-inset)
            c.drawBitmap(image,src,rect,paint)
        }
    }

    private fun label(c:Canvas, s:String, x:Float, y:Float, size:Float) {
        paint.color = 0xfff5f7ff.toInt()
        paint.textSize = size
        c.drawText(s,x,y+size,paint)
    }

    override fun onDraw(c: Canvas) {
        c.drawColor(0xff09111e.toInt())
        val scale = minOf(width/960f,height/540f)
        c.scale(scale,scale)
        rect.set(510f,0f,960f,180f)
        art(c,hero,true)
        label(c,"NUVIO    /    DISCOVER",35f,34f,15f)
        label(c,"Horizon  ${hero+1}",35f,78f,36f)
        val progress = ((SystemClock.uptimeMillis()-changed)/120f).coerceIn(0f,1f)
        for (r in row until minOf(row+3,24)) {
            val top = 208f+122*(r-row)
            label(c,if (r==0) "Continue Watching" else "Collection  $r",35f,top-24,14f)
            for (j in 0..5) {
                val id = r*40+(columns[r]-2).coerceIn(0,34)+j
                val left = 35f+150*j
                val zoom = when(id) {
                    selected -> 1f+.06f*progress
                    previous -> 1f+.06f*(1-progress)
                    else -> 1f
                }
                c.save()
                c.scale(zoom,zoom,left+70,top+40)
                rect.set(left,top,left+140,top+80)
                art(c,id)
                if (id==selected) {
                    paint.color = 0xff64ebd7.toInt()
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = 3f
                    rect.inset(1.5f,1.5f)
                    c.drawRect(rect,paint)
                    paint.style = Paint.Style.FILL
                }
                label(c,(id+1).toString(),left+9,top+55,13f)
                c.restore()
            }
        }
        if (progress<1) postInvalidateOnAnimation()
    }
    override fun onDetachedFromWindow() {
        removeCallbacks(settled)
        pool.shutdownNow()
        super.onDetachedFromWindow()
    }
}
