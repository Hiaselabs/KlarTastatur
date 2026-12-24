package io.github.hiaselabs.tastatur

import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Verlauf der Zwischenablage: merkt sich Kopiertes (außer Passwörtern) für eine Stunde,
 * angeheftete Einträge bleiben dauerhaft. Liegt nur im privaten Speicher der App.
 *
 * Außerdem weiß die Tastatur, was gerade frisch kopiert wurde ([recent]) – wie bei Gboard auch dann,
 * wenn derselbe Text noch einmal kopiert wird, wenn es ein Passwort ist (wird nur verdeckt angeboten
 * und nie gespeichert) oder wenn ein Bild kopiert wurde.
 */
class ClipboardStore(private val context: Context) {

    class Item(val text: String, var pinned: Boolean, var time: Long)

    enum class Kind { TEXT, SECRET, IMAGE }

    /**
     * Was gerade in der Zwischenablage liegt.
     * @param text nur bei [Kind.TEXT]; Passwörter werden erst beim Einfügen gelesen
     * @param time wann kopiert wurde (Zeitpunkt vom System, sonst wann die Tastatur es bemerkt hat)
     */
    class Current(val kind: Kind, val text: String?, val uri: Uri?, val mime: String?, val time: Long)

    val items = mutableListOf<Item>()
    private val file = File(context.filesDir, "clipboard.json")
    private val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    var onNewClip: ((Current) -> Unit)? = null

    /** Verlauf führen? Beim Abschalten wird alles Nicht-Angeheftete sofort gelöscht. */
    var enabled = true
        set(v) {
            if (field && !v) { clearUnpinned(); current = null }
            field = v
        }

    /** Zuletzt bemerkter Inhalt der Zwischenablage (nur im Arbeitsspeicher). */
    var current: Current? = null
        private set
    /** Schon eingefügt? Dann nicht mehr als Vorschlag anbieten. */
    private var used = false
    /** Kopierzeitpunkt laut System beim letzten Lesen – so fällt auch erneutes Kopieren auf. */
    private var lastStamp = -1L
    /** Inhalt beim letzten Lesen (falls das System keinen Zeitpunkt liefert). */
    private var lastSignature: String? = null

    private val listener = ClipboardManager.OnPrimaryClipChangedListener { capture(changed = true) }

    init { load() }

    fun start() {
        try { cm.addPrimaryClipChangedListener(listener) } catch (_: Exception) { }
    }

    fun stop() {
        try { cm.removePrimaryClipChangedListener(listener) } catch (_: Exception) { }
    }

    /**
     * Zwischenablage lesen. Frisch kopiert ist etwas, wenn Android eine Änderung meldet ([changed]),
     * das System einen neuen Kopierzeitpunkt nennt oder sich der Inhalt geändert hat.
     * @return true, wenn etwas frisch Kopiertes erkannt wurde
     */
    fun capture(changed: Boolean = false): Boolean {
        syncCleared()
        if (!enabled) return false
        expire()
        try {
            // Erst nur die Beschreibung (billig): gleicher Kopierzeitpunkt wie beim letzten Mal = nichts Neues
            val quick = try { cm.primaryClipDescription } catch (_: Exception) { null }
            val quickStamp = quick?.timestamp ?: 0L
            if (!changed && plausible(quickStamp, System.currentTimeMillis()) && quickStamp == lastStamp) return false
            val clip = cm.primaryClip ?: return false
            if (clip.itemCount == 0) return false
            val desc = clip.description
            val stamp = (try { desc.timestamp } catch (_: Exception) { 0L }).takeIf { it > 0 } ?: quickStamp
            val item = clip.getItemAt(0)

            val imageMime = try {
                (0 until desc.mimeTypeCount).map { desc.getMimeType(it) }.firstOrNull { it in IMAGE_TYPES }
            } catch (_: Exception) { null }
            val uri = try { item.uri } catch (_: Exception) { null }
            val kind: Kind
            var text: String? = null
            val signature: String
            if (imageMime != null && uri != null && item.text.isNullOrEmpty()) {
                kind = Kind.IMAGE
                signature = "bild:$uri"
            } else {
                val t = item.coerceToText(context)?.toString() ?: return false
                if (t.isBlank()) return false
                if (isSensitive(desc)) {
                    // Passwort: nur verdeckt anbieten, Text nicht behalten
                    kind = Kind.SECRET
                    signature = "geheim:" + t.hashCode()
                } else {
                    kind = Kind.TEXT
                    text = t
                    signature = "text:$t"
                }
            }

            val now = System.currentTimeMillis()
            val isNew = when {
                changed -> true
                stamp > 0 -> stamp != lastStamp || signature != lastSignature
                // Ohne Zeitpunkt vom System: nach einem Neustart der Tastatur steht der letzte Eintrag
                // schon im Verlauf – das ist dann nichts frisch Kopiertes
                lastSignature == null -> !(kind == Kind.TEXT && items.firstOrNull()?.text == text)
                else -> signature != lastSignature
            }
            lastStamp = stamp
            lastSignature = signature
            if (!isNew) {
                if (current == null) current = Current(kind, text, uri, imageMime, 0L)
                return false
            }
            // Zeitpunkt vom System nehmen (stimmt auch, wenn die Tastatur gerade nicht lief)
            val time = copyTime(stamp, now)
            val c = Current(kind, text, if (kind == Kind.IMAGE) uri else null, imageMime, time)
            current = c
            used = false
            if (text != null && text.length <= 20_000) remember(text, time)
            onNewClip?.invoke(c)
            return true
        } catch (e: Exception) {
            lastError = e
            return false
        }
    }

