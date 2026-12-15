package com.uch.android.ime

import android.content.Context
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.min

data class KeyPoint(val x: Float, val y: Float)

enum class KeyboardLanguageMode(val label: String, val spacebarText: String) {
    BILINGUAL("EN + Hinglish", "English • Hinglish"),
    ENGLISH("English", "English"),
    HINGLISH("Hinglish", "Hinglish"),
}

/**
 * Offline Gboard-style Spatial Glide (Swipe-to-Type) Decoder, Prefix Autocomplete,
 * Typo Auto-Correct, Contraction Expansion, and Next-Word Predictor.
 * Zero network calls and zero telemetry (UX-07).
 */
class GlideWordEngine(rawEntries: List<Pair<String, Int>>) {

    private data class WordEntry(
        val word: String,
        val freq: Int,
        val logBonus: Float,
        val idealPath: FloatArray, // interleaved [x0, y0, x1, y1, ...] of size SAMPLES * 2
    )

    private val entriesByBucket: Map<Int, List<WordEntry>>
    private val entriesByPrefix2: Map<String, List<WordEntry>>
    private val exactWeights: Map<String, Int>
    private val userBoosts = LinkedHashMap<String, Int>(64, 0.75f, true)

    init {
        val buckets = HashMap<Int, MutableList<WordEntry>>(512)
        val prefixes = HashMap<String, MutableList<WordEntry>>(1024)
        val exact = HashMap<String, Int>(rawEntries.size)

        for ((rawWord, freq) in rawEntries) {
            val w = rawWord.trim().lowercase()
            if (w.isEmpty() || !w.all { it in 'a'..'z' }) continue
            exact[w] = maxOf(exact[w] ?: 0, freq)
            if (w.length < 2) continue

            val first = w.first()
            val last = w.last()
            val key = (first.code shl 8) or last.code
            val path = buildIdealPath(w) ?: continue
            val logBonus = ln(freq.coerceAtLeast(10).toFloat())
            val entry = WordEntry(w, freq, logBonus, path)

            buckets.getOrPut(key) { mutableListOf() }.add(entry)
            val p2 = w.take(2)
            prefixes.getOrPut(p2) { mutableListOf() }.add(entry)
        }

        buckets.values.forEach { list -> list.sortByDescending { it.freq } }
        prefixes.values.forEach { list -> list.sortByDescending { it.freq } }

        entriesByBucket = buckets
        entriesByPrefix2 = prefixes
        exactWeights = exact
    }

    fun learnWord(word: String) {
        val clean = word.trim().lowercase().filter { it in 'a'..'z' }
        if (clean.length in 2..20) {
            userBoosts[clean] = (userBoosts[clean] ?: 0) + 1
            if (userBoosts.size > 200) {
                val eldest = userBoosts.keys.firstOrNull()
                if (eldest != null) userBoosts.remove(eldest)
            }
        }
    }

    /**
     * Decodes a normalized glide gesture trace (each coordinate in 0f..1f across the QWERTY grid)
     * into top ranked candidate words.
     */
    fun decodeGlide(normalizedPoints: List<KeyPoint>, limit: Int = 3): List<String> {
        if (normalizedPoints.size < 2) return emptyList()

        // Ensure pointer actually moved meaningfully across keys
        val totalSpan = pathLength(normalizedPoints)
        if (totalSpan < 0.06f) return emptyList()

        val sample = resampleFlat(normalizedPoints)
        val start = normalizedPoints.first()
        val end = normalizedPoints.last()

        val startKeys = nearestKeys(start, maxCandidates = 3, maxRadius = 0.17f)
        val endKeys = nearestKeys(end, maxCandidates = 3, maxRadius = 0.17f)
        if (startKeys.isEmpty() || endKeys.isEmpty()) return emptyList()

        // Evaluate candidate words from matching (start, end) buckets
        val scored = ArrayList<Pair<String, Float>>(48)
        for ((sc, sDist) in startKeys) {
            for ((ec, eDist) in endKeys) {
                val bucket = entriesByBucket[(sc.code shl 8) or ec.code] ?: continue
                // Top candidates within each bucket (sorted by frequency, check up to 140)
                val maxScan = min(bucket.size, 140)
                for (i in 0 until maxScan) {
                    val cand = bucket[i]
                    val shapeCost = pathShapeDistance(sample, cand.idealPath)
                    if (shapeCost > 0.24f) continue

                    val endpointPenalty = (sDist + eDist) * 0.45f
                    val boost = (userBoosts[cand.word] ?: 0) * 0.015f
                    // Lower score = better fit
                    val score = shapeCost + endpointPenalty - cand.logBonus * 0.0085f - boost
                    scored.add(cand.word to score)
                }
            }
        }

        if (scored.isEmpty()) return emptyList()
        scored.sortBy { it.second }

        val result = ArrayList<String>(limit)
        val seen = HashSet<String>()
        for ((w, _) in scored) {
            val formatted = formatDisplayWord(w)
            if (seen.add(formatted)) {
                result.add(formatted)
                if (result.size >= limit) break
            }
        }
        return result
    }

