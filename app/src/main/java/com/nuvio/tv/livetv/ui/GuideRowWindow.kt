package com.nuvio.tv.livetv.ui

/** Blocks are four rows wide. Layout can still refer to the old group for one frame. */
internal fun guideRowWindow(count: Int, cursorBlock: Int, layout: Pair<Int, Int>?): IntRange {
    if (count <= 0) return 0 until 0
    val lastBlock = (count - 1) / 4
    val cursor = cursorBlock.coerceIn(0, lastBlock)
    if (layout == null || cursor !in (layout.first - 1)..(layout.second + 1)) {
        return cursor * 4 until minOf(count, cursor * 4 + 12)
    }
    val first = minOf(cursor, layout.first).coerceAtLeast(0)
    val last = maxOf(cursor, layout.second).coerceAtMost(lastBlock)
    return first * 4 until minOf(count, (last + 1) * 4)
}
