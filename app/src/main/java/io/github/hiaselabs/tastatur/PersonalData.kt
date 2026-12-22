package io.github.hiaselabs.tastatur

import android.content.Context
import android.text.InputType
import android.view.inputmethod.EditorInfo
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * „Meine Daten“: E-Mail-Adressen, Telefonnummern, Name und Anschrift, die die Tastatur in passenden
 * Feldern oben in der Leiste vorschlägt. Liegt nur im privaten Speicher der App, ohne Cloud-Sicherung.
 *
 * Zahlungsdaten werden hier bewusst nicht gespeichert: Karten und Passwörter kommen – wie bei Gboard –
 * über den Autofill-Dienst des Handys, die Tastatur sieht sie dabei nie.
 */
class PersonalData(context: Context) {

    enum class Kind(val title: String, val icon: String) {
        EMAIL("E-Mail", "✉️"),
        PHONE("Telefon", "📞"),
        FIRST_NAME("Vorname", "👤"),
        LAST_NAME("Nachname", "👤"),
        STREET("Straße und Hausnummer", "🏠"),
        ZIP("PLZ", "🏠"),
        CITY("Ort", "🏠"),
        COUNTRY("Land", "🏠"),
        /** Ganzer Name – wird aus Vor- und Nachname zusammengesetzt. */
        NAME("Name", "👤"),
        /** Ganze Anschrift – wird aus Straße, PLZ und Ort zusammengesetzt. */
        ADDRESS("Adresse", "🏠"),
    }

    /** Ein gespeicherter Wert. [learned]: von selbst gemerkt (getippte E-Mail-Adresse), sonst selbst eingetragen. */
    class Entry(val kind: Kind, var value: String, val learned: Boolean, var uses: Int = 0, var lastUsed: Long = 0L)

    /** Ein Vorschlag in der Leiste: [label] wird angezeigt, [value] ersetzt das schon Getippte. */
    class Suggestion(val kind: Kind, val label: String, val value: String)

    val entries = mutableListOf<Entry>()
    private val file = File(context.filesDir, "personal.json")
    private var loadedStamp = -1L

    init { load() }

    /** Neu laden, falls die Einstellungen etwas geändert haben. */
    fun reloadIfChanged() {
        val stamp = if (file.exists()) file.lastModified() + file.length() else 0L
        if (stamp != loadedStamp) load()
    }

    fun values(kind: Kind): List<String> = when (kind) {
        Kind.NAME -> listOfNotNull(fullName())
        Kind.ADDRESS -> listOfNotNull(fullAddress())
        else -> entries.filter { it.kind == kind }
            .sortedWith(compareBy<Entry> { it.learned }.thenByDescending { it.uses }.thenByDescending { it.lastUsed })
            .map { it.value }
    }

    private fun first(kind: Kind) = values(kind).firstOrNull()

    fun fullName(): String? {
        val parts = listOfNotNull(first(Kind.FIRST_NAME), first(Kind.LAST_NAME))
        return if (parts.isEmpty()) null else parts.joinToString(" ")
    }

    fun fullAddress(): String? {
        val street = first(Kind.STREET)
        val city = listOfNotNull(first(Kind.ZIP), first(Kind.CITY)).joinToString(" ").ifBlank { null }
        val parts = listOfNotNull(street, city)
        return if (parts.size < 2) null else parts.joinToString(", ")
    }

    /**
     * Vorschläge für ein Feld der Art [kind] (null = normales Textfeld).
     * [typed] ist, was schon vor dem Cursor steht: in E-Mail- und Textfeldern das letzte Wort,
     * sonst der ganze Feldinhalt bis zum Cursor.
     */
    fun suggest(kind: Kind?, typed: String, limit: Int = 4): List<Suggestion> {
        val out = mutableListOf<Suggestion>()
        val seen = HashSet<String>()
        fun offer(k: Kind, label: String, value: String) {
            if (value.equals(typed, ignoreCase = true) || !seen.add(value.lowercase())) return
            out += Suggestion(k, label, value)
        }
        val emails = values(Kind.EMAIL)
        if ('@' in typed) {
            // „sepp@g“ -> „sepp@gmail.com“ (gespeicherte Adressen zuerst)
            for (v in emailCompletions(typed, emails)) offer(Kind.EMAIL, v, v)
            return out.take(limit)
        }
        when (kind) {
            null -> {}
            Kind.EMAIL -> {
                for (e in emails) if (e.startsWith(typed, ignoreCase = true)) offer(Kind.EMAIL, e, e)
                // Nichts Passendes gespeichert: „@gmail.com“ usw. anhängen
                if (out.isEmpty() && typed.isNotEmpty() && LOCAL_PART.matches(typed)) {
                    for (d in domains(emails).take(3)) offer(Kind.EMAIL, "@$d", "$typed@$d")
                }
            }
            Kind.NAME -> {
                for (v in listOfNotNull(fullName(), first(Kind.FIRST_NAME))) {
                    if (v.startsWith(typed, ignoreCase = true)) offer(Kind.NAME, v, v)
                }
            }
            Kind.ADDRESS -> {
                for (v in listOfNotNull(first(Kind.STREET), fullAddress())) {
                    if (v.startsWith(typed, ignoreCase = true)) offer(Kind.ADDRESS, v, v)
                }
            }
            else -> for (v in values(kind)) if (v.startsWith(typed, ignoreCase = true)) offer(kind, v, v)
        }
        return out.take(limit)
    }

