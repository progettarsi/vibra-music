/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.algo.features

import app.vibra.algo.profile.GLOBAL_BUCKET
import java.text.Normalizer
import kotlin.math.exp

/**
 * Pure-Kotlin, on-device lyrical context and mood extractor (Italian, English, Spanish, French).
 *
 * Extracts two complementary sets of tags from cached lyrics (Tier 1) or lightweight title/album
 * cues (Tier 2):
 * 1. Circadian / situational context tags (`ctx:night`, `ctx:morning`, `ctx:evening`, `ctx:drive`,
 *    `ctx:weekend`, `ctx:rain`) so nocturnal lyrics naturally rise at night ("notte → di notte"),
 *    morning songs in the morning, driving/party themes when they fit.
 * 2. Canonical mood tags (`sad`, `romance`, `feelgood`, `aggressive`, `chill`, `party`, `workout`)
 *    that fuse directly with [TagVocabulary], session cosine similarity, and energy estimation.
 *
 * Zero network calls, zero LLM overhead, sub-millisecond execution per track.
 */
internal object LyricContextAnalyzer {
    const val CTX_NIGHT = "ctx:night"
    const val CTX_MORNING = "ctx:morning"
    const val CTX_EVENING = "ctx:evening"
    const val CTX_DRIVE = "ctx:drive"
    const val CTX_WEEKEND = "ctx:weekend"
    const val CTX_RAIN = "ctx:rain"

    private const val LYRICS_NOT_FOUND = "LYRICS_NOT_FOUND"
    private const val MIN_LYRICS_WEIGHT = 2.0
    private const val MAX_LYRICS_TAG_WEIGHT = 0.95f
    private const val MAX_TITLE_TAG_WEIGHT = 0.42f

    private val LRC_TIME_REGEX = Regex("""\[(\d{1,3}:\d{2}(?:[.:]\d{1,3})?)]""")
    private val LRC_META_REGEX = Regex("""(?m)^\s*\[(ti|ar|al|au|by|re|ve|offset|length):[^\]]*]\s*$""", RegexOption.IGNORE_CASE)
    private val ENHANCED_TIME_REGEX = Regex("""<\d{1,3}:\d{2}(?:[.:]\d{1,3})?>""")
    private val XML_TAG_REGEX = Regex("""<[^>]+>""")
    private val SECTION_HEADER_REGEX = Regex("""\[(?:verse|chorus|bridge|intro|outro|pre-chorus|hook|ritornello|strofa|instrumental|music)[^\]]*]""", RegexOption.IGNORE_CASE)
    private val DIACRITICS_REGEX = Regex("\\p{Mn}+")
    private val NON_WORD_REGEX = Regex("[^a-z0-9]+")

    private class Lexicon(
        val tag: String,
        val strongWords: Set<String>,
        val mildWords: Set<String>,
        val phrases: List<String> = emptyList(),
        val titleWords: Set<String> = emptySet(),
        val titlePhrases: List<String> = emptyList(),
        val saturation: Double = 5.5,
    )

