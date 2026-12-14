package com.nuvio.tv.ui.components

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.structuralEqualityPolicy

// focusRestorer evaluates its fallback during composition. Reading layoutInfo
// there creates a measure -> recompose -> measure cycle, even on a static TV.
// Focus depends on which items are visible, never their per-frame offsets.
@Composable
internal fun rememberVisibleFocusIndices(state: LazyListState): State<List<Int>> =
    remember(state) {
        derivedStateOf(structuralEqualityPolicy()) {
            state.layoutInfo.visibleItemsInfo.map { it.index }
        }
    }
