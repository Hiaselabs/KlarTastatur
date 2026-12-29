package io.github.hiaselabs.tastatur

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.MotionEvent
import android.text.style.BackgroundColorSpan
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.widget.TextView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

/** Gesten und Bedienung: langes Drücken, Wischen, Ziehen, Bereiche – alles über echte Berührungen. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w384dp-h832dp-450dpi")
class InteractionTest {

    private fun altItems(h: KeyboardHarness): List<String> {
        val view = ReflectionHelpers.getField<Any>(h.keyboard, "altsView")
        return ReflectionHelpers.getField(view, "items")
    }

    @Test fun longPressGivesUmlautDirectly() {
        val h = KeyboardHarness()
        h.type("x")
        h.longPress(h.letter('a')); assertEquals("Xä", h.text)
        h.longPress(h.letter('o')); assertEquals("Xäö", h.text)      // Taste am rechten Rand
        h.longPress(h.letter('u')); assertEquals("Xäöü", h.text)
        h.longPress(h.letter('s')); assertEquals("Xäöüß", h.text)
        h.longPress(h.letter('i')); assertEquals("Xäöüßí", h.text)
        h.longPress(h.letter('e')); assertEquals("Xäöüßíé", h.text)
    }

    @Test fun longPressPopupDoesNotContainTheKeyItself() {
        val h = KeyboardHarness()
        h.type("x")
        for (c in "aouseicn") {
            val k = h.letter(c)
            h.longPress(k, release = false)
            val items = altItems(h)
            assertTrue("$c: $items", items.isNotEmpty())
            assertFalse("$c steht in $items", items.contains(c.toString()))
            h.release(k)
        }
    }

    @Test fun longPressSlideSelectsOtherVariantAndSlidingAwayCancels() {
        val h = KeyboardHarness()
        h.type("x")
        h.longPress(h.letter('a'), slideCells = 1f)
        assertEquals("Xá", h.text)
        h.longPress(h.letter('a'), slideDown = 3f)
        assertEquals("Xá", h.text)                                    // weit weggeschoben: nichts eingefügt
        h.longPress(h.letter('o'), slideCells = -1f)                  // am rechten Rand wächst die Reihe nach links
        assertEquals("Xáó", h.text)
    }

    @Test fun onUmlautLayoutLongPressSkipsLettersWithOwnKey() {
        val h = KeyboardHarness { it.layout = "qwertz_umlaut"; it.eszettKey = true }
        h.type("x")
        h.longPress(h.letter('a'), release = false)
        assertFalse(altItems(h).contains("ä"))
        h.release(h.letter('a'))
        assertEquals("Xá", h.text)
        h.longPress(h.letter('s'), release = false)
        assertFalse(altItems(h).contains("ß"))
        h.release(h.letter('s'))
        // Tasten ohne Sonderzeichen tippen bei langem Druck einfach den Buchstaben
        h.longPress(h.letter('ä'))
        assertEquals("Xáśä", h.text)
    }

    @Test fun longPressOnPlainKeyTypesIt() {
        val h = KeyboardHarness()
        h.longPress(h.letter('k'))
        assertEquals("K", h.text)
    }

    @Test fun swipeTypingWritesWords() {
        val h = KeyboardHarness()
        h.swipe("hallo")
        assertEquals("Hallo", h.text)
        h.swipe("wie")
        assertEquals("Hallo wie", h.text)
        h.swipe("geht")
        h.type(" ")
        assertEquals("Hallo wie geht ", h.text)
        h.swipe("morgen")
        h.backspace()                                                 // löscht das ganze gewischte Wort
        assertEquals("Hallo wie geht ", h.text)
    }

    @Test fun fastSwipeWithFewSamplesStillEndsOnTheLastKey() {
        // Sehr schneller Wischer: nur Aufsetzen, ein Zwischenpunkt, Abheben (so auf dem Emulator beobachtet)
        val h = KeyboardHarness()
        h.type("und ")
        val d = h.letter('d').bounds
        val u = h.letter('u').bounds
        val t = android.os.SystemClock.uptimeMillis()
        fun ev(a: Int, x: Float, y: Float) = h.keyboard.dispatchTouchEvent(MotionEvent.obtain(t, t, a, x, y, 0))
        ev(MotionEvent.ACTION_DOWN, d.centerX(), d.centerY())
        ev(MotionEvent.ACTION_MOVE, d.centerX() + (u.centerX() - d.centerX()) * 0.3f, d.centerY() + (u.centerY() - d.centerY()) * 0.3f)
        ev(MotionEvent.ACTION_UP, u.centerX(), u.centerY())
        h.settle()
        assertEquals("Und du", h.text)
    }

    @Test fun shortJunkWordsAreNotSuggested() {
        val h = KeyboardHarness()
        h.type("d")
        println("Vorschläge für d: " + h.suggestions())
        assertTrue(h.suggestions().none { it in listOf("dt", "df", "dg") })
    }

    @Test fun longPressOnSpaceTurnsKeyboardIntoTrackpad() {
        val h = KeyboardHarness()
        h.type("hallo welt")
        val moves = ArrayList<String>()
        val real = h.service
        h.keyboard.listener = object : KeyboardView.Listener by real {
            override fun onCursorMove(steps: Int) { moves += "x$steps" }
            override fun onCursorMoveVertical(steps: Int) { moves += "y$steps" }
        }
        val space = h.keyOf(KeyType.SPACE)
        // lang drücken, dann nach links und nach oben schieben
        h.longPress(space, release = false)
        val t = android.os.SystemClock.uptimeMillis()
        val x = space.bounds.centerX()
        val y = space.bounds.centerY()
        h.keyboard.dispatchTouchEvent(MotionEvent.obtain(t, t, MotionEvent.ACTION_MOVE, x - 120f, y, 0))
        h.keyboard.dispatchTouchEvent(MotionEvent.obtain(t, t, MotionEvent.ACTION_MOVE, x - 120f, y - 160f, 0))
        h.keyboard.dispatchTouchEvent(MotionEvent.obtain(t, t, MotionEvent.ACTION_UP, x - 120f, y - 160f, 0))
        h.settle()
        println("Tastfeld-Bewegungen: $moves")
        assertTrue(moves.any { it.startsWith("x-") })
        assertTrue(moves.any { it.startsWith("y-") })
        assertEquals("Hallo welt", h.text)           // kein Leerzeichen getippt
    }

    @Test fun unknownWordIsSquiggledInTheStripAndGrammarHintWorks() {
        val h = KeyboardHarness()
        h.type("das unterkringeln ")
        val slots: Array<android.widget.TextView?> = h.field("slots")
        val marked = slots.filterIsInstance<SquiggleTextView>().firstOrNull { it.squiggle }
        assertTrue("unbekanntes Wort soll unterkringelt sein", marked != null && marked.text.toString() == "unterkringeln")
        h.type("funktioniert ")
        println("Grammatik-Hinweis: " + h.suggestions())
        assertTrue(h.suggestions().contains("Unterkringeln"))
        h.pick("Unterkringeln")
        assertEquals("Das Unterkringeln funktioniert ", h.text)
        // Nach „beim“ gleich groß
        h.type("beim lauf")
        assertTrue(h.suggestions().contains("Laufen"))
    }

    @Test fun swipeOnBackspaceDeletesWords() {
        val h = KeyboardHarness()
        h.type("eins zwei drei")
        h.drag(h.keyOf(KeyType.DELETE), -160f)
        assertEquals("Eins zwei ", h.text)
    }

    @Test fun doubleTapShiftLocksCapitals() {
        val h = KeyboardHarness()
        h.type("a ")
        h.tap(KeyType.SHIFT); h.tap(KeyType.SHIFT)
        h.type("abc")
        assertEquals("A ABC", h.text)
        h.tap(KeyType.SHIFT)
        h.type("d")
        assertEquals("A ABCd", h.text)
    }

    @Test fun emojiKeyOpensPanelAndInsertsEmoji() {
        val h = KeyboardHarness()
        h.type("hi ")
        h.tap(KeyType.EMOJI)
        val media = h.field<MediaPanel>("mediaPanel")
        assertEquals(View.VISIBLE, media.visibility)
        h.layout()
        val first = media.tapFirstEmoji()
        h.settle()
        assertTrue("Emoji fehlt: ${h.text}", first != null && h.text == "Hi $first")
        // Wieder öffnen: zuletzt verwendete stehen oben, darunter alle Gruppen (nichts wirkt „leer“)
        h.tap(KeyType.EMOJI)
        h.layout()
        val rows = ReflectionHelpers.getField<List<Any>>(media, "emojiRows")
        assertTrue("nur ${rows.size} Zeilen", rows.size > 150)
        // Suche
        media.search(MediaPanel.Tab.EMOJI, "pizza")
        h.settle()
        media.tapFirstEmoji()
        h.settle()
        assertTrue(h.text.endsWith("🍕"))
    }

    @Test fun emojiSearchWorksFromTheSearchButton() {
        val h = KeyboardHarness()
        h.type("hi ")
        h.tap(KeyType.EMOJI)
        h.layout()
        // Suchfeld im Emoji-Bereich antippen: die Tastatur erscheint mit Suchzeile
        assertTrue("Suchfeld nicht gefunden", h.clickAll { it.contentDescription == "Suchen" })
        assertEquals("searchRow", h.visibleRow())
        h.type("pizza")
        h.layout()
        assertEquals("Hi ", h.text)
        // Treffer stehen schon beim Tippen in der Leiste
        val hits = h.field<android.widget.LinearLayout>("searchHits")
        val shown = (0 until hits.childCount).map { (hits.getChildAt(it) as android.widget.TextView).text.toString() }
        println("Emoji-Suche live: $shown")
        assertTrue("keine Treffer: $shown", "🍕" in shown)
        hits.getChildAt(shown.indexOf("🍕")).performClick()
        h.settle()
        assertEquals("Hi 🍕", h.text)
        // Enter zeigt alle Treffer groß im Emoji-Bereich
        h.tap(KeyType.ENTER)
        h.layout()
        val media = h.field<MediaPanel>("mediaPanel")
        assertEquals(View.VISIBLE, media.visibility)
        media.tapFirstEmoji()
        h.settle()
        assertEquals("Hi 🍕🍕", h.text)
    }

    @Test fun searchKeysOnlyChangeTheSearchWord() {
        val h = KeyboardHarness()
        h.type("hallo du ")
        val before = h.text
        h.tap(KeyType.EMOJI)
        h.layout()
        h.clickAll { it.contentDescription == "Suchen" }
        h.type("pizza rot")
        fun query() = h.field<StringBuilder>("searchQuery").toString()
        // Wort löschen und Cursor bewegen wirken im Suchfeld, nicht in der App
        h.service.onDeleteWord()
        assertEquals("pizza ", query())
        h.service.onDeleteWord()
        assertEquals("", query())
        h.type("izza")
        h.service.onCursorMove(-10)
        h.type("p")
        assertEquals("pizza", query())
        h.backspace()
        assertEquals("izza", query())
        assertEquals(before, h.text)
        // Dasselbe Feld neu gemeldet: die Suche bleibt offen
        h.service.onStartInputView(h.service.currentInputEditorInfo, true)
        assertEquals("searchRow", h.visibleRow())
    }

    @Test fun searchWordCanBeChangedAfterwards() {
        val h = KeyboardHarness()
        h.tap(KeyType.EMOJI)
        h.layout()
        h.clickAll { it.contentDescription == "Suchen" }
        h.type("pizza")
        h.tap(KeyType.ENTER)
        h.layout()
        // Im Ergebnis steht das Suchwort im Feld; antippen ändert es weiter, ✕ löscht es
        h.clickAll { it.contentDescription == "Suchen" }
        assertEquals("pizza", h.field<StringBuilder>("searchQuery").toString())
        h.tap(KeyType.ENTER)
        h.layout()
        assertTrue(h.clickAll { it.contentDescription == "Suche löschen" })
        assertEquals(null, org.robolectric.util.ReflectionHelpers.getField<String?>(h.field<MediaPanel>("mediaPanel"), "emojiQuery"))
    }

    @Test fun emojiSuggestionsFollowTheText() {
        val h = KeyboardHarness { it.learnFromTyping = true; it.emojiSuggestions = true }
        h.type("gute nacht")
        println("Beim Tippen: ${h.suggestions()}")
        assertTrue("${h.suggestions()}", "😴" in h.suggestions())
        h.space()
        println("Nach dem Wort: ${h.suggestions()}")
        h.pick("😴")
        assertEquals("Gute nacht 😴 ", h.text)
        // Smiley aus Zeichen wird angeboten und ersetzt
        h.type("super ")
        h.tap(KeyType.SYMBOLS)
        h.tap(":"); h.tap(")")
        h.space()
        println("Smiley: ${h.suggestions()}")
        h.pick("🙂")
        assertEquals("Gute nacht 😴 super 🙂 ", h.text)
        // Was man selbst nach einem Wort benutzt, wird gelernt
        val h2 = KeyboardHarness { it.learnFromTyping = true; it.emojiSuggestions = true }
        h2.type("feierabend ")
        h2.service.commitEmoji("🍻")
        h2.type(" morgen wieder feierabend")
        println("Gelernt: ${h2.suggestions()}")
        assertTrue("${h2.suggestions()}", "🍻" in h2.suggestions())
    }

    @Test fun spaceBarGrowsAfterACompleteWord() {
        fun tapLowB(assist: Int, typed: String): String {
            val h = KeyboardHarness { it.touchAssist = assist }
            h.type(typed)
            val b = h.letter('b')
            // knapp über der Leertaste: im unteren Rand der b-Taste
            h.tapKey(b, dy = 0.40f)
            return h.text
        }
        val without = tapLowB(0, "ich")
        val with = tapLowB(100, "ich")
        println("Unten auf b nach „ich“: ohne Treffhilfe „$without“, mit „$with“")
        assertEquals("Ichb", without)
        assertEquals("Ich ", with)
        // Mitten auf b bleibt immer b
        val h = KeyboardHarness { it.touchAssist = 100 }
        h.type("ich")
        h.tapKey(h.letter('b'))
        assertEquals("Ichb", h.text)
    }

    @Test fun dictationIsRefinedWhenTheExactModelIsDone() {
        val h = KeyboardHarness()
        h.type("so ")
        h.service.onResult("des is a test")
        val job = VoiceInput.Refine(1, "Genau", 3f, 4000L)
        h.service.onRefining(job)
        h.settle()
        val bar: TextView = h.field("refineText")
        println("Schnell: „${h.text}“, Leiste: ${bar.text}")
        // Fortschritt statt abgeschnittener Pünktchen: eigene Leiste mit Text und Ladebalken
        assertEquals("refineRow", h.visibleRow())
        assertTrue(bar.text.toString().contains("genauer"))
        assertTrue(bar.text.toString().contains("%"))
        assertFalse(bar.text.toString().contains("…"))          // keine abgeschnittenen Pünktchen mehr
        // Der schnelle Text ist markiert (vorläufig), damit man sieht, was ersetzt wird
        assertTrue(BaseInputConnection.getComposingSpanStart(h.edit.text) >= 0)
        assertEquals(1, h.edit.text.getSpans(0, h.edit.text.length, BackgroundColorSpan::class.java).size)
        h.service.onRefined(job, "das ist ein Test")
        h.settle()
        println("Genau: „${h.text}“, Leiste: ${bar.text}")
        assertEquals("So das ist ein Test ", h.text)
        // Danach keine Markierung mehr im Text
        assertEquals(-1, BaseInputConnection.getComposingSpanStart(h.edit.text))
        assertEquals(0, h.edit.text.getSpans(0, h.edit.text.length, BackgroundColorSpan::class.java).size)
        assertTrue(bar.text.toString().contains("verbessert"))
        // Rückgängig bringt den schnellen Text zurück
        h.clickAll { it is TextView && it.text.toString().contains("Rückgängig") }
        assertEquals("So des is a test ", h.text)
    }

    @Test fun dictationIsStillRefinedAfterTypingOn() {
        // Weitergetippt: Der diktierte Text wird trotzdem verbessert, das Getippte bleibt
        val h = KeyboardHarness()
        h.service.onResult("hallo welt")
        val job = VoiceInput.Refine(2, "Genau", 2f, 3000L)
        h.service.onRefining(job)
        h.type("x ")
        assertFalse(h.visibleRow() == "refineRow")     // Leiste wieder frei für Vorschläge
        assertEquals("Hallo welt x ", h.text)
        h.service.onRefined(job, "Hallo Welt!")
        h.settle()
        println("Dazwischen getippt: „${h.text}“")
        assertEquals("Hallo Welt! x ", h.text)
        h.type("ja")
        assertEquals("Hallo Welt! x ja", h.text)       // Cursor ist dort geblieben, wo getippt wurde

        // Mitten im Wort: erst nach dem Wort einsetzen
        val h2 = KeyboardHarness()
        h2.service.onResult("guten morgen")
        val j2 = VoiceInput.Refine(3, "Genau", 2f, 3000L)
        h2.service.onRefining(j2)
        h2.type("ok")
        h2.service.onRefined(j2, "Guten Morgen!")
        h2.settle()
        assertEquals("Guten morgen ok", h2.text)
        h2.space()
        assertEquals("Guten Morgen! ok ", h2.text)

        // Den diktierten Text selbst geändert: dann nicht ersetzen
        val h3 = KeyboardHarness()
        h3.service.onResult("hallo welt")
        val j3 = VoiceInput.Refine(4, "Genau", 2f, 3000L)
        h3.service.onRefining(j3)
        h3.backspace(); h3.backspace(); h3.backspace()
        val before = h3.text
        h3.service.onRefined(j3, "Hallo Welt!")
        h3.settle()
        assertEquals(before, h3.text)
    }

    @Test fun cancellingRefinementKeepsTheFastText() {
        val h = KeyboardHarness()
        h.service.onResult("des is a test")
        val job = VoiceInput.Refine(5, "Genau", 3f, 4000L)
        h.service.onRefining(job)
        h.settle()
        h.clickAll { it is TextView && it.text.toString() == "✕" && (it.parent as? View)?.visibility == View.VISIBLE }
        assertTrue(job.done)
        assertEquals("Des is a test ", h.text)
        assertEquals(0, h.edit.text.getSpans(0, h.edit.text.length, BackgroundColorSpan::class.java).size)
        h.service.onRefined(job, "Das ist ein Test")
        h.settle()
        assertEquals("Des is a test ", h.text)
    }

    @Test fun onlineButtonOnlyWhenSwitchedOn() {
        val h = KeyboardHarness()
        h.service.onResult("hallo")
        val job = VoiceInput.Refine(6, "Genau", 2f, 3000L)
        h.service.onRefining(job)
        h.settle()
        val online: TextView = h.field("refineOnline")
        assertEquals(View.GONE, online.visibility)       // Standard: aus
        assertFalse(h.prefs.voiceAccelButton)
    }

    @Test fun blueHintForLowercaseNouns() {
        val h = KeyboardHarness { it.markTypos = true; it.autocorrect = false }
        h.type("ich fahre das auto ")
        println("Blau: „${h.text}“ Leiste: ${h.suggestions()}")
        assertEquals(listOf("auto", "Auto"), h.suggestions().take(2))
        val slots: Array<android.widget.TextView?> = ReflectionHelpers.getField(h.service, "slots")
        val sq = slots[0] as SquiggleTextView
        assertTrue(sq.squiggle)
        assertEquals(ReflectionHelpers.getField<KeyboardTheme>(h.service, "theme").grammar, sq.squiggleColor)
        h.pick("Auto")
        assertEquals("Ich fahre das Auto ", h.text)
        // Korrekt geschriebene Sätze bleiben ohne Hinweis
        val h2 = KeyboardHarness { it.markTypos = true }
        h2.type("wir gehen morgen essen ")
        println("Ohne Hinweis: ${h2.suggestions()}")
        assertTrue(h2.suggestions().none { it == "Essen" || it == "Morgen" })
    }

    @Test fun wordIsCheckedAgainWhenTheCursorComesBack() {
        val h = KeyboardHarness { it.markTypos = true }
        h.type("ein fehelr hier ")
        // Cursor hinter „fehelr“ setzen, wie mit dem Finger
        val pos = h.text.indexOf("fehelr") + "fehelr".length
        h.edit.setSelection(pos)
        ReflectionHelpers.setField(h.service, "lastEditTime", -100_000L)
        h.service.onUpdateSelection(h.text.length, h.text.length, pos, pos, -1, -1)
        h.settle()
        println("Cursor hinter fehelr: ${h.suggestions()}")
        assertTrue(h.suggestions().contains("Fehler"))
        h.pick("Fehler")
        println("Nach Korrektur: „${h.text}“")
        assertTrue(h.text.startsWith("Ein Fehler hier"))
    }

    @Test fun earlierTypoStaysVisibleInTheBar() {
        val h = KeyboardHarness { it.markTypos = true; it.autocorrect = false }
        h.type("ein fehller und noch mehr dazu ")
        println("Früherer Fehler: ${h.suggestions()}")
        assertEquals("fehller", h.suggestions()[0])
        val slots: Array<android.widget.TextView?> = ReflectionHelpers.getField(h.service, "slots")
        assertTrue((slots[0] as SquiggleTextView).squiggle)
        h.pick("fehller")
        println("Verbesserungen: ${h.suggestions()}")
        h.pick("Fehler")
        println("Nach Korrektur: „${h.text}“")
        assertEquals("Ein Fehler und noch mehr dazu ", h.text)
        assertTrue(h.suggestions().none { it == "fehller" })
        // Langer Druck: in diesem Feld nicht mehr anzeigen
        h.type("blxrpf ist da ")
        assertEquals("blxrpf", h.suggestions()[0])
        slots[0]!!.performLongClick(); h.settle()
        assertTrue(h.suggestions().none { it == "blxrpf" })
    }

    @Test fun suggestionsAlsoWhereWebPagesTurnThemOff() {
        val type = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        val h = KeyboardHarness(type) { it.suggestEverywhere = true }
        h.type("hall")
        println("Browserfeld mit Vorschlägen: ${h.suggestions()}")
        assertTrue(h.suggestions().any { it.equals("hallo", true) })
        val h2 = KeyboardHarness(type) { it.suggestEverywhere = false }
        h2.type("hall")
        assertTrue(h2.suggestions().none { it.equals("hallo", true) })
        h2.prefs.suggestEverywhere = true
    }

    @Test fun bavarianIsNotMarkedAsTypo() {
        val h = KeyboardHarness { it.bavarian = true; it.autocorrect = true; it.markTypos = true }
        h.type("griass di oida i hob des ned gwusst ")
        println("Bairisch getippt: „${h.text}“, Vorschläge danach: ${h.suggestions()}")
        // Autocorrect an: trotzdem bleibt alles so, wie getippt
        assertEquals("Griass di oida i hob des ned gwusst ", h.text)
        val spans = h.edit.text.getSpans(0, h.edit.text.length, android.text.style.SuggestionSpan::class.java)
        assertEquals("rote Markierungen: ${spans.size}", 0, spans.size)
        h.type("pfiat")
        h.space()
        println("Nach „pfiat“: ${h.suggestions()}")
        assertTrue("${h.suggestions()}", h.suggestions().any { it == "di" })
    }

    @Test fun emojiReplacesTheWord() {
        // Standard: „Geige“ wird zu 🎻
        val h = KeyboardHarness { it.emojiSuggestions = true; it.emojiReplacesWord = true; it.learnFromTyping = false }
        assertTrue(h.prefs.emojiReplacesWord)
        h.type("ich spiele geige")
        println("Geige beim Tippen: ${h.suggestions()}")
        h.pick("🎻")
        assertEquals("Ich spiele 🎻 ", h.text)
        // Nach dem Leerzeichen geht es auch
        h.type("und fahre auto ")
        println("Auto danach: ${h.suggestions()}")
        h.pick("🚗")
        assertEquals("Ich spiele 🎻 und fahre 🚗 ", h.text)
        // Wendungen bleiben stehen
        h.type("gute nacht ")
        h.pick("😴")
        assertEquals("Ich spiele 🎻 und fahre 🚗 gute nacht 😴 ", h.text)
        // Langer Druck auf das Emoji: selbst wählen
        h.type("meine geige")
        val slots: Array<android.widget.TextView?> = ReflectionHelpers.getField(h.service, "slots")
        val i = h.suggestions().indexOf("🎻")
        slots[i]!!.performLongClick()
        h.settle()
        println("Auswahl nach langem Druck: ${h.suggestions()}")
        assertEquals(listOf("geige 🎻", "🎻", "Mehr …"), h.suggestions())
        h.pick("geige 🎻")
        assertEquals("Ich spiele 🎻 und fahre 🚗 gute nacht 😴 meine geige 🎻 ", h.text)
        // Option aus: Emoji kommt hinter das Wort
        val h2 = KeyboardHarness { it.emojiSuggestions = true; it.emojiReplacesWord = false }
        h2.type("geige")
        h2.pick("🎻")
        assertEquals("Geige 🎻 ", h2.text)
        h2.prefs.emojiReplacesWord = true
    }

    @Test fun emojiListScrollsWithTheFinger() {
        val h = KeyboardHarness()
        h.tap(KeyType.EMOJI)
        h.attachToWindow()
        val list = ReflectionHelpers.getField<android.widget.ListView>(h.field<MediaPanel>("mediaPanel"), "emojiList")
        assertTrue(list.height > 0)
        val before = list.firstVisiblePosition
        println("Liste: h=${list.height} kinder=${list.childCount} zeilen=${list.count} letzte=${list.lastVisiblePosition} parent=${(list.parent as View).height} panel=${h.field<MediaPanel>("mediaPanel").height}")
        // Finger auf ein Emoji setzen und nach oben ziehen
        val t0 = android.os.SystemClock.uptimeMillis()
        val x = list.width / 2f
        val y0 = list.height * 0.8f
        fun ev(a: Int, y: Float, dt: Long) = android.view.MotionEvent.obtain(t0, t0 + dt, a, x, y, 0)
        list.dispatchTouchEvent(ev(android.view.MotionEvent.ACTION_DOWN, y0, 0))
        for (i in 1..12) list.dispatchTouchEvent(ev(android.view.MotionEvent.ACTION_MOVE, y0 - i * list.height * 0.06f, i * 16L))
        list.dispatchTouchEvent(ev(android.view.MotionEvent.ACTION_UP, y0 - 12 * list.height * 0.06f, 13 * 16L))
        h.settle()
        println("Emoji-Liste: Zeile $before -> ${list.firstVisiblePosition}")
        assertTrue(list.firstVisiblePosition > before)
        assertFalse(list.isFastScrollEnabled)
        assertEquals("nichts eingefügt", "", h.text)
        // Das Emoji ganz rechts lässt sich antippen
        val row = (0 until list.childCount).map { list.getChildAt(it) }.first { it is android.widget.LinearLayout } as android.widget.LinearLayout
        val last = row.getChildAt(row.childCount - 1) as android.widget.TextView
        val loc = IntArray(2); last.getLocationInWindow(loc)
        val lx = loc[0] + last.width / 2f
        val ly = loc[1] + last.height / 2f
        val rootView = list.rootView
        val t1 = t0 + 1000
        rootView.dispatchTouchEvent(android.view.MotionEvent.obtain(t1, t1, android.view.MotionEvent.ACTION_DOWN, lx, ly, 0))
        rootView.dispatchTouchEvent(android.view.MotionEvent.obtain(t1, t1 + 40, android.view.MotionEvent.ACTION_UP, lx, ly, 0))
        h.settle()
        println("Rechtes Emoji angetippt: ${last.text} -> „${h.text}“")
        assertEquals(last.text.toString(), h.text)
    }

    @Test fun copiedTextIsOfferedForPasting() {
        val h = KeyboardHarness()
        h.type("code ")
        val cm = h.service.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("", "482913"))
        h.settle()
        println("Zwischenablage-Vorschlag: " + h.suggestions())
        val i = h.suggestions().indexOfFirst { it.contains("482913") }
        assertTrue(i >= 0)
        h.pick(i)
        assertEquals("Code 482913", h.text)
    }

    @Test fun oneHandedModeStillHitsTheRightKeys() {
        val h = KeyboardHarness()
        val full = h.keyboard.width
        h.call("toggleOneHanded")
        h.layout()
        assertTrue(h.keyboard.width < full * 0.9)
        h.type("hallo du")
        assertEquals("Hallo du", h.text)
        h.call("toggleOneHanded")
        h.layout()
        assertEquals(full, h.keyboard.width)
    }

    @Test fun resizeByDraggingTheTopEdge() {
        val h = KeyboardHarness()
        h.call("startResize")
        val overlay = h.field<View>("resizeOverlay")
        val t = android.os.SystemClock.uptimeMillis()
        overlay.dispatchTouchEvent(MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, 500f, 20f, 0))
        overlay.dispatchTouchEvent(MotionEvent.obtain(t, t + 50, MotionEvent.ACTION_MOVE, 500f, -120f, 0))
        overlay.dispatchTouchEvent(MotionEvent.obtain(t, t + 60, MotionEvent.ACTION_UP, 500f, -120f, 0))
        h.settle()
        println("Größe nach Ziehen: ${h.prefs.keyHeightPercent} %")
        assertTrue(h.prefs.keyHeightPercent in 115..140)
        // unten ziehen: Abstand zum Rand
        overlay.dispatchTouchEvent(MotionEvent.obtain(t, t + 100, MotionEvent.ACTION_DOWN, 500f, overlay.height - 20f, 0))
        overlay.dispatchTouchEvent(MotionEvent.obtain(t, t + 150, MotionEvent.ACTION_MOVE, 500f, overlay.height - 110f, 0))
        overlay.dispatchTouchEvent(MotionEvent.obtain(t, t + 160, MotionEvent.ACTION_UP, 500f, overlay.height - 110f, 0))
        h.settle()
        println("Abstand nach Ziehen: ${h.prefs.bottomPadDp} dp")
        assertTrue(h.prefs.bottomPadDp in 20..36)
        // Weit nach oben ziehen: die Tastatur bleibt unten (Abstand höchstens 36 dp)
        overlay.dispatchTouchEvent(MotionEvent.obtain(t, t + 200, MotionEvent.ACTION_DOWN, 500f, overlay.height - 20f, 0))
        overlay.dispatchTouchEvent(MotionEvent.obtain(t, t + 250, MotionEvent.ACTION_MOVE, 500f, -1500f, 0))
        overlay.dispatchTouchEvent(MotionEvent.obtain(t, t + 260, MotionEvent.ACTION_UP, 500f, -1500f, 0))
        h.settle()
        assertEquals(36, h.prefs.bottomPadDp)
        // In der unteren Hälfte (nicht am Griff) ziehen ändert nur die Größe
        overlay.dispatchTouchEvent(MotionEvent.obtain(t, t + 300, MotionEvent.ACTION_DOWN, 500f, overlay.height * 0.7f, 0))
        overlay.dispatchTouchEvent(MotionEvent.obtain(t, t + 350, MotionEvent.ACTION_MOVE, 500f, overlay.height * 0.7f + 200, 0))
        overlay.dispatchTouchEvent(MotionEvent.obtain(t, t + 360, MotionEvent.ACTION_UP, 500f, overlay.height * 0.7f + 200, 0))
        h.settle()
        assertEquals(36, h.prefs.bottomPadDp)
        println("Größe nach Ziehen in der unteren Hälfte: ${h.prefs.keyHeightPercent} %")
        assertTrue(h.prefs.keyHeightPercent < 115)
        h.prefs.bottomPadDp = 0
        h.call("endResize")
        h.type("ok")
        assertEquals("Ok", h.text)
    }
}
