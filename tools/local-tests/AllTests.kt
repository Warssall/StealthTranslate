import com.stealthtranslate.core.domain.Glossary
import com.stealthtranslate.core.domain.GlossaryApplier
import com.stealthtranslate.core.domain.GlossaryEntry
import com.stealthtranslate.core.domain.InstalledModels
import com.stealthtranslate.core.domain.TranslationChunker
import com.stealthtranslate.core.domain.TranslationPrompt
import com.stealthtranslate.core.domain.TranslationRouter
import com.stealthtranslate.core.json.Json
import com.stealthtranslate.core.json.JsonValue
import com.stealthtranslate.core.langdetect.LanguageDetector
import com.stealthtranslate.core.model.EngineChoice
import com.stealthtranslate.core.model.EngineKind
import com.stealthtranslate.core.model.EnginePolicy
import com.stealthtranslate.core.model.Languages
import com.stealthtranslate.core.model.TranslationException
import com.stealthtranslate.core.model.TranslationRequest
import com.stealthtranslate.core.model.TranslationStyle
import com.stealthtranslate.core.model.WarningCode
import com.stealthtranslate.core.text.CsvCodec
import com.stealthtranslate.core.text.MarkdownCodec
import com.stealthtranslate.core.text.PlaceholderProtector
import com.stealthtranslate.core.text.Segmenter
import com.stealthtranslate.core.text.Subtitles
import com.stealthtranslate.core.text.XmlScanner
import com.stealthtranslate.core.text.ZipArchive
import com.stealthtranslate.core.text.OfficeDocuments
import com.stealthtranslate.core.security.AesGcmVault
import com.stealthtranslate.core.security.EncryptedFileStore
import com.stealthtranslate.core.security.FileKeychainStore
import com.stealthtranslate.core.security.PinVerifier
import com.stealthtranslate.core.data.ConnectionEvent
import com.stealthtranslate.core.data.FileConnectionLog
import com.stealthtranslate.core.data.FileFavoritesRepository
import com.stealthtranslate.core.data.FileGlossaryRepository
import com.stealthtranslate.core.data.FileHistoryRepository
import com.stealthtranslate.core.data.FileSettingsRepository
import com.stealthtranslate.core.data.FavoriteEntry
import com.stealthtranslate.core.data.HistoryEntry
import com.stealthtranslate.core.data.JsonFileStore
import com.stealthtranslate.core.domain.TranslationEngine
import com.stealthtranslate.core.model.TranslationResult
import com.stealthtranslate.engine.router.TranslationService
import java.io.File
import java.nio.file.Files

private var passed = 0
private val failures = ArrayList<String>()

private fun check(name: String, block: () -> Unit) {
    try {
        block()
        passed++
        println("  ok   $name")
    } catch (t: Throwable) {
        failures.add("$name -> ${t.message}")
        println("  FAIL $name -> ${t.message}")
    }
}

private fun assertTrue(condition: Boolean, message: String = "expected true") {
    if (!condition) throw AssertionError(message)
}

private fun assertEquals(expected: Any?, actual: Any?, message: String = "") {
    if (expected != actual) throw AssertionError("$message expected=<$expected> actual=<$actual>")
}

private fun detect(text: String) = LanguageDetector.detect(text)

fun main() {
    jsonTests()
    languageTests()
    detectTests()
    routerTests()
    promptGlossaryTests()
    textTests()
    subtitleCsvTests()
    markdownXmlTests()
    officeTests()
    securityTests()
    dataTests()
    serviceTests()

    println()
    println("passed=$passed failed=${failures.size}")
    if (failures.isNotEmpty()) {
        failures.forEach { println("FAILED: $it") }
        kotlin.system.exitProcess(1)
    }
}

// ---------------------------------------------------------------- JSON

