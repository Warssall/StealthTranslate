package com.stealthtranslate.core.langdetect

import com.stealthtranslate.core.model.Language
import com.stealthtranslate.core.model.Languages
import java.text.Normalizer

data class DetectionCandidate(
    val language: Language,
    val score: Double,
)

data class DetectionResult(
    val language: Language?,
    val confidence: Double,
    val candidates: List<DetectionCandidate>,
) {
    val isReliable: Boolean get() = language != null && confidence >= 0.55
}

/**
 * Offline language detector combining Unicode-script classification with
 * stopword/bigram scoring for Latin-script languages.
 *
 * Pure Kotlin: no model files, no network, no third-party libraries. Accuracy is
 * strongest on sentences and paragraph-level text; very short inputs return a
 * low confidence so the UI can ask the user to confirm.
 */
object LanguageDetector {

    private const val MIN_CHARS_FOR_NGRAMS = 8

    fun detect(text: String, candidates: List<Language> = Languages.ALL): DetectionResult {
        val normalized = Normalizer.normalize(text.trim(), Normalizer.Form.NFC)
        if (normalized.isEmpty()) return DetectionResult(null, 0.0, emptyList())

        val codePoints = normalized.codePoints().toArray()
        val classified = classifyScripts(codePoints)
        if (classified.scriptCount == 0) {
            // Digits/punctuation only.
            return DetectionResult(null, 0.0, emptyList())
        }

        val allowed = candidates.toSet()

        // 1) Non-Latin dominant scripts decide directly (with zh/ja/zh-TW refinement).
        val dominantNonLatin = classified.scripts.entries
            .filter { it.key != ScriptClass.LATIN && it.key != ScriptClass.COMMON }
            .maxByOrNull { it.value }
        val dominantShare = (dominantNonLatin?.value ?: 0).toDouble() / codePoints.size
        if (dominantNonLatin != null && dominantShare >= 0.40) {
            val byScript = pickByScript(classified, dominantNonLatin.key, allowed)
            if (byScript != null) {
                val confidence = (0.60 + dominantShare * 0.40).coerceAtMost(0.99)
                return DetectionResult(
                    language = byScript,
                    confidence = confidence,
                    candidates = listOf(DetectionCandidate(byScript, confidence)),
                )
            }
        }

        // 2) Latin (or mixed) scoring with lexical profiles.
        val scored = scoreLatinCandidates(normalized, allowed)
        if (scored.isEmpty()) return DetectionResult(null, 0.0, emptyList())

        val best = scored.first()
        val runnerUp = scored.getOrNull(1)?.score ?: 0.0
        val confidence = when {
            best.score <= 0 -> 0.0
            codePoints.size < MIN_CHARS_FOR_NGRAMS -> (best.score / 40.0).coerceAtMost(0.45)
            else -> {
                val margin = (best.score - runnerUp) / best.score
                (0.50 + margin * 0.9).coerceIn(0.30, 0.98)
            }
        }
        return DetectionResult(best.language, confidence, scored)
    }

    // ---------------------------------------------------------------------
    // Script classification
    // ---------------------------------------------------------------------

    private enum class ScriptClass {
        LATIN, CYRILLIC, GREEK, ARABIC, HEBREW, HAN, KANA, HANGUL,
        DEVANAGARI, THAI, ARMENIAN, GEORGIAN, BENGALI, TAMIL, COMMON, OTHER,
    }

    private class ScriptBag {
        val scripts = HashMap<ScriptClass, Int>()
        var kanaCount = 0
        var scriptCount = 0
        fun add(cls: ScriptClass, n: Int = 1) {
            scripts[cls] = (scripts[cls] ?: 0) + n
            scriptCount += n
        }
    }