    /** Getippte E-Mail-Adresse merken (oder, wenn schon bekannt, als benutzt zählen). */
    fun learnEmail(text: String): Boolean {
        val t = text.trim()
        if (!isEmail(t)) return false
        val e = entries.firstOrNull { it.kind == Kind.EMAIL && it.value.equals(t, ignoreCase = true) }
        if (e != null) {
            e.uses++
            e.lastUsed = System.currentTimeMillis()
        } else {
            entries += Entry(Kind.EMAIL, t, learned = true, uses = 1, lastUsed = System.currentTimeMillis())
            // Höchstens 20 gemerkte Adressen, die am seltensten benutzten fliegen raus
            val learned = entries.filter { it.kind == Kind.EMAIL && it.learned }
            if (learned.size > MAX_LEARNED) {
                learned.sortedWith(compareBy<Entry> { it.uses }.thenBy { it.lastUsed })
                    .take(learned.size - MAX_LEARNED).forEach { entries.remove(it) }
            }
        }
        save()
        return true
    }

    /** Ein Vorschlag wurde benutzt: rückt künftig weiter nach vorne. */
    fun used(value: String) {
        val now = System.currentTimeMillis()
        var changed = false
        for (e in entries) if (e.value.equals(value, ignoreCase = true)) { e.uses++; e.lastUsed = now; changed = true }
        if (changed) save()
    }

    fun find(value: String): Entry? = entries.firstOrNull { it.value.equals(value, ignoreCase = true) }

    fun add(kind: Kind, value: String) {
        val v = value.trim()
        if (v.isEmpty() || kind == Kind.NAME || kind == Kind.ADDRESS) return
        if (entries.any { it.kind == kind && it.value.equals(v, ignoreCase = true) }) return
        entries += Entry(kind, v, learned = false)
        save()
    }

    fun update(entry: Entry, value: String) {
        val v = value.trim()
        if (v.isEmpty()) remove(entry) else { entry.value = v; save() }
    }

    fun remove(entry: Entry) { entries.remove(entry); save() }

    fun clear() { entries.clear(); save() }