    private val lexicons =
        listOf(
            // ── Circadian & Situational Context ────────────────────────────────────────────
            Lexicon(
                tag = CTX_NIGHT,
                strongWords = setOf(
                    "notte", "notti", "mezzanotte", "buonanotte", "stanotte", "notturno", "notturna",
                    "insonnia", "luna", "lunare", "stellato", "buio", "oscurita", "sonno", "dormire", "dormo",
                    "night", "nights", "midnight", "goodnight", "tonight", "moon", "moonlight", "insomnia",
                    "darkness", "asleep", "nocturne", "afterdark", "3am", "2am", "4am", "sleepless",
                    "noche", "medianoche", "nuit", "minuit", "lune",
                ),
                mildWords = setOf(
                    "stelle", "stella", "sogno", "sogni", "sognare", "sveglio", "sveglia", "letto", "cuscino",
                    "ombre", "ombra", "silenzio", "tardi", "stasera", "lampioni", "soffitto",
                    "stars", "starlight", "dream", "dreams", "dreaming", "sleep", "sleeping", "dark", "shadows",
                    "awake", "pillow", "ceiling", "silence", "late", "glow", "estrellas", "etoiles",
                ),
                phrases = listOf(
                    "di notte", "nella notte", "a mezzanotte", "tutta la notte", "tre di notte", "quattro di notte",
                    "non riesco a dormire", "late night", "all night", "at night", "in the night", "after dark",
                    "cant sleep", "can t sleep", "3 am", "2 am", "4 am", "in the dark", "under the moon",
                ),
                titleWords = setOf(
                    "notte", "mezzanotte", "buonanotte", "stanotte", "notturno", "notturna", "insonnia",
                    "midnight", "goodnight", "moonlight", "insomnia", "nocturne", "3am", "2am", "4am", "night",
                    "sleepless", "medianoche", "minuit",
                ),
                titlePhrases = listOf("late night", "after dark", "in the dark", "3 am", "2 am", "di notte", "nella notte"),
            ),
            Lexicon(
                tag = CTX_MORNING,
                strongWords = setOf(
                    "mattina", "mattino", "buongiorno", "risveglio", "svegliarsi", "alba", "colazione", "caffe",
                    "mattutino", "mattutina",
                    "morning", "sunrise", "dawn", "daybreak", "sunshine", "sunlight", "coffee", "breakfast",
                    "manana", "amanecer", "matin",
                ),
                mildWords = setOf(
                    "sole", "luce", "giorno", "sveglia", "svegliare", "inizio", "nuovo", "fresco", "chiaro",
                    "sun", "sunny", "bright", "awake", "daylight", "fresh", "early", "golden", "soleil",
                ),
                phrases = listOf(
                    "buon giorno", "di mattina", "la mattina", "giorno nuovo", "luce del sole", "sorge il sole",
                    "good morning", "wake up", "waking up", "brand new day", "new day", "early morning",
                    "here comes the sun", "morning light", "in the morning",
                ),
                titleWords = setOf(
                    "mattina", "mattino", "buongiorno", "risveglio", "alba",
                    "morning", "sunrise", "dawn", "daybreak", "sunshine", "amanecer",
                ),
                titlePhrases = listOf("good morning", "wake up", "new day", "buon giorno"),
            ),
            Lexicon(
                tag = CTX_EVENING,
                strongWords = setOf(
                    "tramonto", "crepuscolo", "serata", "aperitivo", "vespro",
                    "sunset", "twilight", "dusk", "sundown", "evening",
                ),
                mildWords = setOf(
                    "sera", "stasera", "arancione", "orizzonte", "luci", "citta", "ritorno", "calare",
                    "horizon", "amber", "neon", "skyline", "downtown", "afterglow",
                ),
                phrases = listOf(
                    "al tramonto", "di sera", "questa sera", "luci della citta", "fine giornata", "torno a casa",
                    "golden hour", "city lights", "after hours", "end of the day", "going home", "sun goes down",
                    "at sunset",
                ),
                titleWords = setOf("tramonto", "crepuscolo", "sunset", "twilight", "dusk", "sundown", "evening", "afterglow"),
                titlePhrases = listOf("golden hour", "city lights", "after hours", "al tramonto"),
            ),
            Lexicon(
                tag = CTX_DRIVE,
                strongWords = setOf(
                    "autostrada", "guidare", "guido", "macchina", "volante", "asfalto", "chilometri", "fari",
                    "finestrino", "viaggio", "viaggiare", "strada", "treno",
                    "highway", "freeway", "driving", "drive", "headlights", "dashboard", "freeways", "cruise",
                    "cruising", "autopilot", "motorway", "roadtrip",
                ),
                mildWords = setOf(
                    "auto", "ruote", "corsa", "motore", "partire", "lontano", "velocita", "curva", "semaforo",
                    "car", "road", "wheels", "miles", "ride", "riding", "speed", "engine", "traffic", "journey",
                    "window", "fast", "lane", "rearview",
                ),
                phrases = listOf(
                    "in macchina", "sulla strada", "in autostrada", "finestrino giu", "senza meta",
                    "window down", "windows down", "on the road", "hit the road", "fast lane", "night drive",
                    "long drive", "take a ride", "road trip",
                ),
                titleWords = setOf("autostrada", "highway", "freeway", "roadtrip", "cruising", "headlights", "drive", "driving"),
                titlePhrases = listOf("on the road", "road trip", "night drive", "fast lane", "in macchina"),
            ),
            Lexicon(
                tag = CTX_WEEKEND,
                strongWords = setOf(
                    "sabato", "venerdi", "discoteca", "pista", "festa", "brindisi", "ballare", "balliamo",
                    "saturday", "friday", "weekend", "dancefloor", "club", "clubbing", "party", "partying",
                    "celebrate", "champagne", "shots",
                ),
                mildWords = setOf(
                    "ballo", "bicchiere", "drink", "casino", "folla", "musica", "bassi", "volume", "notte",
                    "dance", "dancing", "drinks", "crowd", "dj", "bass", "groove", "vibe", "vibes", "bottle",
                    "lights", "tonight", "fiesta", "bailar",
                ),
                phrases = listOf(
                    "sabato sera", "venerdi sera", "musica alta", "mani al cielo", "tutta la notte",
                    "friday night", "saturday night", "hands up", "turn up", "on the floor", "dance floor",
                    "let s party", "lets party", "all night long", "move your body",
                ),
                titleWords = setOf("weekend", "party", "club", "dancefloor", "sabato", "venerdi", "fiesta", "disco"),
                titlePhrases = listOf("friday night", "saturday night", "sabato sera", "dance floor"),
            ),
            Lexicon(
                tag = CTX_RAIN,
                strongWords = setOf(
                    "pioggia", "piove", "temporale", "nuvole", "temporali", "gocce", "grigio", "inverno",
                    "malinconia", "nostalgia", "solitudine",
                    "rain", "raining", "rainy", "storm", "thunder", "drizzle", "cloudy", "grey", "gray",
                    "winter", "melancholy", "nostalgia", "solitude",
                ),
                mildWords = setOf(
                    "freddo", "vento", "ombrello", "finestra", "vuoto", "lacrime", "solo", "sola", "silenzio",
                    "cold", "wind", "clouds", "window", "empty", "lonely", "alone", "tears", "quiet", "fog",
                    "lluvia", "pluie",
                ),
                phrases = listOf(
                    "sotto la pioggia", "giorno di pioggia", "fuori piove", "in the rain", "rainy day",
                    "pouring rain", "grey skies", "gray skies", "cold rain",
                ),
                titleWords = setOf("pioggia", "temporale", "malinconia", "nostalgia", "rain", "raining", "rainy", "storm", "melancholy", "lluvia", "pluie"),
                titlePhrases = listOf("in the rain", "rainy day", "sotto la pioggia"),
            ),
            // ── Canonical Mood Tags (aligned with TagVocabulary) ───────────────────────────
            Lexicon(
                tag = "sad",
                strongWords = setOf(
                    "lacrime", "piangere", "piango", "addio", "ferita", "ferite", "dolore", "soffrire", "triste",
                    "tristezza", "spezzato", "mancanza", "vuoto", "solitudine", "crollo", "cicatrici",
                    "tears", "crying", "cry", "goodbye", "heartbreak", "heartbroken", "pain", "hurt", "hurting",
                    "sad", "sadness", "lonely", "loneliness", "broken", "scars", "grief", "ache", "bleeding",
                ),
                mildWords = setOf(
                    "solo", "sola", "perso", "persa", "ricordi", "lontano", "fine", "ombra", "buio", "freddo",
                    "alone", "lost", "empty", "memories", "gone", "sorry", "regret", "fade", "fading", "cold",
                ),
                phrases = listOf(
                    "mi manchi", "cuore spezzato", "fa male", "senza di te", "non ci sei", "me ne vado",
                    "miss you", "broken heart", "without you", "let you go", "fall apart", "falling apart",
                    "tears fall", "so lonely", "it hurts",
                ),
                titleWords = setOf("heartbreak", "heartbroken", "tears", "lacrime", "addio", "goodbye", "triste", "lonely", "sad"),
                titlePhrases = listOf("broken heart", "mi manchi", "cuore spezzato"),
            ),
            Lexicon(
                tag = "romance",
                strongWords = setOf(
                    "amore", "bacio", "baci", "baciarmi", "abbraccio", "abbracci", "innamorato", "innamorata",
                    "tenerezza", "passione", "desiderio", "stringimi",
                    "love", "lover", "kiss", "kisses", "kissing", "embrace", "romance", "romantic", "darling",
                    "sweetheart", "passion", "desire", "adore", "devotion", "forever",
                ),
                mildWords = setOf(
                    "cuore", "pelle", "occhi", "labbra", "mani", "insieme", "tuo", "tua", "mio", "mia", "dolce",
                    "heart", "skin", "eyes", "lips", "touch", "hold", "together", "baby", "honey", "close", "warm",
                ),
                phrases = listOf(
                    "ti amo", "per sempre", "con te", "nelle tue braccia", "battito del cuore",
                    "love you", "i love you", "in love", "hold me", "kiss me", "in your arms", "my heart",
                    "fall in love", "be mine",
                ),
                titleWords = setOf("amore", "romance", "romantic", "lover", "kiss", "bacio", "innamorato"),
                titlePhrases = listOf("ti amo", "love you", "in love"),
            ),
            Lexicon(
                tag = "feelgood",
                strongWords = setOf(
                    "felice", "felicita", "sorriso", "sorridere", "gioia", "ridere", "allegria", "meraviglia",
                    "estate", "liberta", "splendere",
                    "happy", "happiness", "smile", "smiling", "joy", "laugh", "laughing", "sunshine", "summer",
                    "wonderful", "paradise", "euphoria", "celebrate", "bliss", "bright",
                ),
                mildWords = setOf(
                    "sole", "luce", "cielo", "mare", "volare", "bello", "bella", "libero", "libera", "colori",
                    "sun", "light", "sky", "shine", "shining", "free", "freedom", "good", "alive", "gold", "golden",
                ),
                phrases = listOf(
                    "buon umore", "che bello", "tutto bene", "senza pensieri", "voglia di vivere",
                    "feel good", "good vibes", "feel alive", "so happy", "bright side", "best day", "blue sky",
                ),
                titleWords = setOf("happy", "sunshine", "summer", "estate", "felicita", "sorriso", "euphoria", "paradise"),
                titlePhrases = listOf("good vibes", "feel good", "feel alive"),
            ),
            Lexicon(
                tag = "chill",
                strongWords = setOf(
                    "calma", "pace", "respiro", "respirare", "lento", "lentamente", "silenzio", "quiete",
                    "brezza", "onde", "nuvola", "fluttuare", "rilassati",
                    "calm", "peace", "peaceful", "breathe", "breathing", "slow", "slowly", "breeze", "waves",
                    "drift", "drifting", "float", "floating", "serene", "gentle", "mellow", "chill", "tranquil",
                ),
                mildWords = setOf(
                    "mare", "oceano", "cielo", "morbido", "leggero", "leggera", "tempo", "piano", "dolce",
                    "ocean", "sea", "soft", "softly", "easy", "quiet", "still", "warm", "smooth", "cloud",
                ),
                phrases = listOf(
                    "prendi fiato", "senza fretta", "piano piano", "take it slow", "slow down", "deep breath",
                    "easy now", "let it flow", "by the sea",
                ),
                titleWords = setOf("chill", "calm", "peace", "serene", "mellow", "lofi", "breeze", "calma", "quiete"),
                titlePhrases = listOf("slow down", "take it slow", "lofi"),
            ),
            Lexicon(
                tag = "aggressive",
                strongWords = setOf(
                    "rabbia", "furia", "guerra", "sangue", "odio", "urlare", "urlo", "distruggere", "fuoco",
                    "inferno", "catene", "mostro", "veleno", "spacca", "spaccare",
                    "rage", "fury", "anger", "angry", "war", "blood", "hate", "scream", "screaming", "destroy",
                    "burn", "burning", "hell", "chains", "monster", "venom", "riot", "chaos", "fight", "fighting",
                ),
                mildWords = setOf(
                    "brucia", "bruciare", "colpo", "forza", "nemico", "fiamme", "lotta", "ferro", "duro",
                    "fire", "flames", "enemy", "kill", "break", "smash", "crash", "raw", "loud", "wild", "beast",
                ),
                phrases = listOf(
                    "non mi fermo", "brucia tutto", "fino alla fine", "burn it down", "break the chains",
                    "tear it down", "bring the noise", "fight back",
                ),
                titleWords = setOf("rage", "fury", "riot", "chaos", "rabbia", "furia", "guerra", "war", "venom", "monster"),
                titlePhrases = listOf("burn it down", "fight back"),
            ),
            Lexicon(
                tag = "party",
                strongWords = setOf(
                    "festa", "ballare", "balliamo", "discoteca", "pista", "club", "dj", "brindisi",
                    "party", "dance", "dancing", "club", "dancefloor", "disco", "groove", "boogie", "rave",
                ),
                mildWords = setOf(
                    "ritmo", "basso", "bassi", "luci", "notte", "drink", "bicchiere", "mani", "folla",
                    "rhythm", "beat", "bass", "bounce", "jump", "crowd", "hands", "lights", "move", "shake",
                ),
                phrases = listOf(
                    "alza il volume", "mani in alto", "tutti in pista", "turn it up", "hands up", "move your feet",
                    "on the dancefloor", "pump it up", "drop the bass",
                ),
                titleWords = setOf("party", "disco", "rave", "boogie", "club", "festa", "dancefloor"),
                titlePhrases = listOf("hands up", "turn it up", "dance floor"),
            ),
            Lexicon(
                tag = "workout",
                strongWords = setOf(
                    "vincere", "vittoria", "campione", "sudore", "correre", "corro", "allenamento", "palestra",
                    "inarrestabile", "invincibile", "scalare", "vetta", "traguardo",
                    "champion", "victory", "unstoppable", "invincible", "hustle", "grind", "sweat", "stronger",
                    "workout", "power", "conquer", "warrior", "beastmode", "relentless",
                ),
                mildWords = setOf(
                    "forza", "energia", "veloce", "alto", "lotta", "sfida", "molla", "mollare", "spingi",
                    "strong", "energy", "fast", "push", "run", "running", "rise", "rising", "higher", "win", "winning",
                ),
                phrases = listOf(
                    "non mollare", "mai mollare", "senza limiti", "fino in cima", "piu forte",
                    "never give up", "push harder", "no limits", "rise up", "get stronger", "work hard", "all the way up",
                ),
                titleWords = setOf("workout", "gym", "champion", "unstoppable", "invincible", "stronger", "hustle", "warrior", "campione"),
                titlePhrases = listOf("never give up", "rise up", "no limits"),
            ),
        )