    private fun classifyScripts(codePoints: IntArray): ScriptBag {
        val bag = ScriptBag()
        for (cp in codePoints) {
            if (Character.isWhitespace(cp) || Character.isDigit(cp)) continue
            val cls = when (Character.UnicodeScript.of(cp)) {
                Character.UnicodeScript.LATIN -> ScriptClass.LATIN
                Character.UnicodeScript.CYRILLIC -> ScriptClass.CYRILLIC
                Character.UnicodeScript.GREEK -> ScriptClass.GREEK
                Character.UnicodeScript.ARABIC -> ScriptClass.ARABIC
                Character.UnicodeScript.HEBREW -> ScriptClass.HEBREW
                Character.UnicodeScript.HAN -> ScriptClass.HAN
                Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA -> {
                    bag.kanaCount++
                    ScriptClass.KANA
                }
                Character.UnicodeScript.HANGUL -> ScriptClass.HANGUL
                Character.UnicodeScript.DEVANAGARI -> ScriptClass.DEVANAGARI
                Character.UnicodeScript.THAI -> ScriptClass.THAI
                Character.UnicodeScript.ARMENIAN -> ScriptClass.ARMENIAN
                Character.UnicodeScript.GEORGIAN -> ScriptClass.GEORGIAN
                Character.UnicodeScript.BENGALI -> ScriptClass.BENGALI
                Character.UnicodeScript.TAMIL -> ScriptClass.TAMIL
                Character.UnicodeScript.COMMON, Character.UnicodeScript.INHERITED -> ScriptClass.COMMON
                else -> ScriptClass.OTHER
            }
            bag.add(cls)
        }
        return bag
    }

    private fun pickByScript(bag: ScriptBag, script: ScriptClass, allowed: Set<Language>): Language? {
        fun pick(vararg codes: String): Language? =
            codes.firstNotNullOfOrNull { code ->
                Languages.find(code)?.takeIf { it in allowed }
            }

        return when (script) {
            ScriptClass.KANA -> pick("ja")
            ScriptClass.HANGUL -> pick("ko")
            ScriptClass.HAN -> {
                // Kana present -> Japanese even when Han dominates (mixed JP text).
                if (bag.kanaCount > 0) pick("ja") else pickTraditionalOrSimplified(allowed)
            }
            ScriptClass.CYRILLIC -> pick("ru", "uk", "bg", "sr", "kk")
            ScriptClass.GREEK -> pick("el")
            ScriptClass.ARABIC -> pick("ar", "fa", "ur")
            ScriptClass.HEBREW -> pick("he")
            ScriptClass.DEVANAGARI -> pick("hi", "ne", "mr")
            ScriptClass.THAI -> pick("th")
            ScriptClass.ARMENIAN -> pick("hy")
            ScriptClass.GEORGIAN -> pick("ka")
            ScriptClass.BENGALI -> pick("bn")
            ScriptClass.TAMIL -> pick("ta")
            else -> null
        }
    }

    private val traditionalMarkers = setOf(
        '們', '這', '個', '從', '對', '時', '來', '說', '會', '學', '國', '樣', '點',
        '為', '與', '業', '發', '後', '前', '體', '萬', '與', '機', '長', '門', '問',
        '東', '車', '馬', '魚', '鳥', '風', '飛', '電', '話', '語', '讓', '幾', '處',
    )
    private val simplifiedMarkers = setOf(
        '们', '这', '个', '从', '对', '时', '来', '说', '会', '学', '国', '样', '点',
        '为', '与', '业', '发', '后', '体', '万', '机', '长', '门', '问', '东', '车',
        '马', '鱼', '鸟', '风', '飞', '电', '话', '语', '让', '几', '处',
    )

    private fun pickTraditionalOrSimplified(allowed: Set<Language>): Language? {
        val tw = Languages.find("zh-TW")?.takeIf { it in allowed }
        val zh = Languages.find("zh")?.takeIf { it in allowed }
        // Without sample characters we cannot tell; prefer Simplified default.
        return zh ?: tw
    }

    private fun refineHan(text: String, allowed: Set<Language>): Language? {
        var traditional = 0
        var simplified = 0
        for (c in text) {
            if (c in traditionalMarkers) traditional++
            if (c in simplifiedMarkers) simplified++
        }
        return when {
            traditional > simplified && allowed.contains(Languages.find("zh-TW")) ->
                Languages.find("zh-TW")
            else -> Languages.find("zh")?.takeIf { it in allowed } ?: Languages.find("zh-TW")
        }
    }

    // ---------------------------------------------------------------------
    // Latin lexical scoring
    // ---------------------------------------------------------------------