    /** Letzter Fehler beim Lesen (für Tests und Fehlersuche). */
    @Volatile var lastError: Throwable? = null
        private set

    /** Frisch Kopiertes (höchstens [maxAgeMs] alt), solange es nicht schon eingefügt wurde. */
    fun recent(maxAgeMs: Long = RECENT_MS): Current? {
        val c = current ?: return null
        if (used || !enabled) return null
        val age = System.currentTimeMillis() - c.time
        return if (age in -60_000L..maxAgeMs) c else null
    }

    /** Aktuellen Text der Zwischenablage zum Einfügen lesen (Passwörter erst in diesem Moment). */
    fun readText(): String? = try {
        cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()
    } catch (_: Exception) { null }

    /**
     * Kopiertes Bild in den eigenen Ordner [dir] übernehmen, damit es als Bild in die App
     * eingefügt werden kann. null, wenn das nicht geht.
     */
    fun copyImage(c: Current, dir: File): File? {
        val uri = c.uri ?: return null
        val ext = when (c.mime) {
            "image/png" -> "png"
            "image/gif" -> "gif"
            "image/webp" -> "webp"
            else -> "jpg"
        }
        return try {
            dir.listFiles()?.filter { it.name.startsWith("zwischenablage_") }?.forEach { it.delete() }
            val f = File(dir, "zwischenablage_${System.currentTimeMillis()}.$ext")
            val input = context.contentResolver.openInputStream(uri) ?: return null
            input.use { inp -> f.outputStream().use { out -> inp.copyTo(out) } }
            if (f.length() > 0) f else null
        } catch (_: Exception) { null }
    }

    fun togglePin(item: Item) { item.pinned = !item.pinned; save() }
    fun remove(item: Item) { items.remove(item); save() }
    fun clearUnpinned() { items.removeAll { !it.pinned }; save() }
    fun markUsed() { used = true }

    private fun remember(text: String, time: Long) {
        val existing = items.indexOfFirst { it.text == text }
        var pinned = false
        if (existing >= 0) pinned = items.removeAt(existing).pinned
        items.add(0, Item(text, pinned, time))
        trim()
        save()
    }

    private fun isSensitive(desc: ClipDescription): Boolean =
        try { desc.extras?.getBoolean(EXTRA_SENSITIVE) == true } catch (_: Exception) { false }

    private val sp = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private var clearedSeen = sp.getLong(KEY_CLEARED, 0L)

