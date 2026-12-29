package io.github.hiaselabs.tastatur

import android.content.Context
import android.content.SharedPreferences

/** Zentrale Einstellungen der Tastatur. */
class Prefs(context: Context) {
    private val sp: SharedPreferences =
        context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var groqKey: String
        get() = Geheim.get(sp, KEY_GROQ)
        set(v) = Geheim.put(sp, KEY_GROQ, v)

    /** "de" oder "auto" (automatische Spracherkennung beim Diktieren). */
    var voiceLanguage: String
        get() = sp.getString(KEY_VOICE_LANG, "de") ?: "de"
        set(v) = sp.edit().putString(KEY_VOICE_LANG, v).apply()

    /** Vibration beim Tippen: Stärke 0..100 (0 = aus). */
    var vibration: Int
        get() = if (sp.contains(KEY_VIBRATION)) sp.getInt(KEY_VIBRATION, 40).coerceIn(0, 100)
        else if (sp.getBoolean(KEY_VIBRATE, true)) 40 else 0      // alte Ein/Aus-Einstellung übernehmen
        set(v) = sp.edit().putInt(KEY_VIBRATION, v.coerceIn(0, 100)).apply()

    var numberRow: Boolean
        get() = sp.getBoolean(KEY_NUMBER_ROW, true)
        set(v) = sp.edit().putBoolean(KEY_NUMBER_ROW, v).apply()

    var markTypos: Boolean
        get() = sp.getBoolean(KEY_MARK_TYPOS, true)
        set(v) = sp.edit().putBoolean(KEY_MARK_TYPOS, v).apply()

    var emojiSuggestions: Boolean
        get() = sp.getBoolean(KEY_EMOJI_SUGG, true)
        set(v) = sp.edit().putBoolean(KEY_EMOJI_SUGG, v).apply()

    /** Groq benutzen, wenn ein Schlüssel da ist und Internet besteht (sonst offline). */
    var useGroq: Boolean
        get() = voiceEngine == "groq"
        set(v) { voiceEngine = if (v) "groq" else "auto" }

    /** Offline zweistufig: erst das schnelle Modell (Text sofort), dann das genaue (Text wird verbessert). */
    var voiceTwoPass: Boolean
        get() = sp.getBoolean(KEY_VOICE_TWO_PASS, true)
        set(v) = sp.edit().putBoolean(KEY_VOICE_TWO_PASS, v).apply()

    /**
     * Beim Verbessern einen Knopf „⚡ Online“ zeigen. Nur wenn man ihn antippt, geht diese eine Aufnahme
     * an Groq. Standardmäßig aus.
     */
    var voiceAccelButton: Boolean
        get() = sp.getBoolean(KEY_VOICE_ACCEL, false)
        set(v) = sp.edit().putBoolean(KEY_VOICE_ACCEL, v).apply()

    /** Gemessene Rechenzeit eines Offline-Modells in ms pro Sekunde Aufnahme (0 = noch nicht gemessen). */
    fun voiceSpeed(model: String): Float = sp.getFloat("voice_speed_$model", 0f)

    /** Neue Messung einrechnen (gleitender Mittelwert), damit der Fortschrittsbalken zum Handy passt. */
    fun learnVoiceSpeed(model: String, msPerSecond: Float) {
        if (msPerSecond <= 0f || msPerSecond.isNaN()) return
        val old = voiceSpeed(model)
        val v = if (old <= 0f) msPerSecond else old * 0.7f + msPerSecond * 0.3f
        sp.edit().putFloat("voice_speed_$model", v).apply()
    }

    /** Vorschläge auch in Feldern, die sie abschalten (viele Webseiten im Browser). */
    var suggestEverywhere: Boolean
        get() = sp.getBoolean(KEY_SUGGEST_EVERYWHERE, true)
        set(v) = sp.edit().putBoolean(KEY_SUGGEST_EVERYWHERE, v).apply()