    /** Removes LRC/Enhanced-LRC/TTML markup and structural headers, returning plain lowercase text. */
    fun stripLyricsMarkup(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val trimmed = raw.trim()
        if (trimmed == LYRICS_NOT_FOUND) return ""
        val cleaned =
            trimmed
                .replace(LRC_META_REGEX, " ")
                .replace(LRC_TIME_REGEX, " ")
                .replace(ENHANCED_TIME_REGEX, " ")
                .replace(XML_TAG_REGEX, " ")
                .replace(SECTION_HEADER_REGEX, " ")
        return normalizeText(cleaned)
    }

    /**
     * Extracts weighted circadian context and mood tags from full cached lyrics (Tier 1).
     * Returns an empty map if the lyrics are missing, instrumental, or carry no clear theme.
     */
    fun analyzeLyrics(rawLyrics: String?): Map<String, Float> {
        val text = stripLyricsMarkup(rawLyrics)
        if (text.length < 24) return emptyMap()
        val tokens = text.split(' ').filter { it.isNotEmpty() }
        if (tokens.size < 8) return emptyMap()

        val wordCounts = HashMap<String, Int>(tokens.size)
        for (t in tokens) {
            wordCounts[t] = (wordCounts[t] ?: 0) + 1
        }
        val paddedText = " $text "
        // Mild length normalization so a 900-word rap track does not trigger on 2 stray words
        // while a concise 40-word ambient chorus can still express a clear theme.
        val lengthFactor = (140.0 / tokens.size.coerceIn(60, 420)).coerceIn(0.45, 1.35)

        val rawScores = HashMap<String, Float>()
        for (lex in lexicons) {
            var score = 0.0
            for (word in lex.strongWords) {
                val c = wordCounts[word] ?: continue
                // Sublinear per-word cap so repeating one chorus hook 20 times stays calibrated.
                score += 1.35 * minOf(c, 5).toDouble() + 0.25 * maxOf(0, c - 5).coerceAtMost(8)
            }
            for (word in lex.mildWords) {
                val c = wordCounts[word] ?: continue
                score += 0.55 * minOf(c, 4).toDouble()
            }
            for (phrase in lex.phrases) {
                val hits = countPhraseHits(paddedText, phrase)
                if (hits > 0) score += 1.8 * minOf(hits, 4).toDouble()
            }
            val calibrated = score * lengthFactor
            if (calibrated >= MIN_LYRICS_WEIGHT) {
                val weight = ((1.0 - exp(-calibrated / lex.saturation)) * MAX_LYRICS_TAG_WEIGHT).toFloat().coerceIn(0.25f, MAX_LYRICS_TAG_WEIGHT)
                rawScores[lex.tag] = weight
            }
        }
        if (rawScores.isEmpty()) return emptyMap()

        // Keep up to 2 strongest circadian contexts and 3 strongest moods so vectors stay focused.
        val ctx = rawScores.entries.filter { it.key.startsWith("ctx:") }.sortedByDescending { it.value }.take(2)
        val moods = rawScores.entries.filterNot { it.key.startsWith("ctx:") }.sortedByDescending { it.value }.take(3)
        return buildMap(ctx.size + moods.size) {
            ctx.forEach { put(it.key, it.value) }
            moods.forEach { put(it.key, it.value) }
        }
    }

