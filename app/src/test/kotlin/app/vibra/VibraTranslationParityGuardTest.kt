/*
 * Vibra (2026) — Guard test protecting EN/IT translation parity and format-placeholder safety
 * across vibra_strings.xml resources. GPL-3.0 License.
 * Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/**
 * Anti-regression guardrail verifying complete parity between default (EN) and Italian (IT)
 * Vibra string resources:
 * 1. Both files use LF line endings and contain no duplicate resource keys.
 * 2. Every translatable `<string>` in EN has a matching entry in IT, with no orphan keys in IT.
 * 3. Every `<plurals>` in EN has a matching entry in IT with all required quantities (e.g. one/other),
 *    with no orphan `<plurals>` in IT.
 * 4. Every translatable `<string-array>` in EN has a matching entry and item count in IT.
 * 5. Format placeholders (`%s`, `%d`, `%1$s`, etc.) match between EN and IT for all strings,
 *    plurals, and string-array items to prevent runtime `IllegalFormatException` crashes.
 */
class VibraTranslationParityGuardTest {
    private data class ParsedResources(
        val translatableStrings: Map<String, String>,
        val nonTranslatableStringKeys: Set<String>,
        val duplicateStringKeys: List<String>,
        val plurals: Map<String, Map<String, String>>,
        val duplicatePluralKeys: List<String>,
        val duplicatePluralQuantities: List<String>,
        val translatableStringArrays: Map<String, List<String>>,
        val nonTranslatableStringArrayKeys: Set<String>,
        val duplicateStringArrayKeys: List<String>,
    )

    private val placeholderRegex =
        Regex("""%(?:(\d+)\$)?([-#+ 0,(<]*)?(\d+)?(?:\.(\d+))?([bBhHsScCdoxXeEfgGaAtTn%])""")

    private fun resFile(relativePath: String): File {
        val candidates =
            listOf(
                File("src/main/res/$relativePath"),
                File("app/src/main/res/$relativePath"),
            )
        return candidates.firstOrNull { it.isFile }
            ?: error("Could not locate app/src/main/res/$relativePath from ${File(".").absolutePath}")
    }

    private fun parseResources(file: File): ParsedResources {
        val doc =
            DocumentBuilderFactory
                .newInstance()
                .apply {
                    isIgnoringComments = true
                }.newDocumentBuilder()
                .parse(file)
        doc.documentElement.normalize()

        val translatableStrings = linkedMapOf<String, String>()
        val nonTranslatableStringKeys = linkedSetOf<String>()
        val duplicateStringKeys = mutableListOf<String>()

        val plurals = linkedMapOf<String, Map<String, String>>()
        val duplicatePluralKeys = mutableListOf<String>()
        val duplicatePluralQuantities = mutableListOf<String>()

        val translatableStringArrays = linkedMapOf<String, List<String>>()
        val nonTranslatableStringArrayKeys = linkedSetOf<String>()
        val duplicateStringArrayKeys = mutableListOf<String>()

        val children = doc.documentElement.childNodes
        for (i in 0 until children.length) {
            val node = children.item(i) as? Element ?: continue
            val name = node.getAttribute("name")
            if (name.isBlank()) continue
            val isTranslatable = node.getAttribute("translatable") != "false"

            when (node.tagName) {
                "string" -> {
                    val alreadySeen = name in translatableStrings || name in nonTranslatableStringKeys
                    if (alreadySeen) {
                        duplicateStringKeys += name
                    } else if (isTranslatable) {
                        translatableStrings[name] = node.textContent.orEmpty()
                    } else {
                        nonTranslatableStringKeys += name
                    }
                }

                "plurals" -> {
                    if (name in plurals) {
                        duplicatePluralKeys += name
                    }
                    val quantities = linkedMapOf<String, String>()
                    val items = node.getElementsByTagName("item")
                    for (j in 0 until items.length) {
                        val item = items.item(j) as? Element ?: continue
                        val qty = item.getAttribute("quantity")
                        if (qty.isBlank()) continue
                        if (qty in quantities) {
                            duplicatePluralQuantities += "$name[$qty]"
                        } else {
                            quantities[qty] = item.textContent.orEmpty()
                        }
                    }
                    plurals[name] = quantities
                }

                "string-array" -> {
                    val alreadySeen = name in translatableStringArrays || name in nonTranslatableStringArrayKeys
                    if (alreadySeen) {
                        duplicateStringArrayKeys += name
                    } else if (isTranslatable) {
                        val values = mutableListOf<String>()
                        val items = node.getElementsByTagName("item")
                        for (j in 0 until items.length) {
                            val item = items.item(j) as? Element ?: continue
                            values += item.textContent.orEmpty()
                        }
                        translatableStringArrays[name] = values
                    } else {
                        nonTranslatableStringArrayKeys += name
                    }
                }
            }
        }

        return ParsedResources(
            translatableStrings = translatableStrings,
            nonTranslatableStringKeys = nonTranslatableStringKeys,
            duplicateStringKeys = duplicateStringKeys,
            plurals = plurals,
            duplicatePluralKeys = duplicatePluralKeys,
            duplicatePluralQuantities = duplicatePluralQuantities,
            translatableStringArrays = translatableStringArrays,
            nonTranslatableStringArrayKeys = nonTranslatableStringArrayKeys,
            duplicateStringArrayKeys = duplicateStringArrayKeys,
        )
    }

