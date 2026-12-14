@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
package com.nuvio.tv

import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListPrefetchScope
import androidx.compose.foundation.lazy.LazyListPrefetchStrategy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.layout.LazyLayoutPrefetchState
import java.lang.ref.WeakReference
import java.util.WeakHashMap

// The state owns its strategy, and can outlive the row composition. Keep neither
// alive via the lookup used by the drawing cursor. Access only on the UI thread.
internal class LandingPrefetch private constructor(
    private val normal: LazyListPrefetchStrategy
) : LazyListPrefetchStrategy by normal {
    private var scheduler: LazyListPrefetchScope? = null
    private val pending = ArrayList<LazyLayoutPrefetchState.PrefetchHandle>(6)

    override fun LazyListPrefetchScope.onVisibleItemsUpdated(layoutInfo: LazyListLayoutInfo) {
        scheduler = this
        with(normal) { onVisibleItemsUpdated(layoutInfo) }
    }

    fun clear() {
        pending.forEach { it.cancel() }
        pending.clear()
    }

    fun prepare(state: LazyListState, target: Int) {
        clear()
        val scope = scheduler ?: return
        val info = state.layoutInfo
        val visible = info.visibleItemsInfo
        if (visible.isEmpty() || target !in 0 until info.totalItemsCount ||
            visible.any { it.index == target }) return
        val width = info.viewportSize.width - info.beforeContentPadding
        val pitch = visible.first().size + info.mainAxisItemSpacing
        for (i in landingRange(target, info.totalItemsCount, width, pitch, CanvasMotion.constrained)) {
            if (visible.none { it.index == i }) pending.add(scope.schedulePrefetch(i))
        }
    }

    companion object {
        private val rows = WeakHashMap<LazyListState, WeakReference<LandingPrefetch>>()
        fun of(state: LazyListState) = rows[state]?.get()
        fun row(start: Int, nested: Int = 2): LazyListState {
            val strategy = LandingPrefetch(LazyListPrefetchStrategy(nestedPrefetchItemCount = nested))
            return LazyListState(firstVisibleItemIndex = start, prefetchStrategy = strategy).also {
                rows[it] = WeakReference(strategy)
            }
        }
    }
}

internal fun landingRange(target: Int, count: Int, width: Int, pitch: Int, lowRam: Boolean): IntRange {
    if (pitch <= 0 || width <= 0 || target !in 0 until count) return IntRange.EMPTY
    val slots = (1 + (width - 1) / pitch).coerceAtMost(if (lowRam) 2 else 6)
    return target until target + minOf(slots, count - target)
}
