package io.github.hiaselabs.tastatur

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.os.PersistableBundle
import android.text.InputType
import android.widget.LinearLayout
import android.widget.TextView
import io.github.hiaselabs.tastatur.PersonalData.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/** „Meine Daten“, Felderkennung, Autofill-Anfrage und die verbesserte Zwischenablage. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w384dp-h832dp-450dpi")
class AutofillTest {

    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val emailField = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS

    private fun chips(h: KeyboardHarness): List<TextView> {
        val row: LinearLayout = h.field("fillChips")
        return (0 until row.childCount).mapNotNull { row.getChildAt(it) as? TextView }
    }

    private fun clickChip(h: KeyboardHarness, text: String) {
        val c = chips(h).firstOrNull { it.text.toString().contains(text) }
        assertNotNull("Knopf „$text“ nicht in ${chips(h).map { it.text }}", c)
        c!!.performClick()
        h.settle()
    }

    private fun clipboard(h: KeyboardHarness) =
        h.service.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager

    // ---------------------------------------------------------------- Felderkennung

    @Test fun fieldsAreRecognized() {
        val text = InputType.TYPE_CLASS_TEXT
        assertEquals(Kind.EMAIL, PersonalData.detect(emailField, ""))
        assertEquals(Kind.EMAIL, PersonalData.detect(text, "E-Mail-Adresse"))
        assertEquals(Kind.EMAIL, PersonalData.detect(text, "Benutzername"))
        assertEquals(Kind.PHONE, PersonalData.detect(InputType.TYPE_CLASS_PHONE, ""))
        assertEquals(Kind.PHONE, PersonalData.detect(text, "Handynummer"))
        assertEquals(Kind.ZIP, PersonalData.detect(InputType.TYPE_CLASS_NUMBER, "PLZ"))
        assertEquals(Kind.CITY, PersonalData.detect(text, "Ort"))
        assertEquals(Kind.STREET, PersonalData.detect(text, "Straße und Hausnummer"))
        assertEquals(Kind.FIRST_NAME, PersonalData.detect(text, "Vorname"))
        assertEquals(Kind.LAST_NAME, PersonalData.detect(text, "Nachname"))
        assertEquals(Kind.NAME, PersonalData.detect(text or InputType.TYPE_TEXT_VARIATION_PERSON_NAME, ""))
        assertEquals(Kind.ADDRESS, PersonalData.detect(text or InputType.TYPE_TEXT_VARIATION_POSTAL_ADDRESS, ""))
        // Passwörter und normale Textfelder: keine eigenen Daten
        assertNull(PersonalData.detect(text or InputType.TYPE_TEXT_VARIATION_PASSWORD, "E-Mail"))
        assertNull(PersonalData.detect(text, "Passwort"))
        assertNull(PersonalData.detect(text, "Nachricht schreiben"))
        assertNull(PersonalData.detect(InputType.TYPE_CLASS_NUMBER, "Betrag"))
    }

    @Test fun emailIsCompletedAfterTheAtSign() {
        val plain = PersonalData.emailCompletions("sepp@g", emptyList())
        assertEquals("sepp@gmail.com", plain.first())
        assertTrue("sepp@gmx.de" in plain)
        // Eigene Domains kommen zuerst
        val own = PersonalData.emailCompletions("max@", listOf("sepp@hiaselabs.de"))
        assertEquals("max@hiaselabs.de", own.first())
        // Kein Vorschlag für „@max“ oder zwei @
        assertTrue(PersonalData.emailCompletions("@max", emptyList()).isEmpty())
        assertTrue(PersonalData.emailCompletions("a@b@c", emptyList()).isEmpty())
    }

    // ---------------------------------------------------------------- Meine Daten in der Leiste

    @Test fun savedEmailIsOfferedInEmailFields() {
        PersonalData(context).add(Kind.EMAIL, "sepp@beispiel.de")
        val h = KeyboardHarness(emailField)
        assertEquals("fillRow", h.visibleRow())
        h.screenshot("meine_daten_email")
        clickChip(h, "sepp@beispiel.de")
        assertEquals("sepp@beispiel.de", h.text)
    }

    @Test fun addressPartsAreOfferedByFieldHint() {
        PersonalData(context).apply {
            add(Kind.STREET, "Hauptstraße 5")
            add(Kind.ZIP, "94315")
            add(Kind.CITY, "Straubing")
        }
        val h = KeyboardHarness(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_POSTAL_ADDRESS)
        assertEquals("fillRow", h.visibleRow())
        val labels = chips(h).map { it.text.toString() }
        assertTrue(labels.toString(), labels.any { it.contains("Hauptstraße 5") })
        assertTrue(labels.toString(), labels.any { it.contains("Hauptstraße 5, 94315 Straubing") })
    }

    @Test fun atSignCompletesEmailInNormalText() {
        val h = KeyboardHarness()
        h.edit.setText("Schreib an sepp@g")
        h.edit.setSelection(h.edit.text.length)
        h.call("refreshSuggestions")
        assertEquals("fillRow", h.visibleRow())
        clickChip(h, "sepp@gmail.com")
        assertEquals("Schreib an sepp@gmail.com ", h.text)
        // Danach wieder normale Wortvorschläge
        assertFalse(h.visibleRow() == "fillRow")
    }

    @Test fun mentionsDoNotTriggerEmailSuggestions() {
        val h = KeyboardHarness()
        h.edit.setText("Hallo @max")
        h.edit.setSelection(h.edit.text.length)
        h.call("refreshSuggestions")
        assertFalse(h.visibleRow() == "fillRow")
    }

    @Test fun typedEmailIsRememberedWhenLeavingTheField() {
        val h = KeyboardHarness(emailField)
        h.edit.setText("neu@beispiel.de")
        h.edit.setSelection(h.edit.text.length)
        h.call("refreshSuggestions")
        h.service.onFinishInputView(true)
        assertTrue(PersonalData(context).values(Kind.EMAIL).contains("neu@beispiel.de"))
    }

    @Test fun emailsAreNotLearnedWhenLearningIsOff() {
        val h = KeyboardHarness(emailField) { it.learnEmails = false }
        h.edit.setText("privat@beispiel.de")
        h.edit.setSelection(h.edit.text.length)
        h.call("refreshSuggestions")
        h.service.onFinishInputView(true)
        assertFalse(PersonalData(context).values(Kind.EMAIL).contains("privat@beispiel.de"))
    }

    @Test fun nothingPersonalInPasswordFields() {
        PersonalData(context).add(Kind.EMAIL, "sepp@beispiel.de")
        val h = KeyboardHarness(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        assertFalse(h.visibleRow() == "fillRow")
    }

    // ---------------------------------------------------------------- Autofill des Handys

    @Test fun keyboardAsksForInlineAutofillWithStyle() {
        val h = KeyboardHarness()
        val req = h.service.onCreateInlineSuggestionsRequest(Bundle())
        assertNotNull(req)
        val spec = req!!.inlinePresentationSpecs.first()
        assertFalse("Autofill-Dienste brauchen den Stil, sonst zeigen sie nichts", spec.style.isEmpty)
        // Abschaltbar
        h.prefs.autofillBar = false
        assertNull(h.service.onCreateInlineSuggestionsRequest(Bundle()))
    }

    // ---------------------------------------------------------------- Zwischenablage

    @Test fun copyingTheSameTextAgainOffersItAgain() {
        val h = KeyboardHarness()
        val cm = clipboard(h)
        cm.setPrimaryClip(ClipData.newPlainText("", "Hallo Welt"))
        h.settle()
        val i = h.suggestions().indexOfFirst { it.contains("Hallo Welt") }
        val store: ClipboardStore = h.field("clip")
        assertTrue(h.suggestions().toString() + " aktuell=" + store.current?.text + " recent=" + store.recent()?.text +
            " Fehler=" + store.lastError?.stackTraceToString()?.take(1500) + " Zeile=" + h.visibleRow(), i >= 0)
        h.pick(i)
        assertEquals("Hallo Welt", h.text)
        assertTrue(h.suggestions().none { it.contains("Hallo Welt") })
        // Noch einmal dasselbe kopiert: wieder anbieten (früher ging das nicht)
        cm.setPrimaryClip(ClipData.newPlainText("", "Hallo Welt"))
        h.settle()
        assertTrue(h.suggestions().toString(), h.suggestions().any { it.contains("Hallo Welt") })
    }

    @Test fun copiedPasswordIsOfferedHiddenAndNeverStored() {
        val h = KeyboardHarness()
        val clip = ClipData.newPlainText("", "Geheim!42")
        clip.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
        clipboard(h).setPrimaryClip(clip)
        h.settle()
        val s = h.suggestions()
        val i = s.indexOfFirst { it.contains("🔒") }
        assertTrue(s.toString(), i >= 0)
        assertTrue(s.none { it.contains("Geheim") })
        h.pick(i)
        assertEquals("Geheim!42", h.text)
        assertFalse(File(context.filesDir, "clipboard.json").let { it.exists() && it.readText().contains("Geheim") })
    }

    @Test fun copyTimeComesFromTheSystemOnlyWhenPlausible() {
        val now = System.currentTimeMillis()
        // Vor zwei Stunden kopiert (Tastatur war da aus): nicht mehr „frisch“
        assertEquals(now - 7_200_000L, ClipboardStore.copyTime(now - 7_200_000L, now))
        // Kein brauchbarer Zeitpunkt (fehlt oder z. B. Zeit seit dem Einschalten): „jetzt bemerkt“
        assertEquals(now, ClipboardStore.copyTime(0L, now))
        assertEquals(now, ClipboardStore.copyTime(100L, now))
        assertEquals(now, ClipboardStore.copyTime(259_200_000L, now))
    }

    @Test fun differentClipsAreBothNoticed() {
        val h = KeyboardHarness()
        val store = ClipboardStore(h.service)
        val cm = clipboard(h)
        cm.setPrimaryClip(ClipData.newPlainText("", "erstes"))
        assertTrue(store.capture())
        assertFalse("nichts Neues", store.capture())
        cm.setPrimaryClip(ClipData.newPlainText("", "zweites"))
        assertTrue("capture=false, Fehler: " + store.lastError, store.capture())
        assertEquals("zweites", store.recent()?.text)
    }
}
