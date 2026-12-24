package io.github.hiaselabs.tastatur

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities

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
}
