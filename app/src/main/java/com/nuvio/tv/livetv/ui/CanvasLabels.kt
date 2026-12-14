package com.nuvio.tv.livetv.ui

import android.graphics.Paint
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import kotlin.math.ceil

// Restricted to plain left-to-right labels. Complex scripts, marquee, multiline,
// alignment and text over video retain the normal Material renderer.
@Composable
internal fun canvasPaint(size: TextUnit, weight: FontWeight): TextPaint {
    val density = LocalDensity.current
    val style = LocalTextStyle.current
    val typeface = LocalFontFamilyResolver.current.resolve(style.fontFamily, weight).value as Typeface
    val pixels = with(density) { size.toPx() }
    return remember(pixels, typeface) {
        TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            this.typeface = typeface
            textSize = pixels
        }
    }
}

@Composable
internal fun CanvasLabel(
    value: String, modifier: Modifier, color: Color, fontSize: TextUnit, weight: FontWeight
) {
    val paint = canvasPaint(fontSize, weight)
    val style = LocalTextStyle.current
    val density = LocalDensity.current
    val width = remember(value, paint) { ceil(paint.measureText(value)) }
    val height = with(density) {
        val line = if (style.lineHeight.isSp) style.lineHeight.toPx() else 0f
        ceil(maxOf(line, paint.descent() - paint.ascent()))
    }
    Spacer(modifier.semantics { text = AnnotatedString(value) }
        .size(with(density) { width.toDp() }, with(density) { height.toDp() })
        .drawWithCache {
            val display = TextUtils.ellipsize(value, paint, size.width, TextUtils.TruncateAt.END).toString()
            val baseline = (size.height - paint.ascent() - paint.descent()) / 2f
            onDrawBehind {
                paint.color = color.toArgb()
                drawContext.canvas.nativeCanvas.drawText(display, 0f, baseline, paint)
            }
        })
}
