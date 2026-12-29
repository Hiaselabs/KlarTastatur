package io.github.hiaselabs.tastatur

import android.Manifest
import android.app.Activity
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.view.textservice.TextServicesManager
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.net.HttpURLConnection
import java.net.URL

/**
 * Einrichtung und Einstellungen auf einer Seite, in Karten gegliedert.
 * Schlüssel für Diktat und GIFs werden nach dem Kopieren automatisch aus der Zwischenablage übernommen.
 */
class SettingsActivity : Activity() {

    private lateinit var prefs: Prefs
    private lateinit var scroll: ScrollView
    private lateinit var page: LinearLayout
    private var card: LinearLayout? = null
    private val anchors = HashMap<String, View>()

    private var awaitingGroq = false
    private var awaitingGiphy = false
    private var giphyOk: Boolean? = null
    /** Ergebnis der Schlüssel-Prüfung: true gültig, false ungültig, null unbekannt. */
    private var groqOk: Boolean? = null
    private var haptics: Haptics? = null

    private lateinit var updater: Updater
    private var updVersion: String? = null
    private var updUrl: String? = null
    private var updMsg = ""
    private var updBusy = false
    private var umzugBusy = false
    private var umzugMsg = ""
    private var updFailed = false
    /** Zeile mit dem Update-Stand; Fortschritt ändert nur sie, nicht die ganze Seite. */
    private var updText: TextView? = null

    private val bg = Color.parseColor("#0E1316")
    private val cardColor = Color.parseColor("#1A2226")
    private val textColor = Color.parseColor("#E6ECEE")
    private val dim = Color.parseColor("#A3B0B6")
    private val accent = Color.parseColor("#5FD3C4")
    private val accentText = Color.parseColor("#00312C")
    private val good = Color.parseColor("#81C995")
    private val bad = Color.parseColor("#F28B82")