    private fun scoreLatinCandidates(text: String, allowed: Set<Language>): List<DetectionCandidate> {
        val lower = text.lowercase()
        val words = WORD_SPLIT.split(lower).filter { it.length > 1 }
        val compact = lower.filter { it.isLetter() }
        if (words.isEmpty() && compact.length < MIN_CHARS_FOR_NGRAMS) return emptyList()

        val bigramText = compact.replace(" ", "")

        val results = ArrayList<DetectionCandidate>()
        for ((code, profile) in PROFILES) {
            val language = Languages.find(code) ?: continue
            if (language !in allowed) continue
            if (language.code.startsWith("zh")) continue // handled by script/refineHan

            var score = 0.0
            for (word in words) {
                if (word in profile.stopwords) score += 5.0
            }
            // Character bigram hits, length-normalised.
            var hits = 0
            if (bigramText.length >= 4) {
                for (i in 0 until bigramText.length - 1) {
                    val bg = bigramText.substring(i, i + 2)
                    if (bg in profile.bigrams) hits++
                }
                score += (hits.toDouble() / bigramText.length) * profile.bigramScale * 0.5
            }
            // Distinctive letters bonus.
            for (ch in profile.distinctive) {
                if (ch in compact) score += 2.0
            }
            if (score > 0) results.add(DetectionCandidate(language, score))
        }

        results.sortByDescending { it.score }

        // Han-based refinement when Latin score is meaningless (rare mixed text).
        if (results.isEmpty() && '一' <= text.lastOrNull()!!.let { it }) {
            val refined = refineHan(text, allowed)
            if (refined != null) return listOf(DetectionCandidate(refined, 1.0))
        }
        return results
    }

    private class Profile(
        val stopwords: Set<String>,
        val bigrams: Set<String>,
        val distinctive: String,
        val bigramScale: Double = 60.0,
    )

    private val WORD_SPLIT = Regex("[^\\p{L}\\p{N}']+")

    private fun profile(stopwords: String, bigrams: String, distinctive: String, scale: Double = 60.0): Profile {
        val bigramSet = HashSet<String>()
        for (token in bigrams.split(' ')) {
            when {
                token.isEmpty() -> Unit
                token.length == 2 -> bigramSet.add(token)
                token.length > 2 -> {
                    // Expand longer tokens into their overlapping bigrams so that
                    // word-shaped profiles ("che del per") contribute real pairs.
                    for (i in 0 until token.length - 1) {
                        bigramSet.add(token.substring(i, i + 2))
                    }
                }
            }
        }
        return Profile(
            stopwords = stopwords.split(' ').filter { it.isNotEmpty() }.toSet(),
            bigrams = bigramSet,
            distinctive = distinctive,
            bigramScale = scale,
        )
    }

