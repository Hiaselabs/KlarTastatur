package io.github.hiaselabs.tastatur

import android.content.Context
import android.content.Intent
import android.graphics.drawable.Drawable
import android.view.autofill.AutofillManager

/**
 * Welcher Passwort-Manager ist auf dem Handy? Nur Name, Symbol und Startknopf – Passwörter liest die
 * Tastatur nie. Ausgefüllt wird über den Autofill-Dienst von Android, das Symbol kommt aus der installierten App.
 */
object PasswordManagers {
    /** @param fills ist er in Android als Autofill-Dienst gewählt? */
    class Manager(val pkg: String, val label: String, val icon: Drawable?, val launch: Intent?, val fills: Boolean)

    /** Bekannte Passwort-Manager, damit sie auch gefunden werden, wenn Android noch einen anderen Dienst benutzt. */
    private val KNOWN = listOf(
        "com.x8bit.bitwarden", "com.onepassword.android", "proton.android.pass", "com.dashlane",
        "com.lastpass.lpandroid", "com.callpod.android_apps.keeper", "com.nordpass.android.app.password.manager",
        "io.enpass.app", "com.siber.roboform", "keepass2android.keepass2android",
        "com.kunzisoft.keepass.libre", "com.kunzisoft.keepass.free",
    )
    private const val GOOGLE = "com.google.android.gms"

    /** Paket des in Android gewählten Autofill-Dienstes, null = keiner. */
    fun serviceName(ctx: Context): String? = try {
        ctx.getSystemService(AutofillManager::class.java)?.autofillServiceComponentName?.packageName
    } catch (_: Exception) { null }

    /** Ein installierter Passwort-Manager geht vor; sonst der Autofill-Dienst des Handys (z. B. Google). */
    fun current(ctx: Context): Manager? {
        val active = serviceName(ctx)
        if (active != null && active in KNOWN) manager(ctx, active, true)?.let { return it }
        for (p in KNOWN) manager(ctx, p, false)?.let { return it }
        return active?.let { manager(ctx, it, true) }
    }

    private fun manager(ctx: Context, pkg: String, fills: Boolean): Manager? = try {
        val pm = ctx.packageManager
        val info = pm.getApplicationInfo(pkg, 0)
        if (pkg == GOOGLE) Manager(pkg, "Google", null, null, fills)
        else Manager(pkg, pm.getApplicationLabel(info).toString(), pm.getApplicationIcon(info), pm.getLaunchIntentForPackage(pkg), fills)
    } catch (_: Exception) { null }
}
