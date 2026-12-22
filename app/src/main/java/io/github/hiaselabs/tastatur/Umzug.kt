package io.github.hiaselabs.tastatur

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import java.io.File
import java.util.zip.ZipInputStream

/**
 * Übernimmt einmalig die Daten der bisherigen KlarTastatur, die unter einer anderen App-Kennung lief:
 * gelernte Wörter, Einstellungen, „Meine Daten“, Sticker und Sprachmodelle. Beide Apps müssen mit demselben
 * Schlüssel signiert sein, sonst passiert nichts. Alles bleibt auf dem Handy.
 */
class Umzug(private val ctx: Context) {
    private val marker = File(ctx.filesDir, "umzug.done")
    private val staging = File(ctx.dataDir, "umzug")

    /** Gibt es eine bisherige App, deren Daten noch nicht übernommen sind? */
    fun available(): Boolean = !marker.exists() && source() != null

    private fun source(): String? = try {
        val pm = ctx.packageManager
        val old = pm.resolveContentProvider(AUTHORITY, 0)?.packageName
        old?.takeIf { it != ctx.packageName && pm.checkSignatures(it, ctx.packageName) == PackageManager.SIGNATURE_MATCH }
    } catch (_: Exception) { null }

    /** Alles in einen Zwischenordner kopieren. Wirft bei Fehlern, die vorhandenen Daten bleiben dann unberührt. */
    fun fetch() {
        checkNotNull(source()) { "Die bisherige App wurde nicht gefunden." }
        staging.deleteRecursively()
        staging.mkdirs()
        val input = checkNotNull(ctx.contentResolver.openInputStream(Uri.parse("content://$AUTHORITY/daten")))
        unzip(input, staging)
    }

    /** Zwischenordner übernehmen. Danach muss der Prozess sofort neu starten, sonst schreibt er Altes zurück. */
    fun apply() {
        for (name in FOLDERS) {
            val from = File(staging, name)
            if (!from.isDirectory) continue
            from.copyRecursively(File(ctx.dataDir, name), overwrite = true)
        }
        staging.deleteRecursively()
        marker.writeText("ok")
    }

    companion object {
        const val AUTHORITY = "io.github.hiaselabs.umzug"
        private const val END = "ENDE"
        private val FOLDERS = listOf("files", "shared_prefs")

        /** Nur Dateien unter files/ und shared_prefs/, und nur wenn die Endmarke da ist (sonst abgebrochen). */
        internal fun unzip(input: java.io.InputStream, target: File) {
            var complete = false
            val base = target.canonicalPath + File.separator
            ZipInputStream(input.buffered()).use { zip ->
                while (true) {
                    val e = zip.nextEntry ?: break
                    if (e.name == END) { complete = true; continue }
                    val f = File(target, e.name)
                    check(f.canonicalPath.startsWith(base) && FOLDERS.any { e.name.startsWith("$it/") }) { "Unerwartete Datei: ${e.name}" }
                    f.parentFile!!.mkdirs()
                    f.outputStream().use { zip.copyTo(it) }
                }
            }
            check(complete) { "Die Übertragung wurde unterbrochen." }
        }
    }
}