    /**
     * Computes top Gboard-style suggestions while typing letter-by-letter:
     * - First slot prefers exact/auto-correct if typo detected or highest prefix completion
     * - Returns up to 3 suggestions cleanly formatted (e.g. "i" -> "I", "dont" -> "don't").
     */
    fun suggestForTyping(prefix: String, limit: Int = 3): List<String> {
        val clean = prefix.lowercase().filter { it in 'a'..'z' }
        if (clean.isEmpty()) return emptyList()

        // Direct known contraction or single-letter "i"
        CONTRACTIONS[clean]?.let { contracted ->
            val rest = findPrefixMatches(clean, limit - 1).filter { !it.equals(contracted, ignoreCase = true) }
            return (listOf(contracted) + rest).take(limit)
        }

        val matches = findPrefixMatches(clean, limit + 2)
        if (matches.isNotEmpty()) {
            val formatted = matches.map { formatDisplayWord(it) }.distinct()
            return formatted.take(limit)
        }

        // Typo recovery when no prefix matches
        val corrected = findClosestCorrection(clean)
        if (corrected != null) {
            return listOf(formatDisplayWord(corrected))
        }
        return emptyList()
    }

    fun suggestNextWord(previousWord: String?, limit: Int = 3): List<String> {
        val prev = previousWord?.trim()?.lowercase()?.filter { it in 'a'..'z' }.orEmpty()
        if (prev.isEmpty()) return listOf("Hi", "Haan", "Thanks")
        NEXT_WORD_BIGRAMS[prev]?.let { return it.take(limit) }
        return listOf("the", "hai", "and")
    }

    fun maybeAutoCorrectOnSpace(typedWord: String): String? {
        val clean = typedWord.lowercase()
        CONTRACTIONS[clean]?.let { return it }
        if (clean.length < 2) return null
        if (exactWeights.containsKey(clean)) {
            return if (clean == "i") "I" else null
        }
        return findClosestCorrection(clean)?.let { formatDisplayWord(it) }
    }

    private fun findPrefixMatches(clean: String, limit: Int): List<String> {
        if (clean.length == 1) {
            return when (clean) {
                "i" -> listOf("I", "in", "is")
                "a" -> listOf("a", "and", "acha")
                "t" -> listOf("the", "to", "theek")
                "h" -> listOf("hai", "hello", "haan")
                "k" -> listOf("kya", "kar", "kal")
                "n" -> listOf("nahi", "not", "now")
                "b" -> listOf("bhai", "bhi", "be")
                "y" -> listOf("you", "yaar", "yes")
                "w" -> listOf("we", "with", "what")
                "s" -> listOf("sab", "so", "sorry")
                "m" -> listOf("main", "me", "my")
                else -> entriesByPrefix2.keys
                    .filter { it.startsWith(clean) }
                    .flatMap { entriesByPrefix2[it].orEmpty().take(3) }
                    .sortedByDescending { it.freq + (userBoosts[it.word] ?: 0) * 500 }
                    .map { it.word }
                    .distinct()
                    .take(limit)
            }
        }
        val bucket = entriesByPrefix2[clean.take(2)].orEmpty()
        val exact = if (exactWeights.containsKey(clean)) listOf(clean) else emptyList()
        val comps = bucket.asSequence()
            .filter { it.word.startsWith(clean) && it.word != clean }
            .sortedByDescending { it.freq + (userBoosts[it.word] ?: 0) * 500 }
            .map { it.word }
            .take(limit)
            .toList()
        return (exact + comps).distinct().take(limit)
    }

    private fun findClosestCorrection(typo: String): String? {
        val p1 = typo.first()
        val neighbors = nearestKeys(KEY_COORDS[p1] ?: return null, maxCandidates = 3, maxRadius = 0.17f).map { it.first }
        var bestWord: String? = null
        var bestScore = Int.MIN_VALUE

        for (startChar in neighbors) {
            val candBuckets = entriesByPrefix2.entries
                .asSequence()
                .filter { it.key.startsWith(startChar) }
                .flatMap { it.value.asSequence().take(120) }
            for (cand in candBuckets) {
                if (abs(cand.word.length - typo.length) > 1) continue
                val dist = editDistance1OrTransposition(typo, cand.word)
                if (dist in 1..2) {
                    val s = cand.freq - dist * 2500
                    if (s > bestScore) {
                        bestScore = s
                        bestWord = cand.word
                    }
                }
            }
        }
        return bestWord
    }

