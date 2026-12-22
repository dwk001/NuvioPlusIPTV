package com.nuvio.tv.livetv.mui

import androidx.compose.runtime.compositionLocalOf
import com.nuvio.tv.livetv.sports.SportsEvent
import com.nuvio.tv.livetv.sports.SportsSpreads

/** Sports settings > Point Spread: the lines by event id. Empty while it is off. */
internal val LocalSpreads = compositionLocalOf { emptyMap<String, SportsSpreads.Line>() }

/** [game]'s spread as the cards show it ("KC -3.5"). */
internal fun Map<String, SportsSpreads.Line>.of(game: SportsEvent): String? = this[game.id]?.let { SportsSpreads.label(game, it) }