    /** Verlauf samt Angeheftetem löschen, auch in der gerade laufenden Tastatur und in der Zwischenablage des Handys. */
    fun clearAll(now: Long = System.currentTimeMillis()) {
        items.clear()
        current = null
        save()
        clearedSeen = now
        sp.edit().putLong(KEY_CLEARED, now).apply()
        try { cm.clearPrimaryClip() } catch (_: Exception) { }
    }

    /** Wurde in den Einstellungen gelöscht, während diese Tastatur den Verlauf noch im Arbeitsspeicher hat? */
    private fun syncCleared() {
        val t = sp.getLong(KEY_CLEARED, 0L)
        if (t <= clearedSeen) return
        clearedSeen = t
        current = null
        items.removeAll { it.time <= t }
        save()
    }

    /** Abgelaufenes löschen, auch wenn seitdem nichts Neues kopiert wurde. Läuft bei jedem Öffnen der Tastatur. */
    fun expire(now: Long = System.currentTimeMillis()) {
        val cutoff = now - RETENTION_MS
        if (items.removeAll { !it.pinned && it.time < cutoff }) save()
    }

    private fun trim() {
        // Wie bei Gboard: Kopiertes bleibt eine Stunde, Angeheftetes dauerhaft
        val cutoff = System.currentTimeMillis() - RETENTION_MS
        items.removeAll { !it.pinned && it.time < cutoff }
        var unpinned = 0
        val it = items.iterator()
        while (it.hasNext()) {
            val x = it.next()
            if (!x.pinned && ++unpinned > 40) it.remove()
        }
    }

    private fun load() {
        try {
            if (!file.exists()) return
            val arr = JSONArray(file.readText())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                items += Item(o.getString("t"), o.optBoolean("p"), o.optLong("ts"))
            }
            trim()
        } catch (_: Exception) { }
    }

    private fun save() {
        try {
            val arr = JSONArray()
            for (x in items) arr.put(JSONObject().put("t", x.text).put("p", x.pinned).put("ts", x.time))
            file.writeText(arr.toString())
        } catch (_: Exception) { }
    }

    companion object {
        const val RETENTION_MS = 3600_000L
        private const val KEY_CLEARED = "clip_cleared"
        /** So lange wird frisch Kopiertes oben in der Leiste zum Einfügen angeboten. */
        const val RECENT_MS = 180_000L
        /** Markierung für Passwörter u. Ä. (offiziell ab Android 13, viele Passwort-Apps setzen sie früher). */
        private const val EXTRA_SENSITIVE = "android.content.extra.IS_SENSITIVE"
        private val IMAGE_TYPES = setOf("image/png", "image/jpeg", "image/gif", "image/webp")

        /**
         * Wann wurde kopiert? Der Zeitpunkt vom System zählt nur, wenn er wie eine echte Uhrzeit aussieht
         * (höchstens 30 Tage alt) – sonst gilt „jetzt bemerkt“.
         */
        fun copyTime(stamp: Long, now: Long): Long = if (plausible(stamp, now)) stamp else now

        private fun plausible(stamp: Long, now: Long) = stamp > now - 30L * 24 * 3600_000 && stamp <= now + 60_000

        /** Beschriftung in der Leiste. */
        fun chipLabel(c: Current): String = when (c.kind) {
            Kind.TEXT -> smartLabel(c.text ?: "")
            Kind.SECRET -> "🔒 ••••••••"
            Kind.IMAGE -> "🖼️ Bild einfügen"
        }

        /** Erkennt Codes, Links, E-Mails und Telefonnummern im kopierten Text. */
        fun smartLabel(text: String): String {
            val t = text.trim()
            return when {
                Regex("^\\d{4,8}$").matches(t) -> "🔢 Code $t"
                Regex("^https?://\\S+$").matches(t) -> "🔗 " + t.removePrefix("https://").removePrefix("http://").take(28)
                Regex("^[\\w.+-]+@[\\w-]+\\.[\\w.]+$").matches(t) -> "✉️ $t"
                Regex("^\\+?[\\d ()/-]{6,20}$").matches(t) -> "📞 $t"
                else -> "📋 " + t.replace('\n', ' ').take(30) + if (t.length > 30) "…" else ""
            }
        }
    }
}