    /**
     * Lightweight Tier-2 cues extracted from a song's title (and optional album title) when full
     * lyrics are not cached yet. Weights are intentionally capped at [MAX_TITLE_TAG_WEIGHT] so
     * real lyrics, tags, and audio analysis always take precedence.
     */
    fun analyzeTitle(title: String?, albumTitle: String? = null): Map<String, Float> {
        if (title.isNullOrBlank() && albumTitle.isNullOrBlank()) return emptyMap()
        val combined = normalizeText("${title.orEmpty()} ${albumTitle.orEmpty()}")
        if (combined.length < 3) return emptyMap()
        val tokens = combined.split(' ').filter { it.isNotEmpty() }.toSet()
        val padded = " $combined "
        val out = HashMap<String, Float>()
        for (lex in lexicons) {
            var hits = 0.0
            for (w in lex.titleWords) {
                if (w in tokens) hits += 1.0
            }
            for (p in lex.titlePhrases) {
                if (" $p " in padded) hits += 1.4
            }
            if (hits > 0.0) {
                out[lex.tag] = (0.28 + 0.14 * (hits - 1.0)).toFloat().coerceIn(0.25f, MAX_TITLE_TAG_WEIGHT)
            }
        }
        return out
    }

    /**
     * How well a song's contextual/mood tags align with the current moment of the week
     * (`bucket` 1..8, see [app.vibra.algo.profile.bucketOf]). Returns a value in `-1.0..1.0`,
     * or `0.0` when the song carries no relevant circadian tags.
     */
    fun lyricContextMatch(tags: Map<String, Float>, bucket: Int): Double {
        if (tags.isEmpty() || bucket == GLOBAL_BUCKET) return 0.0
        val affinities: Map<String, Double> =
            when (bucket) {
                // Weekday morning (06–11) & weekend morning (06–11)
                1, 5 -> mapOf(
                    CTX_MORNING to 1.0,
                    "feelgood" to 0.35,
                    CTX_DRIVE to 0.25,
                    CTX_NIGHT to -0.55,
                    "sleep" to -0.45,
                )
                // Weekday day (11–17) & weekend day (11–17)
                2, 6 -> mapOf(
                    CTX_DRIVE to 0.55,
                    "feelgood" to 0.40,
                    CTX_MORNING to 0.30,
                    "workout" to 0.25,
                    CTX_NIGHT to -0.35,
                    "sleep" to -0.55,
                )
                // Weekday evening (17–22)
                3 -> mapOf(
                    CTX_EVENING to 1.0,
                    CTX_DRIVE to 0.45,
                    CTX_RAIN to 0.35,
                    "chill" to 0.30,
                    CTX_NIGHT to 0.20,
                    CTX_MORNING to -0.35,
                )
                // Weekday night (22–06 Sun–Thu): calm, nocturnal, introspective
                4 -> mapOf(
                    CTX_NIGHT to 1.0,
                    CTX_RAIN to 0.45,
                    "chill" to 0.40,
                    "sleep" to 0.45,
                    "sad" to 0.25,
                    CTX_MORNING to -0.60,
                    "workout" to -0.35,
                )
                // Weekend evening (17–22 Sat–Sun)
                7 -> mapOf(
                    CTX_EVENING to 0.85,
                    CTX_WEEKEND to 0.75,
                    "party" to 0.45,
                    CTX_DRIVE to 0.35,
                    "feelgood" to 0.30,
                    CTX_MORNING to -0.35,
                )
                // Weekend night (22–06 Fri–Sat): nocturnal + party/weekend vibe
                8 -> mapOf(
                    CTX_NIGHT to 0.95,
                    CTX_WEEKEND to 0.85,
                    "party" to 0.55,
                    CTX_DRIVE to 0.30,
                    CTX_RAIN to 0.20,
                    CTX_MORNING to -0.60,
                )
                else -> return 0.0
            }

        var weightedSum = 0.0
        var totalWeight = 0.0
        for ((tag, alignment) in affinities) {
            val strength = tags[tag]?.toDouble() ?: continue
            if (strength <= 0.0) continue
            // Circadian ctx:* tags carry full authority; mood tags reinforce gently.
            val authority = if (tag.startsWith("ctx:")) 1.0 else 0.55
            val w = strength * authority
            weightedSum += alignment * w
            totalWeight += w
        }
        if (totalWeight <= 0.0) return 0.0
        // Scale by confidence so a weak title cue (0.28) moves the score gently while full nocturnal
        // lyrics (0.85+) give the full circadian signal.
        val confidence = (totalWeight / 0.65).coerceIn(0.0, 1.0)
        return ((weightedSum / totalWeight) * confidence).coerceIn(-1.0, 1.0)
    }

    private fun normalizeText(input: String): String {
        val decomposed = Normalizer.normalize(input.lowercase(), Normalizer.Form.NFD)
        val ascii = DIACRITICS_REGEX.replace(decomposed, "")
        return NON_WORD_REGEX.replace(ascii, " ").trim()
    }

    private fun countPhraseHits(paddedText: String, phrase: String): Int {
        val needle = " $phrase "
        var count = 0
        var idx = paddedText.indexOf(needle)
        while (idx >= 0) {
            count++
            idx = paddedText.indexOf(needle, idx + needle.length - 1)
        }
        return count
    }
}