    /** Debug: Treffhilfe auf der Tastatur sichtbar machen. */
    var debugTouch: Boolean
        get() = sp.getBoolean(KEY_DEBUG_TOUCH, false)
        set(v) = sp.edit().putBoolean(KEY_DEBUG_TOUCH, v).apply()

    /** Bairisch mitverstehen (Wörter, Vorschläge, Treffhilfe). */
    var bavarian: Boolean
        get() = sp.getBoolean(KEY_BAVARIAN, true)
        set(v) = sp.edit().putBoolean(KEY_BAVARIAN, v).apply()

    /** Emoji-Vorschlag ersetzt das Wort („Geige“ -> 🎻) statt es dahinter zu setzen. */
    var emojiReplacesWord: Boolean
        get() = sp.getBoolean(KEY_EMOJI_REPLACE, true)
        set(v) = sp.edit().putBoolean(KEY_EMOJI_REPLACE, v).apply()

    /** Größe der Tastatur in Prozent (100 = Standard). */
    var keyHeightPercent: Int
        get() = sp.getInt(KEY_SIZE, 100).coerceIn(SIZE_MIN, SIZE_MAX)
        set(v) = sp.edit().putInt(KEY_SIZE, v.coerceIn(SIZE_MIN, SIZE_MAX)).apply()

    /** Abstand zum unteren Bildschirmrand in dp (Tastatur „höher setzen“). */
    var bottomPadDp: Int
        get() = sp.getInt(KEY_BOTTOM_PAD, 0).coerceIn(0, BOTTOM_MAX)
        set(v) = sp.edit().putInt(KEY_BOTTOM_PAD, v.coerceIn(0, BOTTOM_MAX)).apply()

    /** Buchstaben-Anordnung: qwertz, qwertz_umlaut oder qwerty. */
    var layout: String
        get() = sp.getString(KEY_LAYOUT, "qwertz") ?: "qwertz"
        set(v) = sp.edit().putString(KEY_LAYOUT, v).apply()

    /** Eigene ß-Taste anzeigen. */
    var eszettKey: Boolean
        get() = sp.getBoolean(KEY_ESZETT, false)
        set(v) = sp.edit().putBoolean(KEY_ESZETT, v).apply()

    /** Diktieren: "auto" (offline, sonst Handy; nie Groq) oder "groq" (Groq bevorzugen). */
    var voiceEngine: String
        get() = sp.getString(KEY_VOICE_ENGINE, "auto") ?: "auto"
        set(v) = sp.edit().putString(KEY_VOICE_ENGINE, v).apply()

    /** Aus dem eigenen Schreiben lernen (Wörter und Wortfolgen, bleibt auf dem Gerät). */
    var learnFromTyping: Boolean
        get() = sp.getBoolean(KEY_LEARN, true)
        set(v) = sp.edit().putBoolean(KEY_LEARN, v).apply()

    /** Verlauf der Zwischenablage führen. */
    var clipboardHistory: Boolean
        get() = sp.getBoolean(KEY_CLIP_HISTORY, true)
        set(v) = sp.edit().putBoolean(KEY_CLIP_HISTORY, v).apply()

    /** Bestätigungscodes aus SMS in der Leiste anbieten (gelesen wird erst nach Zustimmung). */
    var smsCodes: Boolean
        get() = sp.getBoolean("sms_codes", true)
        set(v) = sp.edit().putBoolean("sms_codes", v).apply()

    /** Gewünschte GIF-Quelle: "KLIPY", "GIPHY" oder sonst die offene Quelle Wikimedia Commons. */
    var gifSource: String
        get() = sp.getString("gif_source", "") ?: ""
        set(v) = sp.edit().putString("gif_source", v).apply()

    /** Quelle, von der GIFs geladen werden dürfen (leer = noch nicht erlaubt). */
    var gifSourceAllowed: String
        get() = sp.getString("gif_source_allowed", "") ?: ""
        set(v) = sp.edit().putString("gif_source_allowed", v).apply()

