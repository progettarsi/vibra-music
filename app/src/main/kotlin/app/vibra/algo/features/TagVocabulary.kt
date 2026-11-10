/*
 * Vibra (2026) — GPL-3.0 License.
 * Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.algo.features

/**
 * One vocabulary for tags that come from different places: YouTube's mood and genre categories
 * (whose titles follow the account language) and MusicBrainz's free-form tags. It also knows
 * roughly how energetic a mood or genre is, which stands in for audio analysis.
 */
internal object TagVocabulary {
    private class Mood(val tag: String, val energy: Float, val words: List<String>)

    // Word stems in English and Italian; a category title only has to contain one.
    private val moods =
        listOf(
            Mood("sleep", 0.05f, listOf("sleep", "sonno", "dormi", "nanna")),
            Mood("chill", 0.20f, listOf("chill", "relax", "rilass", "calm")),
            Mood("focus", 0.30f, listOf("focus", "concentra", "study", "studi")),
            Mood("workout", 0.90f, listOf("workout", "allenamento", "gym", "palestra", "fitness")),
            Mood("energy", 0.85f, listOf("energ", "carica", "pump")),
            Mood("party", 0.85f, listOf("party", "festa", "club")),
            Mood("aggressive", 0.90f, listOf("aggress")),
            Mood("romance", 0.35f, listOf("roman", "love", "amore")),
            Mood("sad", 0.25f, listOf("sad", "trist", "malincon", "heartbreak")),
            Mood("feelgood", 0.65f, listOf("feel good", "buonumore", "happy", "felic", "good vibes")),
            Mood("commute", 0.55f, listOf("commute", "tragitto", "viaggio", "drive", "guida", "road")),
        )

    // Longer names first, so "drum and bass" is not read as "bass" and "hard rock" beats "rock".
    private val genres =
        listOf(
            "drum and bass" to 0.85f, "singer-songwriter" to 0.30f, "heavy metal" to 0.90f, "hard rock" to 0.80f,
            "soundtrack" to 0.30f, "alternative" to 0.55f, "classical" to 0.25f, "reggaeton" to 0.70f,
            "hardcore" to 0.90f, "acoustic" to 0.30f, "hip hop" to 0.65f, "hip-hop" to 0.65f, "new age" to 0.15f,
            "ambient" to 0.15f, "electro" to 0.70f, "country" to 0.45f, "techno" to 0.80f, "reggae" to 0.45f,
            "metal" to 0.90f, "dance" to 0.75f, "house" to 0.75f, "disco" to 0.70f, "latin" to 0.65f,
            "blues" to 0.40f, "indie" to 0.50f, "lo-fi" to 0.20f, "lofi" to 0.20f, "funk" to 0.65f,
            "punk" to 0.85f, "trap" to 0.70f, "rock" to 0.70f, "soul" to 0.45f, "jazz" to 0.35f,
            "folk" to 0.30f, "r&b" to 0.45f, "edm" to 0.80f, "rap" to 0.65f, "pop" to 0.60f,
        )

    private val junk = listOf("seen live", "favo", "spotify", "check out", "owned", "wishlist", "to listen")

    private fun clean(raw: String) = raw.trim().lowercase().replace(Regex("\\s+"), " ")

    /** The tag for one of YouTube's mood or genre categories. */
    fun category(title: String): String? {
        val name = clean(title)
        if (name.length < 2) return null
        return moods.firstOrNull { mood -> mood.words.any { it in name } }?.tag ?: name.take(30)
    }

    /** A MusicBrainz tag worth keeping, or null for the ones that describe a listener rather than the music. */
    fun genre(raw: String): String? {
        val name = clean(raw)
        if (name.length !in 2..30 || name.all { it.isDigit() } || junk.any { it in name }) return null
        return name
    }

    /** How energetic a tag is, 0..1, when the vocabulary knows it. */
    fun energyOf(tag: String): Float? =
        moods.firstOrNull { it.tag == tag }?.energy ?: genres.firstOrNull { it.first in tag }?.second

    /** Energy suggested by a song's tags, weighted by how strongly each applies. */
    fun energy(tags: Map<String, Float>): Float? {
        var sum = 0f
        var weight = 0f
        tags.forEach { (tag, strength) ->
            energyOf(tag)?.let {
                sum += it * strength
                weight += strength
            }
        }
        return if (weight > 0f) sum / weight else null
    }

    /**
     * Mood tags and an energy figure from AcousticBrainz's probabilities. A mood becomes a tag only
     * when the classifier is fairly sure; energy leans on what is aggressive or made for a party,
     * and away from what is relaxed.
     */
    fun fromAcoustic(moods: Map<String, Double>): Pair<List<Pair<String, Float>>, Float?> {
        val names = mapOf("happy" to "feelgood", "sad" to "sad", "relaxed" to "chill", "aggressive" to "aggressive", "party" to "party", "acoustic" to "acoustic", "electronic" to "electronic")
        val tags = names.mapNotNull { (label, tag) -> moods[label]?.takeIf { it >= 0.6 }?.let { tag to it.toFloat() } }
        val aggressive = moods["aggressive"]
        val party = moods["party"]
        val relaxed = moods["relaxed"]
        val energy =
            if (aggressive == null || party == null || relaxed == null) null
            else (0.4 * aggressive + 0.3 * party + 0.3 * (1.0 - relaxed)).toFloat()
        return tags to energy
    }

    /** Keeps the strongest tags of a counted list (MusicBrainz), scaled so the top one is 1. */
    fun strongest(counted: List<Pair<String, Int>>, limit: Int = 6): List<Pair<String, Float>> {
        val kept =
            counted.mapNotNull { (name, count) -> genre(name)?.let { it to count } }
                .filter { it.second > 0 }
                .groupBy({ it.first }, { it.second })
                .map { it.key to it.value.max() }
                .sortedByDescending { it.second }
                .take(limit)
        val top = kept.firstOrNull()?.second ?: return emptyList()
        return kept.map { it.first to (it.second.toFloat() / top).coerceIn(0.2f, 1f) }
    }
}
