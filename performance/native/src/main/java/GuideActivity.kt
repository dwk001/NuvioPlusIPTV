package com.dwk001.performance_native

import android.app.Activity
import android.os.Bundle
import android.graphics.*
import android.view.*
import java.util.concurrent.Executors

/** Compressed, channel-major schedule. Times are minutes relative to the guide start. */
internal class Schedule(val channels:Int, val groups:Int, val days:Int, count:Int) {
    val offsets = IntArray(channels+1)
    val starts = IntArray(count)
    val ends = IntArray(count)
    val group = IntArray(channels) { (it.toLong()*groups/channels).toInt() }
    val minutes = days*1440
    init {
        // Pack data into consecutive 30-minute programmes on covered channels, with
        // interspersed channels that have no EPG. No account data or real listings.
        val slots=days*48
        val covered=(count+slots-1)/slots
        require(covered<=channels)
        var n=0
        for (row in 0 until channels) {
            offsets[row]=n
            if ((row.toLong()*covered)%channels < covered) {
                for (slot in 0 until minOf(slots,count-n)) {
                    starts[n]=slot*30
                    ends[n]=starts[n]+30
                    n++
                }
            }
        }
        offsets[channels]=n
        check(n==count)
    }
    fun first(row:Int, minute:Int):Int {
        var low=offsets[row]
        var high=offsets[row+1]
        while(low<high) {
            val middle=(low+high) ushr 1
            if (ends[middle]<=minute) low=middle+1 else high=middle
        }
        return low
    }
}

class GuideActivity : Activity() {
    private val worker=Executors.newSingleThreadExecutor()
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val channels=intent.getIntExtra("channels",10000)
        val groups=intent.getIntExtra("groups",100)
        val days=intent.getIntExtra("days",7)
        val count=intent.getIntExtra("programmes",250000)
        if (channels !in 1..100000 || groups !in 1..channels || days !in 1..31 ||
            count.toLong() !in 1L..minOf(2000000L,channels.toLong()*48*days)) { finish(); return }
        worker.execute {
            val start=System.nanoTime()
            val schedule=Schedule(channels,groups,days,count)
            val ms=(System.nanoTime()-start)/1000000
            runOnUiThread {
                if (!isDestroyed && !isFinishing) {
                    setContentView(Grid(this,schedule))
                    android.util.Log.i("Lab","GRID ready $ms")
                }
            }
        }
    }
    override fun onDestroy() { worker.shutdownNow(); super.onDestroy() }
}

private class Grid(activity:Activity,val schedule:Schedule):View(activity) {
    private var row=0
    private var minute=0
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface=Typeface.create("sans-serif-medium",0) }
    private val text=0xfff2f6ff.toInt()
    private val mint=0xff66e8cb.toInt()
    private val ink=0xff09111e.toInt()
    init { isFocusable=true; isFocusableInTouchMode=true; requestFocus() }
    override fun onKeyDown(code:Int,event:KeyEvent):Boolean {
        when(code) {
            KeyEvent.KEYCODE_DPAD_DOWN -> row++
            KeyEvent.KEYCODE_DPAD_UP -> row--
            KeyEvent.KEYCODE_DPAD_RIGHT -> minute+=30
            KeyEvent.KEYCODE_DPAD_LEFT -> minute-=30
            KeyEvent.KEYCODE_PAGE_DOWN -> row+=10
            KeyEvent.KEYCODE_PAGE_UP -> row-=10
            KeyEvent.KEYCODE_MOVE_END -> row=schedule.channels-1
            KeyEvent.KEYCODE_MOVE_HOME -> row=0
            else -> return super.onKeyDown(code,event)
        }
        row=row.coerceIn(0,schedule.channels-1)
        minute=minute.coerceIn(0,schedule.minutes-30)
        android.util.Log.i("Lab","GRID key ${event.eventTime} $row $minute")
        invalidate()
        return true
    }
    private fun label(c:Canvas,s:String,x:Float,y:Float,size:Float,color:Int=text) {
        paint.color=color; paint.textSize=size; c.drawText(s,x,y,paint)
    }
    private fun clock(m:Int)="${(m/60)%24}:"+if(m%60==0)"00" else "30"
    override fun onDraw(c:Canvas) {
        c.drawColor(ink)
        val scale=minOf(width/960f,height/540f)
        c.scale(scale,scale)
        val top=(row-4).coerceIn(0,maxOf(0,schedule.channels-10))
        val first=(minute-60).coerceIn(0,maxOf(0,schedule.minutes-150))
        label(c,"NUVIO   /   GUIDE LAB",25f,34f,16f,mint)
        label(c,"Day ${minute/1440+1}    •    ${clock(minute)}    /    Group ${schedule.group[row]+1}",25f,67f,22f)
        label(c,"${schedule.channels} channels     ${schedule.starts.size} listings",600f,35f,14f)
        for (j in 0..4) label(c,clock(first+j*30),200f+j*148,96f,13f)
        for (r in top until minOf(schedule.channels,top+10)) {
            val y=107f+41*(r-top)
            val selected=r==row
            label(c,"Channel ${r+1}",25f,y+24,14f,if(selected) mint else text)
            paint.color=if(selected) 0xff214753.toInt() else 0xff132234.toInt()
            c.drawRect(190f,y,928f,y+38,paint)
            var i=schedule.first(r,first)
            val end=schedule.offsets[r+1]
            if (i==end) label(c,"No listing",201f,y+24,13f,0xffa1b3c9.toInt())
            while(i<end && schedule.starts[i]<first+150) {
                val x=190f+(schedule.starts[i]-first)*148f/30
                val active=selected && minute in schedule.starts[i] until schedule.ends[i]
                paint.color=if(active) mint else 0xff233d58.toInt()
                c.drawRect(x,y,x+146,y+38,paint)
                label(c,"Programme ${i+1}",x+8,y+24,12f,if(active) ink else text)
                i++
            }
            if (selected) {
                paint.style=Paint.Style.STROKE;paint.color=mint;paint.strokeWidth=2f
                val x=190f+(minute-first)*148f/30
                c.drawRect(x+1,y+1,x+145,y+37,paint)
                paint.style=Paint.Style.FILL
            }
        }
    }
}