    private fun load() {
        entries.clear()
        try {
            if (file.exists()) {
                val arr = JSONArray(file.readText())
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val kind = try { Kind.valueOf(o.getString("k")) } catch (_: Exception) { continue }
                    entries += Entry(kind, o.getString("v"), o.optBoolean("l"), o.optInt("u"), o.optLong("t"))
                }
            }
        } catch (_: Exception) { }
        loadedStamp = if (file.exists()) file.lastModified() + file.length() else 0L
    }

    private fun save() {
        try {
            val arr = JSONArray()
            for (e in entries) {
                arr.put(JSONObject().put("k", e.kind.name).put("v", e.value).put("l", e.learned)
                    .put("u", e.uses).put("t", e.lastUsed))
            }
            file.writeText(arr.toString())
        } catch (_: Exception) { }
        loadedStamp = if (file.exists()) file.lastModified() + file.length() else 0L
    }

    companion object {
        private const val MAX_LEARNED = 20
        private val EMAIL = Regex("^[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)*\\.[A-Za-z]{2,}$")
        private val LOCAL_PART = Regex("^[A-Za-z0-9._%+-]+$")

        /** Häufige E-Mail-Anbieter (in Deutschland zuerst). */
        val COMMON_DOMAINS = listOf(
            "gmail.com", "gmx.de", "web.de", "t-online.de", "outlook.de", "outlook.com", "hotmail.com",
            "icloud.com", "yahoo.de", "posteo.de", "mailbox.org", "freenet.de", "gmx.net", "aol.com",
        )

        fun isEmail(s: String) = s.length <= 100 && EMAIL.matches(s)

        /** Eigene Domains zuerst, dann die häufigen. */
        fun domains(known: List<String>): List<String> =
            (known.map { it.substringAfter('@').lowercase() } + COMMON_DOMAINS).distinct()

        /** „sepp@g“ -> gespeicherte Adressen, die so anfangen, dann „sepp@gmail.com“, „…@gmx.de“ … */
        fun emailCompletions(typed: String, known: List<String>): List<String> {
            val at = typed.indexOf('@')
            if (at <= 0 || typed.indexOf('@', at + 1) >= 0) return emptyList()
            val local = typed.substring(0, at)
            if (!LOCAL_PART.matches(local)) return emptyList()
            val domainPart = typed.substring(at + 1).lowercase()
            val out = LinkedHashSet<String>()
            for (k in known) if (k.startsWith(typed, ignoreCase = true) && !k.equals(typed, ignoreCase = true)) out += k
            for (d in domains(known)) if (d.startsWith(domainPart) && d != domainPart) out += "$local@$d"
            return out.toList()
        }

        /** Welche Angabe erwartet dieses Feld? null = normales Textfeld (oder Passwort). */
        fun detect(info: EditorInfo): Kind? {
            val words = listOfNotNull(info.hintText?.toString(), info.label?.toString(), info.fieldName?.let { splitName(it) })
            return detect(info.inputType, words.joinToString(" "))
        }

        /** Entwickler-Feldnamen lesbar machen: „billingZipCode“ -> „billing zip code“. */
        private fun splitName(s: String) = s.replace(Regex("([a-z])([A-Z])"), "$1 $2").replace(Regex("[_.]"), " ")

        fun detect(inputType: Int, hint: String): Kind? {
            val cls = inputType and InputType.TYPE_MASK_CLASS
            val variation = inputType and InputType.TYPE_MASK_VARIATION
            if (cls == InputType.TYPE_CLASS_TEXT && variation in PASSWORD_VARIATIONS) return null
            if (cls == InputType.TYPE_CLASS_NUMBER && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD) return null
            if (cls == InputType.TYPE_CLASS_TEXT &&
                (variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS || variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS)
            ) return Kind.EMAIL
            if (cls == InputType.TYPE_CLASS_PHONE) return Kind.PHONE
            val fromHint = fromHint(hint.lowercase())
            if (cls == InputType.TYPE_CLASS_NUMBER) return fromHint?.takeIf { it == Kind.ZIP || it == Kind.PHONE }
            if (cls != InputType.TYPE_CLASS_TEXT) return null
            if (fromHint != null) return fromHint
            return when (variation) {
                InputType.TYPE_TEXT_VARIATION_PERSON_NAME -> Kind.NAME
                InputType.TYPE_TEXT_VARIATION_POSTAL_ADDRESS -> Kind.ADDRESS
                else -> null
            }
        }

        private val PASSWORD_VARIATIONS = setOf(
            InputType.TYPE_TEXT_VARIATION_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
        )

        /** Reihenfolge ist wichtig: „E-Mail-Adresse“ ist eine E-Mail, keine Anschrift. */
        private val HINTS = listOf(
            Kind.EMAIL to Regex("e-?mail|benutzername|username|user name|anmeldename"),
            Kind.PHONE to Regex("telefon|handy|mobil|phone|rufnummer|\\btel\\b"),
            Kind.ZIP to Regex("\\bplz\\b|postleitzahl|\\bzip\\b|postal code|postcode|post code"),
            Kind.CITY to Regex("\\bort\\b|stadt|wohnort|\\bcity\\b|\\btown\\b"),
            Kind.COUNTRY to Regex("\\bland\\b|country"),
            Kind.STREET to Regex("straße|strasse|\\bstr\\b|street|hausnummer"),
            Kind.ADDRESS to Regex("adresse|address|anschrift"),
            Kind.FIRST_NAME to Regex("vorname|first name|firstname|given name"),
            Kind.LAST_NAME to Regex("nachname|familienname|last name|lastname|surname|family name"),
            Kind.NAME to Regex("\\bname\\b|karteninhaber|cardholder|full name"),
        )

        private fun fromHint(h: String): Kind? {
            if (h.isBlank()) return null
            for ((kind, re) in HINTS) if (re.containsMatchIn(h)) return kind
            return null
        }
    }
}