    private fun extractPlaceholders(value: String): List<String> =
        placeholderRegex
            .findAll(value)
            .map { it.value }
            .filter { it != "%%" }
            .sorted()
            .toList()

    @Test
    fun `en and it vibra_strings use LF endings and have no duplicate keys`() {
        val enFile = resFile("values/vibra_strings.xml")
        val itFile = resFile("values-it/vibra_strings.xml")

        assertFalse("values/vibra_strings.xml must use LF line endings (no CRLF).", enFile.readText(Charsets.UTF_8).contains("\r\n"))
        assertFalse("values-it/vibra_strings.xml must use LF line endings (no CRLF).", itFile.readText(Charsets.UTF_8).contains("\r\n"))

        val en = parseResources(enFile)
        val it = parseResources(itFile)

        assertTrue("Duplicate <string> keys in EN: ${en.duplicateStringKeys}", en.duplicateStringKeys.isEmpty())
        assertTrue("Duplicate <string> keys in IT: ${it.duplicateStringKeys}", it.duplicateStringKeys.isEmpty())
        assertTrue("Duplicate <plurals> keys in EN: ${en.duplicatePluralKeys}", en.duplicatePluralKeys.isEmpty())
        assertTrue("Duplicate <plurals> keys in IT: ${it.duplicatePluralKeys}", it.duplicatePluralKeys.isEmpty())
        assertTrue("Duplicate <plurals> quantities in EN: ${en.duplicatePluralQuantities}", en.duplicatePluralQuantities.isEmpty())
        assertTrue("Duplicate <plurals> quantities in IT: ${it.duplicatePluralQuantities}", it.duplicatePluralQuantities.isEmpty())
        assertTrue("Duplicate <string-array> keys in EN: ${en.duplicateStringArrayKeys}", en.duplicateStringArrayKeys.isEmpty())
        assertTrue("Duplicate <string-array> keys in IT: ${it.duplicateStringArrayKeys}", it.duplicateStringArrayKeys.isEmpty())
    }

    @Test
    fun `it strings have full parity with en translatable strings`() {
        val en = parseResources(resFile("values/vibra_strings.xml"))
        val it = parseResources(resFile("values-it/vibra_strings.xml"))

        val missingInIt = (en.translatableStrings.keys - it.translatableStrings.keys).sorted()
        val extraInIt = (it.translatableStrings.keys - en.translatableStrings.keys).sorted()
        val unexpectedNonTranslatableInIt = (it.translatableStrings.keys intersect en.nonTranslatableStringKeys).sorted()

        assertTrue(
            "Missing Italian translations in values-it/vibra_strings.xml (${missingInIt.size}): $missingInIt",
            missingInIt.isEmpty(),
        )
        assertTrue(
            "Orphan/extra <string> keys in values-it/vibra_strings.xml not present in EN (${extraInIt.size}): $extraInIt",
            extraInIt.isEmpty(),
        )
        assertTrue(
            "Non-translatable EN keys must not be translated in IT: $unexpectedNonTranslatableInIt",
            unexpectedNonTranslatableInIt.isEmpty(),
        )
    }

