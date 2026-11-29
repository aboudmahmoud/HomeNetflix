package app.nexus.mobile.ui

/** "1:02:05" / "4:09". */
fun formatTime(ms: Long): String {
    val total = (ms.coerceAtLeast(0) / 1000)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "$h:${m.pad()}:${s.pad()}" else "$m:${s.pad()}"
}

/** "S01E03", or null when either number is unknown. */
fun episodeCode(season: Int?, episode: Int?): String? =
    if (season == null || episode == null) null else "S${season.pad()}E${episode.pad()}"

private fun Number.pad(): String = toString().padStart(2, '0')

fun join(vararg parts: String?): String = parts.filterNot { it.isNullOrBlank() }.joinToString(" · ")
