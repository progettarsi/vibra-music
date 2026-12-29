/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.innertube.models

import kotlinx.serialization.Serializable
import moe.rukamori.archivetune.innertube.utils.parseTime
import java.util.Locale

@Serializable
data class Runs(
    val runs: List<Run>? = null,
)

@Serializable
data class Run(
    val text: String,
    val navigationEndpoint: NavigationEndpoint? = null,
)

// Vibra: precompiled metadata filters for unlinked artist fallback and type-label stripping.
private val MetadataTypeLabels =
    setOf(
        "song",
        "brano",
        "canzone",
        "video",
        "music video",
        "video musicale",
        "album",
        "single",
        "singolo",
        "ep",
        "playlist",
        "community playlist",
        "featured playlist",
        "podcast",
        "episode",
        "episodio",
        "artist",
        "artista",
        "profile",
        "profilo",
        "channel",
        "canale",
        "audiobook",
        "audiolibro",
        "radio",
        "mix",
        "live",
        "top result",
        "miglior risultato",
    )

private val MetricCountRegex =
    Regex(
        """^\s*\d[\d.,\s]*(?:[kmb]|mln|mila|mil|mio|mrd)?\s*(?:views?|plays?|visualizzazioni|riproduzioni|ascolti|subscribers?|iscritti|songs?|brani|tracks?|episodes?|episodi|listeners?|ascoltatori|monthly\s+listeners?|mensili|di\s+visualizzazioni|di\s+riproduzioni|di\s+iscritti)\b.*$""",
        RegexOption.IGNORE_CASE,
    )

private val PureNumericOrYearRegex = Regex("""^\s*\d+\s*$""")
private val SeparatorOnlyRegex = Regex("""^[\s•·,&/|+–—-]+$""")

internal fun String.isMetadataTypeLabel(): Boolean =
    trim().lowercase(Locale.ROOT) in MetadataTypeLabels

internal fun String.isNonArtistMetadataToken(): Boolean {
    val trimmed = trim()
    if (trimmed.isEmpty()) return true
    if (SeparatorOnlyRegex.matches(trimmed)) return true
    if (trimmed.isMetadataTypeLabel()) return true
    if (trimmed.parseTime() != null) return true
    if (PureNumericOrYearRegex.matches(trimmed)) return true
    if (MetricCountRegex.matches(trimmed)) return true
    return false
}

fun List<Run>.splitBySeparator(): List<List<Run>> {
    val res = mutableListOf<List<Run>>()
    var tmp = mutableListOf<Run>()
    forEach { run ->
        if (run.text == " • ") {
            res.add(tmp)
            tmp = mutableListOf()
        } else {
            tmp.add(run)
        }
    }
    res.add(tmp)
    return res
}

// Vibra: only strip the first metadata group when it is an unlinked media-type prefix (e.g. "Song", "Album").
fun List<List<Run>>.clean(): List<List<Run>> {
    val firstGroup = getOrNull(0) ?: return this
    if (firstGroup.any { it.navigationEndpoint != null }) return this
    val joined = firstGroup.joinToString(separator = "") { it.text }.trim()
    return if (joined.isMetadataTypeLabel()) drop(1) else this
}

fun List<Run>.oddElements() =
    filterIndexed { index, _ ->
        index % 2 == 0
    }

// Vibra: extract linked artists first; optionally fall back to unlinked artist runs while filtering durations, views, years, and type labels.
fun List<Run>.toArtists(allowUnlinked: Boolean = true): List<Artist> {
    val linked =
        mapNotNull { run ->
            val endpoint = run.navigationEndpoint?.browseEndpoint ?: return@mapNotNull null
            if (!endpoint.isArtistEndpoint && !endpoint.isUserChannelEndpoint && !endpoint.browseId.startsWith("UC")) {
                return@mapNotNull null
            }
            run.text
                .trim()
                .takeIf(String::isNotBlank)
                ?.let { name ->
                    Artist(
                        name = name,
                        id = endpoint.browseId,
                    )
                }
        }
    if (linked.isNotEmpty() || !allowUnlinked) return linked

    val groups = if (any { it.text == " • " }) splitBySeparator() else listOf(this)
    for (group in groups) {
        if (group.isEmpty()) continue
        if (group.any { it.navigationEndpoint != null }) continue
        val joined = group.joinToString(separator = "") { it.text }.trim()
        if (joined.isNonArtistMetadataToken()) continue
        val unlinked =
            group.mapNotNull { run ->
                val text = run.text.trim()
                if (text.isNonArtistMetadataToken()) {
                    null
                } else {
                    Artist(name = text, id = null)
                }
            }
        if (unlinked.isNotEmpty()) return unlinked
    }
    return emptyList()
}

// Vibra: two-pass artist extraction across metadata groups (linked artists in any group always win over unlinked localized prefixes).
fun List<List<Run>>.extractArtists(): List<Artist> =
    asSequence()
        .map { it.toArtists(allowUnlinked = false) }
        .firstOrNull { it.isNotEmpty() }
        ?: clean()
            .asSequence()
            .map { it.toArtists(allowUnlinked = true) }
            .firstOrNull { it.isNotEmpty() }
            .orEmpty()
