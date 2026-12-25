package com.javit.companion.core.web

/** Structured floating holographic HUD card emitted by WebTools / SmartHome onto BK Home. */
data class LiveHudCard(
    val kind: String, // WEATHER, OIL, MARKET, NEWS
    val tag: String,
    val title: String,
    val subtitle: String,
    val rows: List<Pair<String, String>> = emptyList(),
    val tsMs: Long = System.currentTimeMillis()
)
