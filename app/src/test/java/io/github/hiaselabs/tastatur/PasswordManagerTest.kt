package io.github.hiaselabs.tastatur

import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.text.InputType
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PasswordManagerTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val password = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
    private val bitwarden = "com.x8bit.bitwarden"

    private fun install() {
        val pm = shadowOf(context.packageManager)
        pm.installPackage(PackageInfo().apply {
            packageName = bitwarden
            applicationInfo = ApplicationInfo().apply { packageName = bitwarden; name = "Bitwarden"; nonLocalizedLabel = "Bitwarden" }
        })
        val c = ComponentName(bitwarden, "$bitwarden.Main")
        pm.addActivityIfNotPresent(c)
        pm.addIntentFilterForActivity(c, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) })
    }

    private fun chips(h: KeyboardHarness): List<TextView> {
        val row: LinearLayout = h.field("fillChips")
        return (0 until row.childCount).map { (row as ViewGroup).getChildAt(it) }.filterIsInstance<TextView>()
    }

    @Test fun withoutManagerNothingChanges() {
        assertNull(PasswordManagers.current(context))
        assertFalse(KeyboardHarness(password).visibleRow() == "fillRow")
    }

    @Test fun passwordFieldOffersTheManagerAndOpensIt() {
        install()
        val h = KeyboardHarness(password)
        assertEquals("fillRow", h.visibleRow())
        val c = chips(h).single { it.text == "Bitwarden öffnen" }
        assertTrue("Symbol der App", c.compoundDrawablesRelative[0] != null)
        c.performClick()
        assertEquals(bitwarden, shadowOf(context).nextStartedActivity.component?.packageName)
    }

    @Test fun normalTextFieldsAndSwitchedOffStayFree() {
        install()
        assertFalse(KeyboardHarness().visibleRow() == "fillRow")
        assertFalse(KeyboardHarness(password) { it.managerButton = false }.visibleRow() == "fillRow")
    }

    // ---------------------------------------------------------------- Umzug

    private fun zip(vararg names: String) = ByteArrayInputStream(ByteArrayOutputStream().also { o ->
        ZipOutputStream(o).use { z -> for (n in names) { z.putNextEntry(ZipEntry(n)); z.write(n.toByteArray()); z.closeEntry() } }
    }.toByteArray())

    @Test fun moveAcceptsOnlyCompleteAndSafeArchives() {
        val dir = File(context.cacheDir, "umzugtest").apply { mkdirs() }
        Umzug.unzip(zip("files/a/b.txt", "shared_prefs/settings.xml", "ENDE"), dir)
        assertEquals("files/a/b.txt", File(dir, "files/a/b.txt").readText())
        assertThrows(IllegalStateException::class.java) { Umzug.unzip(zip("files/a.txt"), dir) }
        assertThrows(IllegalStateException::class.java) { Umzug.unzip(zip("files/../../x.txt", "ENDE"), dir) }
        assertThrows(IllegalStateException::class.java) { Umzug.unzip(zip("lib/x.so", "ENDE"), dir) }
        assertFalse(Umzug(context).available())
    }
}
