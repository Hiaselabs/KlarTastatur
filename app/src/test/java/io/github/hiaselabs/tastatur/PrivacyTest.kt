package io.github.hiaselabs.tastatur

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.widget.TextView
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities
import org.robolectric.util.ReflectionHelpers
import java.io.File
import java.io.IOException

/** Getippter Text darf das Handy nie ungefragt verlassen. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PrivacyTest {
    private val context get() = RuntimeEnvironment.getApplication()

    private fun online() {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = ShadowNetworkCapabilities.newInstance()
        shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, caps)
    }

    @Test fun learnedWordsStayOnThePhone() {
        val v = VoiceInput(context, Prefs(context))
        v.vocabulary = listOf("Geheimwort")
        assertTrue(v.buildPrompt(aufDemHandy = true).contains("Geheimwort"))
        assertFalse(v.buildPrompt(aufDemHandy = false).contains("Geheimwort"))
        assertEquals(listOf("Geheimwort"), v.biasingWords(onDevice = true))
        assertTrue(v.biasingWords(onDevice = false).isEmpty())
    }

    @Test fun copiedTextIsGoneAfterAnHourEvenWithoutNewCopy() {
        val file = File(context.filesDir, "clipboard.json")
        val store = ClipboardStore(context)
        val now = System.currentTimeMillis()
        store.items += ClipboardStore.Item("alt und geheim", false, now)
        store.items += ClipboardStore.Item("angeheftet", true, now)
        store.expire(now + ClipboardStore.RETENTION_MS / 2)
        assertEquals(2, store.items.size)
        store.expire(now + ClipboardStore.RETENTION_MS + 1000)
        assertEquals(listOf("angeheftet"), store.items.map { it.text })
        assertFalse(file.readText().contains("geheim"))
    }

    @Test fun modelChecksumIsComputedCorrectly() {
        val f = File(context.cacheDir, "abc.bin").apply { writeText("abc") }
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", OfflineWhisper.sha256(f))
        for (m in OfflineWhisper.Model.entries) assertTrue(m.name, Regex("[0-9a-f]{64}").matches(m.sha256))
    }

    @Test fun switchedOffGroqNeverGetsARecording() {
        online()
        val p = Prefs(context)
        val v = VoiceInput(context, p)
        p.groqKey = "gsk_test"
        p.useGroq = true
        assertEquals(VoiceInput.Engine.GROQ, v.engine())
        // Ausgeschaltet: auch ohne Offline-Modell nicht zu Groq
        p.useGroq = false
        assertEquals(VoiceInput.Engine.ANDROID, v.engine())
        // Passwort- und Inkognito-Felder: selbst eingeschaltet nur auf dem Handy
        p.useGroq = true
        v.nurOffline = true
        assertEquals(VoiceInput.Engine.OFFLINE, v.engine())
    }

    private val text = InputType.TYPE_CLASS_TEXT

    @After fun reset() { Net.gesperrt = false }

    @Test fun passwordAndIncognitoFieldsAreFullyOffline() {
        for (type in listOf(
            text or InputType.TYPE_TEXT_VARIATION_PASSWORD,
            text or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            text or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
            InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD,
        )) {
            Net.gesperrt = false
            val h = KeyboardHarness(type)
            assertTrue("Feld $type", Net.gesperrt)
            assertTrue(h.field<VoiceInput>("voice").nurOffline)
            assertFalse(h.field<SuggestionEngine>("engine").learning)
        }
        val h = KeyboardHarness(text)
        assertFalse(Net.gesperrt)
        h.service.onStartInputView(EditorInfo().apply {
            inputType = text
            imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        }, false)
        assertTrue("Inkognito", Net.gesperrt)
        // Zurück im normalen Feld geht alles wieder
        h.service.onStartInputView(EditorInfo().apply { inputType = text }, false)
        assertFalse(Net.gesperrt)
    }

    @Test fun lockedNetNeverConnects() {
        Net.gesperrt = true
        val e = assertThrows(IOException::class.java) { Net.get("https://api.giphy.com/v1/gifs/trending") }
        assertTrue(e.message!!.contains("offline"))
    }

    @Test fun typedSearchWordNeedsConsent() {
        val h = KeyboardHarness { it.giphyKey = "test"; it.giphySearchAllowed = false }
        Net.gesperrt = true // im Test nie wirklich verbinden
        h.tap(KeyType.EMOJI)
        val panel = h.field<MediaPanel>("mediaPanel")
        Net.gesperrt = false
        panel.search(MediaPanel.Tab.GIF, "geheim")
        Net.gesperrt = true
        assertFalse(h.prefs.giphySearchAllowed)
        assertEquals(null, ReflectionHelpers.getField<String?>(panel, "gifQuery"))
        val status = ReflectionHelpers.getField<TextView>(panel, "status")
        assertTrue(status.text.contains("GIPHY"))
        status.performClick()
        assertTrue(h.prefs.giphySearchAllowed)
        assertEquals("geheim", ReflectionHelpers.getField<String?>(panel, "gifQuery"))
    }

    /** Neue Stellen, die ins Netz gehen, fallen hier auf und müssen bewusst eingetragen werden. */
    @Test fun onlyKnownPlacesOpenConnections() {
        val found = File("src/main/java").walkTopDown().filter { it.isFile }
            .filter { f -> f.readText().let { "openConnection(" in it || "Socket(" in it || "WebView(" in it } }
            .map { it.name }.toSortedSet()
        assertEquals(sortedSetOf("Media.kt", "OfflineWhisper.kt", "SettingsActivity.kt", "Updater.java", "VoiceInput.kt"), found)
    }
}