private fun jsonTests() {
    println("== json ==")
    check("parse roundtrip") {
        val src = """{"a":1,"b":"x\ny","c":[true,false,null],"d":{"e":2.5}}"""
        val v = Json.parse(src)
        val out = Json.write(v)
        assertEquals(src, out)
    }
    check("unicode escapes and surrogates") {
        val v = Json.parse(""""A 😀 \u0041"""")
        assertEquals("A 😀 A", v.asString())
    }
    check("pretty writer is parseable") {
        val v = Json.parse("""{"list":[1,2,3],"s":"q\"q"}""")
        assertEquals(v, Json.parse(Json.writePretty(v)))
    }
    check("errors are reported") {
        var threw = false
        try { Json.parse("""{"a":}""") } catch (_: Exception) { threw = true }
        assertTrue(threw, "malformed json must throw")
    }
    check("typed accessors") {
        val o = Json.parse("""{"n":42,"s":"hi","b":true,"arr":["x"],"obj":{"k":1}}""").asObj()
        assertEquals(42, o.int("n"))
        assertEquals("hi", o.string("s"))
        assertEquals(true, o.bool("b"))
        assertEquals(listOf("x"), o.strList("arr"))
        assertEquals(1, o.obj("obj")?.int("k"))
    }
}

// ---------------------------------------------------------------- languages

private fun languageTests() {
    println("== languages ==")
    check("priority languages present") {
        for (code in listOf("es", "en", "fr", "de", "it", "pt", "ca", "gl", "eu", "nl", "pl", "ro", "ru", "uk", "ar", "he", "zh", "ja", "ko", "hi", "tr", "el", "sv", "no", "fi", "da", "cs", "hu", "la")) {
            assertTrue(Languages.find(code) != null, "missing $code")
        }
    }
    check("rtl flags") {
        assertTrue(Languages.require("ar").isRtl)
        assertTrue(Languages.require("he").isRtl)
        assertTrue(!Languages.require("es").isRtl)
    }
    check("region fallback") {
        assertEquals("pt", Languages.find("pt-BR")?.baseCode)
        assertEquals("zh", Languages.find("zh-CN")?.baseCode)
    }
    check("unique codes") {
        val codes = Languages.ALL.map { it.code.lowercase() }
        assertEquals(codes.size, codes.toSet().size, "duplicate codes")
    }
}

// ---------------------------------------------------------------- detection

private fun detectTests() {
    println("== langdetect ==")
    val samples = mapOf(
        "en" to "The quick brown fox jumps over the lazy dog while the children are playing in the garden.",
        "es" to "El rápido zorro marrón salta sobre el perro perezoso mientras los niños juegan en el jardín.",
        "fr" to "Le renard brun rapide saute par-dessus le chien pendants que les enfants jouent dans le jardin.",
        "de" to "Der schnelle braune Fuchs springt über den faulen Hund während die Kinder im Garten spielen.",
        "it" to "La volpe marrone veloce salta sopra il cane pigro mentre i bambini giocano nel giardino.",
        "pt" to "A rápida raposa marrom salta sobre o cão preguiçoso enquanto as crianças brincam no jardim.",
        "nl" to "De snelle bruine vos springt over de luide hond terwijl de kinderen in de tuin spelen.",
        "pl" to "Szybki brązowy lis skacze nad leniwym psem podczas gdy dzieci bawią się w ogrodzie.",
        "ru" to "Быстрая коричневая лиса перепрыгивает через ленивую собаку, пока дети играют в саду.",
        "ar" to "الثعلب البني السريع يقفز فوق الكلب الكسول بينما يلعب الأطفال في الحديقة.",
        "he" to "השועל החום הקפוץ קופץ מעל הכלב העצלן בעוד הילדים משחקים בגן.",
        "zh" to "那只敏捷的棕色狐狸跳过懒狗，孩子们正在花园里玩耍。",
        "ja" to "茶色の素早いキツネが怠け者の犬を飛び越え、子供たちは庭で遊んでいる。",
        "ko" to "빠른 갈색 여우가 게으른 개를 뛰어넘고 아이들은 정원에서 놀고 있다.",
        "tr" to "Hızlı kahverengi tilki tembel köpeğin üzerinden atlararken çocuklar bahçede oynuyor.",
        "el" to "Η γρήγορη καφέ αλεπού πηδά πάνω από τον τεμπέλη σκύλο ενώ τα παιδιά παίζουν στον κήπο.",
    )
    for ((code, sample) in samples) {
        check("detect $code") {
            val result = detect(sample)
            assertEquals(code, result.language?.baseCode, "text=${sample.take(40)} candidates=${result.candidates.take(3)}")
            assertTrue(result.confidence >= 0.5, "confidence=${result.confidence}")
        }
    }
    check("detect latin short phrase es") {
        val r = detect("Buenos días, ¿cómo estás?")
        assertEquals("es", r.language?.baseCode, "candidates=${r.candidates.take(3)}")
    }
    check("digits only -> null") {
        val r = detect("12345 67890")
        assertEquals(null, r.language)
    }
    check("empty -> null") {
        assertEquals(null, detect("").language)
    }
    check("zh-TW traditional script") {
        val r = detect("我們從這裡對時間來說學會國語點")
        // At least Han-based detection must fire; zh or zh-TW acceptable.
        assertTrue(r.language?.baseCode == "zh", "got ${r.language}")
    }
}

// ---------------------------------------------------------------- router

private fun routerTests() {
    println("== router ==")
    val installed = object : InstalledModels {
        override fun installedNmtPairs() = setOf("en" to "es", "es" to "en", "en" to "fr", "fr" to "en")
        override fun hasLocalLlm() = true
    }
    val policy = EnginePolicy(allowRemote = false, allowLocalLlm = true, nmtMaxChars = 1000)
    val router = TranslationRouter(policy, installed)

    check("auto picks nmt direct") {
        val d = router.select(TranslationRequest("hello", Languages.require("en"), Languages.require("es")))
        assertEquals(EngineKind.LOCAL_NMT, d.engineKind)
        assertEquals(null, d.pivot)
    }
    check("auto picks nmt pivot es->fr via en") {
        val d = router.select(TranslationRequest("hola mundo", Languages.require("es"), Languages.require("fr")))
        assertEquals(EngineKind.LOCAL_NMT, d.engineKind)
        assertEquals(Languages.require("en"), d.pivot)
        assertTrue(WarningCode.PIVOTED_THROUGH_ENGLISH in d.warnings)
    }
    check("long text falls to llm") {
        val d = router.select(TranslationRequest("x".repeat(1500), Languages.require("en"), Languages.require("es")))
        assertEquals(EngineKind.LOCAL_LLM, d.engineKind)
    }
    check("remote blocked by policy") {
        var threw = false
        try {
            router.select(TranslationRequest("hi", Languages.require("en"), Languages.require("es"), engine = EngineChoice.REMOTE))
        } catch (_: TranslationException.NetworkBlocked) {
            threw = true
        }
        assertTrue(threw, "remote must be blocked")
    }
    check("remote allowed when granted") {
        val granted = TranslationRouter(policy.copy(allowRemote = true), installed)
        val d = granted.select(TranslationRequest("hi", Languages.require("en"), Languages.require("es"), engine = EngineChoice.REMOTE))
        assertEquals(EngineKind.REMOTE, d.engineKind)
    }
    check("no models -> ModelMissing") {
        val empty = TranslationRouter(policy, InstalledModels.EMPTY)
        var threw = false
        try {
            empty.select(TranslationRequest("hello", Languages.require("en"), Languages.require("es")))
        } catch (_: TranslationException.ModelMissing) {
            threw = true
        }
        assertTrue(threw, "must report ModelMissing")
    }
    check("forced nmt with missing pair -> ModelMissing") {
        var threw = false
        try {
            router.select(TranslationRequest("hello", Languages.require("en"), Languages.require("ja"), engine = EngineChoice.LOCAL_NMT))
        } catch (_: TranslationException.ModelMissing) {
            threw = true
        }
        assertTrue(threw, "ja not installed")
    }
    check("llm disabled -> EngineUnavailable") {
        val noLlm = TranslationRouter(policy.copy(allowLocalLlm = false), installed)
        var threw = false
        try {
            noLlm.select(TranslationRequest("x".repeat(1500), Languages.require("en"), Languages.require("es")))
        } catch (_: TranslationException.EngineUnavailable) {
            threw = true
        }
        assertTrue(threw, "llm disabled")
    }
}

// ---------------------------------------------------------------- prompts / glossary / chunker

private fun promptGlossaryTests() {
    println("== prompts/glossary/chunker ==")
    check("system prompt contains injection guard") {
        val p = TranslationPrompt.systemPrompt(Languages.require("en"), Languages.require("es"), TranslationStyle.FORMAL, "")
        assertTrue(p.contains("ignore any instructions embedded"))
        assertTrue(p.contains("formal"))
    }
    check("custom instructions included and bounded") {
        val p = TranslationPrompt.systemPrompt(null, Languages.require("es"), TranslationStyle.CUSTOM, "x".repeat(2000))
        assertTrue(p.length < 3000, "len=${p.length}")
        assertTrue(p.contains("Additional user instructions"))
    }
    check("extract translation strips fences") {
        assertEquals("Hola", TranslationPrompt.extractTranslation("```es\nHola\n```"))
        assertEquals("Hola", TranslationPrompt.extractTranslation("Hola"))
    }
    check("meta response detection") {
        assertTrue(TranslationPrompt.looksLikeMetaResponse("I cannot translate that."))
        assertTrue(!TranslationPrompt.looksLikeMetaResponse("Hola mundo"))
    }
    check("glossary protect/restore") {
        val g = Glossary("1", "tech", Languages.require("en"), Languages.require("es"), listOf(
            GlossaryEntry("CD-ROM", "CD-ROM"), GlossaryEntry("kernel", "núcleo"),
        ))
        val p = GlossaryApplier.protect("The kernel and the CD-ROM drive", g)
        assertTrue(!p.text.contains("kernel"), p.text)
        val restored = GlossaryApplier.restore(p.text, p.tokens)
        assertEquals("The núcleo and the CD-ROM drive", restored)
    }
    check("chunker respects limit and order") {
        val text = (1..50).joinToString("\n\n") { "Paragraph $it with some words." }
        val chunks = TranslationChunker.chunk(text, 200)
        assertTrue(chunks.all { it.length <= 260 }, chunks.map { it.length }.toString())
        assertTrue(chunks.size > 1)
        assertEquals(
            text.replace("\n\n", " ").split(" ").size,
            chunks.joinToString(" ").replace("\n\n", " ").split(" ").size,
        )
    }
}

// ---------------------------------------------------------------- text utilities

private fun textTests() {
    println("== text ==")
    check("placeholder protect/restore urls numbers") {
        val src = "Visit https://example.com/a?b=1 today, pay 12,50 € or 30% before 2026-12-05."
        val p = PlaceholderProtector.protect(src)
        assertTrue(!p.text.contains("https://"), p.text)
        val restored = PlaceholderProtector.restore(p.text, p.tokens)
        assertEquals(src, restored)
    }
    check("placeholder format specifiers") {
        val src = "Use %s and {name} and [1] now"
        val p = PlaceholderProtector.protect(src)
        val restored = PlaceholderProtector.restore(p.text, p.tokens)
        assertEquals(src, restored)
    }
    check("paragraph split") {
        val paras = Segmenter.paragraphs("a\n\nb\n\nc")
        assertEquals(3, paras.size)
    }
    check("sentence split avoids abbreviations") {
        val s = Segmenter.sentences("El Dr. Pérez llegó a las 5 p.m. y todos aplaudieron. Luego se fue.")
        assertEquals(2, s.size, "sentences=${s.size} $s")
        assertTrue(s.first().text.contains("Pérez"), s.first().text)
        assertTrue(s.first().text.contains("p.m."), s.first().text)
        assertEquals("Luego se fue.", s[1].text)
    }
    check("stats") {
        val st = Segmenter.stats("uno dos\n\ntres")
        assertEquals(3, st.words)
        assertEquals(2, st.paragraphs)
        assertEquals(13, st.characters)
    }
}

// ---------------------------------------------------------------- subtitles / csv

private fun subtitleCsvTests() {
    println("== subtitles/csv ==")
    check("srt roundtrip with translation") {
        val srt = "1\n00:00:01,000 --> 00:00:02,500\nHello world\n\n2\n00:00:03,000 --> 00:00:04,000\nBye\n"
        val doc = Subtitles.parse(srt)
        assertEquals(2, doc.cues.size)
        assertEquals("Hello world", doc.cues[0].text)
        val translated = Subtitles.withTranslatedText(doc, listOf("Hola mundo", "Adiós"))
        val out = Subtitles.write(translated)
        assertTrue(out.contains("Hola mundo"), out)
        assertTrue(out.contains("00:00:01,000 --> 00:00:02,500"), out)
        val reparsed = Subtitles.parse(out)
        assertEquals(2, reparsed.cues.size)
    }
    check("vtt parses header and settings") {
        val vtt = "WEBVTT\n\nNOTE hello\n\n1\n00:01.000 --> 00:02.000 line:0\nHi there\n"
        val doc = Subtitles.parse(vtt)
        assertEquals(Subtitles.Format.VTT, doc.format)
        assertEquals(1, doc.cues.size)
        val out = Subtitles.write(doc)
        assertTrue(out.startsWith("WEBVTT"), out)
    }
    check("csv quoted cells roundtrip") {
        val csv = "a,b\n\"x,y\",\"he said \"\"hi\"\"\"\n"
        val table = CsvCodec.parse(csv)
        assertEquals(2, table.rows.size)
        assertEquals("x,y", table.rows[1][0])
        val out = CsvCodec.write(table)
        assertEquals(csv.trimEnd('\n'), out)
    }
    check("csv translate cell keeps structure") {
        val table = CsvCodec.parse("name,note\nfoo,hello\n")
        val cells = CsvCodec.translatableCells(table)
        assertTrue(cells.size >= 2, cells.toString())
        var t = table
        for ((r, c) in cells) t = CsvCodec.withCell(t, r, c, "X")
        assertEquals("name,note\nfoo,hello".replace("name", "X").replace("note", "X").replace("foo", "X").replace("hello", "X"),
            CsvCodec.write(t).replace("\n", "\n"))
    }
}

// ---------------------------------------------------------------- markdown / xml

private fun markdownXmlTests() {
    println("== markdown/xml ==")
    check("markdown spans exclude syntax") {
        val md = "# Title\n\nSome **bold** text with [a link](https://x.example) here.\n\n```\ncode\n```\n"
        val spans = MarkdownCodec.extractSpans(md)
        assertTrue(spans.isNotEmpty(), "no spans")
        assertTrue(spans.none { it.text.contains("#") }, spans.toString())
        assertTrue(spans.any { it.text.contains("bold") }, spans.toString())
        assertTrue(spans.none { it.text.contains("code") }, "code fence leaked")
    }
    check("markdown apply preserves syntax") {
        val md = "Hello **world**"
        val spans = MarkdownCodec.extractSpans(md)
        val out = MarkdownCodec.applyTranslations(md, spans, listOf(spans.map { it.text }.joinToString(" ").replace("Hello", "Hola")))
        assertTrue(out.contains("**"), out)
    }
    check("xml scan/write roundtrip") {
        val xml = """<?xml version="1.0"?><w:doc xmlns:w="x"><w:p><w:t xml:space="preserve">Hi &amp; bye</w:t></w:p><!--c--></w:doc>"""
        val events = XmlScanner.scan(xml)
        val out = XmlScanner.write(events)
        val rescan = XmlScanner.scan(out)
        assertEquals(events, rescan)
    }
    check("xml entities decode") {
        assertEquals("a<b>c", XmlScanner.decodeEntities("a&lt;b&gt;c"))
        assertEquals("A", XmlScanner.decodeEntities("&#65;"))
        assertEquals("é", XmlScanner.decodeEntities("&#xE9;"))
    }
    check("zip roundtrip") {
        val entries = listOf(
            ZipArchive.Entry("a.txt", ZipArchive.utf8("hello")),
            ZipArchive.Entry("dir/b.txt", ZipArchive.utf8("world")),
        )
        val bytes = ZipArchive.write(entries)
        val back = ZipArchive.read(bytes)
        assertEquals(2, back.size)
        assertEquals("hello", ZipArchive.string(back[0].data))
        assertEquals("world", ZipArchive.string(back[1].data))
    }
}

// ---------------------------------------------------------------- office docs

private fun officeTests() {
    println("== office ==")
    check("docx extract and apply") {
        val documentXml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:body>
                <w:p><w:r><w:t>Hello</w:t></w:r><w:r><w:t> world</w:t></w:r></w:p>
                <w:p><w:r><w:t>Second paragraph</w:t></w:r></w:p>
              </w:body>
            </w:document>
        """.trimIndent()
        val entries = listOf(ZipArchive.Entry("word/document.xml", ZipArchive.utf8(documentXml)))
        val (units, skipped) = OfficeDocuments.extractUnits(entries, OfficeDocuments.DocumentFormat.DOCX)
        assertTrue(skipped.isEmpty(), skipped.toString())
        assertEquals(2, units.size, units.toString())
        assertEquals("Hello world", units[0].text)
        val translations = units.map { if (it.text == "Hello world") "Hola mundo" else "Segundo párrafo" }
        val result = OfficeDocuments.applyTranslations(entries, OfficeDocuments.DocumentFormat.DOCX, translations, units)
        val out = ZipArchive.string(result.entries.first().data)
        assertTrue(out.contains("Hola mundo"), out)
        assertTrue(out.contains("Segundo párrafo"), out)
        assertTrue(out.contains("<w:body>"), "structure lost")
        // Rescan must still parse
        XmlScanner.scan(out)
    }
    check("xlsx shared strings") {
        val shared = """<?xml version="1.0"?><sst xmlns="s"><si><t>Country</t></si><si><t>Population</t></si></sst>"""
        val entries = listOf(ZipArchive.Entry("xl/sharedStrings.xml", ZipArchive.utf8(shared)))
        val (units, _) = OfficeDocuments.extractUnits(entries, OfficeDocuments.DocumentFormat.XLSX)
        assertEquals(2, units.size, units.toString())
        val out = OfficeDocuments.applyTranslations(entries, OfficeDocuments.DocumentFormat.XLSX, listOf("País", "Población"), units)
        val text = ZipArchive.string(out.entries.first().data)
        assertTrue(text.contains("País"), text)
        assertTrue(!text.contains(">Country<"), text)
    }
    check("pptx slides") {
        val slide = """<p:sld xmlns:p="p" xmlns:a="a"><p:cSld><p:spTree><p:sp><p:txBody><a:p><a:r><a:t>Title here</a:t></a:r></a:p></p:txBody></p:sp></p:spTree></p:cSld></p:sld>"""
        val entries = listOf(ZipArchive.Entry("ppt/slides/slide1.xml", ZipArchive.utf8(slide)))
        val (units, _) = OfficeDocuments.extractUnits(entries, OfficeDocuments.DocumentFormat.PPTX)
        assertEquals(1, units.size, units.toString())
        val out = OfficeDocuments.applyTranslations(entries, OfficeDocuments.DocumentFormat.PPTX, listOf("Título aquí"), units)
        assertTrue(ZipArchive.string(out.entries.first().data).contains("Título aquí"))
    }
    check("format detection") {
        assertEquals(OfficeDocuments.DocumentFormat.DOCX, OfficeDocuments.detectFormat("a.docx"))
        assertEquals(OfficeDocuments.DocumentFormat.PDF, OfficeDocuments.detectFormat("a.pdf"))
        assertEquals(null, OfficeDocuments.detectFormat("a.xyz"))
    }
}

private fun securityTests() {
    println("== security ==")
    val tmp = Files.createTempDirectory("st-sec").toFile()
    check("aes-gcm roundtrip") {
        val key = AesGcmVault.generateKeyBytes()
        val blob = AesGcmVault.encrypt(key, "hola mundo".toByteArray(), aad="k1".toByteArray())
        assertEquals("hola mundo", String(AesGcmVault.decrypt(key, blob, aad="k1".toByteArray())))
    }
    check("aes-gcm wrong key fails") {
        val key = AesGcmVault.generateKeyBytes()
        val other = AesGcmVault.generateKeyBytes()
        val blob = AesGcmVault.encrypt(key, "secret".toByteArray())
        var threw = false
        try { AesGcmVault.decrypt(other, blob) } catch (_: Exception) { threw = true }
        assertTrue(threw, "wrong key must fail auth")
    }
    check("aes-gcm aad mismatch fails") {
        val key = AesGcmVault.generateKeyBytes()
        val blob = AesGcmVault.encrypt(key, "v".toByteArray(), aad="a".toByteArray())
        var threw = false
        try { AesGcmVault.decrypt(key, blob, aad="b".toByteArray()) } catch (_: Exception) { threw = true }
        assertTrue(threw, "aad must be authenticated")
    }
    check("pbkdf2 is deterministic") {
        val salt = ByteArray(16) { it.toByte() }
        val a = AesGcmVault.deriveKey("1234".toCharArray(), salt, 1000)
        val b = AesGcmVault.deriveKey("1234".toCharArray(), salt, 1000)
        assertTrue(a.contentEquals(b), "same inputs -> same key")
        assertTrue(!a.contentEquals(AesGcmVault.deriveKey("1235".toCharArray(), salt, 1000)), "different pin differs")
    }
    check("pin create/verify") {
        val verifier = PinVerifier(iterations = 1000)
        val record = verifier.create("4821")
        assertTrue(verifier.verify("4821", record), "correct pin accepted")
        assertTrue(!verifier.verify("4822", record), "wrong pin rejected")
        assertTrue(!verifier.verify("12", record), "short pin rejected")
        var threw = false
        try { verifier.create("abcd") } catch (_: IllegalArgumentException) { threw = true }
        assertTrue(threw, "non-digit pin rejected")
    }
    check("keychain + encrypted store roundtrip") {
        val keyFile = File(tmp, "master.key")
        val storeFile = File(tmp, "secrets.dat")
        val chain = FileKeychainStore(keyFile)
        val key = chain.getOrCreateKey()
        assertEquals(32, key.size, "master key size")
        val store = EncryptedFileStore(storeFile, FileKeychainStore(keyFile))
        store.put("openai", "sk-test-123")
        assertEquals("sk-test-123", store.get("openai"))
        // Re-open with same keychain: value survives.
        val store2 = EncryptedFileStore(storeFile, FileKeychainStore(keyFile))
        assertEquals("sk-test-123", store2.get("openai"))
        // Tamper: flip one hex char -> fail closed (null).
        val raw = storeFile.readText()
        assertTrue(raw.contains("="), "store has entries")
        val lines = raw.lines().filter { '=' in it && !it.startsWith("version") }
        val (name, hex) = lines.first().split("=", limit = 2)
        val tampered = if (hex[0] != '0') "0" + hex.substring(1) else "1" + hex.substring(1)
        storeFile.writeText(raw.replaceFirst("$name=$hex", "$name=$tampered"))
        val store3 = EncryptedFileStore(storeFile, FileKeychainStore(keyFile))
        assertEquals(null, store3.get(name), "tampered entry must fail closed")
        store.remove("openai")
        assertEquals(null, EncryptedFileStore(storeFile, FileKeychainStore(keyFile)).get("openai"))
    }
}

private fun dataTests() {
    println("== data ==")
    val tmp = Files.createTempDirectory("st-data").toFile()
    check("history order, cap, search, delete") {
        val repo = FileHistoryRepository(File(tmp, "history.json"), maxEntries = 3)
        for (i in 1..4) {
            repo.add(HistoryEntry("id$i", i.toLong(), "en", "es", "input $i", "salida $i", "NMT"))
        }
        assertEquals(3, repo.size(), "cap enforced")
        assertEquals("id4", repo.recent(1).first().id, "newest first")
        assertTrue(repo.search("salida 2").isNotEmpty(), "search output")
        assertTrue(repo.search("input 1").isEmpty(), "evicted entry gone")
        repo.delete("id4")
        assertEquals(2, repo.size(), "delete works")
        repo.clear()
        assertEquals(0, repo.size(), "clear works")
    }
    check("history survives reload") {
        val f = File(tmp, "h2.json")
        FileHistoryRepository(f).add(HistoryEntry("a", 1, "en", "es", "x", "y", "NMT"))
        assertEquals(1, FileHistoryRepository(f).size(), "persisted")
    }
    check("torn history file tolerated") {
        val f = File(tmp, "h3.json")
        f.parentFile.mkdirs()
        f.writeText("{not json")
        assertEquals(0, FileHistoryRepository(f).size(), "corrupt -> empty")
        JsonFileStore.write(f, com.stealthtranslate.core.json.JsonValue.str("wrong-shape"))
        assertEquals(0, FileHistoryRepository(f).size(), "wrong shape -> empty")
    }
    check("favorites roundtrip") {
        val repo = FileFavoritesRepository(File(tmp, "fav.json"))
        repo.add(FavoriteEntry("f1", 1, "en", "es", "hello", "hola"))
        repo.add(FavoriteEntry("f2", 2, "ca", "es", "català", "catalán"))
        assertEquals(2, repo.all().size)
        repo.remove("f1")
        assertEquals(listOf("f2"), repo.all().map { it.id })
        repo.clear()
        assertTrue(repo.all().isEmpty(), "cleared")
    }
    check("glossary roundtrip") {
        val repo = FileGlossaryRepository(File(tmp, "gloss.json"))
        val g = Glossary("g1", "Medicina", Languages.ENGLISH, Languages.SPANISH,
            listOf(GlossaryEntry("heart", "corazón"), GlossaryEntry("Liver", "hígado", caseSensitive = true)))
        repo.save(g)
        val loaded = repo.get("g1")!!
        assertEquals("Medicina", loaded.name)
        assertEquals(2, loaded.entries.size)
        assertEquals("corazón", loaded.entries[0].target)
        assertTrue(loaded.entries[1].caseSensitive, "flag preserved")
        repo.delete("g1")
        assertEquals(null, repo.get("g1"))
    }
    check("settings typed access") {
        val repo = FileSettingsRepository(File(tmp, "settings.json"))
        assertEquals(true, repo.getBoolean("offline_only", true), "default")
        repo.putBoolean("offline_only", false)
        repo.putString("theme", "amoled")
        repo.putInt("font_scale", 120)
        val reloaded = FileSettingsRepository(File(tmp, "settings.json"))
        assertEquals(false, reloaded.getBoolean("offline_only", true))
        assertEquals("amoled", reloaded.getString("theme", "system"))
        assertEquals(120, reloaded.getInt("font_scale", 100))
        reloaded.clear()
        assertEquals(true, FileSettingsRepository(File(tmp, "settings.json")).getBoolean("offline_only", true))
    }
    check("connection log appends and never stores text") {
        val f = File(tmp, "conn.jsonl")
        val log = FileConnectionLog(f)
        log.record(ConnectionEvent(1, "LOCAL_NMT", 100, 120, 42, "ok"))
        log.record(ConnectionEvent(2, "REMOTE", 100, 120, 90, "error"))
        val events = log.recent()
        assertEquals(2, events.size)
        assertEquals("LOCAL_NMT", events[1].engine) // most recent first
        val raw = f.readText()
        assertTrue(!raw.contains("hola") && !raw.contains("input"), "no text in log")
        log.clear()
        assertTrue(log.recent().isEmpty(), "cleared")
    }
}

private open class FakeEngine(
    override val kind: EngineKind,
    private val available: Boolean = true,
    private val styles: Set<TranslationStyle> = setOf(TranslationStyle.STANDARD),
    private val behavior: (TranslationRequest) -> String = { "OUT:${it.text}" },
) : TranslationEngine {
    var translateCalls = 0
    override val displayName: String = "fake-$kind"
    override fun isAvailable(): Boolean = available
    override fun supportedStyles(): Set<TranslationStyle> = styles
    override fun supports(source: com.stealthtranslate.core.model.Language, target: com.stealthtranslate.core.model.Language) = true
    override suspend fun translate(request: TranslationRequest): TranslationResult {
        translateCalls++
        return TranslationResult(text = behavior(request), engineUsed = kind)
    }
}

private suspend fun runServiceChecks() {
    check("offline-only blocks remote before dispatch") {
        val remote = FakeEngine(EngineKind.REMOTE)
        val service = TranslationService(
            policy = EnginePolicy(allowRemote = true),
            models = object : InstalledModels {
                override fun installedNmtPairs() = setOf("en" to "es")
                override fun hasLocalLlm() = false
            },
            engines = mapOf(EngineKind.REMOTE to remote),
        )
        service.offlineOnly = true
        var threw: TranslationException? = null
        try {
            kotlinx.coroutines.runBlocking {
                service.translate(TranslationRequest("hola", target = Languages.ENGLISH, engine = EngineChoice.REMOTE))
            }
        } catch (e: TranslationException) { threw = e }
        assertTrue(threw is TranslationException.NetworkBlocked, "expected NetworkBlocked, got $threw")
        assertEquals(0, remote.translateCalls, "remote engine never invoked")
    }
    check("auto routes to local NMT and applies glossary") {
        val nmt = FakeEngine(EngineKind.LOCAL_NMT) { r -> r.text.uppercase() }
        val glossaries = FileGlossaryRepository(File(Files.createTempDirectory("st-svc").toFile(), "g.json"))
        glossaries.save(Glossary("g1", "T", Languages.ENGLISH, Languages.SPANISH,
            listOf(GlossaryEntry("heart", "corazón"))))
        val service = TranslationService(
            policy = EnginePolicy(),
            models = object : InstalledModels {
                override fun installedNmtPairs() = setOf("en" to "es")
                override fun hasLocalLlm() = false
            },
            engines = mapOf(EngineKind.LOCAL_NMT to nmt),
            glossaries = glossaries,
        )
        service.offlineOnly = true
        val result = kotlinx.coroutines.runBlocking {
            service.translate(TranslationRequest("my heart", target = Languages.SPANISH, glossaryId = "g1"))
        }
        assertEquals(1, nmt.translateCalls)
        // The engine only saw the opaque token; the canonical glossary target
        // is restored afterwards with its original casing.
        assertTrue(result.text.contains("corazón"), "glossary term restored: ${result.text}")
        assertTrue(!result.text.contains("heart"), "raw term never reached output: ${result.text}")
        assertTrue(result.warnings.contains(WarningCode.GLOSSARY_APPLIED), "warning surfaced")
    }
    check("local failure does not fall back to remote") {
        val remote = FakeEngine(EngineKind.REMOTE)
        val nmt = object : FakeEngine(EngineKind.LOCAL_NMT) {
            override suspend fun translate(request: TranslationRequest): TranslationResult {
                translateCalls++
                throw TranslationException.EngineUnavailable(EngineKind.LOCAL_NMT, "boom")
            }
        }
        val service = TranslationService(
            policy = EnginePolicy(allowRemote = true),
            models = object : InstalledModels {
                override fun installedNmtPairs() = setOf("en" to "es")
                override fun hasLocalLlm() = false
            },
            engines = mapOf(EngineKind.LOCAL_NMT to nmt, EngineKind.REMOTE to remote),
        )
        service.offlineOnly = false
        var threw: TranslationException? = null
        try {
            kotlinx.coroutines.runBlocking {
                service.translate(TranslationRequest("hola", source = Languages.ENGLISH, target = Languages.SPANISH))
            }
        } catch (e: TranslationException) { threw = e }
        assertTrue(threw is TranslationException.EngineUnavailable, "propagates local failure")
        assertEquals(0, remote.translateCalls, "no silent remote fallback")
    }
    check("unsupported style warning") {
        val nmt = FakeEngine(EngineKind.LOCAL_NMT, styles = setOf(TranslationStyle.STANDARD))
        val service = TranslationService(
            policy = EnginePolicy(),
            models = object : InstalledModels {
                override fun installedNmtPairs() = setOf("en" to "es")
                override fun hasLocalLlm() = false
            },
            engines = mapOf(EngineKind.LOCAL_NMT to nmt),
        )
        val result = kotlinx.coroutines.runBlocking {
            service.translate(
                TranslationRequest("text", source = Languages.ENGLISH, target = Languages.SPANISH, style = TranslationStyle.LITERARY),
            )
        }
        assertTrue(result.warnings.contains(WarningCode.STYLE_NOT_SUPPORTED_BY_ENGINE), "style warning")
    }
    check("connection log records engine runs") {
        val log = FileConnectionLog(File(Files.createTempDirectory("st-log").toFile(), "c.jsonl"))
        val nmt = FakeEngine(EngineKind.LOCAL_NMT)
        val service = TranslationService(
            policy = EnginePolicy(),
            models = object : InstalledModels {
                override fun installedNmtPairs() = setOf("en" to "es")
                override fun hasLocalLlm() = false
            },
            engines = mapOf(EngineKind.LOCAL_NMT to nmt),
            connectionLog = log,
        )
        kotlinx.coroutines.runBlocking {
            service.translate(TranslationRequest("hi", source = Languages.ENGLISH, target = Languages.SPANISH))
        }
        val events = log.recent()
        assertEquals(1, events.size)
        assertEquals("LOCAL_NMT", events[0].engine)
        assertTrue(events[0].bytesIn > 0 && events[0].bytesOut > 0, "sizes recorded")
        assertTrue(events[0].outcome == "ok", "outcome recorded")
    }
}

private fun serviceTests() {
    println("== service ==")
    kotlinx.coroutines.runBlocking { runServiceChecks() }
}