    private fun formatDisplayWord(w: String): String = CONTRACTIONS[w] ?: if (w == "i") "I" else w

    companion object {
        private const val SAMPLES = 24

        // Exact normalized center coordinates matching UCH QWERTY Row 1 (10), Row 2 (9 centered), Row 3 (7 centered)
        val KEY_COORDS: Map<Char, KeyPoint> = buildMap {
            val r1 = "qwertyuiop"
            r1.forEachIndexed { idx, ch ->
                put(ch, KeyPoint((idx + 0.5f) / 10f, 0.165f))
            }
            val r2 = "asdfghjkl"
            r2.forEachIndexed { idx, ch ->
                put(ch, KeyPoint((idx + 1.0f) / 10f, 0.500f))
            }
            val r3 = "zxcvbnm"
            r3.forEachIndexed { idx, ch ->
                put(ch, KeyPoint((idx + 2.0f) / 10f, 0.835f))
            }
        }

        private val CONTRACTIONS = mapOf(
            "im" to "I'm",
            "ill" to "I'll",
            "ive" to "I've",
            "dont" to "don't",
            "didnt" to "didn't",
            "doesnt" to "doesn't",
            "cant" to "can't",
            "couldnt" to "couldn't",
            "wont" to "won't",
            "wouldnt" to "wouldn't",
            "isnt" to "isn't",
            "arent" to "aren't",
            "wasnt" to "wasn't",
            "havent" to "haven't",
            "youre" to "you're",
            "theyre" to "they're",
            "thats" to "that's",
            "whats" to "what's",
            "hes" to "he's",
            "shes" to "she's",
        )

        private val NEXT_WORD_BIGRAMS = mapOf(
            "i" to listOf("am", "will", "have"),
            "hi" to listOf("there", "team", "how"),
            "hey" to listOf("there", "how", "are"),
            "hello" to listOf("there", "everyone", "how"),
            "good" to listOf("morning", "night", "luck"),
            "thank" to listOf("you", "goodness", "God"),
            "thanks" to listOf("so", "for", "a"),
            "how" to listOf("are", "is", "was"),
            "are" to listOf("you", "we", "they"),
            "see" to listOf("you", "the", "if"),
            "let" to listOf("me", "us", "them"),
            "please" to listOf("send", "check", "let"),
            "can" to listOf("you", "we", "i"),
            "will" to listOf("be", "send", "check"),
            "on" to listOf("the", "my", "time"),
            "in" to listOf("the", "a", "my"),
            "for" to listOf("the", "you", "sure"),
            // Hinglish next-word predictions
            "kya" to listOf("hai", "kar", "hua"),
            "kaise" to listOf("ho", "hain", "hua"),
            "kahan" to listOf("ho", "hai", "gaye"),
            "theek" to listOf("hai", "hoon", "tha"),
            "thik" to listOf("hai", "hu", "tha"),
            "haan" to listOf("bhai", "theek", "bilkul"),
            "nahi" to listOf("hai", "yaar", "pata"),
            "nhi" to listOf("hai", "yaar", "pata"),
            "acha" to listOf("theek", "suno", "hai"),
            "accha" to listOf("theek", "suno", "hai"),
            "bhai" to listOf("kya", "sun", "kal"),
            "kal" to listOf("milte", "subah", "tak"),
            "abhi" to listOf("aaya", "tak", "kar"),
            "pata" to listOf("nahi", "hai", "chala"),
            "kar" to listOf("raha", "rahe", "liya"),
            "raha" to listOf("hoon", "hai", "tha"),
            "rahe" to listOf("ho", "hain", "the"),
        )

        fun loadFromAssets(
            context: Context,
            languageMode: KeyboardLanguageMode = KeyboardLanguageMode.BILINGUAL,
        ): GlideWordEngine {
            val entries = ArrayList<Pair<String, Int>>(20500)
            if (languageMode == KeyboardLanguageMode.BILINGUAL || languageMode == KeyboardLanguageMode.ENGLISH) {
                readAssetLexicon(context, "en_words.txt", entries)
            }
            if (languageMode == KeyboardLanguageMode.BILINGUAL || languageMode == KeyboardLanguageMode.HINGLISH) {
                readAssetLexicon(context, "hinglish_words.txt", entries)
            }
            return GlideWordEngine(entries)
        }

        private fun readAssetLexicon(
            context: Context,
            assetName: String,
            target: MutableList<Pair<String, Int>>,
        ) {
            runCatching {
                context.assets.open(assetName).bufferedReader().useLines { lines ->
                    lines.forEach { line ->
                        val tab = line.indexOf('\t')
                        if (tab > 0) {
                            val w = line.substring(0, tab)
                            val f = line.substring(tab + 1).toIntOrNull() ?: 300
                            target.add(w to f)
                        }
                    }
                }
            }
        }

        private fun buildIdealPath(word: String): FloatArray? {
            val dedup = ArrayList<KeyPoint>(word.length)
            var prev = '\u0000'
            for (ch in word) {
                if (ch == prev) continue
                prev = ch
                val pt = KEY_COORDS[ch] ?: return null
                dedup.add(pt)
            }
            if (dedup.size == 1) {
                val p = dedup[0]
                dedup.add(KeyPoint(p.x + 0.001f, p.y))
            }
            return resampleFlat(dedup)
        }

        private fun pathLength(pts: List<KeyPoint>): Float {
            var total = 0f
            for (i in 1 until pts.size) {
                total += hypot(pts[i].x - pts[i - 1].x, pts[i].y - pts[i - 1].y)
            }
            return total
        }

        private fun resampleFlat(pts: List<KeyPoint>): FloatArray {
            val out = FloatArray(SAMPLES * 2)
            if (pts.isEmpty()) return out
            if (pts.size == 1) {
                for (i in 0 until SAMPLES) {
                    out[i * 2] = pts[0].x
                    out[i * 2 + 1] = pts[0].y
                }
                return out
            }

            val cum = FloatArray(pts.size)
            for (i in 1 until pts.size) {
                cum[i] = cum[i - 1] + hypot(pts[i].x - pts[i - 1].x, pts[i].y - pts[i - 1].y)
            }
            val totalLen = cum.last()
            if (totalLen <= 1e-5f) {
                for (i in 0 until SAMPLES) {
                    out[i * 2] = pts[0].x
                    out[i * 2 + 1] = pts[0].y
                }
                return out
            }

            var seg = 0
            for (i in 0 until SAMPLES) {
                val target = (i.toFloat() / (SAMPLES - 1)) * totalLen
                while (seg < pts.size - 2 && cum[seg + 1] < target) {
                    seg++
                }
                val segLen = (cum[seg + 1] - cum[seg]).coerceAtLeast(1e-5f)
                val t = ((target - cum[seg]) / segLen).coerceIn(0f, 1f)
                out[i * 2] = pts[seg].x + (pts[seg + 1].x - pts[seg].x) * t
                out[i * 2 + 1] = pts[seg].y + (pts[seg + 1].y - pts[seg].y) * t
            }
            return out
        }

        private fun pathShapeDistance(a: FloatArray, b: FloatArray): Float {
            var sum = 0f
            for (i in 0 until SAMPLES) {
                val dx = a[i * 2] - b[i * 2]
                val dy = a[i * 2 + 1] - b[i * 2 + 1]
                sum += hypot(dx, dy)
            }
            return sum / SAMPLES
        }

        private fun nearestKeys(pt: KeyPoint, maxCandidates: Int, maxRadius: Float): List<Pair<Char, Float>> {
            val all = ArrayList<Pair<Char, Float>>(KEY_COORDS.size)
            for ((ch, kpt) in KEY_COORDS) {
                val d = hypot(pt.x - kpt.x, pt.y - kpt.y)
                if (d <= maxRadius) all.add(ch to d)
            }
            all.sortBy { it.second }
            return all.take(maxCandidates)
        }

        private fun editDistance1OrTransposition(a: String, b: String): Int {
            if (a == b) return 0
            if (a.length == b.length) {
                var diffs = 0
                val diffIdx = IntArray(3)
                for (i in a.indices) {
                    if (a[i] != b[i]) {
                        if (diffs >= 2) return 99
                        diffIdx[diffs++] = i
                    }
                }
                if (diffs == 1) return 1
                if (diffs == 2 && diffIdx[1] == diffIdx[0] + 1 && a[diffIdx[0]] == b[diffIdx[1]] && a[diffIdx[1]] == b[diffIdx[0]]) {
                    return 1 // classic adjacent swap ("teh" -> "the")
                }
                return diffs
            }
            // Insertion / deletion check for distance 1
            val (shorter, longer) = if (a.length < b.length) a to b else b to a
            if (longer.length - shorter.length != 1) return 99
            var i = 0
            var j = 0
            var skipped = false
            while (i < shorter.length && j < longer.length) {
                if (shorter[i] == longer[j]) {
                    i++; j++
                } else {
                    if (skipped) return 99
                    skipped = true
                    j++
                }
            }
            return 1
        }
    }
}
