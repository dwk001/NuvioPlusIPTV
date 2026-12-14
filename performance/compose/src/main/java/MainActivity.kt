package com.dwk001.performance_compose

import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    private val columns = IntArray(24)
    private var selection by mutableIntStateOf(0)

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action != KeyEvent.ACTION_DOWN) return super.dispatchKeyEvent(event)
        var row = selection / 40
        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> row = maxOf(0, row - 1)
            KeyEvent.KEYCODE_DPAD_DOWN -> row = minOf(23, row + 1)
            KeyEvent.KEYCODE_DPAD_LEFT -> columns[row] = maxOf(0, columns[row] - 1)
            KeyEvent.KEYCODE_DPAD_RIGHT -> columns[row] = minOf(39, columns[row] + 1)
            else -> return super.dispatchKeyEvent(event)
        }
        selection = row * 40 + columns[row]
        return true
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            BoxWithConstraints(Modifier.fillMaxSize().background(Color(0xff09111e))) {
                val scale = minOf(constraints.maxWidth / 960f, constraints.maxHeight / 540f)
                CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides Density(scale)) {
                    val id = selection
                    val row = id / 40
                    var hero by remember { mutableIntStateOf(0) }
                    LaunchedEffect(id) {
                        android.util.Log.i("Lab", "LAB $id")
                        delay(150)
                        hero = id
                    }
                    Art(hero, Modifier.offset(510.dp).size(450.dp,180.dp), true)
                    Label("NUVIO    /    DISCOVER", 15, 35, 34)
                    Label("Horizon  ${hero + 1}", 36, 35, 78)
                    for (r in row until minOf(row + 3,24)) {
                        val y = 184 + 122 * (r - row)
                        Label(if (r == 0) "Continue Watching" else "Collection  $r",14,35,y)
                        for (j in 0..5) {
                            val item = r * 40 + (columns[r]-2).coerceIn(0,34) + j
                            key(item) { Card(item, item == id, 35 + 150*j, y+24) }
                        }
                    }
                }
            }
        }
    }
}

@Composable private fun Card(id: Int, active: Boolean, x: Int, y: Int) {
    val zoom by animateFloatAsState(if (active) 1.06f else 1f, tween(120, easing = LinearEasing))
    Box(Modifier.offset(x.dp,y.dp).size(140.dp,80.dp)
        .graphicsLayer { scaleX = zoom; scaleY = zoom }
        .border(3.dp, if (active) Color(0xff64ebd7) else Color.Transparent)) {
        Art(id, Modifier.fillMaxSize())
        Label((id+1).toString(),13,9,55)
    }
}

@Composable private fun Label(text:String, size:Int, x:Int, y:Int) {
    BasicText(text, Modifier.offset(x.dp,y.dp), style=TextStyle(
        color=Color(0xfff5f7ff), fontSize=size.sp, fontWeight=FontWeight.SemiBold))
}

private val bitmaps = LruCache<Int, ImageBitmap>(96)
private val decoder = Dispatchers.IO.limitedParallelism(2)

@Composable private fun Art(id: Int, modifier: Modifier, large: Boolean = false) {
    val assets = LocalContext.current.assets
    val index = id % 96
    val key = index + if (large) 96 else 0
    key(key) {
        var bitmap by remember { mutableStateOf(bitmaps.get(key)) }
        if (bitmap == null) {
            LaunchedEffect(key) {
                bitmap = withContext(decoder) {
                    val options = BitmapFactory.Options().apply { inSampleSize = if (large) 1 else 2 }
                    assets.open("$index.jpg").use {
                        BitmapFactory.decodeStream(it, null, options)!!.asImageBitmap()
                    }.also { bitmaps.put(key,it) }
                }
            }
        }
        bitmap?.let { Image(it,null,modifier,contentScale = ContentScale.Crop) }
    }
}
