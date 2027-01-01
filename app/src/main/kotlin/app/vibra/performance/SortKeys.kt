/* Vibra (2026) — GPL-3.0. Derived from ArchiveTune © Rukamori. */
package app.vibra.performance

import java.text.CollationKey
import java.text.Collator
import java.util.Arrays

private class CollationEntry(
    val index: Int,
    val key: CollationKey,
)

private class CollationTieBreakEntry(
    val index: Int,
    val key: CollationKey,
    val tieBreaker: String,
)

/**
 * Sorts elements by locale collation order using precomputed [CollationKey]s cached per unique
 * key string in a single flat array sorted via [Arrays.sort] (guaranteed stable TimSort, zero JNI
 * during the sort pass).
 */
fun <T> List<T>.sortedByCollationKey(
    collator: Collator,
    key: (T) -> String,
): List<T> {
    val n = size
    if (n < 2) {
        if (n == 1) key(this[0])
        return if (n == 0) emptyList() else listOf(this[0])
    }
    val source = if (this is RandomAccess) this else ArrayList(this)
    val cache = HashMap<String, CollationKey>(minOf(n, 4096))
    val entries =
        Array(n) { i ->
            val raw = key(source[i])
            val ck = cache.getOrPut(raw) { collator.getCollationKey(raw) }
            CollationEntry(i, ck)
        }
    Arrays.sort(entries) { a, b -> a.key.compareTo(b.key) }
    val result = ArrayList<T>(n)
    for (i in 0 until n) {
        result.add(source[entries[i].index])
    }
    return result
}

/**
 * Variant of [sortedByCollationKey] with a secondary binary [String] tie-breaker (matching SQLite
 * `ORDER BY col` followed by stable primary-strength collation sort).
 */
fun <T> List<T>.sortedByCollationKey(
    collator: Collator,
    key: (T) -> String,
    tieBreaker: (T) -> String,
): List<T> {
    val n = size
    if (n < 2) {
        if (n == 1) {
            key(this[0])
            tieBreaker(this[0])
        }
        return if (n == 0) emptyList() else listOf(this[0])
    }
    val source = if (this is RandomAccess) this else ArrayList(this)
    val cache = HashMap<String, CollationKey>(minOf(n, 4096))
    val entries =
        Array(n) { i ->
            val item = source[i]
            val raw = key(item)
            val ck = cache.getOrPut(raw) { collator.getCollationKey(raw) }
            CollationTieBreakEntry(i, ck, tieBreaker(item))
        }
    Arrays.sort(entries) { a, b ->
        val cmp = a.key.compareTo(b.key)
        if (cmp != 0) cmp else a.tieBreaker.compareTo(b.tieBreaker)
    }
    val result = ArrayList<T>(n)
    for (i in 0 until n) {
        result.add(source[entries[i].index])
    }
    return result
}

/** The key is evaluated once per row, not twice for every comparator invocation. */
fun <T> List<T>.sortedByArtistKey(collator: Collator, key: (T) -> String): List<T> =
    sortedByCollationKey(collator, key)