    /** Nicht jugendfreie GIFs weglassen (bei allen Quellen). Standard: an. */
    var gifSafe: Boolean
        get() = sp.getBoolean("gif_safe", true)
        set(v) = sp.edit().putBoolean("gif_safe", v).apply()

    /** Wie viele Zeilen „Zuletzt verwendet“ über den Emojis stehen (0 = keine). */
    var recentEmojiRows: Int
        get() = sp.getInt("recent_emoji_rows", 3).coerceIn(0, MAX_RECENT_ROWS)
        set(v) = sp.edit().putInt("recent_emoji_rows", v.coerceIn(0, MAX_RECENT_ROWS)).apply()

    /** Animierte Emojis von Google laden (erst nach Zustimmung). */
    var onlineAnimated: Boolean
        get() = sp.getBoolean(KEY_ONLINE_ANIMATED, false)
        set(v) = sp.edit().putBoolean(KEY_ONLINE_ANIMATED, v).apply()

    /** Stärke der unsichtbaren Treffhilfe in Prozent (0 = aus). */
    var touchAssist: Int
        get() = sp.getInt(KEY_TOUCH_ASSIST, 50).coerceIn(0, 100)
        set(v) = sp.edit().putInt(KEY_TOUCH_ASSIST, v.coerceIn(0, 100)).apply()

    /** Einhandmodus: "off", "left" oder "right". */
    var oneHanded: String
        get() = sp.getString(KEY_ONE_HANDED, "off") ?: "off"
        set(v) = sp.edit().putString(KEY_ONE_HANDED, v).apply()

    var giphyKey: String
        get() = Geheim.get(sp, KEY_GIPHY)
        set(v) = Geheim.put(sp, KEY_GIPHY, v)

    /** Wischen zum Schreiben. */
    var gestureTyping: Boolean
        get() = sp.getBoolean(KEY_GESTURE, true)
        set(v) = sp.edit().putBoolean(KEY_GESTURE, v).apply()

    var gestureTrail: Boolean
        get() = sp.getBoolean(KEY_GESTURE_TRAIL, true)
        set(v) = sp.edit().putBoolean(KEY_GESTURE_TRAIL, v).apply()

    /**
     * Echte Autokorrektur bei Leertaste (mit ⌫ rückgängig): 0 aus (Standard), 1 vorsichtig, 2 normal, 3 stark.
     * Wer sie früher nur ein- oder ausgeschaltet hat, bekommt „normal“ oder „aus“.
     */
    var autocorrectLevel: Int
        get() = sp.getInt("autocorrect_level", if (sp.getBoolean(KEY_AUTOCORRECT, false)) 2 else 0).coerceIn(0, 3)
        set(v) = sp.edit().putInt("autocorrect_level", v.coerceIn(0, 3)).putBoolean(KEY_AUTOCORRECT, v > 0).apply()

    var autocorrect: Boolean
        get() = autocorrectLevel > 0
        set(v) { autocorrectLevel = if (v) 2 else 0 }

    /** Autokorrektur schreibt Hauptwörter gleich groß („das auto“ -> „das Auto“). */
    var autocorrectCaps: Boolean
        get() = sp.getBoolean("autocorrect_caps", true)
        set(v) = sp.edit().putBoolean("autocorrect_caps", v).apply()

    /** Autokorrektur berücksichtigt die Wörter davor, nicht nur das einzelne Wort. */
    var autocorrectContext: Boolean
        get() = sp.getBoolean("autocorrect_context", true)
        set(v) = sp.edit().putBoolean("autocorrect_context", v).apply()

    var autoCaps: Boolean
        get() = sp.getBoolean(KEY_AUTOCAPS, true)
        set(v) = sp.edit().putBoolean(KEY_AUTOCAPS, v).apply()

    var doubleSpacePeriod: Boolean
        get() = sp.getBoolean(KEY_DOUBLE_SPACE, true)
        set(v) = sp.edit().putBoolean(KEY_DOUBLE_SPACE, v).apply()