    @Test
    fun `it plurals have full key and quantity parity with en`() {
        val en = parseResources(resFile("values/vibra_strings.xml"))
        val it = parseResources(resFile("values-it/vibra_strings.xml"))

        val missingPlurals = (en.plurals.keys - it.plurals.keys).sorted()
        val extraPlurals = (it.plurals.keys - en.plurals.keys).sorted()

        assertTrue(
            "Missing Italian <plurals> in values-it/vibra_strings.xml (${missingPlurals.size}): $missingPlurals",
            missingPlurals.isEmpty(),
        )
        assertTrue(
            "Orphan/extra <plurals> in values-it/vibra_strings.xml (${extraPlurals.size}): $extraPlurals",
            extraPlurals.isEmpty(),
        )

        val missingQuantities = mutableListOf<String>()
        for ((key, enQuantities) in en.plurals) {
            val itQuantities = it.plurals[key].orEmpty()
            val missing = (enQuantities.keys - itQuantities.keys).sorted()
            for (qty in missing) {
                missingQuantities += "$key[$qty]"
            }
        }
        assertTrue(
            "Missing <plurals> quantities in values-it/vibra_strings.xml: $missingQuantities",
            missingQuantities.isEmpty(),
        )
    }

    @Test
    fun `it string arrays have full parity with en`() {
        val en = parseResources(resFile("values/vibra_strings.xml"))
        val it = parseResources(resFile("values-it/vibra_strings.xml"))

        val missingArrays = (en.translatableStringArrays.keys - it.translatableStringArrays.keys).sorted()
        val extraArrays = (it.translatableStringArrays.keys - en.translatableStringArrays.keys).sorted()

        assertTrue("Missing Italian <string-array> keys: $missingArrays", missingArrays.isEmpty())
        assertTrue("Orphan/extra Italian <string-array> keys: $extraArrays", extraArrays.isEmpty())

        val sizeMismatches = mutableListOf<String>()
        for ((key, enItems) in en.translatableStringArrays) {
            val itItems = it.translatableStringArrays[key].orEmpty()
            if (enItems.size != itItems.size) {
                sizeMismatches += "$key (EN=${enItems.size}, IT=${itItems.size})"
            }
        }
        assertTrue("Mismatched <string-array> item counts: $sizeMismatches", sizeMismatches.isEmpty())
    }

    @Test
    fun `format placeholders match between en and it for all strings and plurals`() {
        val en = parseResources(resFile("values/vibra_strings.xml"))
        val it = parseResources(resFile("values-it/vibra_strings.xml"))

        val mismatches = mutableListOf<String>()

        for ((key, enValue) in en.translatableStrings) {
            val itValue = it.translatableStrings[key] ?: continue
            val enPh = extractPlaceholders(enValue)
            val itPh = extractPlaceholders(itValue)
            if (enPh != itPh) {
                mismatches += "<string name=\"$key\"> EN=$enPh IT=$itPh"
            }
        }

        for ((key, enQuantities) in en.plurals) {
            val itQuantities = it.plurals[key] ?: continue
            for ((qty, enValue) in enQuantities) {
                val itValue = itQuantities[qty] ?: continue
                val enPh = extractPlaceholders(enValue)
                val itPh = extractPlaceholders(itValue)
                if (enPh != itPh) {
                    mismatches += "<plurals name=\"$key\">[$qty] EN=$enPh IT=$itPh"
                }
            }
        }

        for ((key, enItems) in en.translatableStringArrays) {
            val itItems = it.translatableStringArrays[key] ?: continue
            val count = minOf(enItems.size, itItems.size)
            for (idx in 0 until count) {
                val enPh = extractPlaceholders(enItems[idx])
                val itPh = extractPlaceholders(itItems[idx])
                if (enPh != itPh) {
                    mismatches += "<string-array name=\"$key\">[$idx] EN=$enPh IT=$itPh"
                }
            }
        }

        assertTrue(
            "Format placeholder mismatches between EN and IT:\n${mismatches.joinToString("\n")}",
            mismatches.isEmpty(),
        )
    }
}
