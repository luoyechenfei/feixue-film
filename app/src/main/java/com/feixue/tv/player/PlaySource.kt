package com.feixue.tv.player

data class PlaySource(
    val name: String,
    val episodes: List<Episode>,
    val sourceNumber: Int = 0,
)

data class Episode(
    val name: String,
    val url: String,
    val episodeNumber: Int = 0,
)