    var showSuggestions: Boolean
        get() = sp.getBoolean(KEY_SHOW_SUGG, true)
        set(v) = sp.edit().putBoolean(KEY_SHOW_SUGG, v).apply()

    /** „Meine Daten“ (E-Mail, Telefon, Name, Adresse) in passenden Feldern vorschlagen. */
    var personalData: Boolean
        get() = sp.getBoolean(KEY_PERSONAL_DATA, true)
        set(v) = sp.edit().putBoolean(KEY_PERSONAL_DATA, v).apply()

    /** In E-Mail-Feldern getippte Adressen merken (nicht in Inkognito-Fenstern). */
    var learnEmails: Boolean
        get() = sp.getBoolean(KEY_LEARN_EMAILS, true)
        set(v) = sp.edit().putBoolean(KEY_LEARN_EMAILS, v).apply()

    /** Vorschläge des Autofill-Dienstes (Passwörter, Adressen, Karten) in der Leiste zeigen – ab Android 11. */
    var autofillBar: Boolean
        get() = sp.getBoolean(KEY_AUTOFILL_BAR, true)
        set(v) = sp.edit().putBoolean(KEY_AUTOFILL_BAR, v).apply()

    /** Knopf des Passwort-Managers (z. B. Bitwarden) in Passwort- und E-Mail-Feldern und bei der Zwischenablage. */
    var managerButton: Boolean
        get() = sp.getBoolean(KEY_MANAGER_BUTTON, true)
        set(v) = sp.edit().putBoolean(KEY_MANAGER_BUTTON, v).apply()

    companion object {
        const val KEY_GIPHY = "giphy_key"
        const val KEY_GESTURE = "gesture_typing"
        const val KEY_GESTURE_TRAIL = "gesture_trail"
        const val KEY_AUTOCORRECT = "autocorrect"
        const val KEY_AUTOCAPS = "auto_caps"
        const val KEY_DOUBLE_SPACE = "double_space_period"
        const val KEY_SHOW_SUGG = "show_suggestions"

        const val KEY_GROQ = "groq_key"
        const val KEY_VOICE_LANG = "voice_lang"
        const val KEY_VIBRATE = "vibrate"
        const val KEY_VIBRATION = "vibration_strength"
        const val KEY_NUMBER_ROW = "number_row"
        const val KEY_MARK_TYPOS = "mark_typos"
        const val KEY_EMOJI_SUGG = "emoji_suggestions"
        const val KEY_EMOJI_REPLACE = "emoji_replaces_word"
        const val KEY_BAVARIAN = "bavarian"
        const val KEY_DEBUG_TOUCH = "debug_touch"
        const val KEY_VOICE_TWO_PASS = "voice_two_pass"
        const val KEY_VOICE_ACCEL = "voice_accel_button"
        const val KEY_SUGGEST_EVERYWHERE = "suggest_everywhere"
        const val KEY_SIZE = "key_size"
        const val KEY_BOTTOM_PAD = "bottom_pad"
        const val KEY_LAYOUT = "layout"
        const val KEY_ESZETT = "eszett_key"
        const val KEY_ONE_HANDED = "one_handed"
        const val KEY_TOUCH_ASSIST = "touch_assist"
        const val KEY_VOICE_ENGINE = "voice_engine"
        const val KEY_LEARN = "learn_from_typing"
        const val KEY_CLIP_HISTORY = "clipboard_history"
        const val KEY_ONLINE_ANIMATED = "online_animated"
        const val KEY_PERSONAL_DATA = "personal_data"
        const val KEY_LEARN_EMAILS = "learn_emails"
        const val KEY_AUTOFILL_BAR = "autofill_bar"
        const val KEY_MANAGER_BUTTON = "manager_button"
        const val SIZE_MIN = 75
        const val SIZE_MAX = 140
        const val BOTTOM_MAX = 36
    }
}

/** Mehr Zeilen „Zuletzt verwendet“ gibt es nicht zur Auswahl. */
const val MAX_RECENT_ROWS = 6
