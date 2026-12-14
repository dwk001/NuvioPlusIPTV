package com.nuvio.tv

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.text.TextPaint
import android.text.TextUtils
import android.view.KeyEvent
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.nativeCanvas
import com.nuvio.tv.livetv.model.EpgProgram

internal fun advanceCursor(index:Int, step:Int, count:Int, wrap:Boolean):Int {
    if (count <= 0) return -1
    val next = index + step
    return if (wrap) (next + count) % count else next.coerceIn(0,count-1)
}

// Rows with a visible-card overlay can draw immediately. Other lists wait for a burst.
// Only the draw phase reads position. Commit once on release or missing key-up.
internal class CanvasViewport(private val row: androidx.compose.foundation.lazy.LazyListState? = null, private val immediate: Boolean = row != null) {
    private val position = mutableIntStateOf(-1)
    private val handler = Handler(Looper.getMainLooper())
    private var land: ((Int)->Unit)? = null
    private var lastTap = -1L
    private var tapping = false
    private var selecting = false
    private val prefetch = row?.let { LandingPrefetch.of(it) }
    private val release = Runnable { prefetch?.clear() }
    private val prepare = Runnable {
        if (row != null && position.intValue >= 0) prefetch?.prepare(row, position.intValue)
    }
    private fun reschedule() {
        if (prefetch == null) return
        handler.removeCallbacks(prepare)
        handler.removeCallbacks(release)
        prefetch.clear()
        handler.postDelayed(prepare, 108)
    }
    private val timeout = Runnable { finish() }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val bounds = RectF()
    private val source = Rect()
    private val mint = 0xff64ebd7.toInt()
    private val ink = 0xff0b1421.toInt()
    private val white = 0xfff5f8ff.toInt()