    private val PROFILES: Map<String, Profile> = mapOf(
        "en" to profile(
            "the of and to in is that for it on with as was be by an not are this from or have has but they we you all can one more so what about up out if my no when them than his her its their".trim(),
            "th he in re er an on ou ea ti te al or st of ar en at it is or".trim(),
            "", 70.0,
        ),
        "es" to profile(
            "que de la el en y los del las un por con no una es al lo como mas pero sus le ya o este si porque esta entre cuando muy sin sobre tambien tiene encuentran manera algunos unos solo tan contra cada tanto durante desde esta vez hasta pasar otro tambien entre cuando".trim(),
            "de la el en qu es ac pa co un ue ar os ad or as".trim(),
            "ñ", 70.0,
        ),
        "fr" to profile(
            "le de la les des un une et en est que qui dans ce ne pas pour sur avec plus se du au aux il elle on nous vous ils elles sont etre avoir ce cette ces son sa ses leur leur".trim(),
            "es le de en re que les des ent une son dan".trim(),
            "àâçéèêëîïôùûüœ", 70.0,
        ),
        "de" to profile(
            "der die das und ist von den dem ein eine nicht mit sich auch auf für im den zu als an aus er es by wie einem dieser wieder kein keine".trim(),
            "en ch ge sc he das die der und ein".trim(),
            "äöüß", 70.0,
        ),
        "it" to profile(
            "che di e il la le un con per non si sono che nel della dei delle questo questa".trim(),
            "che del ell per con int".trim(),
            "àèéìòù", 65.0,
        ),
        "pt" to profile(
            "de que não os uma as com para no uma é dos na mais as por seu sua ao aos".trim(),
            "de quã os as nt co".trim(),
            "ãõç", 70.0,
        ),
        "ca" to profile(
            "els les de que i en un el per amb es no una com al del".trim(),
            "els que amb del els ent".trim(),
            "·àèéíòóúïè", 65.0,
        ),
        "gl" to profile(
            "que de os as unha un no na e con para por non máis".trim(),
            "que ent os as ade".trim(),
            "ñ", 60.0,
        ),
        "eu" to profile(
            "eta da ez du zu den bat daiteke izan zeniteke hau hori".trim(),
            "eta ar at za ak".trim(),
            "ç", 55.0,
        ),
        "nl" to profile(
            "de het een van en is niet dat ik op te met voor als je".trim(),
            "en de he et in".trim(),
            "ij", 65.0,
        ),
        "pl" to profile(
            "nie jest się że i w na do to co jak ale za od po".trim(),
            "nie się przy sta".trim(),
            "ąćęłńóśźż", 75.0,
        ),
        "ro" to profile(
            "de și în care este la ce un o să nu mai ca să".trim(),
            "re ea în st".trim(),
            "ăâîșț", 75.0,
        ),
        "tr" to profile(
            "ve bir için gibi değil bu da de ile çok daha".trim(),
            "bi in er".trim(),
            "çğıöşüİ", 70.0,
        ),
        "vi" to profile(
            "của là các và trong không được một những cho có".trim(),
            "củ nh ng th".trim(),
        "ăâđêôơư", 65.0,
        ),
        "id" to profile(
            "yang dan di ke tidak dari untuk dengan ini itu pada".trim(),
            "yan ng un".trim(),
            "", 60.0,
        ),
        "cs" to profile(
            "a je že se na ve do které to ale jak pro".trim(),
            "st ň př".trim(),
            "ěščřžýáíéúůďťň", 75.0,
        ),
        "sk" to profile(
            "a je že sa na do pre ako alebo ktoré".trim(),
            "st ov ák".trim(),
            "äčĺĺšŕžýáíéú", 70.0,
        ),
        "sl" to profile(
            "in je da se v na za ki ter ali".trim(),
            "in je se".trim(),
            "čšž", 65.0,
        ),
        "hr" to profile(
            "i je u da se na za iz su kao ali".trim(),
            "je ij ov".trim(),
            "čćžšđ", 65.0,
        ),
        "hu" to profile(
            "és hogy nem egy az de is meg vagy mint".trim(),
            "eg az".trim(),
            "áéíóöőúű", 75.0,
        ),
        "fi" to profile(
            "ja on ei että se on oli vain kun".trim(),
            "in st".trim(),
            "äö", 65.0,
        ),
        "sv" to profile(
            "och att det är en den inte med för som".trim(),
            "och att".trim(),
            "åä", 65.0,
        ),
        "da" to profile(
            "og at den det er en ikke med for".trim(),
            "og en er".trim(),
            "åæø", 65.0,
        ),
        "no" to profile(
            "og er den det ikke med for som".trim(),
            "og er".trim(),
            "åæø", 65.0,
        ),
        "is" to profile(
            "og að er það í á ekki með fyrir".trim(),
            "og er".trim(),
            "þðæ", 60.0,
        ),
        "lt" to profile(
            "ir yra kad ne su dėl iš".trim(),
            "is".trim(),
            "ąčęėįšųūž", 70.0,
        ),
        "lv" to profile(
            "un ir ka ar no uz par".trim(),
            "un ir".trim(),
            "āčēģīķļņšūž", 70.0,
        ),
        "et" to profile(
            "ja on ei et see ka kuid".trim(),
            "ja on".trim(),
            "äõüšž", 65.0,
        ),
        "fil" to profile(
            "ang ng mga na at sa ako ikaw siya kami kayo sila".trim(),
            "ang mga".trim(),
            "", 60.0,
        ),
        "af" to profile(
            "die van 'n is en te met op in nie".trim(),
            "die van".trim(),
            "", 60.0,
        ),
        "cy" to profile(
            "yn y yr a o i ac fe".trim(),
            "yn yr".trim(),
            "", 55.0,
        ),
    )

    /** Public helper used by tests and by the UI to score arbitrary candidate sets. */
    fun scoreAll(text: String, candidates: List<Language>): List<DetectionCandidate> =
        detect(text, candidates).candidates

    /** True when the text contains Han characters (used to gate zh-TW refinement). */
    fun containsHan(text: String): Boolean = text.any { ch ->
        Character.UnicodeScript.of(ch.code) == Character.UnicodeScript.HAN
    }

    internal fun refineHanForTest(text: String, allowed: Set<Language>): Language? =
        refineHan(text, allowed)
}
