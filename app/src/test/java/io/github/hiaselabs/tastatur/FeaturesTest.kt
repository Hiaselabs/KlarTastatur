package io.github.hiaselabs.tastatur

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.IntentFilter
import android.os.Bundle
import android.os.Vibrator
import android.speech.SpeechRecognizer
import android.text.style.SuggestionSpan
import android.view.textservice.SuggestionsInfo
import org.robolectric.RuntimeEnvironment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSpeechRecognizer
import org.robolectric.util.ReflectionHelpers

/** Emojis, Rechtschreibprüfung, Vibration und Diktieren ohne Schlüssel. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w384dp-h832dp-450dpi")
class FeaturesTest {

    private val context: Context get() = RuntimeEnvironment.getApplication()

    // ---------------------------------------------------------------- Emojis

    @Test fun emojiSearchKnowsEverydayGermanWords() {
        EmojiData.ensureLoaded(RuntimeEnvironment.getApplication())
        fun first(q: String) = EmojiData.search(q).take(3).map { it.text }
        val pilz = setOf("🍄", "🍄‍🟫")
        for (q in listOf("Trüffel", "truffel", "trueffel", "Trüfel", "pilz", "Schwammerl")) {
            assertTrue("$q: ${first(q)}", first(q).any { it in pilz })
        }
        assertTrue(first("semmel").toString(), "🥖" in first("semmel"))
        assertTrue(first("brezn").toString(), "🥨" in first("brezn"))
        assertTrue(first("rotes herz").toString(), "❤️" in first("rotes herz"))
        assertTrue(first("lieblingspizza").toString(), "🍕" in first("lieblingspizza"))
        assertTrue(first("oma").toString(), "👵" in first("oma"))
        assertTrue(EmojiData.search("xyzqw").isEmpty())
        // Jedes Emoji der Wortliste gibt es wirklich
        val all = EmojiData.categories.flatMap { c -> c.emojis.flatMap { listOf(it.text) + it.alternates } }.toSet()
        val unknown = java.io.File("src/main/assets/emoji_synonyme.tsv").readLines().filter { it.isNotBlank() }
            .flatMap { it.substringBefore('\t').split(' ') }.filter { it !in all }
        assertEquals(emptyList<String>(), unknown)
    }

    @Test fun openGifSourceIsParsed() {
        val body = """{"query":{"pages":[
            {"pageid":2,"index":2,"imageinfo":[{"size":400,"width":550,"height":720,"thumburl":"https://a/still.gif","url":"https://a/still.gif"}]},
            {"pageid":3,"index":3,"imageinfo":[{"size":6361109,"width":1231,"height":551,"duration":5,"thumburl":"https://a/250.gif?utm=1",
              "responsiveUrls":{"2":"https://a/500.gif?utm=1"},"url":"https://a/orig.gif?utm=1","descriptionurl":"https://a/seite"}]},
            {"pageid":1,"index":1,"imageinfo":[{"size":481801,"width":420,"height":420,"duration":0.28,"thumburl":"https://b/250.gif","url":"https://b/orig.gif","descriptionurl":"https://b/seite"}]}
        ]}}"""
        val items = GifClient.parseCommons(body)
        // Standbilder fallen raus, Reihenfolge wie bei der Suche, große Originale werden verkleinert
        assertEquals(listOf("1", "3"), items.map { it.id })
        assertEquals("https://b/orig.gif", items[0].fullUrl)
        assertEquals("https://a/500.gif", items[1].fullUrl)
        assertEquals("https://a/250.gif", items[1].previewUrl)
        assertTrue(GifClient.parseCommons("""{"batchcomplete":true}""").isEmpty())
    }

    @Test fun klipyIsParsedAndAdsAreSkipped() {
        val body = """{"result":true,"data":{"data":[{"type":"ad"},
            {"id":80,"slug":"hello-hi","type":"gif","file":{
              "hd":{"gif":{"url":"https://k/hd.gif","width":498,"height":498,"size":4001918}},
              "sm":{"gif":{"url":"https://k/sm.gif","width":220,"height":220,"size":314884},"webp":{"url":"https://k/sm.webp","width":220,"height":220,"size":80118}}}}
        ],"has_next":true}}"""
        val item = GifClient.parseKlipy(body, "gifs").single()
        assertEquals("https://k/sm.webp", item.previewUrl)
        assertEquals("https://k/sm.gif", item.fullUrl)
        assertEquals("https://klipy.com/gifs/hello-hi", item.pageUrl)
    }

    @Test fun gifSourceCanBeChosen() {
        val prefs = Prefs(RuntimeEnvironment.getApplication())
        val gifs = GifClient(prefs, "abc")
        // Standard ist immer die offene Quelle, auch wenn KLIPY eingebaut ist
        assertEquals(GifClient.Source.COMMONS, gifs.source)
        gifs.choose(GifClient.Source.KLIPY)
        assertEquals(GifClient.Source.KLIPY, gifs.source)
        assertTrue(gifs.allowed)
        // GIPHY ohne Schlüssel: solange die offene Quelle, und die muss eigens erlaubt sein
        gifs.choose(GifClient.Source.GIPHY)
        assertEquals(GifClient.Source.COMMONS, gifs.source)
        assertFalse(gifs.allowed)
        prefs.giphyKey = "test"
        assertEquals(GifClient.Source.GIPHY, gifs.source)
        // Ohne eingebauten Schlüssel steht KLIPY nicht zur Wahl
        assertFalse(GifClient.Source.KLIPY in GifClient(prefs, "").choices)
        assertTrue("Werbung" in GifClient.Source.KLIPY.privacy)
    }

    @Test fun smsCodeIsFoundInTheMessage() {
        fun p(s: String) = SmsCodes.parse(s)
        assertEquals("123456", p("Dein Bestätigungscode lautet 123456. Gib ihn niemandem weiter."))
        assertEquals("123456", p("G-123456 is your Google verification code."))
        assertEquals("428913", p("Ihr WhatsApp-Code: 428-913"))
        assertEquals("998877", p("TAN 998877 für Ihre Überweisung über 1500,00 EUR an DE12 3456 am 24.12.2026"))
        assertEquals("4711", p("2500 EUR werden abgebucht. Freigabe mit PIN: 4711"))
        assertEquals("A1B2C3", p("Ihr Code: A1B2C3"))
        assertEquals("556677", p("556677 ist dein Code. @example.com #556677"))
        assertEquals(null, p("Bin um 18:30 Uhr da, bis gleich!"))
    }

    @Test fun codeFieldsAreRecognized() {
        fun f(type: Int, hint: String?) = SmsCodes.isCodeField(android.view.inputmethod.EditorInfo().apply { inputType = type; hintText = hint })
        val text = android.text.InputType.TYPE_CLASS_TEXT
        val number = android.text.InputType.TYPE_CLASS_NUMBER
        assertTrue(f(text, "Bestätigungscode"))
        assertTrue(f(number, null))
        assertTrue(f(text, "smsTAN"))
        assertFalse(f(text, "Nachricht"))
        assertFalse(f(text, "Gutscheincode"))
        assertFalse(f(number, "PLZ"))
    }

    @Test fun approvedSmsCodeIsOfferedOnlyInCodeFields() {
        SmsCodes.deliver("Dein Code ist 246810")
        fun chips(h: KeyboardHarness) = h.field<android.widget.LinearLayout>("fillChips").let { r ->
            (0 until r.childCount).mapNotNull { (r.getChildAt(it) as? android.widget.TextView)?.text?.toString() }
        }
        val chat = KeyboardHarness()
        assertTrue(chips(chat).none { "246810" in it })
        val h = KeyboardHarness(android.text.InputType.TYPE_CLASS_NUMBER)
        assertTrue(chips(h).toString(), chips(h).any { "246810" in it })
        assertTrue(h.clickAll { it.contentDescription == "Code aus SMS einfügen" })
        assertEquals("246810", h.text)
        // Danach ist er vergessen
        assertEquals(null, SmsCodes.code)
    }

    @Test fun appHasNoSmsPermission() {
        val app = RuntimeEnvironment.getApplication()
        val wanted = app.packageManager.getPackageInfo(app.packageName, android.content.pm.PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty()
        assertTrue(wanted.joinToString(), wanted.none { "SMS" in it })
    }

    @Test fun commonsLeavesOutUnsafeFilesAndVideos() {
        fun page(id: Int, title: String, ext: String = "gif") = "{\"pageid\":$id,\"index\":$id,\"title\":\"File:$title.$ext\",\"imageinfo\":[{" +
            "\"duration\":1.5,\"width\":300,\"height\":200,\"size\":1000,\"url\":\"https://x.org/$id.$ext\",\"thumburl\":\"https://x.org/t$id.gif\"}]}"
        val body = "{\"query\":{\"pages\":[" + listOf(page(1, "Cat jumping"), page(2, "Nude_man walking"), page(3, "Cat film", "webm"),
            page(4, "Male masturbation")).joinToString(",") + "]}}"
        assertEquals(listOf("1"), GifClient.parseCommons(body).map { it.id })
        // Schalter aus: solche GIFs sind da, Videos weiter nicht
        assertEquals(listOf("1", "2", "4"), GifClient.parseCommons(body, safe = false).map { it.id })
        assertTrue(Prefs(RuntimeEnvironment.getApplication()).gifSafe)
        assertEquals("Animations of cats", GifClient.commonsCategories(listOf("cat", "Katze")).first())
    }

    @Test fun recentEmojiRowsCanBeChosen() {
        val app = RuntimeEnvironment.getApplication()
        EmojiData.ensureLoaded(app)
        val many = EmojiData.categories[0].emojis.take(84).joinToString("\u0001") { it.text }
        app.getSharedPreferences("emoji", 0).edit().putString("recent", many).commit()
        val h = KeyboardHarness()
        h.tap(KeyType.EMOJI)
        h.layout()
        val panel = h.field<MediaPanel>("mediaPanel")
        // Zeilen bis zur ersten festen Gruppe, ohne die Überschrift
        fun rows(): Int {
            panel.refreshRecents()
            return org.robolectric.util.ReflectionHelpers.getField<IntArray>(panel, "sectionStart")[1]
        }
        assertEquals(3, h.prefs.recentEmojiRows)
        assertEquals(1 + 3, rows())
        h.prefs.recentEmojiRows = 5
        assertEquals(1 + 5, rows())
        h.prefs.recentEmojiRows = 0
        assertEquals(0, rows())
    }

    @Test fun autocorrectHasLevels() {
        val prefs = Prefs(RuntimeEnvironment.getApplication())
        assertEquals(0, prefs.autocorrectLevel)
        // Früher nur ein Schalter: „an“ heißt jetzt „normal“
        prefs.autocorrect = true
        assertEquals(2, prefs.autocorrectLevel)
        val h = KeyboardHarness { it.autocorrectLevel = 3 }
        val e: SuggestionEngine = h.field("engine")
        // Je stärker, desto mehr wird ersetzt
        val typos = listOf("vieleicht", "morgrn", "heite", "wirklcih", "interresant", "gestrn", "zusamen", "eigendlich", "nöchste", "Komputer")
        val n = (1..3).map { l -> typos.count { e.autocorrectFor(it, null, null, l) != null } }
        assertTrue(n.toString(), n[0] <= n[1] && n[1] <= n[2] && n[0] < n[2])
        // Bekannte Wörter bleiben immer stehen
        for (l in 1..3) assertEquals(null, e.autocorrectFor("heute", null, null, l))
    }

    @Test fun gifPanelIsTallerThanTheKeyboard() {
        val h = KeyboardHarness()
        h.tap(KeyType.EMOJI)
        h.layout()
        val panel = h.field<MediaPanel>("mediaPanel")
        val normal = panel.layoutParams.height
        panel.select(MediaPanel.Tab.GIF)
        assertTrue("${panel.layoutParams.height} > $normal", panel.layoutParams.height > normal * 1.2)
        panel.select(MediaPanel.Tab.EMOJI)
        assertEquals(normal, panel.layoutParams.height)
    }

    @Test fun boostIsOnlyOfferedWhenSwitchedOn() {
        val h = KeyboardHarness { it.voiceAccelButton = false; it.groqKey = "gsk_test" }
        val voice: VoiceInput = h.field("voice")
        assertFalse(voice.canBoost())
        // In Passwort- und Inkognito-Feldern nie
        h.prefs.voiceAccelButton = true
        voice.nurOffline = true
        assertFalse(voice.canBoost())
        // Ohne Aufnahme gibt es nichts zu senden
        assertFalse(voice.boostNow())
    }

    @Test fun gifsNeedNoKey() {
        val prefs = Prefs(RuntimeEnvironment.getApplication())
        assertEquals(GifClient.Source.COMMONS, GifClient(prefs, "").source)
        assertEquals(GifClient.Source.COMMONS, GifClient(prefs, "abc").source)
        // Zustimmung gilt nur für die Quelle, der man zugestimmt hat
        GifClient(prefs, "").allowed = true
        assertTrue(GifClient(prefs, "").allowed)
        prefs.gifSource = "KLIPY"
        assertFalse(GifClient(prefs, "abc").allowed)
        EmojiData.ensureLoaded(RuntimeEnvironment.getApplication())
        assertEquals("cat", GifClient.english("Katze"))
        assertEquals("rainbow", GifClient.english("Regenbogen"))
    }

    @Test fun allEmojisAreImportedWithSearchAndVariants() {
        EmojiData.ensureLoaded(context)
        val total = EmojiData.categories.sumOf { it.emojis.size }
        println("Emojis: $total in ${EmojiData.categories.size} Gruppen, animiert: ${EmojiData.animated().size}")
        assertTrue(total > 1500)
        assertEquals(9, EmojiData.categories.size)
        assertTrue(EmojiData.animated().size > 500)
        assertTrue(EmojiData.search("pizza").any { it.text == "🍕" })
        assertTrue(EmojiData.search("hund").any { it.text == "🐕" || it.text == "🐶" })
        assertTrue(EmojiData.search("dog").isNotEmpty())
        assertEquals("🍕", EmojiData.suggestionFor("Pizza"))
        assertEquals("🙏", EmojiData.suggestionFor("danke"))
        // Hauttöne
        val wave = EmojiData.categories.flatMap { it.emojis }.first { it.text == "👋" }
        assertTrue(wave.alternates.contains("👋🏽"))
    }

    @Test fun textToEmojiWorksOffline() {
        EmojiData.ensureLoaded(context)
        val cases = listOf(
            listOf("Gute", "Nacht") to "😴",
            listOf("ich", "liebe", "dich") to "❤️",
            listOf("Alles", "Gute", "zum", "Geburtstag") to "🎂",
            listOf("wir", "haben", "gefeiert") to "🥳",
            listOf("meine", "Lieblingspizza") to "🍕",
            listOf("die", "Geburtstagsfeier") to "🎂",
            listOf("Hunde") to "🐶",
            listOf("Sonnenbrille") to "🕶️",
            listOf("gute", "Besserung") to "🍀",
            listOf("good", "night") to "😴",
        )
        for ((words, want) in cases) {
            val got = EmojiData.predict(words, limit = 3)
            println("Text→Emoji ${words.joinToString(" ")} -> $got")
            assertTrue("${words.joinToString(" ")}: $got", want in got)
        }
        // Allerweltswörter bekommen kein Emoji
        for (w in listOf("ich", "und", "die", "haben", "middle", "seite")) {
            assertEquals("Kein Emoji für $w", emptyList<String>(), EmojiData.predict(listOf(w)))
        }
        // Smileys aus Zeichen
        assertEquals(":)" to "🙂", EmojiData.emoticonAtEnd("super :) "))
        assertEquals("<3" to "❤️", EmojiData.emoticonAtEnd("dich <3"))
        assertEquals(null, EmojiData.emoticonAtEnd("um 12:30"))
        assertEquals(null, EmojiData.emoticonAtEnd("http://x.de"))
        // Selbst benutzte Emojis haben Vorrang
        assertEquals("🤤", EmojiData.predict(listOf("pizza"), mapOf("pizza" to "🤤")).first())
        // Eingebaute Animationen (ohne Internet)
        println("Eingebaute animierte Emojis: ${EmojiData.bundledOrder.size}: ${EmojiData.bundledOrder.joinToString("")}")
        assertTrue(EmojiData.bundledOrder.size >= 50)
        assertEquals("😂", EmojiData.bundledOrder.first())
        assertEquals("animated/1f602.gif", EmojiData.bundledAsset("😂"))
        context.assets.open("animated/2764_fe0f.gif").close()
    }

    // ---------------------------------------------------------------- Rechtschreibprüfung

    @Test fun spellCheckerFlagsTyposAndSuggestsFixes() {
        val engine = EngineHolder.get(context)
        while (!engine.isFullyLoaded()) Thread.sleep(20)
        val typo = KlarSpellChecker.check(engine, "fehelr", 5)
        assertTrue(typo.suggestionsAttributes and SuggestionsInfo.RESULT_ATTR_LOOKS_LIKE_TYPO != 0)
        val fixes = (0 until typo.suggestionsCount).map { typo.getSuggestionAt(it) }
        println("Rechtschreibprüfung fehelr -> $fixes")
        assertTrue(fixes.contains("Fehler"))
        for (ok in listOf("Haus", "Haustür", "the", "WhatsApp", "USA", "ok", "E-Mail", "x")) {
            val r = KlarSpellChecker.check(engine, ok, 5)
            assertTrue(ok, r.suggestionsAttributes and SuggestionsInfo.RESULT_ATTR_IN_THE_DICTIONARY != 0)
        }
    }

    @Test fun typedTyposGetTheSystemMisspelledMark() {
        val h = KeyboardHarness()
        h.type("ein fehelr ")
        val spans = h.edit.text.getSpans(0, h.edit.text.length, SuggestionSpan::class.java)
        assertEquals(1, spans.size)
        // Nur „falsch geschrieben“ – so zeichnet Android die rote Unterstreichung
        assertEquals(SuggestionSpan.FLAG_MISSPELLED, spans[0].flags)
    }

    // ---------------------------------------------------------------- Vibration

    @Test fun vibrationStrengthIsConfigurable() {
        val vib = shadowOf(context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator)
        val strong = KeyboardHarness { it.vibration = 100 }
        strong.type("a")
        assertTrue(vib.isVibrating)
        val letter = vib.milliseconds
        strong.space()
        assertTrue("Leertaste soll kräftiger sein als ein Buchstabe", vib.milliseconds > letter)
        val weak = KeyboardHarness { it.vibration = 20 }
        weak.type("a")
        assertTrue(vib.milliseconds < letter)
        val off = KeyboardHarness { it.vibration = 0 }
        ReflectionHelpers.setField(vib, "vibrating", false)
        off.type("a")
        assertFalse(vib.isVibrating)
    }

    // ---------------------------------------------------------------- Datenschutz

    @Test fun nothingIsLearnedWhenLearningIsOffOrIncognito() {
        val off = KeyboardHarness { it.learnFromTyping = false }
        off.type("qwzirbl qwzirbl qwzirbl ")
        val engine = EngineHolder.get(context)
        assertFalse(engine.isKnown("qwzirbl"))
        assertTrue(engine.userWordList().isEmpty())
        // Standard: Name ohne ähnliches Wort wird gelernt
        val on = KeyboardHarness { it.learnFromTyping = true }
        on.type("qwzirbl qwzirbl ")
        assertTrue(EngineHolder.get(context).isKnown("qwzirbl"))
    }

    @Test fun clipboardHistoryCanBeSwitchedOff() {
        val h = KeyboardHarness { it.clipboardHistory = false }
        val cm = h.service.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        cm.setPrimaryClip(android.content.ClipData.newPlainText("", "geheim123"))
        h.settle()
        assertTrue(h.suggestions().none { it.contains("geheim123") })
        assertFalse(java.io.File(context.filesDir, "clipboard.json").let { it.exists() && it.readText().contains("geheim123") })
    }

    @Test fun animatedEmojiAsksBeforeUsingTheNetwork() {
        val h = KeyboardHarness()
        h.tap(KeyType.EMOJI)
        assertFalse(h.prefs.onlineAnimated)
        val online = EmojiData.animated().map { it.text }.first { it !in EmojiData.bundled }
        h.service.commitAnimatedEmoji(online)
        h.settle()
        // Noch nichts geladen und nichts eingefügt – erst die Zustimmung
        assertEquals("", h.text)
        assertFalse(h.prefs.onlineAnimated)
        // Eingebaute Animationen gehen ohne Netz und ohne Nachfrage
        // (das Testfeld nimmt keine Bilder an, deshalb kommt das Emoji als Zeichen)
        h.service.commitAnimatedEmoji("😂")
        h.settle()
        assertEquals("😂", h.text)
        assertFalse(h.prefs.onlineAnimated)
    }

    // ---------------------------------------------------------------- Diktieren ohne Schlüssel

    private fun voiceHarness(): KeyboardHarness {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val cn = ComponentName("com.example.speech", "com.example.speech.Service")
        shadowOf(app.packageManager).addServiceIfNotPresent(cn)
        shadowOf(app.packageManager).addIntentFilterForService(cn, IntentFilter("android.speech.RecognitionService"))
        return KeyboardHarness()
    }

    private fun results(text: String) = Bundle().apply {
        putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(text))
    }

    @Test fun dictationShowsLiveTextAndPunctuation() {
        val h = voiceHarness()
        h.call("onMicTap")
        val sr = shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer())
        sr.triggerOnReadyForSpeech(Bundle())
        h.settle()
        assertEquals("voiceRow", h.visibleRow())
        sr.triggerOnPartialResults(results("hallo wie"))
        h.settle()
        assertEquals("Hallo wie", h.text)            // erscheint schon beim Sprechen
        sr.triggerOnPartialResults(results("hallo wie geht es dir"))
        h.settle()
        assertEquals("Hallo wie geht es dir", h.text)
        sr.triggerOnResults(results("hallo wie geht es dir fragezeichen"))
        h.settle()
        assertEquals("Hallo wie geht es dir? ", h.text)
        assertFalse(h.visibleRow() == "voiceRow")
        // Danach normal weitertippen
        h.type("gut")
        assertEquals("Hallo wie geht es dir? Gut", h.text)
    }

    @Test fun dictationSegmentsContinue() {
        val h = voiceHarness()
        h.type("ok ")
        h.call("onMicTap")
        val sr = shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer())
        sr.triggerOnReadyForSpeech(Bundle())
        h.service.onSegment("Ich komme gleich.")
        h.settle()
        assertEquals("Ok ich komme gleich. ", h.text)
        assertEquals("voiceRow", h.visibleRow())      // hört weiter zu
        h.service.onSegment("Bis später!")
        h.settle()
        assertEquals("Ok ich komme gleich. Bis später! ", h.text)
    }

    @Test fun typingWhileDictatingKeepsTheSpokenText() {
        val h = voiceHarness()
        h.call("onMicTap")
        val sr = shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer())
        sr.triggerOnReadyForSpeech(Bundle())
        sr.triggerOnPartialResults(results("guten morgen"))
        h.settle()
        h.space()
        h.type("x")
        assertEquals("Guten morgen x", h.text)
    }
}