    fun cancel() {
        reset()
        handler.removeCallbacks(release)
        prefetch?.clear()
    }
    private fun reset() {
        handler.removeCallbacks(prepare)
        handler.removeCallbacks(timeout)
        tapping = false
        selecting = false
        lastTap = -1L
        land=null
        position.intValue = -1
    }
    private fun finish() {
        val index=position.intValue
        val action=land
        reset()
        if (index >= 0) {
            if (prefetch != null) handler.postDelayed(release, 300)
            action?.invoke(index)
        }
    }
    // The cursor belongs to a particular row. A tap elsewhere can never start a burst here.
    // Do not restart layout for each UP. Resolve OK against the visible cursor, even
    // when Compose still has the original card focused.
    fun navigate(event: KeyEvent, step: Int, start: Int, count: Int, wrap: Boolean,
                 enabled: Boolean, accept: (Int) -> Boolean, activate: (Int) -> Unit,
                 commit: (Int) -> Unit): Boolean {
        val current = position.intValue
        if (!enabled || count <= 0 || current >= count || event.isCanceled) {
            cancel()
            return false
        }
        val ok = event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
            event.keyCode == KeyEvent.KEYCODE_ENTER || event.keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER
        if (ok && current >= 0) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                selecting = true
                handler.removeCallbacks(timeout)
                handler.postDelayed(timeout, 1500)
            } else if (event.action == KeyEvent.ACTION_UP && selecting) {
                finish()
                if (accept(current)) activate(current)
            }
            return true
        }
        if (step == 0) {
            lastTap = -1L
            return handle(event, step, start, count, wrap, enabled, accept, commit)
        }
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            val close = lastTap >= 0 && event.eventTime - lastTap in 0..145
            lastTap = event.eventTime
            if (!immediate && !close && current < 0) return false
            if (start !in 0 until count && current < 0) return false
            val origin = if (current >= 0) current else start
            val target = advanceCursor(origin, step, count, wrap)
            if (!accept(target) || (current < 0 && target == origin)) {
                if (current >= 0) finish()
                return current >= 0
            }
            tapping = true
            selecting = false
            land = commit
            position.intValue = target
            handler.removeCallbacks(timeout)
            reschedule()
            handler.postDelayed(timeout, if (prefetch != null) 182 else 150)
            return true
        }
        if (event.action == KeyEvent.ACTION_UP && tapping && current >= 0) return true
        if (event.repeatCount > 0) tapping = false
        return handle(event, step, start, count, wrap, enabled, accept, commit)
    }

    fun handle(event:KeyEvent, step:Int, start:Int, count:Int, wrap:Boolean,
               enabled:Boolean, accept:(Int)->Boolean, commit:(Int)->Unit):Boolean {
        val current=position.intValue
        if (!enabled || count==0) { if(current>=0) cancel(); return false }
        if (step==0 || event.action==KeyEvent.ACTION_UP || event.repeatCount==0) {
            if(current<0) return false
            finish()
            // A simultaneous select must never open the previous item.
            return step!=0 && event.action==KeyEvent.ACTION_UP ||
                event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || event.keyCode == KeyEvent.KEYCODE_ENTER
        }
        if(event.action!=KeyEvent.ACTION_DOWN) return false
        val target=advanceCursor(if(current<0) start else current,step,count,wrap)
        if(!accept(target)) { if(current>=0) finish(); return current>=0 }
        land=commit
        position.intValue=target
        handler.removeCallbacks(timeout)
        reschedule()
        handler.postDelayed(timeout,260)
        return true
    }

    // Use the existing display lists while the destination is completely visible.
    // Offset zero in LazyRow is after its leading content padding.
    fun rowLayer(state: androidx.compose.foundation.lazy.LazyListState,
                 block:CanvasViewport.(Canvas,Float,Float,Int)->Unit):Modifier =
        Modifier.drawWithContent {
            val index = position.intValue
            if (index < 0) {
                drawContent()
                return@drawWithContent
            }
            val info = state.layoutInfo
            val item = info.visibleItemsInfo.firstOrNull { it.index == index }
            val x = (item?.offset ?: 0) - info.viewportStartOffset
            val right = x + (item?.size ?: 0)
            val c = drawContext.canvas.nativeCanvas
            val w = size.width
            val h = size.height
            if (item != null && x >= 0 && right <= w && right > x) {
                drawContent()
                paint.color = 0x88000000.toInt()
                c.drawRect(0f, 0f, x.toFloat(), h, paint)
                c.drawRect(right.toFloat(), 0f, w, h, paint)
                paint.color = mint
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 3f * density
                val inset = paint.strokeWidth / 2
                c.drawRoundRect(x + inset, inset, right - inset, h - inset,
                    10f * density, 10f * density, paint)
                paint.style = Paint.Style.FILL
            } else {
                val saved = c.save()
                try {
                    c.clipRect(0f, 0f, w, h)
                    c.drawColor(ink)
                    block(c, w, h, index)
                } finally { c.restoreToCount(saved) }
            }
        }

    fun layer(block:CanvasViewport.(Canvas,Float,Float,Int)->Unit):Modifier = Modifier.drawWithContent {
        val index=position.intValue
        if(index<0) drawContent() else {
            val canvas=drawContext.canvas.nativeCanvas
            val saved=canvas.save()
            try {
                canvas.clipRect(0f,0f,size.width,size.height)
                canvas.drawColor(ink)
                block(canvas,size.width,size.height,index)
            } finally { canvas.restoreToCount(saved) }
        }
    }

    private fun label(c:Canvas,s:String,x:Float,mid:Float,w:Float,px:Float,color:Int) {
        if(w<px || s.isBlank()) return
        text.textSize=px
        text.color=color
        val short=TextUtils.ellipsize(s,text,w,TextUtils.TruncateAt.END)
        c.drawText(short,0,short.length,x,mid-(text.ascent()+text.descent())/2,text)
    }

    fun shelf(c:Canvas,w:Float,h:Float,selected:Int,count:Int,pad:Float,pitch:Float,
              title:(Int)->String, image:(Int)->Bitmap?) {
        val first = if (w - pad >= pitch * 2) maxOf(0, selected - 1) else selected
        var x=pad
        var i=first
        while(x<w && i<count) {
            val active=i==selected
            val width=pitch*.94f
            bounds.set(x,h*.045f,x+width,h*.95f)
            paint.color=0xff233448.toInt()
            c.drawRoundRect(bounds,8f,8f,paint)
            val b=image(i)
            if(b!=null && !b.isRecycled) {
                val scale=maxOf(bounds.width()/b.width,bounds.height()/b.height)
                val dx=((b.width-bounds.width()/scale)/2).toInt()
                val dy=((b.height-bounds.height()/scale)/2).toInt()
                source.set(dx,dy,b.width-dx,b.height-dy)
                c.drawBitmap(b,source,bounds,paint)
            }
            paint.color=if(active) mint else 0xe5091422.toInt()
            val bar=minOf(width*.24f,h*.32f)
            c.drawRect(x,bounds.bottom-bar,x+width,bounds.bottom,paint)
            label(c,title(i),x+width*.05f,bounds.bottom-bar/2,width*.9f,bar*.45f,if(active) ink else white)
            if(active) {
                paint.style=Paint.Style.STROKE
                paint.strokeWidth=4f
                c.drawRoundRect(bounds,8f,8f,paint)
                paint.style=Paint.Style.FILL
            }
            x+=pitch
            i++
        }
    }

    fun games(c: Canvas, w: Float, h: Float, selected: Int, count: Int,
              pitch: Float, title: (Int) -> String, detail: (Int) -> String) {
        if (h <= 0f || w <= 0f || pitch <= 0f) return
        val step = minOf(w, pitch)
        val first = if (w >= step * 2) maxOf(0, selected - 1) else selected
        var x = 0f
        var index = first
        while (x < w && index < count) {
            val active = index == selected
            paint.color = if (active) mint else 0xff1d3046.toInt()
            c.drawRoundRect(x + 3, h * .06f, x + step - 3, h * .94f, 10f, 10f, paint)
            val color = if (active) ink else white
            label(c, title(index), x + step * .05f, h * .38f, step * .9f, h * .14f, color)
            label(c, detail(index), x + step * .05f, h * .67f, step * .9f, h * .115f, color)
            index++
            x += step
        }
    }

    fun rail(c:Canvas,w:Float,h:Float,selected:Int,count:Int,title:(Int)->String,detail:(Int)->String) {
        val pitch = h/5f
        val first=(selected-2).coerceIn(0,maxOf(0,count-5))
        for(i in first until minOf(first+5,count)) {
            val active=i==selected
            val y=(i-first)*pitch
            paint.color=if(active) mint else 0xff1d3046.toInt()
            c.drawRoundRect(w*.05f,y+3,w*.95f,y+pitch-3,9f,9f,paint)
            val color=if(active) ink else white
            label(c,title(i),w*.07f,y+pitch/2,w*.35f,minOf(pitch*.39f,w*.024f),color)
            label(c,detail(i),w*.46f,y+pitch/2,w*.46f,minOf(pitch*.32f,w*.019f),color)
        }
    }

    fun guide(c:Canvas,w:Float,h:Float,selected:Int,count:Int,pitch:Float,col:Float,
              start:Long,duration:Long,focus:Long,name:(Int)->String,shows:(Int)->List<EpgProgram>) {
        if(pitch<=0 || duration<=0 || col>=w) return
        val rows=(h/pitch).toInt().coerceAtLeast(1)
        val first=(selected-rows/2).coerceIn(0,maxOf(0,count-rows))
        val scale=(w-col)/duration
        for(i in first until minOf(count,first+rows)) {
            val y=(i-first)*pitch
            val active=i==selected
            paint.color=if(active) mint else 0xff253346.toInt()
            c.drawRect(0f,y,col-3,y+pitch-4,paint)
            label(c,name(i),10f,y+pitch*.47f,col-20,pitch*.34f,if(active) ink else white)
            val events=shows(i)
            var drawn=false
            for(p in events) {
                if(p.startMs>=start+duration) break
                if(p.stopMs<=start) continue
                val left=col+maxOf(0L,p.startMs-start)*scale
                val right=col+minOf(duration,p.stopMs-start)*scale
                if(right-left<4) continue
                val hit=active && focus>=p.startMs && focus<p.stopMs
                paint.color=if(hit) mint else if(active) 0xff31605f.toInt() else 0xff182a3c.toInt()
                c.drawRect(left,y,right-3,y+pitch-4,paint)
                label(c,p.title,left+8,y+pitch*.47f,right-left-18,pitch*.33f,if(hit) ink else white)
                drawn=true
            }
            if(!drawn) label(c,name(i),col+10,y+pitch*.47f,w-col-20,pitch*.31f,white)
        }
    }
}