    private fun dp(v: Float) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        haptics = Haptics(this)
        scroll = ScrollView(this).apply { setBackgroundColor(bg); fitsSystemWindows = true }
        page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16f), dp(20f), dp(16f), dp(40f))
        }
        scroll.addView(page)
        setContentView(scroll)
        updater = Updater(this, ::onUpdate)
        updater.register()
        build()
        // Nur beim Öffnen dieser Seite, nie beim Tippen
        if (Build.FINGERPRINT != "robolectric") checkUpdate(manual = false)
        intent.getStringExtra(EXTRA_PAGE)?.let { p ->
            scroll.post { anchors[p]?.let { scroll.scrollTo(0, (it.top - dp(8f)).coerceAtLeast(0)) } }
        }
        if (prefs.groqKey.isNotBlank()) check()
        if (GifClient(prefs).source == GifClient.Source.GIPHY) checkGiphy()
        if (intent.getBooleanExtra(EXTRA_ASK_MIC, false)) askMic()
    }

    override fun onStart() {
        super.onStart()
        ModelDownload.onChange = { if (!isFinishing) build() }
    }

    override fun onStop() {
        super.onStop()
        ModelDownload.onChange = null
    }

    override fun onDestroy() {
        updater.unregister()
        super.onDestroy()
    }

    // ================================================================== Update

    private fun checkUpdate(manual: Boolean) {
        if (manual) { updMsg = "Frage GitHub …"; updText?.text = updMsg }
        updater.check { version, url, msg ->
            if (isFinishing || isDestroyed) return@check
            updVersion = version
            updUrl = url
            if (manual || version != null) { updMsg = msg; build() }
        }
    }

    private fun onUpdate(state: String, msg: String) {
        if (isFinishing || isDestroyed) return
        updMsg = msg
        updBusy = state == "progress" || state == "confirm"
        updFailed = state == "error"
        if (state == "done") updVersion = null
        if (state == "progress" && updText != null) updText!!.text = msg else build()
    }

    /** „Version X ist da“ mit „Jetzt aktualisieren“ und „Im Browser laden“. */
    private fun updateCard() {
        card("Neue Version")
        updText = body(updMsg)
        if (updUrl != null && !updBusy) {
            button(if (updFailed) "Nochmal versuchen" else "Jetzt aktualisieren", primary = true) {
                updBusy = true
                updMsg = "Starte Update …"
                build()
                updater.installUpdate(updUrl)
            }
        }
        button("Im Browser laden") { open(Updater.RELEASES) }
    }

    private fun versionCard() {
        card("Version und Updates")
        body("Installiert: ${appVersion()}")
        if (updVersion == null) {
            updText = text(updMsg, 13f, dim, 2f, 6f).apply { visibility = if (updMsg.isEmpty()) View.GONE else View.VISIBLE }
            button("Nach Update suchen") { updText?.visibility = View.VISIBLE; checkUpdate(manual = true) }
        }
        hint("Beim Öffnen dieser Seite fragt die App GitHub nach der neuesten Version. Vor dem Installieren prüft sie App, Version und Signatur.")
        if (updater.readLog().isNotEmpty()) {
            button("Fehlerprotokoll kopieren") {
                (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                    .setPrimaryClip(android.content.ClipData.newPlainText("KlarTastatur", updater.readLog()))
                Toast.makeText(this, "Fehlerprotokoll kopiert", Toast.LENGTH_SHORT).show()
            }
            button("Fehlerprotokoll löschen") { updater.clearLog(); build() }
        }
    }

    // ================================================================== Seite

    private fun build() {
        val y = scroll.scrollY
        page.removeAllViews()
        anchors.clear()
        card = null
        updText = null

        // Kopf: Logo und Name
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4f), 0, 0, dp(12f))
        }
        head.addView(android.widget.ImageView(this).apply {
            setImageDrawable(getDrawable(R.mipmap.ic_launcher))
            clipToOutline = true
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(v: View, o: android.graphics.Outline) {
                    o.setRoundRect(0, 0, v.width, v.height, v.width * 0.28f)
                }
            }
        }, LinearLayout.LayoutParams(dp(44f), dp(44f)).apply { rightMargin = dp(12f) })
        // Name und darunter die installierte Version
        val titleCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleCol.addView(TextView(this).apply {
            text = "KlarTastatur"
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f)
            setTypeface(null, Typeface.BOLD)
        })
        titleCol.addView(TextView(this).apply {
            text = "Version ${appVersion()}"
            setTextColor(dim)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        })
        head.addView(titleCol)
        page.addView(head)

        if (updVersion != null) updateCard()
        umzugCard()

        // ---- Einrichten
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        val enabled = imm.enabledInputMethodList.any { it.packageName == packageName }
        val selected = (Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD) ?: "")
            .startsWith("$packageName/")
        val mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (enabled && selected && mic) {
            card()
            status("✓  Die Tastatur ist eingerichtet", good)
        } else {
            card("Einrichten")
            step(1, "Tastatur aktivieren", enabled) { startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) }
            step(2, "Als Tastatur auswählen", selected) { imm.showInputMethodPicker() }
            step(3, "Mikrofon erlauben (zum Diktieren)", mic) { askMic() }
        }

        // ---- Autokorrektur
        card("Autokorrektur")
        val level = prefs.autocorrectLevel
        val levels = RadioGroup(this)
        listOf(
            "Aus: Fehler nur markieren",
            "Vorsichtig: nur ganz klare Vertipper",
            "Normal: eindeutige Fehler",
            "Stark: auch stärker verschriebene Wörter",
        ).forEachIndexed { i, title ->
            levels.addView(RadioButton(this).apply {
                id = View.generateViewId()
                text = title
                setTextColor(textColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                isChecked = i == level
                setOnClickListener { prefs.autocorrectLevel = i; build() }
            })
        }
        card!!.addView(levels)
        hint(when (level) {
            0 -> "Oben in der Leiste stehen die Verbesserungen zum Antippen."
            1 -> "Ersetzt fast nur Nachbartasten und fehlende Umlaute. Im Zweifel bleibt dein Wort stehen."
            2 -> "Ersetzt, wenn ein Wort klar besser passt als alle anderen."
            else -> "Ersetzt am meisten, liegt aber öfter daneben, vor allem bei Namen und Dialekt."
        } + if (level > 0) " ⌫ direkt danach macht es rückgängig." else "")
        if (level > 0) {
            switch("Hauptwörter groß schreiben", prefs.autocorrectCaps) { prefs.autocorrectCaps = it }
            hint("„das auto“ wird gleich zu „das Auto“. Aus: nur blau markieren.")
            switch("Wörter davor berücksichtigen", prefs.autocorrectContext) { prefs.autocorrectContext = it }
            hint("An: Der Satz hilft bei der Auswahl. Aus: Es zählt nur das einzelne Wort.")
        }

        // ---- Tippen
        card("Tippen")
        switch("Wischen zum Schreiben", prefs.gestureTyping) { prefs.gestureTyping = it }
        switch("Bairisch verstehen", prefs.bavarian) { prefs.bavarian = it }
        hint("Kennt „i hob“, „des is ned“, „griaß di“, „pfiat di“ und über 40.000 bairische Wörter: keine roten Markierungen, passende Vorschläge, und die Treffhilfe rechnet mit Bairisch. Deutsch und Englisch gehen weiterhin.")
        switch("Fehler markieren", prefs.markTypos) { prefs.markTypos = it }
        hint("Rot unterkringelt: unbekanntes Wort (Tippfehler?). Blau: das Wort gibt es, aber hier gehört es anders geschrieben – meist groß („das Auto“). Oben in der Leiste steht dann die Verbesserung. Setzt du den Cursor später hinter ein Wort, wird es erneut geprüft.")
        switch("Vorschläge auch im Browser", prefs.suggestEverywhere) { prefs.suggestEverywhere = it }
        hint("Viele Webseiten schalten Vorschläge ab. Mit diesem Schalter gibt es sie trotzdem – außer in Passwort-, E-Mail- und Adressfeldern.")
        switch("Zahlenreihe", prefs.numberRow) { prefs.numberRow = it }
        switch("Eigene ß-Taste", prefs.eszettKey) { prefs.eszettKey = it }
        switch("Emoji-Vorschläge", prefs.emojiSuggestions) { prefs.emojiSuggestions = it; build() }
        if (prefs.emojiSuggestions) {
            switch("Emoji ersetzt das Wort", prefs.emojiReplacesWord) { prefs.emojiReplacesWord = it }
            hint("An: „Geige“ wird zu 🎻. Aus: „Geige 🎻“. Bei Wendungen wie „Gute Nacht 😴“ bleibt der Text immer stehen.")
        }
        dropdown("Zuletzt verwendete Emojis", listOf("Keine", "1 Zeile") + (2..MAX_RECENT_ROWS).map { "$it Zeilen" }, prefs.recentEmojiRows) { prefs.recentEmojiRows = it }
        label("Layout")
        val group = RadioGroup(this)
        val current = KeyLayout.of(prefs.layout)
        for (l in KeyLayout.entries) {
            group.addView(RadioButton(this).apply {
                id = 1000 + l.ordinal
                text = l.title
                setTextColor(textColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                isChecked = l == current
            })
        }
        group.setOnCheckedChangeListener { _, id -> prefs.layout = KeyLayout.entries[id - 1000].id }
        card!!.addView(group)
        hint("Deutsch und Englisch gleichzeitig: Die Tastatur erkennt an den letzten Wörtern, in welcher Sprache du schreibst.")

        // ---- Tippgefühl
        card("Tippgefühl")
        slider("Vibration", prefs.vibration, { if (it == 0) "Aus" else "$it %" }) {
            prefs.vibration = it
            haptics?.strength = it
            haptics?.tap()
        }
        slider("Treffhilfe", prefs.touchAssist, { if (it == 0) "Aus" else "$it %" }) { prefs.touchAssist = it }
        hint("Wie beim iPhone: Buchstaben, die als nächstes wahrscheinlich sind, lassen sich leichter treffen. Die Tasten sehen dabei gleich aus.")
        switch("Treffhilfe sichtbar machen (Debug)", prefs.debugTouch) { prefs.debugTouch = it; build() }
        if (!prefs.debugTouch) {
            hint("Zeigt auf der Tastatur, was die Treffhilfe gerade tut – praktisch, wenn mal nicht das Richtige getippt wird.")
        } else {
            debugGuide()
        }
        hint("Größe, Einhandmodus und Textbearbeitung: in der Tastatur oben links auf das K-Zeichen tippen.")

        // ---- Diktieren
        anchors[PAGE_VOICE] = card("Diktieren")
        val groq = prefs.groqKey.isNotBlank()
        val whisper = OfflineWhisper(this)
        val fast = whisper.isInstalled(OfflineWhisper.Model.BASE)
        val exact = whisper.isInstalled(OfflineWhisper.Model.SMALL)
        val turbo = whisper.isInstalled(OfflineWhisper.Model.TURBO)
        val best = whisper.installed()
        val quick = whisper.fastest()
        val canOffline = WhisperNative.ensureLoaded()
        val hasOffline = canOffline && best != null
        val groqOn = groq && prefs.useGroq && groqOk != false
        if (groq && groqOk == false) status("✗  Der Groq-Schlüssel funktioniert nicht", bad)

        // So wird erkannt – in dieser Reihenfolge
        label("So wird erkannt")
        fun step(n: Int, on: Boolean, title: String, detail: String) {
            text("${if (on) "✓" else "–"}  $n.  $title", 15f, if (on) good else dim, 6f, 0f).setTypeface(null, Typeface.BOLD)
            text(detail, 13f, dim, 0f, 4f).setPadding(dp(30f), 0, 0, dp(4f))
        }
        step(1, groqOn, "Mit Internet: Groq",
            if (groqOn) "Am genauesten und schnell. Die Aufnahme wird dafür an Groq geschickt." else if (groq) "Ausgeschaltet – siehe unten." else "Nicht eingerichtet (optional, siehe unten).")
        val twoPass = whisper.twoPassPossible() && prefs.voiceTwoPass
        val offlineDetail = when {
            !canOffline -> "Auf diesem Gerät nicht möglich (braucht einen 64-Bit-Prozessor)."
            best == null -> "Noch kein Modell geladen – siehe unten."
            twoPass && best == OfflineWhisper.Model.TURBO ->
                "Erst „${quick!!.title}“: Der Text steht sofort da. Dann „Sehr genau“: Er wird verbessert – das dauert auf dem Handy etwa 10–25 Sekunden. Nichts verlässt das Handy."
            twoPass -> "Erst „${quick!!.title}“: Der Text steht sofort da. Dann „${best.title}“: Er wird ein paar Sekunden später verbessert. Nichts verlässt das Handy."
            else -> "Mit „${best.title}“. Nichts verlässt das Handy." +
                if (!fast) " Tipp: „Schnell“ dazuladen, dann steht der Text sofort da." else ""
        }
        step(2, hasOffline, if (groqOn) "Ohne Internet: auf dem Handy" else "Auf dem Handy (offline)", offlineDetail)
        step(3, !hasOffline && !groqOn, "Sonst: Spracherkennung des Handys", "Wenn nichts anderes geht.")

        label("Auf dem Handy (offline, privat)")
        val dl = ModelDownload
        when {
            !canOffline -> hint("Auf diesem Gerät nicht verfügbar.")
            dl.running -> {
                val m = dl.model!!
                body("Lädt „${m.title}“ … ${dl.done * 100 / m.bytes} %  (${dl.done / 1_000_000} von ${m.bytes / 1_000_000} MB)")
                button("Abbrechen") { dl.cancel() }
            }
            else -> {
                dl.message?.let { hint(it) }
                if (best == null) {
                    body("Kein Konto, kein Schlüssel – die Aufnahme verlässt das Handy nicht. Dafür werden einmal zwei Modelle geladen, am besten im WLAN: erst „Schnell“ (60 MB), danach „Genau“ (190 MB).")
                    button("Offline-Erkennung laden (250 MB)", primary = true) {
                        dl.startAll(this, listOf(OfflineWhisper.Model.BASE, OfflineWhisper.Model.SMALL)); build()
                    }
                    hint("Später kannst du noch „Sehr genau“ (574 MB) dazuladen.")
                } else {
                    val what = mapOf(
                        OfflineWhisper.Model.BASE to "Schnell: Text sofort da",
                        OfflineWhisper.Model.SMALL to "Genau: erkennt deutlich besser",
                        OfflineWhisper.Model.TURBO to "Sehr genau: am besten bei Geräuschen, Dialekt und Nuscheln – aber langsam (auf dem Handy etwa 10–25 Sekunden)",
                    )
                    for (m in listOf(OfflineWhisper.Model.BASE, OfflineWhisper.Model.SMALL, OfflineWhisper.Model.TURBO)) {
                        if (whisper.isInstalled(m)) {
                            text("✓  ${what[m]} (${m.size})", 14f, textColor, 6f, 0f)
                        } else {
                            val optional = m == OfflineWhisper.Model.TURBO
                            button("„${m.title}“ dazuladen – ${m.size}" + if (optional) " (freiwillig)" else "") { dl.start(this, m); build() }
                            hint(what[m] + ".")
                        }
                    }
                    if (turbo && exact) {
                        hint("Mit „Sehr genau“ wird „Genau“ nicht mehr gebraucht – du kannst es löschen und 190 MB frei machen.")
                    }
                    if (whisper.twoPassPossible()) {
                        switch("Erst schnell, dann genau", prefs.voiceTwoPass) { prefs.voiceTwoPass = it; build() }
                        hint(if (prefs.voiceTwoPass) "Der Text erscheint sofort und wird danach mit „${best.title}“ verbessert. Solange das läuft, ist er farbig markiert und oben füllt sich ein Ladebalken mit der Restzeit. Du kannst einfach weitertippen: Die Verbesserung wird trotzdem eingesetzt, solange du den diktierten Text selbst nicht änderst. Diktierst du neu und die Verbesserung davor ist bis dahin nicht fertig, bleibt dort der schnelle Text, damit das Neue sofort kommt. ✕ behält den schnellen Text."
                             else "Es wird nur „${best.title}“ benutzt: warten, dafür gleich der beste Text.")
                    }
                    for (m in OfflineWhisper.Model.entries) if (whisper.isInstalled(m)) {
                        button("„${m.title}“ löschen (${m.size} frei machen)") { whisper.delete(m); build() }
                    }
                }
            }
        }

        label("Online mit Groq (optional)")
        if (!groq) {
            body("Noch genauer ist Whisper im Netz. Dafür brauchst du einmalig einen kostenlosen Schlüssel (etwa 1 Minute):")
            body("1. Unten auf den Knopf tippen und mit Google anmelden\n2. „Create API Key“ antippen und den Schlüssel kopieren\n3. Zurück in diese App wechseln – der Schlüssel wird automatisch erkannt")
            button("Schlüssel-Seite öffnen") {
                awaitingGroq = true
                open("https://console.groq.com/keys")
            }
            button("Kopierten Schlüssel einfügen") { if (!takeFromClipboard(force = "groq")) manualKey() }
            hint("Mit Groq wird die Aufnahme zum Erkennen an diesen Dienst geschickt.")
        } else {
            switch("Groq benutzen, wenn Internet da ist", prefs.useGroq) { prefs.useGroq = it; build() }
            hint(when {
                !prefs.useGroq && hasOffline -> "Aus: Es wird nur auf dem Handy erkannt, auch mit Internet. Nichts wird verschickt."
                !prefs.useGroq -> "Aus: Groq bekommt nichts. Ohne Offline-Modell hört die Spracherkennung des Handys zu, je nach Handy über das Internet. Lade oben ein Modell, dann bleibt alles auf dem Handy."
                hasOffline -> "An: Mit Internet erkennt Groq. Ohne Internet – oder wenn Groq nicht antwortet – springt automatisch die Erkennung auf dem Handy ein."
                else -> "An: Mit Internet erkennt Groq. Ohne Internet geht es nur mit der Spracherkennung des Handys – lade dafür oben die Offline-Erkennung."
            })
            switch("Knopf „⚡ Online beschleunigen“ zeigen", prefs.voiceAccelButton) { prefs.voiceAccelButton = it; build() }
            hint(if (prefs.voiceAccelButton)
                "An: Schon beim Sprechen steht oben „⚡ Online“, auch noch beim Erkennen und Verbessern. Nur wenn du ihn antippst, geht genau diese eine Aufnahme an Groq – meist in 1 bis 2 Sekunden fertig. Ohne Antippen bleibt alles auf dem Handy."
            else "Aus (Standard): Der Knopf wird nicht angezeigt. Sinnvoll, wenn „Groq benutzen“ aus ist und du nur ab und zu online beschleunigen willst.")
            button("Groq-Schlüssel entfernen") { prefs.groqKey = ""; groqOk = null; prefs.useGroq = false; build() }
        }

        // ---- GIFs & Sticker
        anchors[PAGE_MEDIA] = card("GIFs & Sticker")
        val gifs = GifClient(prefs)
        // GIPHY gewählt, aber noch kein Schlüssel: Einrichtung zeigen, bis dahin läuft die andere Quelle weiter
        val picked = gifs.choices.firstOrNull { it.name == prefs.gifSource } ?: gifs.source
        switch("GIFs aus dem Netz laden", gifs.allowed) { gifs.allowed = it }
        switch("Nicht jugendfreie GIFs ausblenden", prefs.gifSafe) { prefs.gifSafe = it }
        hint("Gilt für alle GIF-Quellen. Bei Wikimedia erkennt die Tastatur solche GIFs nur am Dateinamen, einzelne können also durchrutschen.")
        label("GIF-Quelle")
        val sources = RadioGroup(this)
        for (g in gifs.choices) {
            sources.addView(RadioButton(this).apply {
                id = View.generateViewId()
                text = when (g) {
                    GifClient.Source.KLIPY -> "KLIPY: Filme, Memes, Trends (ohne Konto, mit Werbenutzung)"
                    GifClient.Source.GIPHY -> "GIPHY: Filme, Memes, Trends (eigener Schlüssel nötig)"
                    GifClient.Source.COMMONS -> "Wikimedia Commons: offen, ohne Werbung, kleinere Auswahl"
                }
                setTextColor(textColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                isChecked = g == picked
                setOnClickListener { askSource(gifs, g) }
            })
        }
        card!!.addView(sources)
        hint(picked.privacy)
        if (picked == GifClient.Source.GIPHY) {
            if (prefs.giphyKey.isBlank()) {
                status("Es fehlt noch dein GIPHY-Schlüssel. Bis dahin kommen GIFs von ${gifs.source.title}.", bad)
                body("1. Auf den Knopf tippen und bei GIPHY ein Konto anlegen\n2. „Create an App“ → „API“ wählen → den „API Key“ kopieren\n3. Zurück in diese App wechseln, der Schlüssel wird automatisch erkannt")
                button("GIPHY-Seite öffnen", primary = true) {
                    awaitingGiphy = true
                    open("https://developers.giphy.com/dashboard/")
                }
                button("Kopierten Schlüssel einfügen") { if (!takeFromClipboard(force = "giphy")) manualKey(giphy = true) }
            } else {
                when (giphyOk) {
                    true -> status("✓  Dein GIPHY-Schlüssel funktioniert", good)
                    false -> status("✗  Der GIPHY-Schlüssel funktioniert nicht", bad)
                    null -> status("GIPHY-Schlüssel ist gespeichert", good)
                }
                button("GIPHY-Schlüssel entfernen") { prefs.giphyKey = ""; giphyOk = null; build() }
            }
        }
        val n = StickerStore(this).list().size
        button(if (n == 0) "Eigene Sticker aus der Galerie hinzufügen" else "Eigene Sticker hinzufügen ($n vorhanden)") {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                type = "image/*"
                addCategory(Intent.CATEGORY_OPENABLE)
                putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            }, REQ_STICKERS)
        }

        button("Sticker und animierte Emojis in die Galerie speichern") {
            Toast.makeText(this, "Wird gespeichert …", Toast.LENGTH_SHORT).show()
            Thread {
                val count = StickerStore(this).exportToGallery()
                runOnUiThread {
                    Toast.makeText(this, if (count > 0) "$count Bilder in „Bilder/KlarTastatur“ gespeichert" else "Speichern hat nicht geklappt", Toast.LENGTH_LONG).show()
                }
            }.start()
        }
        hint("Die Bilder landen in deiner Galerie im Ordner „KlarTastatur“. Von dort kannst du sie teilen, sichern oder in einer Sticker-App benutzen. Emojis selbst sind Schriftzeichen – die gibt es auf jedem Handy.")

        // ---- Rechtschreibprüfung
        card("Rechtschreibprüfung")
        val spell = spellCheckerActive()
        if (spell) status("✓  Aktiv in allen Apps", good)
        else {
            body("Beim Tippen mit dieser Tastatur werden unbekannte Wörter rot unterstrichen. Damit Android das in allen Apps und auch nachträglich macht, wähle einmal „KlarTastatur Rechtschreibprüfung“ aus:")
            button("Rechtschreibprüfung auswählen", primary = true) { openSpellCheckerSettings() }
        }
        hint("Manche Apps zeichnen ihre Textfelder selbst und zeigen deshalb keine Unterstreichungen.")

        // ---- Meine Daten & Autofill
        anchors[PAGE_DATA] = card("Meine Daten & Autofill")
        body("Die Leiste schlägt deine Daten in passenden Feldern vor: E-Mail, Telefon, Name und Adresse. Nach einem @ ergänzt sie E-Mail-Adressen (z. B. „@gmail.com“).")
        switch("Meine Daten vorschlagen", prefs.personalData) { prefs.personalData = it }
        switch("Getippte E-Mail-Adressen merken", prefs.learnEmails) { prefs.learnEmails = it }
        val data = PersonalData(this)
        val entries = data.entries.sortedWith(compareBy<PersonalData.Entry> { it.kind.ordinal }.thenBy { it.learned })
        if (entries.isEmpty()) {
            hint("Noch nichts gespeichert. Trag deine E-Mail-Adresse, Telefonnummer und Anschrift ein – sie bleiben nur auf dem Handy.")
        }
        for (e in entries) dataRow(data, e)
        button("＋ Eintrag hinzufügen", primary = entries.isEmpty()) { editData(data, null) }
        if (entries.isNotEmpty()) {
            hint("Antippen ändert einen Eintrag. In der Leiste vergisst langes Drücken eine gemerkte E-Mail-Adresse.")
            button("Alle meine Daten löschen") {
                android.app.AlertDialog.Builder(this)
                    .setMessage("Alle gespeicherten und gemerkten Daten löschen?")
                    .setPositiveButton("Löschen") { _, _ -> data.clear(); build() }
                    .setNegativeButton("Abbrechen", null)
                    .show()
            }
        }
        label("Passwörter, Adressen und Karten")
        body("Wie bei Gboard zeigt die Leiste auch die Vorschläge des Autofill-Dienstes deines Handys (z. B. Google, Bitwarden, 1Password): gespeicherte Passwörter, Adressen und Zahlungskarten.")
        hint("Die Tastatur sieht diese Daten nicht: Der Autofill-Dienst füllt das Feld selbst aus und fragt bei Karten nach. Zahlungsdaten speichert die Tastatur deshalb bewusst nicht selbst.")
        if (Build.VERSION.SDK_INT >= 30) {
            switch("Autofill-Vorschläge in der Leiste", prefs.autofillBar) { prefs.autofillBar = it }
            managerSettings()
        } else {
            hint("Autofill-Vorschläge in der Tastatur gibt es erst ab Android 11.")
        }

        // ---- Datenschutz
        card("Datenschutz")
        body("Die Tastatur arbeitet auf dem Handy. Wortvorschläge, Rechtschreibung, Wischen, Emojis und die Offline-Spracherkennung brauchen kein Internet.")
        body("Ins Internet geht die App nur hierfür:\n" +
            "• Groq: nur deine Sprachaufnahme, ohne gelernte Wörter (nur wenn eingeschaltet oder einzeln über ⚡ Online)\n" +
            "• ${GifClient(prefs).source.title}: deine GIF-Suche (nur wenn eingeschaltet)\n" +
            "• Animierte Emojis: welches Emoji du auswählst (Google)\n" +
            "• Codes aus SMS: Die Google-Play-Dienste auf dem Handy zeigen die SMS. Die App liest sie erst nach deiner Zustimmung und sendet nichts davon\n" +
            "• Spracherkennung des Handys: je nach Handy die Aufnahme (Google)\n" +
            "• Modell laden: einmaliger Download\n" +
            "• Update-Prüfung: beim Öffnen dieser Seite eine Anfrage an GitHub, ohne Daten aus der App")
        hint("Was du tippst, wird nie gesendet. Gelernte Wörter, Zwischenablage, „Meine Daten“ und Schlüssel liegen nur im privaten Speicher der App und sind von Backups ausgeschlossen. In Passwort-Feldern und Inkognito-Fenstern wird nichts gelernt.")
        switch("Codes aus SMS anbieten", prefs.smsCodes) { prefs.smsCodes = it }
        hint("Kommt eine SMS mit Bestätigungscode, erscheint in passenden Feldern „Code aus SMS“. Die App hat keinen Zugriff auf deine SMS: Android zeigt dir die eine Nachricht, und erst wenn du zustimmst, wird der Code eingetragen.")
        button("Datenschutzerklärung") { open("https://github.com/Hiaselabs/KlarTastatur/blob/main/DATENSCHUTZ.md") }
        switch("Aus meinem Schreiben lernen", prefs.learnFromTyping) { prefs.learnFromTyping = it }
        switch("Zwischenablage-Verlauf (1 Stunde)", prefs.clipboardHistory) { on ->
            prefs.clipboardHistory = on
            if (!on) ClipboardStore(this).clearUnpinned()
        }
        switch("Animierte Emojis aus dem Netz laden", prefs.onlineAnimated) { prefs.onlineAnimated = it }
        button("Gelernte Wörter löschen") {
            forgetWords(this)
            Toast.makeText(this, "Gelernte Wörter gelöscht", Toast.LENGTH_SHORT).show()
        }
        button("Alles Persönliche löschen") {
            android.app.AlertDialog.Builder(this)
                .setTitle("Alles Persönliche löschen?")
                .setMessage("Gelöscht werden gelernte Wörter, Emoji-Gewohnheiten, die Zwischenablage samt Angeheftetem, „Meine Daten“ und die Schlüssel für Groq und GIPHY. Einstellungen, eigene Sticker und Sprachmodelle bleiben.")
                .setPositiveButton("Löschen") { _, _ ->
                    wipePersonal(this)
                    groqOk = null
                    Toast.makeText(this, "Alles Persönliche gelöscht", Toast.LENGTH_SHORT).show()
                    build()
                }
                .setNegativeButton("Abbrechen", null)
                .show()
        }
        button("Zwischenablage-Verlauf löschen") {
            ClipboardStore(this).clearAll()
            Toast.makeText(this, "Zwischenablage-Verlauf gelöscht", Toast.LENGTH_SHORT).show()
        }

        // ---- Ausprobieren
        card("Ausprobieren")
        card!!.addView(EditText(this).apply {
            hint = "Hier tippen zum Testen …"
            setTextColor(textColor)
            setHintTextColor(dim)
            minLines = 3
            gravity = Gravity.TOP
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        })

        // ---- Version
        versionCard()

        page.addView(TextView(this).apply {
            text = "Wortdaten: wordfreq (CC BY-SA 4.0), igerman98 (GPL), Tatoeba (CC BY 2.0 FR), Mozilla Common Voice (CC0). " +
                "Emojis: Reihenfolge von Google (Apache 2.0), Suchwörter Unicode CLDR, animierte Emojis Noto (CC BY 4.0). " +
                "Offline-Spracherkennung: whisper.cpp (MIT), Modelle von OpenAI (MIT). Englische Rechtschreibung: SCOWL."
            setTextColor(dim)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setPadding(dp(6f), dp(16f), dp(6f), 0)
        })
        scroll.post { scroll.scrollTo(0, y) }
    }

    // ================================================================== Schlüssel

    /**
     * Schlüssel aus der Zwischenablage übernehmen. Nur, wenn gerade die Schlüssel-Seite von
     * hier aus geöffnet wurde oder der Knopf gedrückt wird, damit sich Groq oder GIPHY nie von selbst einschaltet.
     */
    private fun takeFromClipboard(force: String? = null): Boolean {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val text = try {
            cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()?.trim()
        } catch (_: Exception) { null } ?: return false
        if (GIPHY.matches(text) && text != prefs.giphyKey && (force == "giphy" || awaitingGiphy)) {
            prefs.giphyKey = text
            giphyOk = null
            awaitingGiphy = false
            // Ab jetzt gilt die gewählte Quelle wirklich
            GifClient(prefs).choose(GifClient.Source.GIPHY)
            Toast.makeText(this, "GIPHY-Schlüssel übernommen ✓", Toast.LENGTH_SHORT).show()
            build(); checkGiphy()
            return true
        }
        if (force != "giphy" && GROQ.matches(text) && text != prefs.groqKey && (force == "groq" || awaitingGroq)) {
            prefs.groqKey = text
            prefs.useGroq = true
            awaitingGroq = false
            Toast.makeText(this, "Groq-Schlüssel übernommen ✓", Toast.LENGTH_SHORT).show()
            build(); check()
            return true
        }
        return false
    }

    /** Kein passender Schlüssel in der Zwischenablage: von Hand eingeben. */
    private fun manualKey(giphy: Boolean = false) {
        val field = EditText(this).apply {
            hint = if (giphy) "GIPHY API Key" else "gsk_…"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            isSingleLine = true
        }
        android.app.AlertDialog.Builder(this)
            .setTitle("Schlüssel eingeben")
            .setMessage("In der Zwischenablage ist kein passender Schlüssel. Du kannst ihn hier einfügen:")
            .setView(field)
            .setPositiveButton("Speichern") { _, _ ->
                val v = field.text.toString().trim()
                if (v.isNotEmpty()) {
                    if (giphy) {
                        prefs.giphyKey = v
                        giphyOk = null
                        GifClient(prefs).choose(GifClient.Source.GIPHY)
                        build(); checkGiphy()
                    } else {
                        prefs.groqKey = v; prefs.useGroq = true
                        build(); check()
                    }
                }
            }
            .setNegativeButton("Abbrechen", null)
            .show()
    }

    /** Prüft im Hintergrund, ob der Schlüssel angenommen wird. */
    private fun check() {
        val key = prefs.groqKey
        if (key.isBlank()) return
        Thread {
            val ok = try {
                val c = URL("https://api.groq.com/openai/v1/models").openConnection() as HttpURLConnection
                c.connectTimeout = 8000
                c.readTimeout = 8000
                c.setRequestProperty("Authorization", "Bearer $key")
                when (c.responseCode) { 200 -> true; 401, 403 -> false; else -> null }
            } catch (_: Exception) { null }
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                groqOk = ok
                build()
            }
        }.start()
    }

    /** Vor einer Quelle mit Werbenutzung oder Konto erst sagen, was sie bekommt. */
    private fun askSource(gifs: GifClient, g: GifClient.Source) {
        fun take() {
            gifs.choose(g)
            giphyOk = null
            build()
            if (g == GifClient.Source.GIPHY) checkGiphy()
        }
        if (g == GifClient.Source.COMMONS) { take(); return }
        android.app.AlertDialog.Builder(this)
            .setTitle("${g.title} verwenden?")
            .setMessage(g.privacy + "\n\nWas du sonst tippst, wird nicht gesendet. Du kannst jederzeit zu Wikimedia Commons zurück.")
            .setPositiveButton("Einschalten") { _, _ -> take() }
            .setNegativeButton("Abbrechen") { _, _ -> build() }
            .setNeutralButton("Datenschutz lesen") { _, _ ->
                build()
                open(if (g == GifClient.Source.KLIPY) "https://klipy.com/support/privacy-policy" else "https://giphy.com/privacy")
            }
            .setOnCancelListener { build() }
            .show()
    }

    /** Prüft im Hintergrund, ob GIPHY den eigenen Schlüssel annimmt. */
    private fun checkGiphy() {
        val key = prefs.giphyKey
        if (key.isBlank()) return
        Thread {
            val ok = try {
                val c = URL("https://api.giphy.com/v1/gifs/trending?limit=1&api_key=" + Uri.encode(key)).openConnection() as HttpURLConnection
                c.connectTimeout = 8000
                c.readTimeout = 8000
                when (c.responseCode) { 200 -> true; 401, 403 -> false; else -> null }
            } catch (_: Exception) { null }
            runOnUiThread {
                if (isFinishing || prefs.giphyKey != key) return@runOnUiThread
                giphyOk = ok
                build()
            }
        }.start()
    }

    // ================================================================== Ablauf

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) return
        // Zurück aus dem Browser: Schlüssel automatisch übernehmen, Einrichtungs-Schritte neu prüfen
        if (!takeFromClipboard()) build()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_STICKERS || resultCode != RESULT_OK || data == null) return
        val uris = mutableListOf<Uri>()
        data.clipData?.let { c -> for (i in 0 until c.itemCount) uris += c.getItemAt(i).uri }
        data.data?.let { if (it !in uris) uris += it }
        val store = StickerStore(this)
        Thread {
            val ok = uris.count { store.import(it) }
            runOnUiThread {
                Toast.makeText(this, "$ok Sticker hinzugefügt", Toast.LENGTH_SHORT).show()
                build()
            }
        }.start()
    }

    private fun askMic() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        build()
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED && intent.getBooleanExtra(EXTRA_ASK_MIC, false)) {
            Toast.makeText(this, "Mikrofon erlaubt ✓ – jetzt kannst du diktieren", Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    private fun open(url: String) {
        try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (_: Exception) {
            Toast.makeText(this, "Kein Browser gefunden", Toast.LENGTH_SHORT).show()
        }
    }

    private fun spellCheckerActive(): Boolean = try {
        if (Build.VERSION.SDK_INT >= 31) {
            val tsm = getSystemService(TextServicesManager::class.java)
            tsm != null && tsm.isSpellCheckerEnabled && tsm.currentSpellCheckerInfo?.packageName == packageName
        } else {
            (Settings.Secure.getString(contentResolver, "selected_spell_checker") ?: "").startsWith("$packageName/")
        }
    } catch (_: Exception) { false }

    private fun openSpellCheckerSettings() {
        val tries = listOf(
            Intent(Intent.ACTION_MAIN).setComponent(
                ComponentName("com.android.settings", "com.android.settings.Settings\$SpellCheckersSettingsActivity"),
            ),
            Intent("android.settings.SPELL_CHECKER_SETTINGS"),
            Intent(Settings.ACTION_INPUT_METHOD_SETTINGS),
        )
        for (i in tries) {
            try { startActivity(i); break } catch (_: Exception) { }
        }
        Toast.makeText(this, "„Rechtschreibprüfung“ öffnen und dort „KlarTastatur“ als Standard wählen", Toast.LENGTH_LONG).show()
    }

    // ================================================================== Passwort-Manager und Umzug

    private fun managerSettings() {
        val m = PasswordManagers.current(this)
        switch("Knopf für den Passwort-Manager", prefs.managerButton) { prefs.managerButton = it }
        hint("Erscheint in Passwort- und E-Mail-Feldern und bei der Zwischenablage. Öffnet deinen Passwort-Manager oder lässt ihn ausfüllen.")
        when {
            m == null -> status("Kein Passwort-Manager gefunden", bad)
            m.fills -> status("✓ ${m.label} füllt Passwörter aus", good)
            else -> {
                status("${m.label} ist installiert, darf aber noch nicht ausfüllen", bad)
                button("${m.label} zum Ausfüllen wählen", primary = true) {
                    try {
                        startActivity(Intent(Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE, android.net.Uri.parse("package:${m.pkg}")))
                    } catch (_: Exception) {
                        Toast.makeText(this, "Bitte in den Android-Einstellungen nach „Autofill“ suchen", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
        if (m?.pkg == "com.x8bit.bitwarden") {
            hint("Damit die Zugänge direkt in der Leiste stehen, in Bitwarden unter „Automatisches Ausfüllen“ die Anzeige in der Tastatur (Inline) einschalten.")
        }
        hint("In Chrome zusätzlich: Einstellungen → Autofill-Dienste → „Mit einem anderen Dienst ausfüllen“.")
    }

    /** Einmalig: Daten der bisherigen App übernehmen (siehe [Umzug]). */
    private fun umzugCard() {
        val u = Umzug(this)
        if (!umzugBusy && !u.available()) return
        card("Daten übernehmen")
        body("Die bisherige KlarTastatur ist noch installiert. Gelernte Wörter, Einstellungen, „Meine Daten“, Sticker und Sprachmodelle lassen sich hierher übernehmen.")
        if (umzugMsg.isNotEmpty()) hint(umzugMsg)
        if (umzugBusy) return
        button("Daten übernehmen", primary = true) {
            umzugBusy = true
            umzugMsg = "Übernehme … bitte die Seite offen lassen."
            build()
            Thread({
                val error = try { u.fetch(); null } catch (e: Exception) { e.message ?: e.toString() }
                runOnUiThread {
                    umzugBusy = false
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    umzugMsg = if (error == null) "" else "Hat nicht geklappt: $error"
                    build()
                    if (error == null) android.app.AlertDialog.Builder(this)
                        .setTitle("Daten sind da")
                        .setMessage("Die App schließt sich jetzt kurz. Öffne sie danach wieder und wähle die neue Tastatur aus. Wenn alles passt, kannst du die alte KlarTastatur deinstallieren.")
                        .setCancelable(false)
                        .setPositiveButton("Fertigstellen") { _, _ ->
                            try {
                                u.apply()
                                finishAndRemoveTask()
                                android.os.Process.killProcess(android.os.Process.myPid())
                            } catch (e: Exception) {
                                umzugMsg = "Hat nicht geklappt: ${e.message}"
                                build()
                            }
                        }
                        .show()
                }
            }, "umzug").start()
        }
    }

    // ================================================================== Meine Daten

    /** Ein gespeicherter Eintrag: Art und Wert, antippen ändert, ✕ löscht. */
    private fun dataRow(data: PersonalData, e: PersonalData.Entry) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(2f), 0, dp(2f))
        }
        row.addView(TextView(this).apply {
            text = android.text.SpannableStringBuilder().apply {
                append(e.kind.icon + "  " + e.kind.title + (if (e.learned) " · gemerkt" else ""),
                    android.text.style.ForegroundColorSpan(dim), 0)
                append("\n")
                append(e.value)
            }
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setLineSpacing(0f, 1.1f)
            setPadding(0, dp(6f), 0, dp(6f))
            setOnClickListener { editData(data, e) }
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(TextView(this).apply {
            text = "✕"
            gravity = Gravity.CENTER
            setTextColor(dim)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            contentDescription = "${e.kind.title} löschen"
            setOnClickListener { data.remove(e); build() }
        }, LinearLayout.LayoutParams(dp(44f), dp(44f)))
        card!!.addView(row)
    }

    /** Eintrag hinzufügen ([entry] = null) oder ändern. */
    private fun editData(data: PersonalData, entry: PersonalData.Entry?) {
        val kinds = listOf(
            PersonalData.Kind.EMAIL, PersonalData.Kind.PHONE, PersonalData.Kind.FIRST_NAME, PersonalData.Kind.LAST_NAME,
            PersonalData.Kind.STREET, PersonalData.Kind.ZIP, PersonalData.Kind.CITY, PersonalData.Kind.COUNTRY,
        )
        var chosen = entry?.kind ?: PersonalData.Kind.EMAIL
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20f), dp(8f), dp(20f), 0)
        }
        val input = EditText(this).apply {
            isSingleLine = true
            setText(entry?.value ?: "")
        }
        fun applyKind(k: PersonalData.Kind) {
            input.hint = when (k) {
                PersonalData.Kind.EMAIL -> "name@beispiel.de"
                PersonalData.Kind.PHONE -> "+49 151 …"
                PersonalData.Kind.FIRST_NAME -> "Vorname"
                PersonalData.Kind.LAST_NAME -> "Nachname"
                PersonalData.Kind.STREET -> "Musterstraße 1"
                PersonalData.Kind.ZIP -> "PLZ"
                PersonalData.Kind.CITY -> "Ort"
                else -> "Deutschland"
            }
            input.inputType = when (k) {
                PersonalData.Kind.EMAIL -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                PersonalData.Kind.PHONE -> InputType.TYPE_CLASS_PHONE
                PersonalData.Kind.FIRST_NAME, PersonalData.Kind.LAST_NAME ->
                    InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PERSON_NAME or InputType.TYPE_TEXT_FLAG_CAP_WORDS
                else -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_POSTAL_ADDRESS or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            }
        }
        if (entry == null) {
            val group = RadioGroup(this)
            for (k in kinds) {
                group.addView(RadioButton(this).apply {
                    id = View.generateViewId()
                    text = "${k.icon}  ${k.title}"
                    isChecked = k == chosen
                    setOnClickListener { chosen = k; applyKind(k) }
                })
            }
            box.addView(group)
        }
        box.addView(input)
        applyKind(chosen)
        val dialog = android.app.AlertDialog.Builder(this)
            .setTitle(if (entry == null) "Eintrag hinzufügen" else entry.kind.title)
            .setView(box)
            .setPositiveButton("Speichern") { _, _ ->
                val v = input.text.toString().trim()
                if (entry == null) data.add(chosen, v) else data.update(entry, v)
                if (chosen == PersonalData.Kind.EMAIL && v.isNotEmpty() && !PersonalData.isEmail(v)) {
                    Toast.makeText(this, "Sieht nicht wie eine E-Mail-Adresse aus – trotzdem gespeichert", Toast.LENGTH_LONG).show()
                }
                build()
            }
            .setNegativeButton("Abbrechen", null)
        if (entry != null) dialog.setNeutralButton("Löschen") { _, _ -> data.remove(entry); build() }
        dialog.show()
    }

    // ================================================================== Bausteine

    private fun card(title: String? = null): View {
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16f), dp(14f), dp(16f), dp(14f))
            background = GradientDrawable().apply { setColor(cardColor); cornerRadius = dp(18f).toFloat() }
        }
        page.addView(c, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(12f)
        })
        card = c
        if (title != null) c.addView(TextView(this).apply {
            text = title
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
            setTypeface(null, Typeface.BOLD)
            setPadding(0, 0, 0, dp(6f))
        })
        return c
    }

    private fun text(s: String, size: Float, color: Int, top: Float = 4f, bottom: Float = 4f) = TextView(this).apply {
        text = s
        setTextColor(color)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        setLineSpacing(0f, 1.15f)
        setPadding(0, dp(top), 0, dp(bottom))
    }.also { card!!.addView(it) }

    /** Installierte Version, z. B. „0.16“. */
    private fun appVersion(): String = try {
        packageManager.getPackageInfo(packageName, 0).versionName ?: "?"
    } catch (_: Exception) { "?" }

    private fun body(s: String) = text(s, 15f, textColor)

    /** Eine Zeile der Legende: kleines Farbmuster links, Erklärung rechts. */
    private fun legend(swatch: View, title: String, explain: String) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6f), 0, dp(6f))
        }
        row.addView(swatch, LinearLayout.LayoutParams(dp(40f), dp(30f)).apply { rightMargin = dp(12f) })
        row.addView(TextView(this).apply {
            text = android.text.SpannableStringBuilder().apply {
                append(title, android.text.style.StyleSpan(Typeface.BOLD), 0)
                append("\n")
                append(explain)
            }
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setLineSpacing(0f, 1.1f)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        card!!.addView(row)
    }

    /** Kleine Tasten-Grafik für die Legende. */
    private fun keySwatch(fill: Int, border: Int = 0, label: String = "", dot: Boolean = false) = object : View(this) {
        private val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(c: android.graphics.Canvas) {
            val r = dp(6f).toFloat()
            if (border != 0) { p.color = border; c.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r, r, p) }
            val inset = if (border != 0) dp(5f).toFloat() else 0f
            p.color = Color.parseColor("#262E33")
            c.drawRoundRect(inset, inset, width - inset, height - inset, r, r, p)
            if (fill != 0) { p.color = fill; c.drawRoundRect(inset, inset, width - inset, height - inset, r, r, p) }
            if (label.isNotEmpty()) {
                p.color = accent; p.textSize = dp(9f).toFloat(); p.textAlign = android.graphics.Paint.Align.RIGHT
                c.drawText(label, width - inset - dp(3f), inset + dp(10f), p)
            }
            if (dot) {
                p.color = Color.WHITE
                c.drawCircle(width * 0.3f, height * 0.7f, dp(3.5f).toFloat(), p)
                p.strokeWidth = dp(1.5f).toFloat()
                c.drawLine(width * 0.3f, height * 0.7f, width * 0.7f, height * 0.35f, p)
            }
        }
    }

    /** Anleitung zur Debug-Anzeige der Treffhilfe – erscheint, sobald sie eingeschaltet ist. */
    private fun debugGuide() {
        label("So liest du die Anzeige")
        hint("Öffne irgendeine App und tippe. Die Tastatur zeigt jetzt bei jedem Buchstaben, was die Treffhilfe vorhat:")
        legend(keySwatch(Color.argb(140, 0x5F, 0xD3, 0xC4), label = "80"), "Türkis = größer",
            "Diese Taste ist gerade leichter zu treffen, weil sie als Nächstes wahrscheinlich ist. Die Zahl ist der Bonus in Prozent – je kräftiger die Farbe, desto mehr.")
        legend(keySwatch(0, border = Color.parseColor("#FFB74D")), "Orange = umgelenkt",
            "Tippst du in den orangen Bereich, kommt die wahrscheinlichere Nachbartaste heraus – nicht die, die du siehst.")
        legend(keySwatch(0, dot = true), "Punkt und Linie = deine Berührung",
            "Der Punkt ist, wo dein Finger war, die Linie zeigt auf den Buchstaben, der daraus wurde. Ein oranger Punkt heißt: Hier hat die Treffhilfe eingegriffen.")
        label("Wenn etwas falsch getippt wird")
        body("1.  Ist der Punkt orange? Dann hat die Treffhilfe dich umgelenkt – stell sie oben kleiner (z. B. 20–30 %).")
        body("2.  Ist der Punkt weiß, aber auf der falschen Taste? Dann lag der Finger wirklich daneben – die Treffhilfe war es nicht.")
        body("3.  Mach einen Screenshot und schick ihn mir, dann kann ich gezielt nachbessern.")
        hint("Die Anzeige ist nur zum Prüfen gedacht. Schalte sie danach wieder aus – die Treffhilfe selbst bleibt dabei an.")
    }
    private fun hint(s: String) = text(s, 13f, dim, 2f, 6f)
    private fun label(s: String) = text(s, 16f, textColor, 10f, 0f)
    private fun status(s: String, color: Int) = text(s, 15f, color, 2f, 6f).apply { setTypeface(null, Typeface.BOLD) }

    private fun button(label: String, primary: Boolean = false, onClick: () -> Unit) {
        card!!.addView(TextView(this).apply {
            text = label
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTypeface(null, Typeface.BOLD)
            setTextColor(if (primary) accentText else accent)
            setPadding(dp(16f), dp(12f), dp(16f), dp(12f))
            background = android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(Color.parseColor("#55FFFFFF")),
                GradientDrawable().apply {
                    cornerRadius = dp(24f).toFloat()
                    if (primary) setColor(accent) else { setColor(Color.TRANSPARENT); setStroke(dp(1f), Color.parseColor("#4A5960")) }
                }, null,
            )
            setOnClickListener { onClick() }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(8f)
        })
    }

    /** Ein Einrichtungs-Schritt: erledigt = grüner Haken, sonst antippbar. */
    private fun step(number: Int, label: String, done: Boolean, onClick: () -> Unit) {
        if (done) { text("✓  $label", 15f, good, 6f, 6f); return }
        button("$number.  $label", primary = true, onClick = onClick)
    }

    @Suppress("DEPRECATION")
    private fun switch(s: String, value: Boolean, onChange: (Boolean) -> Unit) {
        card!!.addView(Switch(this).apply {
            text = s
            isChecked = value
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setPadding(0, dp(9f), 0, dp(5f))
            setOnCheckedChangeListener { _: CompoundButton, c: Boolean -> onChange(c) }
        })
    }

    /** Auswahlliste zum Aufklappen, rechts neben dem Text. */
    private fun dropdown(title: String, options: List<String>, selected: Int, onChange: (Int) -> Unit) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(9f), 0, dp(5f))
        }
        row.addView(TextView(this).apply {
            text = title
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val value = TextView(this).apply {
            text = "${options[selected]}  ▾"
            setTextColor(accent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(14f), dp(8f), dp(6f), dp(8f))
        }
        value.setOnClickListener {
            android.widget.PopupMenu(this, value, Gravity.END).apply {
                options.forEachIndexed { i, o -> menu.add(0, i, i, o) }
                setOnMenuItemClickListener { item ->
                    value.text = "${options[item.itemId]}  ▾"
                    value.contentDescription = "$title: ${options[item.itemId]}, ändern"
                    onChange(item.itemId)
                    true
                }
            }.show()
        }
        value.contentDescription = "$title: ${options[selected]}, ändern"
        row.addView(value)
        card!!.addView(row)
    }

    /** Regler 0..100 in 5er-Schritten mit Anzeige des Werts. */
    private fun slider(title: String, value: Int, show: (Int) -> String, onChange: (Int) -> Unit) {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(8f), 0, 0) }
        row.addView(TextView(this).apply {
            text = title
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val valueView = TextView(this).apply {
            text = show(value)
            setTextColor(accent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        }
        row.addView(valueView)
        card!!.addView(row)
        card!!.addView(SeekBar(this).apply {
            max = 100
            progress = value
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                private var last = value
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    val v = (p + 2) / 5 * 5
                    if (v == last) return
                    last = v
                    valueView.text = show(v)
                    onChange(v)
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(4f); bottomMargin = dp(4f)
        })
    }

    companion object {
        const val EXTRA_ASK_MIC = "ask_mic"
        const val EXTRA_PAGE = "page"
        const val PAGE_VOICE = "voice"
        const val PAGE_MEDIA = "media"
        const val PAGE_DATA = "data"
        private const val REQ_STICKERS = 7
        val GROQ = Regex("^gsk_[A-Za-z0-9]{20,}$")
        val GIPHY = Regex("^[A-Za-z0-9]{32}$")
    }
}

private fun forgetWords(c: android.content.Context) {
    EngineHolder.get(c).clearUserData()
    EmojiData.forgetLearned(c)
    c.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE).edit()
        .putLong("user_data_cleared", System.currentTimeMillis()).apply()
}

/** Alles löschen, was die Tastatur über den Benutzer weiß. Einstellungen, Sticker und Sprachmodelle bleiben. */
internal fun wipePersonal(c: android.content.Context) {
    forgetWords(c)
    ClipboardStore(c).clearAll()
    PersonalData(c).clear()
    Prefs(c).apply { groqKey = ""; giphyKey = ""; useGroq = false }
}
