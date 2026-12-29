package io.github.hiaselabs.tastatur

import android.Manifest
import android.annotation.TargetApi
import android.content.ClipDescription
import android.graphics.Bitmap
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputContentInfo
import java.io.File
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.text.SpannableString
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.SuggestionSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputMethodManager
import android.view.inputmethod.InlineSuggestionsRequest
import android.view.inputmethod.InlineSuggestionsResponse
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import java.text.BreakIterator
import java.util.concurrent.Executors

class KeyboardService : InputMethodService(), KeyboardView.Listener, VoiceInput.Callback, MediaPanel.Host {

    companion object {
        /** So viele Zeichen vor dem Cursor werden für Vorschläge angesehen. */
        private const val CONTEXT_CHARS = 120
        /** So weit zurück wird nach früheren Tippfehlern gesucht. */
        const val TYPO_SCAN_CHARS = 400
        /** Höhe der Leiste über den Tasten in dp (wie bei Gboard). */
        private const val BAR_DP = 43f
        private const val SEARCH_PREFIX = "🔍 "
    }

    private enum class Panel { KEYBOARD, MEDIA, CLIPBOARD, EDIT }
    private enum class Mode { LETTERS, SYMBOLS, SYMBOLS2, NUMPAD }

    /** Ein Eintrag in der Vorschlagsleiste. */
    private sealed class Sugg(val label: String) {
        class Word(val word: String, label: String = word) : Sugg(label)
        class Correction(val target: String, val replacement: String) : Sugg(replacement)
        class AddWord(val word: String) : Sugg(word)
        /** Blau unterkringelt: so stehen lassen (Hinweis verwerfen). */
        class Dismiss(val word: String) : Sugg(word)
        /** Rot unterkringelt: ein Tippfehler weiter vorne im Text – antippen zeigt Verbesserungen. */
        class EarlierTypo(val word: String) : Sugg(word)
        /** @param replace darf das Wort ersetzen (Emoji steht für genau dieses Wort, nicht für eine Wendung) */
        class Emoji(val emoji: String, val word: String? = null, val replace: Boolean = false) : Sugg(emoji)
        /** Smiley aus Zeichen („:)“) durch ein echtes Emoji ersetzen. */
        class EmojiReplace(val emoticon: String, val emoji: String) : Sugg(emoji)
        /** Auswahl nach langem Druck auf ein Emoji: ersetzen, dahinter setzen oder mehr Emojis. */
        class EmojiChoice(val emoji: String, val word: String, val replace: Boolean, label: String) : Sugg(label)
        class EmojiMore(val word: String) : Sugg("Mehr …")
        /** Frisch Kopiertes einfügen (Text, verdecktes Passwort oder Bild). */
        class Paste(val clip: ClipboardStore.Current, label: String) : Sugg(label)
    }

    private lateinit var prefs: Prefs
    private lateinit var theme: KeyboardTheme
    private lateinit var engine: SuggestionEngine
    private lateinit var clip: ClipboardStore
    private lateinit var personal: PersonalData
    private lateinit var voice: VoiceInput
    private lateinit var haptics: Haptics
    private lateinit var decoder: GestureDecoder
    private lateinit var gifs: GifClient
    private lateinit var stickers: StickerStore
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private var suggestToken = 0
    /** Selbst benutzte Emojis nach Wörtern („pizza“ -> 🍕🤤). */
    private var emojiLearned: Map<String, String> = emptyMap()

    // Views
    private lateinit var keyboard: KeyboardView
    private lateinit var content: FrameLayout
    private lateinit var suggRow: LinearLayout
    private lateinit var voiceRow: LinearLayout
    private lateinit var voiceStatus: TextView
    private lateinit var levelView: LevelView
    private val slots = arrayOfNulls<TextView>(3)
    private var shown = arrayOfNulls<Sugg>(3)
    private var mediaPanel: MediaPanel? = null
    private lateinit var searchRow: LinearLayout
    private lateinit var searchHits: LinearLayout
    private lateinit var searchHitsScroll: android.widget.HorizontalScrollView
    private lateinit var searchButton: TextView
    private lateinit var searchText: TextView
    /** Zeile mit Knöpfen: Autofill des Handys, „Meine Daten“ und frisch Kopiertes. */
    private lateinit var fillRow: LinearLayout
    private lateinit var fillChips: LinearLayout
    private lateinit var fillScroll: HorizontalScrollView
    private var fillKey: String? = null
    private var clipPanel: View? = null
    private var smsCodes: SmsCodes? = null
    /** In dieses Feld kann ein Bestätigungscode gehören. */
    private var codeField = false
    /** App, in der „Code aus SMS“ angetippt wurde, und bis wann dort von selbst eingetragen wird. */
    private var codeTarget: String? = null
    private var codeTargetUntil = 0L
    private var clipAdapter: ClipAdapter? = null
    private var editPanel: View? = null
    private var selectCell: TextView? = null
    private var resizeOverlay: View? = null
    private lateinit var root: LinearLayout
    private lateinit var mainCol: LinearLayout
    private lateinit var bar: View
    private lateinit var sideLeft: View
    private lateinit var sideRight: View
    private lateinit var toolRow: LinearLayout
    private lateinit var resizeRow: LinearLayout
    private lateinit var resizeLabel: TextView
    /** Leiste, solange ein Diktat verbessert wird: Fortschritt, „⚡ Online“, „✕“. */
    private lateinit var refineRow: LinearLayout
    private lateinit var refineText: TextView
    private lateinit var refineOnline: TextView
    private lateinit var refineCancel: TextView
    private lateinit var refineBg: ProgressBg
    /** Dünner Ladebalken oben an der Leiste (sichtbar, auch wenn man schon weitertippt). */
    private lateinit var progressLine: ProgressLine
    private var panel = Panel.KEYBOARD

    // Zustand
    private var mode = Mode.LETTERS
    private var field = FieldKind.TEXT
    /** Welche eigene Angabe das Feld erwartet (E-Mail, Telefon, Adresse …), null = normaler Text. */
    private var fieldDataKind: PersonalData.Kind? = null
    /** Gerade angezeigte Vorschläge aus „Meine Daten“ und was sie ersetzen. */
    private var personalShown: List<PersonalData.Suggestion> = emptyList()
    private var personalPrefix = ""
    /** Inhalt des E-Mail-Felds – wird beim Verlassen gemerkt (nicht inkognito). */
    private var emailFieldText: String? = null
    /** Fertige Knöpfe des Autofill-Dienstes (ab Android 11). */
    private var inlineViews: List<View> = emptyList()
    private var inlineToken = 0
    private var inlineHelper: Any? = null
    /** Passwort-Manager für das aktuelle Feld, null = Feld braucht keinen oder es gibt keinen. */
    private var manager: PasswordManagers.Manager? = null
    /** Passwortfeld: volle Knöpfe. Sonst (E-Mail-Feld) nur das Symbol. */
    private var managerFull = false
    private var suggestionsOn = true
    private var marksInText = true
    private val composing = StringBuilder()
    private var composingPrev: String? = null
    private var composingPrev2: String? = null
    /** Werkzeugleiste statt Vorschlägen: null = automatisch (leeres Feld), sonst vom Nutzer gewählt. */
    private var toolbarForced: Boolean? = null
    private var fieldEmpty = true
    private var voiceUi = false
    private var resizing = false
    private var navInset = 0
    private var selecting = false
    private var assistToken = 0
    private var composingSentenceStart = false
    private var correctionTarget: String? = null
        set(v) { field = v; correctionEarlier = false; if (v == null) correctionFix = null }
    /** Der Fehler steht weiter vorne im Text (nicht direkt vor dem Cursor). */
    private var correctionEarlier = false
    /** Fehler, die in diesem Feld bewusst stehen bleiben sollen (langer Druck). */
    private val ignoredTypos = HashSet<String>()
    /** Bei einem Grammatik-Hinweis: die richtige Schreibweise des früheren Worts. */
    private var correctionFix: String? = null
    private var correctionPrev: String? = null
    private var lastAutoSpace = false
    /** Cursorposition laut letzter Meldung des Textfelds. */
    private var selStart = -1
    private var lastSpaceTime = 0L
    private var lastShiftTime = 0L
    private var lastEditTime = 0L
    private var engineCreatedAt = System.currentTimeMillis()
    /** Alternativen zum zuletzt gewischten Wort. */
    private var gestureAlts: List<String>? = null
    private var lastWasGesture = false
    /** Letzte Autokorrektur (Original, Korrektur) – ⌫ macht sie rückgängig. */
    private var lastAutocorrect: Pair<String, String>? = null
    /** GIF-/Sticker-Suche: Tastatur tippt in das Suchfeld statt in die App. */
    private var searchTarget: MediaPanel.Tab? = null
    private val searchQuery = StringBuilder()
    /** Schreibmarke im Suchfeld (0 = ganz vorne). */
    private var searchCaret = 0

    private fun dp(v: Float) = (v * resources.displayMetrics.density).toInt()

    // ================================================================== Lebenszyklus

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        engine = EngineHolder.get(this)
        haptics = Haptics(this)
        // Emoji-Daten im Hintergrund vorbereiten (für Vorschläge und den Emoji-Bereich)
        worker.execute { EmojiData.ensureLoaded(this) }
        clip = ClipboardStore(this)
        clip.onNewClip = { main.post { if (composing.isEmpty()) refreshSuggestions() } }
        clip.start()
        personal = PersonalData(this)
        voice = VoiceInput(this, prefs).also { it.callback = this }
        decoder = GestureDecoder(engine)
        gifs = GifClient(prefs)
        stickers = StickerStore(this)
    }

    override fun onDestroy() {
        smsCodes?.stop()
        clip.stop()
        voice.cancel()
        engine.save()
        worker.shutdownNow()
        super.onDestroy()
    }

    override fun onEvaluateFullscreenMode() = false

    override fun onCreateInputView(): View {
        theme = KeyboardTheme(this)
        mediaPanel = null
        clipPanel = null
        editPanel = null
        resizeOverlay = null
        resizing = false
        fillKey = null
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(theme.background)
        }
        val hRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        mainCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        bar = buildBar()
        mainCol.addView(buildSearchHits(), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48f)))
        mainCol.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(BAR_DP)))
        keyboard = KeyboardView(this, theme).also { it.listener = this }
        content = FrameLayout(this)
        content.addView(keyboard, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        mainCol.addView(content, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        // Einhandmodus: schmale Tastatur links oder rechts, daneben ein Streifen mit zwei Knöpfen
        sideLeft = buildSide(left = true)
        sideRight = buildSide(left = false)
        hRow.addView(sideLeft, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 18f))
        hRow.addView(mainCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 82f))
        hRow.addView(sideRight, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 18f))
        root.addView(hRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        // Platz für die Navigationsleiste lassen (sonst liegen deren Knöpfe auf der untersten Tastenreihe)
        root.setOnApplyWindowInsetsListener { _, insets ->
            navInset = bottomInset(insets)
            applyBottomPadding()
            insets
        }
        applyOneHanded()
        applyBottomPadding()
        tintNavigationBar()
        return root
    }

    private fun bottomInset(insets: WindowInsets): Int =
        if (Build.VERSION.SDK_INT >= 30) {
            insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()).bottom
        } else {
            @Suppress("DEPRECATION") insets.systemWindowInsetBottom
        }

    private fun applyBottomPadding() {
        if (!::root.isInitialized) return
        root.setPadding(0, 0, 0, navInset + dp(prefs.bottomPadDp.toFloat()))
    }

    @Suppress("DEPRECATION")
    private fun tintNavigationBar() {
        try { window?.window?.navigationBarColor = theme.background } catch (_: Exception) { }
    }

    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        // Im vorigen Feld getippte E-Mail-Adresse merken
        learnEmailField()
        super.onStartInputView(info, restarting)
        composing.setLength(0)
        correctionTarget = null
        lastAutoSpace = false
        ignoredTypos.clear()
        gestureAlts = null
        lastWasGesture = false
        lastAutocorrect = null
        // Manche Apps melden nach jedem eingefügten Emoji dasselbe Feld neu – dann weitersuchen
        val keepSearch = restarting && searchTarget != null
        if (!keepSearch) endSearch()
        endResize()
        toolbarForced = null
        selecting = false
        // Neues Textfeld: eine laufende Verbesserung gehört zum alten Feld
        voiceFix?.let { voice.cancelRefine(it.job) }
        endVoiceFix(null)
        selStart = info.initialSelStart
        haptics.strength = prefs.vibration
        keyboard.haptics = haptics
        // „Bairisch verstehen“ umgeschaltet? Dann das passende Wörterbuch nehmen
        EngineHolder.get(this).let { e -> if (e !== engine) { engine = e; decoder = GestureDecoder(e) } }
        // Datenschutz: nicht lernen, wenn abgeschaltet oder die App darum bittet (z. B. Inkognito-Fenster)
        val incognito = info.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0
        engine.learning = prefs.learnFromTyping && !incognito
        clip.enabled = prefs.clipboardHistory
        keyboard.keyHeightPercent = prefs.keyHeightPercent
        keyboard.spaceLabel = "DE · EN"
        keyboard.debugTouch = prefs.debugTouch
        applyOneHanded()
        applyBottomPadding()
        tintNavigationBar()

        val cls = info.inputType and InputType.TYPE_MASK_CLASS
        val variation = info.inputType and InputType.TYPE_MASK_VARIATION
        field = when (cls) {
            InputType.TYPE_CLASS_NUMBER, InputType.TYPE_CLASS_DATETIME -> FieldKind.NUMBER
            InputType.TYPE_CLASS_PHONE -> FieldKind.PHONE
            InputType.TYPE_CLASS_TEXT -> when (variation) {
                InputType.TYPE_TEXT_VARIATION_PASSWORD, InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
                InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD -> FieldKind.PASSWORD
                InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS -> FieldKind.EMAIL
                InputType.TYPE_TEXT_VARIATION_URI -> FieldKind.URL
                else -> FieldKind.TEXT
            }
            else -> FieldKind.TEXT
        }
        val zahlenPasswort = cls == InputType.TYPE_CLASS_NUMBER && info.inputType and InputType.TYPE_NUMBER_VARIATION_PASSWORD != 0
        if (zahlenPasswort) {
            field = FieldKind.NUMBER
        }
        // Was erwartet das Feld? (E-Mail, Telefon, Name, Adresse – für „Meine Daten“)
        fieldDataKind = PersonalData.detect(info)
        personal.reloadIfChanged()
        fillKey = null
        managerFull = field == FieldKind.PASSWORD || zahlenPasswort
        manager = if (prefs.managerButton && (managerFull || fieldDataKind == PersonalData.Kind.EMAIL)) PasswordManagers.current(this) else null
        // Passwort- und Inkognito-Felder: Diktat nur auf dem Handy, nichts geht ins Netz
        val inkognito = info.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0
        val passwort = field == FieldKind.PASSWORD || zahlenPasswort
        voice.nurOffline = passwort || inkognito
        Net.gesperrt = voice.nurOffline
        // Passwörter nie lernen, egal was die App sonst meldet
        if (passwort) engine.learning = false
        // Viele Webseiten melden „keine Vorschläge“ (z. B. autocomplete=off). Wie Gboard trotzdem anbieten,
        // wenn gewünscht – nie aber in Passwort-, E-Mail- oder Adressfeldern.
        val appWantsNone = info.inputType and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS != 0
        suggestionsOn = cls == InputType.TYPE_CLASS_TEXT && field == FieldKind.TEXT &&
            (!appWantsNone || prefs.suggestEverywhere)
        // Markierungen im Text nur, wo die App Rechtschreibhilfe nicht abgeschaltet hat
        marksInText = !appWantsNone
        mode = if (!keepSearch && (field == FieldKind.NUMBER || field == FieldKind.PHONE)) Mode.NUMPAD else Mode.LETTERS
        applyLayout()
        keyboard.enterLabel = enterLabel(info)
        // In den Einstellungen wurde „Gelernte Wörter löschen“ gedrückt?
        if (getSharedPreferences("settings", MODE_PRIVATE).getLong("user_data_cleared", 0L) > engineCreatedAt) {
            engine.clearUserData()
            EmojiData.forgetLearned(this)
            engineCreatedAt = System.currentTimeMillis()
        }
        voice.vocabulary = engine.topUserWords(60)
        emojiLearned = EmojiData.learned(this)
        clip.capture()
        showPanel(Panel.KEYBOARD)
        updateAutoShift()
        watchForCode(info)
        refreshSuggestions()
    }

    /** Bei Anmeldefeldern auf eine SMS mit Code achten. Angezeigt wird sie nur, wo ein Code hingehört. */
    private fun watchForCode(info: EditorInfo) {
        codeField = prefs.smsCodes && SmsCodes.isCodeField(info)
        if (!prefs.smsCodes) { SmsCodes.forget(); return }
        if (codeField || field == FieldKind.PASSWORD || fieldDataKind == PersonalData.Kind.PHONE || fieldDataKind == PersonalData.Kind.EMAIL) {
            (smsCodes ?: SmsCodes(this) { fillKey = null; if (isInputViewShown) refreshSuggestions() }.also { smsCodes = it }).listen()
        }
        // Gerade zugestimmt und zurück in derselben App: ins leere Codefeld gleich eintragen
        val code = SmsCodes.code
        if (codeField && code != null && info.packageName == codeTarget && SystemClock.elapsedRealtime() < codeTargetUntil) {
            val ic = currentInputConnection
            val empty = ic != null && ic.getTextBeforeCursor(1, 0).isNullOrEmpty() && ic.getTextAfterCursor(1, 0).isNullOrEmpty()
            if (empty) enterCode(code)
        }
    }

    private fun enterCode(code: String) {
        lastEditTime = SystemClock.uptimeMillis()
        currentInputConnection?.commitText(code, 1)
        SmsCodes.forget()
        codeTarget = null
        fillKey = null
    }

    private fun askForCode() {
        codeTarget = currentInputEditorInfo?.packageName
        codeTargetUntil = SystemClock.elapsedRealtime() + 90_000
        startActivity(Intent(this, SmsCodeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        super.onFinishInputView(finishingInput)
        if (voice.isActive) voice.cancel()
        settleVoice()
        engine.save()
        learnEmailField()
    }

    override fun onFinishInput() {
        super.onFinishInput()
        composing.setLength(0)
        learnEmailField()
        // Autofill-Knöpfe gehören zum alten Feld
        inlineViews = emptyList()
        inlineToken++
        fillKey = null
        manager = null
    }

    override fun onWindowShown() {
        super.onWindowShown()
        // Zurück aus einer anderen App: nachsehen, ob dort etwas kopiert wurde (meldet sich über onNewClip)
        if (::clip.isInitialized) clip.capture()
    }

    override fun onUpdateSelection(
        oldSelStart: Int, oldSelEnd: Int, newSelStart: Int, newSelEnd: Int,
        candidatesStart: Int, candidatesEnd: Int,
    ) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        selStart = newSelStart
        // Verspätete Meldungen direkt nach eigenen Eingaben ignorieren
        val stale = candidatesStart == -1 && SystemClock.uptimeMillis() - lastEditTime < 300
        // Markierung des Diktats von außen beendet (z. B. Cursor woanders hingetippt)
        voiceFix?.let { f -> if (f.highlighted && candidatesStart == -1 && !stale) { f.highlighted = false; if (f.rowShown) { f.rowShown = false; updateBar() } } }
        if (composing.isNotEmpty() && !stale &&
            (candidatesStart == -1 || newSelStart != candidatesEnd || newSelEnd != candidatesEnd)
        ) {
            // Cursor wurde vom Benutzer versetzt: Wort abschließen
            composing.setLength(0)
            currentInputConnection?.finishComposingText()
            correctionTarget = null
            refreshSuggestions()
        }
        if (composing.isEmpty() && newSelStart != oldSelStart) {
            updateAutoShift()
            if (!voice.isActive && newSelStart != oldSelStart + 1) {
                // Vom Nutzer versetzt (nicht durch eigenes Tippen): Wort am Cursor erneut prüfen
                if (newSelStart == newSelEnd && SystemClock.uptimeMillis() - lastEditTime > 300) {
                    correctionTarget = null
                    checkWordAtCursor()
                }
                refreshSuggestions()
            }
        }
    }

    private fun applyLayout() {
        val layout = KeyLayout.of(prefs.layout)
        val eszett = prefs.eszettKey
        keyboard.rows = when (mode) {
            Mode.LETTERS -> Layouts.letters(prefs.numberRow, field, layout, eszett)
            Mode.SYMBOLS -> Layouts.symbols()
            Mode.SYMBOLS2 -> Layouts.symbols2()
            Mode.NUMPAD -> Layouts.numpad(field == FieldKind.PHONE)
        }
        keyboard.referenceRows =
            if (mode == Mode.NUMPAD) null else Layouts.letters(prefs.numberRow, field, layout, eszett)
        SuggestionEngine.setKeyRows(Layouts.letterRows(layout, eszett))
        if (mode != Mode.LETTERS) keyboard.shift = ShiftState.OFF
        keyboard.gestureEnabled = prefs.gestureTyping && mode == Mode.LETTERS && (suggestionsOn || searchTarget != null)
        keyboard.gestureTrail = prefs.gestureTrail
    }

    private fun enterLabel(info: EditorInfo): String {
        if (info.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0) return "⏎"
        return when (info.imeOptions and EditorInfo.IME_MASK_ACTION) {
            EditorInfo.IME_ACTION_SEARCH -> "🔍"
            EditorInfo.IME_ACTION_SEND -> "➤"
            EditorInfo.IME_ACTION_GO -> "➜"
            EditorInfo.IME_ACTION_NEXT -> "⇥"
            EditorInfo.IME_ACTION_DONE -> "✓"
            else -> "⏎"
        }
    }

    // ================================================================== Tastatur-Ereignisse

    override fun onChar(text: String) {
        if (searchTarget != null) {
            searchInsert(text)
            if (keyboard.shift == ShiftState.ON) keyboard.shift = ShiftState.OFF
            return
        }
        val ic = currentInputConnection ?: return
        keepVoicePartial()
        lastEditTime = SystemClock.uptimeMillis()
        lastAutocorrect = null
        toolbarForced = null
        if (lastWasGesture && composing.isNotEmpty() && text.singleOrNull()?.isLetter() == true) {
            // Nach einem gewischten Wort beginnt ein neues Wort
            commitWord()
            ic.commitText(" ", 1)
        }
        gestureAlts = null
        lastWasGesture = false
        val ch = text.singleOrNull()
        val wordChar = ch != null && (ch.isLetterOrDigit() || ((ch == '\'' || ch == '-') && composing.isNotEmpty()))
        if (wordChar && suggestionsOn) {
            if (composing.isEmpty()) {
                correctionTarget = null
                val ctx = contextBefore()
                composingPrev = ctx.prev
                composingPrev2 = ctx.prev2
                composingSentenceStart = ctx.start
                engine.setRecentWords(ctx.recent)
            }
            composing.append(text)
            ic.setComposingText(composing, 1)
            lastAutoSpace = false
        } else {
            commitWord(autocorrect = ch != null && ch in ".,!?;:)")
            val punct = ch != null && ch in ".,!?;:"
            val before = ic.getTextBeforeCursor(1, 0)
            if (punct && lastAutoSpace && before?.toString() == " ") {
                // „Hallo .“ -> „Hallo. “
                ic.deleteSurroundingText(1, 0)
                ic.commitText("$text ", 1)
                lastAutoSpace = true
            } else {
                ic.commitText(text, 1)
                lastAutoSpace = false
            }
        }
        lastSpaceTime = 0L
        if (keyboard.shift == ShiftState.ON) keyboard.shift = ShiftState.OFF
        if (!wordChar || !suggestionsOn) {
            updateAutoShift()
        }
        refreshSuggestions()
    }

    override fun onAction(type: KeyType) {
        if (searchTarget != null) {
            when (type) {
                KeyType.DELETE -> {
                    if (searchCaret > 0) {
                        val from = Character.offsetByCodePoints(searchQuery, searchCaret, -1)
                        searchQuery.delete(from, searchCaret)
                        searchCaret = from
                    }
                    updateSearchUi(); return
                }
                KeyType.SPACE -> { searchInsert(" "); return }
                KeyType.ENTER -> { runSearch(); return }
                KeyType.EMOJI -> return
                else -> {}
            }
        }
        if (type != KeyType.SHIFT) keepVoicePartial()
        if (type != KeyType.DELETE && type != KeyType.SHIFT) lastAutocorrect = null
        if (type != KeyType.DELETE && type != KeyType.SHIFT) { lastWasGesture = false; gestureAlts = null }
        when (type) {
            KeyType.SHIFT -> {
                val now = SystemClock.uptimeMillis()
                keyboard.shift = when (keyboard.shift) {
                    ShiftState.OFF -> ShiftState.ON
                    ShiftState.ON -> if (now - lastShiftTime < 400) ShiftState.LOCK else ShiftState.OFF
                    ShiftState.LOCK -> ShiftState.OFF
                }
                lastShiftTime = now
            }
            KeyType.DELETE -> handleDelete()
            KeyType.ENTER -> handleEnter()
            KeyType.SPACE -> handleSpace()
            KeyType.SYMBOLS -> { mode = Mode.SYMBOLS; applyLayout() }
            KeyType.SYMBOLS2 -> { mode = Mode.SYMBOLS2; applyLayout() }
            KeyType.LETTERS -> {
                mode = Mode.LETTERS
                applyLayout(); updateAutoShift()
            }
            KeyType.EMOJI -> showPanel(Panel.MEDIA)
            KeyType.CHAR -> {}
        }
    }

    private fun handleSpace() {
        val ic = currentInputConnection ?: return
        lastEditTime = SystemClock.uptimeMillis()
        val now = SystemClock.uptimeMillis()
        if (composing.isEmpty() && suggestionsOn && prefs.doubleSpacePeriod && now - lastSpaceTime < 600) {
            // Doppelte Leertaste -> Punkt
            val before = ic.getTextBeforeCursor(2, 0)?.toString() ?: ""
            if (before.length == 2 && before[1] == ' ' && before[0].isLetterOrDigit()) {
                ic.deleteSurroundingText(1, 0)
                ic.commitText(". ", 1)
                lastSpaceTime = 0L
                lastAutoSpace = true
                updateAutoShift(); refreshSuggestions()
                return
            }
        }
        commitWord(autocorrect = true)
        ic.commitText(" ", 1)
        lastSpaceTime = now
        lastAutoSpace = false
        if (mode == Mode.SYMBOLS || mode == Mode.SYMBOLS2) { mode = Mode.LETTERS; applyLayout() }
        updateAutoShift()
        refreshSuggestions()
    }

    private fun handleEnter() {
        val ic = currentInputConnection ?: return
        commitWord(autocorrect = true)
        lastAutocorrect = null
        val ei = currentInputEditorInfo
        val action = ei.imeOptions and EditorInfo.IME_MASK_ACTION
        val noAction = ei.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0
        if (!noAction && action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED) {
            ic.performEditorAction(action)
        } else {
            sendKeyChar('\n')
        }
        lastAutoSpace = false
        correctionTarget = null
        updateAutoShift()
        refreshSuggestions()
    }

    private fun handleDelete() {
        val ic = currentInputConnection ?: return
        lastEditTime = SystemClock.uptimeMillis()
        correctionTarget = null
        lastAutoSpace = false
        lastSpaceTime = 0L
        val undo = lastAutocorrect
        lastAutocorrect = null
        if (undo != null && composing.isEmpty() && undoAutocorrect(undo)) {
            updateAutoShift(); refreshSuggestions(); return
        }
        if (lastWasGesture && composing.isNotEmpty()) {
            // Gewischtes Wort komplett löschen
            composing.setLength(0)
            ic.commitText("", 1)
            lastWasGesture = false
            gestureAlts = null
            updateAutoShift(); refreshSuggestions(); return
        }
        gestureAlts = null
        if (composing.isNotEmpty()) {
            // Ganzes Zeichen löschen (auch Emoji / zusammengesetzte Zeichen)
            composing.setLength(composing.length - lastGraphemeLength(composing.toString()))
            if (composing.isEmpty()) ic.commitText("", 1) else ic.setComposingText(composing, 1)
        } else {
            val selected = ic.getSelectedText(0)
            if (!selected.isNullOrEmpty()) {
                ic.commitText("", 1)
            } else {
                val before = ic.getTextBeforeCursor(16, 0)?.toString() ?: ""
                if (before.isEmpty()) {
                    sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
                } else {
                    val n = lastGraphemeLength(before)
                    val deleted = before.takeLast(n)
                    ic.deleteSurroundingText(n, 0)
                    if (suggestionsOn && deleted.isBlank()) recomposeWordBeforeCursor()
                }
            }
        }
        updateAutoShift()
        refreshSuggestions()
    }

    /** Nach dem Löschen eines Leerzeichens das Wort davor wieder bearbeitbar machen. */
    private fun recomposeWordBeforeCursor() {
        val ic = currentInputConnection ?: return
        val after = ic.getTextAfterCursor(1, 0)?.toString() ?: ""
        if (after.isNotEmpty() && after[0].isLetterOrDigit()) return
        val before = ic.getTextBeforeCursor(CONTEXT_CHARS, 0)?.toString() ?: return
        val m = Regex("[\\p{L}\\p{N}'-]+$").find(before) ?: return
        val word = m.value
        if (word.length > 30) return
        ic.beginBatchEdit()
        ic.deleteSurroundingText(word.length, 0)
        ic.setComposingText(word, 1)
        ic.endBatchEdit()
        composing.setLength(0)
        composing.append(word)
        val ctx = contextBefore(before.dropLast(word.length))
        composingPrev = ctx.prev
        composingPrev2 = ctx.prev2
        composingSentenceStart = ctx.start
        engine.setRecentWords(ctx.recent)
    }

    override fun onDeleteWord() {
        if (searchTarget != null) {
            // In der Suche nur das Suchwort ändern, nie den Text in der App
            val before = searchQuery.substring(0, searchCaret)
            val from = before.trimEnd().lastIndexOf(' ') + 1
            searchQuery.delete(from, searchCaret)
            searchCaret = from
            updateSearchUi()
            return
        }
        settleVoice()
        val ic = currentInputConnection ?: return
        if (composing.isNotEmpty()) {
            composing.setLength(0)
            ic.commitText("", 1)
        } else {
            val before = ic.getTextBeforeCursor(64, 0)?.toString() ?: ""
            val m = Regex("(\\S+\\s*|\\s+)$").find(before)
            if (m != null) ic.deleteSurroundingText(m.value.length, 0)
        }
        correctionTarget = null
        updateAutoShift()
        refreshSuggestions()
    }

    override fun onCursorMove(steps: Int) {
        if (searchTarget != null) {
            searchCaret = (searchCaret + steps).coerceIn(0, searchQuery.length)
            if (searchCaret in 1 until searchQuery.length && searchQuery[searchCaret].isLowSurrogate()) searchCaret--
            updateSearchUi()
            return
        }
        settleVoice()
        val ic = currentInputConnection ?: return
        if (composing.isNotEmpty()) {
            composing.setLength(0)
            ic.finishComposingText()
        }
        val code = if (steps < 0) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
        repeat(kotlin.math.abs(steps)) { sendDownUpKeyEvents(code) }
    }

    override fun onCursorMoveVertical(steps: Int) {
        if (searchTarget != null) return
        settleVoice()
        val ic = currentInputConnection ?: return
        if (composing.isNotEmpty()) {
            composing.setLength(0)
            ic.finishComposingText()
        }
        val code = if (steps < 0) KeyEvent.KEYCODE_DPAD_UP else KeyEvent.KEYCODE_DPAD_DOWN
        repeat(kotlin.math.abs(steps)) { sendDownUpKeyEvents(code) }
    }

    override fun onEmojiLongPress() = openSettings(null, false)

    // ================================================================== Wörter & Vorschläge

    /**
     * Fertiges Wort übernehmen. Unbekannte Wörter werden rot markiert.
     * Ist die Autokorrektur eingeschaltet, werden eindeutige Tippfehler bei Leertaste/Satzzeichen ersetzt.
     */
    private fun commitWord(autocorrect: Boolean = false) {
        if (composing.isEmpty()) return
        val ic = currentInputConnection ?: return
        val w = composing.toString()
        composing.setLength(0)
        val prev = composingPrev
        val fromGesture = lastWasGesture
        lastWasGesture = false
        gestureAlts = null
        if (autocorrect && prefs.autocorrect && !fromGesture) {
            val fix = engine.autocorrectFor(w, prev, composingPrev2, prefs.autocorrectLevel, prefs.autocorrectContext)
            if (fix != null && fix != w) {
                ic.commitText(fix, 1)
                lastAutocorrect = w to fix
                engine.learn(fix, prev, composingSentenceStart)
                return
            }
        }
        val known = engine.isKnown(w)
        val cap = if (prefs.markTypos && known) engine.capitalHint(composingPrev2, prev, w) else null
        if (prefs.markTypos && w.length > 1 && w.any { it.isLetter() } && !known) {
            val corr = engine.correctionsFor(w, prev)
            ic.commitText(marked(w, corr, grammar = false), 1)
            if (corr.isNotEmpty()) {
                correctionTarget = w
                correctionPrev = prev
            }
        } else if (cap != null && prefs.autocorrect && prefs.autocorrectCaps) {
            // Autokorrektur an: gleich richtig groß schreiben
            ic.commitText(cap, 1)
            lastAutocorrect = w to cap
        } else if (cap != null) {
            // Blau: das Wort gibt es, aber hier gehört es groß
            ic.commitText(marked(w, listOf(cap), grammar = true), 1)
            correctionTarget = w
            correctionPrev = prev
            correctionFix = cap
        } else {
            ic.commitText(w, 1)
        }
        engine.learn(w, prev, composingSentenceStart)
        // „Das unterkringeln funktioniert“: das Wort davor war ein Hauptwort und gehört groß
        val fixed = if (cap == null) engine.nounFromVerb(composingPrev2, prev, w) else null
        if (fixed != null && prev != null) {
            if (prefs.autocorrect && prefs.autocorrectCaps) replaceEarlierWord(prev, fixed)
            else {
                markEarlierWord(prev, fixed)
                correctionTarget = prev; correctionPrev = composingPrev2; correctionFix = fixed
            }
        }
    }

    /**
     * Wort mit Markierung des Systems: rot (unbekannt) oder blau (Grammatik, ab Android 12).
     * Apps, die Markierungen nicht zeigen, ignorieren sie – oben in der Leiste steht der Hinweis trotzdem.
     */
    private fun marked(w: String, suggestions: List<String>, grammar: Boolean): CharSequence {
        if (!marksInText) return w
        val flag = when {
            !grammar -> SuggestionSpan.FLAG_MISSPELLED
            Build.VERSION.SDK_INT >= 31 -> SuggestionSpan.FLAG_GRAMMAR_ERROR
            else -> return w
        }
        val sp = SpannableString(w)
        try {
            sp.setSpan(SuggestionSpan(this, suggestions.take(5).toTypedArray(), flag), 0, w.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        } catch (_: Exception) { }
        return sp
    }

    /** Ein früheres Wort vor dem Cursor blau markieren (z. B. „Das unterkringeln funktioniert“). */
    private fun markEarlierWord(target: String, fix: String) {
        if (!marksInText || Build.VERSION.SDK_INT < 31) return
        val ic = currentInputConnection ?: return
        val before = ic.getTextBeforeCursor(CONTEXT_CHARS, 0)?.toString() ?: return
        val m = Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(target) + "(?![\\p{L}\\p{N}])").findAll(before).lastOrNull() ?: return
        val tail = before.substring(m.range.last + 1)
        ic.beginBatchEdit()
        ic.deleteSurroundingText(before.length - m.range.first, 0)
        ic.commitText(SpannableStringBuilder(marked(target, listOf(fix), grammar = true)).append(tail), 1)
        ic.endBatchEdit()
    }

    /**
     * Cursor wurde hinter ein Wort gesetzt (z. B. zum Nachbessern): das Wort erneut prüfen und
     * rot/blau mit Verbesserungen oben in der Leiste anzeigen.
     */
    private fun checkWordAtCursor() {
        if (!prefs.markTypos || !suggestionsOn || composing.isNotEmpty()) return
        val ic = currentInputConnection ?: return
        val after = ic.getTextAfterCursor(1, 0)?.toString() ?: ""
        if (after.isNotEmpty() && after[0].isLetterOrDigit()) return
        val before = ic.getTextBeforeCursor(CONTEXT_CHARS, 0)?.toString() ?: return
        val m = Regex("([\\p{L}][\\p{L}'’-]*)$").find(before) ?: return
        val w = m.groupValues[1]
        if (w.length < 2) return
        val ctx = TextContext.parse(before.substring(0, m.range.first), complete = before.length < CONTEXT_CHARS)
        correctionFix = null
        if (!engine.isKnown(w)) {
            correctionTarget = w; correctionPrev = ctx.prev
        } else {
            val cap = engine.capitalHint(ctx.prev2, ctx.prev, w) ?: return
            correctionTarget = w; correctionPrev = ctx.prev; correctionFix = cap
        }
    }

    /**
     * Letzter Tippfehler weiter vorne im Text (nicht das Wort direkt am Cursor), oder null.
     * Links, E-Mail-Adressen, Zahlen und bewusst ignorierte Wörter zählen nicht.
     */
    private fun findEarlierTypo(before: String): String? {
        if (before.isEmpty() || before.last().isLetterOrDigit()) return null
        val tokens = Regex("\\S+").findAll(before).map { it.value }.toList()
        for (raw in tokens.asReversed().take(60)) {
            if (raw.contains('@') || raw.contains('/') || raw.contains("www") || raw.any { it.isDigit() }) continue
            val w = raw.trim { !it.isLetter() }
            if (w.length < 3 || w.any { !it.isLetter() && it != '-' && it != '\'' && it != '’' }) continue
            if (w.all { it.isUpperCase() }) continue          // Abkürzungen
            if (w in ignoredTypos || engine.isKnown(w)) continue
            return w
        }
        return null
    }

    /** Ein früheres Wort vor dem Cursor ersetzen; alles danach bleibt stehen. */
    private fun replaceEarlierWord(target: String, replacement: String, window: Int = CONTEXT_CHARS) {
        val ic = currentInputConnection ?: return
        val before = ic.getTextBeforeCursor(window, 0)?.toString() ?: return
        val m = Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(target) + "(?![\\p{L}\\p{N}])").findAll(before).lastOrNull() ?: return
        val tail = before.substring(m.range.last + 1)
        ic.beginBatchEdit()
        ic.deleteSurroundingText(before.length - m.range.first, 0)
        ic.commitText(replacement + tail, 1)
        ic.endBatchEdit()
    }

    /** Die Wörter vor dem Cursor (letztes Wort, das davor, Satzanfang?, Sprache). */
    private fun contextBefore(text: String? = null): TextContext {
        val before = text ?: currentInputConnection?.getTextBeforeCursor(CONTEXT_CHARS, 0)?.toString() ?: ""
        return TextContext.parse(before, complete = before.length < CONTEXT_CHARS)
    }

    private fun refreshSuggestions() {
        if (!::keyboard.isInitialized || voice.isActive) return
        voiceFix?.let { f ->
            // Fertiges Ergebnis wartete, bis das gerade getippte Wort fertig ist
            val ready = f.ready
            if (ready != null && composing.isEmpty()) { applyVoiceFix(f, ready); return }
            // Leiste mit dem Fortschritt stehen lassen, solange nicht weitergetippt wurde
            if (f.rowShown) { updateBar(); return }
        }
        if (fixDoneUntil > SystemClock.uptimeMillis() && composing.isEmpty()) { updateBar(); return }
        fieldEmpty = composing.isEmpty() && (currentInputConnection?.getTextBeforeCursor(1, 0)?.isEmpty() ?: true)
        // Autofill oder „Meine Daten“ passen: eigene Knopfzeile statt Wortvorschlägen
        updatePersonal()
        if (renderFill()) {
            suggestToken++
            updateBar()
            updateTouchAssist()
            return
        }
        updateBar()
        updateTouchAssist()
        val token = ++suggestToken
        val typed = composing.toString()
        val target = correctionTarget
        val targetPrev = correctionPrev
        val fix = correctionFix
        val clipText = recentClip()

        if (searchTarget != null) return
        if (!suggestionsOn || !prefs.showSuggestions) {
            show(listOfNotNull(clipText?.let { pasteSugg(it) }))
            return
        }
        val alts = gestureAlts
        if (alts != null && typed.isNotEmpty()) {
            val others = alts.filter { !it.equals(typed, true) }
            show(listOfNotNull(others.getOrNull(0)?.let { Sugg.Word(it) }, Sugg.Word(typed), others.getOrNull(1)?.let { Sugg.Word(it) }))
            return
        }
        if (typed.isEmpty() && target == null) {
            val fullBefore = currentInputConnection?.getTextBeforeCursor(TYPO_SCAN_CHARS, 0)?.toString() ?: ""
            val before = fullBefore.takeLast(CONTEXT_CHARS)
            val ctx = contextBefore(before)
            engine.setRecentWords(ctx.recent)
            worker.execute {
                val preds = engine.predictNext(ctx.prev, ctx.start, ctx.prev2)
                val emo = emojiAfter(before)
                val earlier = if (prefs.markTypos) findEarlierTypo(fullBefore) else null
                main.post {
                    if (token != suggestToken) return@post
                    val items = mutableListOf<Sugg>()
                    if (clipText != null) items += pasteSugg(clipText)
                    // Tippfehler weiter vorne: links rot unterkringelt (auch in Apps, die im Text nichts markieren)
                    if (earlier != null && clipText == null) items += Sugg.EarlierTypo(earlier)
                    items += preds.map { Sugg.Word(it) }
                    when (emo) {
                        is Sugg.EmojiReplace -> if (items.size >= 2) items.add(1, emo) else items += emo
                        is Sugg.Emoji -> if (items.size >= 3) items[2] = emo else items += emo
                        else -> {}
                    }
                    show(items.take(3), centerFirst = earlier != null && items.size < 3)
                }
            }
            return
        }
        val prev = composingPrev
        val prev2 = composingPrev2
        val atStart = composingSentenceStart
        val beforeNow = if (typed.isEmpty()) currentInputConnection?.getTextBeforeCursor(CONTEXT_CHARS, 0)?.toString() ?: "" else ""
        worker.execute {
            val items = mutableListOf<Sugg>()
            if (typed.isNotEmpty()) {
                val list = engine.suggest(typed, prev, prev2, atStart)
                val known = engine.isKnown(typed)
                val best = list.firstOrNull()
                val rest = list.filter { it != typed }
                if (best == null || best == typed || (known && best.equals(typed, true))) {
                    // Getipptes Wort passt: in die Mitte, Alternativen links und rechts
                    rest.getOrNull(0)?.let { items += Sugg.Word(it) }
                    items += Sugg.Word(typed, if (known) typed else "„$typed“")
                    rest.getOrNull(1)?.let { items += Sugg.Word(it) }
                } else {
                    // Bester Vorschlag in die Mitte, das Getippte bleibt links wählbar
                    items += Sugg.Word(typed, if (known) typed else "„$typed“")
                    items += Sugg.Word(best)
                    rest.firstOrNull { it != best }?.let { items += Sugg.Word(it) }
                }
                if (prefs.emojiSuggestions) {
                    val ws = listOfNotNull(prev2?.takeIf { it != SuggestionEngine.START }, prev, typed)
                    EmojiData.predict(ws, emojiLearned, 1).firstOrNull()?.let { e ->
                        val emo = Sugg.Emoji(e, typed, emojiStandsFor(typed, e))
                        if (items.size >= 3) items[2] = emo else items += emo
                    }
                }
            } else if (target != null && fix != null) {
                // Blauer Hinweis: links so lassen (blau unterkringelt), daneben die richtige Schreibweise
                items += Sugg.Dismiss(target)
                items += Sugg.Correction(target, fix)
                // Passt ein Emoji („gute nacht“ -> 😴), kommt es rechts dazu
                emojiAfter(beforeNow)?.let { items += it }
            } else if (target != null) {
                val corr = engine.correctionsFor(target, targetPrev)
                items += Sugg.AddWord(target)
                items += corr.take(2).map { Sugg.Correction(target, it) }
            }
            main.post { if (token == suggestToken) show(items, centerFirst = typed.isEmpty() && target != null) }
        }
    }

    /**
     * Emoji-Vorschlag nach einem fertigen Wort: „Gute Nacht “ -> 😴, „:) “ -> 🙂.
     * Läuft komplett auf dem Handy.
     */
    private fun emojiAfter(before: String): Sugg? {
        if (!prefs.emojiSuggestions || before.isBlank()) return null
        EmojiData.emoticonAtEnd(before)?.let { (k, v) -> return Sugg.EmojiReplace(k, v) }
        val t = before.trimEnd()
        // Steht schon ein Emoji da, nichts mehr vorschlagen
        val last = t.codePointBefore(t.length)
        if (!Character.isLetterOrDigit(last) && t.last() !in ".!?") return null
        val words = TextContext.parse(t).recent
        if (words.isEmpty()) return null
        val e = EmojiData.predict(words, emojiLearned, 1).firstOrNull() ?: return null
        // Ersetzen nur direkt nach dem Wort (nicht nach einem Satzzeichen)
        val w = words.last()
        return Sugg.Emoji(e, w, Character.isLetterOrDigit(last) && emojiStandsFor(w, e))
    }

    /** „Geige“ -> 🎻: das Wort (gerade getippt oder direkt davor) durch das Emoji ersetzen. */
    private fun replaceWordWithEmoji(word: String, emoji: String): Boolean {
        val ic = currentInputConnection ?: return false
        if (composing.isNotEmpty()) {
            if (!composing.toString().equals(word, ignoreCase = true)) return false
            if (engine.learning) { EmojiData.learn(this, word, emoji); emojiLearned = emojiLearned + (word.lowercase() to emoji) }
            composing.setLength(0)
            ic.commitText("$emoji ", 1)   // ersetzt den unterstrichenen Wortteil
            return true
        }
        val before = ic.getTextBeforeCursor(word.length + 4, 0)?.toString() ?: return false
        val trimmed = before.trimEnd(' ')
        if (!trimmed.endsWith(word)) return false
        val start = trimmed.length - word.length
        if (start > 0 && Character.isLetterOrDigit(trimmed[start - 1])) return false
        if (engine.learning) { EmojiData.learn(this, word, emoji); emojiLearned = emojiLearned + (word.lowercase() to emoji) }
        ic.beginBatchEdit()
        ic.deleteSurroundingText(before.length - start, 0)
        ic.commitText("$emoji ", 1)
        ic.endBatchEdit()
        return true
    }

    /** Steht dieses Emoji für genau dieses Wort (und nicht für eine ganze Wendung)? */
    private fun emojiStandsFor(word: String, e: String): Boolean =
        emojiLearned[word.lowercase()] == e || EmojiData.lookupWord(word) == e

    /** Merkt sich, welches Emoji du nach einem Wort benutzt (nur auf dem Handy, nicht im Inkognito-Modus). */
    private fun learnEmojiAfterWord(e: String) {
        if (!engine.learning) return
        val before = currentInputConnection?.getTextBeforeCursor(40, 0)?.toString() ?: return
        val m = Regex("(\\p{L}{2,})\\s*$").find(before) ?: return
        val w = m.groupValues[1]
        if (EmojiData.lookupWord(w) == e && emojiLearned[w.lowercase()] == null) return
        EmojiData.learn(this, w, e)
        emojiLearned = emojiLearned + (w.lowercase() to e)
    }

    /** Frisch Kopiertes (Text, Passwort verdeckt oder Bild), solange es noch nicht eingefügt wurde. */
    private fun recentClip(): ClipboardStore.Current? = if (::clip.isInitialized) clip.recent() else null

    private fun show(items: List<Sugg>, centerFirst: Boolean = false) {
        shown = arrayOfNulls(3)
        when {
            items.size == 1 -> shown[1] = items[0]
            items.size == 2 -> { shown[0] = items[0]; shown[1] = items[1] }
            else -> for (i in 0 until minOf(3, items.size)) shown[i] = items[i]
        }
        for (i in 0..2) {
            val tv = slots[i] ?: continue
            val s = shown[i]
            tv.text = s?.label ?: ""
            // Unbekanntes Wort: rot unterkringelt (sichtbar auch in Apps, die im Text nichts markieren)
            (tv as? SquiggleTextView)?.let {
                it.squiggle = s is Sugg.AddWord || s is Sugg.Dismiss || s is Sugg.EarlierTypo
                it.squiggleColor = if (s is Sugg.Dismiss) theme.grammar else theme.typo
            }
            // Emojis etwas größer, damit man sie gut erkennt
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, when (s) {
                is Sugg.Emoji, is Sugg.EmojiReplace -> 23f
                is Sugg.EmojiChoice -> if (s.replace) 23f else 17f
                else -> 16f
            })
            tv.setTypeface(null, if (i == 1 && s is Sugg.Word) Typeface.BOLD else Typeface.NORMAL)
            tv.setTextColor(
                when (s) {
                    is Sugg.Correction -> theme.accent
                    is Sugg.AddWord -> theme.barText
                    else -> theme.barText
                },
            )
            if (s is Sugg.Correction && (i == 1 || centerFirst && i == 1)) tv.setTypeface(null, Typeface.BOLD)
        }
    }

    private fun pickSuggestion(i: Int) {
        val s = shown.getOrNull(i) ?: return
        settleVoice()
        val ic = currentInputConnection ?: return
        lastEditTime = SystemClock.uptimeMillis()
        when (s) {
            is Sugg.Word -> {
                if (composing.isNotEmpty()) {
                    val typed = composing.toString()
                    composing.setLength(0)
                    ic.commitText(s.word, 1)
                    engine.learn(s.word, composingPrev, composingSentenceStart)
                    if (s.word == typed && !engine.isKnown(typed)) engine.addWord(typed)
                } else {
                    // Vorhersage: Wort einfügen
                    val before = ic.getTextBeforeCursor(1, 0)?.toString() ?: ""
                    val prefix = if (before.isNotEmpty() && !before.last().isWhitespace()) " " else ""
                    ic.commitText(prefix + s.word, 1)
                    val (prev, start) = contextBefore()
                    engine.learn(s.word, prev, start)
                }
                ic.commitText(" ", 1)
                lastAutoSpace = true
                correctionTarget = null
            }
            is Sugg.Correction -> {
                if (correctionEarlier) {
                    replaceEarlierWord(s.target, s.replacement, TYPO_SCAN_CHARS)
                    engine.learn(s.replacement, null, false)
                    correctionTarget = null
                } else if (correctionFix != null) {
                    replaceEarlierWord(s.target, s.replacement)
                    correctionTarget = null
                } else {
                    applyCorrection(s.target, s.replacement)
                    engine.forget(s.target)
                }
            }
            is Sugg.EarlierTypo -> {
                // Verbesserungen für das frühere Wort zeigen
                correctionTarget = s.word
                correctionPrev = null
                correctionEarlier = true
            }
            is Sugg.Dismiss -> {
                correctionTarget = null
            }
            is Sugg.AddWord -> {
                engine.addWord(s.word)
                correctionTarget = null
                removeTypoMark(s.word)
                Toast.makeText(this, "„${s.word}“ ins Wörterbuch aufgenommen", Toast.LENGTH_SHORT).show()
            }
            is Sugg.Emoji -> {
                if (s.replace && prefs.emojiReplacesWord && s.word != null && replaceWordWithEmoji(s.word, s.emoji)) {
                    addRecentEmoji(s.emoji)
                    lastAutoSpace = true
                    correctionTarget = null
                    if (keyboard.shift == ShiftState.ON) keyboard.shift = ShiftState.OFF
                    updateAutoShift()
                    refreshSuggestions()
                    return
                }
                commitWord()
                learnEmojiAfterWord(s.emoji)
                val before = ic.getTextBeforeCursor(1, 0)?.toString() ?: ""
                val prefix = if (before.isNotEmpty() && !before.last().isWhitespace()) " " else ""
                ic.commitText(prefix + s.emoji + " ", 1)
                addRecentEmoji(s.emoji)
                lastAutoSpace = true
                correctionTarget = null
            }
            is Sugg.EmojiChoice -> {
                if (!(s.replace && replaceWordWithEmoji(s.word, s.emoji))) {
                    commitWord()
                    learnEmojiAfterWord(s.emoji)
                    val before = ic.getTextBeforeCursor(1, 0)?.toString() ?: ""
                    val prefix = if (before.isNotEmpty() && !before.last().isWhitespace()) " " else ""
                    ic.commitText(prefix + s.emoji + " ", 1)
                }
                addRecentEmoji(s.emoji)
                lastAutoSpace = true
                correctionTarget = null
            }
            is Sugg.EmojiMore -> {
                startSearch(MediaPanel.Tab.EMOJI)
                searchQuery.append(s.word.lowercase())
                updateSearchUi()
                return
            }
            is Sugg.EmojiReplace -> {
                val before = ic.getTextBeforeCursor(s.emoticon.length + 4, 0)?.toString() ?: ""
                val trailing = before.length - before.trimEnd(' ').length
                ic.beginBatchEdit()
                ic.deleteSurroundingText(s.emoticon.length + trailing, 0)
                ic.commitText(s.emoji + " ", 1)
                ic.endBatchEdit()
                addRecentEmoji(s.emoji)
                lastAutoSpace = true
            }
            is Sugg.Paste -> pasteClip(s.clip)
        }
        if (keyboard.shift == ShiftState.ON) keyboard.shift = ShiftState.OFF
        updateAutoShift()
        refreshSuggestions()
    }

    /** Ersetzt das zuletzt markierte Wort – Satzzeichen/Leerzeichen danach bleiben erhalten. */
    private fun applyCorrection(target: String, replacement: String) {
        val ic = currentInputConnection ?: return
        val before = ic.getTextBeforeCursor(target.length + 8, 0)?.toString() ?: return
        val idx = before.lastIndexOf(target)
        if (idx < 0) { correctionTarget = null; return }
        val tail = before.substring(idx + target.length)
        if (tail.any { it.isLetterOrDigit() }) { correctionTarget = null; return }
        // Leerzeichen nur anhängen, wenn danach nicht schon Leerzeichen oder Satzzeichen kommen
        val next = ic.getTextAfterCursor(1, 0)?.toString() ?: ""
        val space = if (tail.isEmpty() && (next.isEmpty() || next[0].isLetterOrDigit())) " " else ""
        ic.beginBatchEdit()
        ic.deleteSurroundingText(before.length - idx, 0)
        ic.commitText(replacement + tail + space, 1)
        ic.endBatchEdit()
        engine.learn(replacement, correctionPrev, false)
        correctionTarget = null
        lastAutoSpace = tail.isEmpty() || tail == " "
    }

    /** Rote Markierung entfernen, nachdem ein Wort ins Wörterbuch aufgenommen wurde. */
    private fun removeTypoMark(word: String) {
        val ic = currentInputConnection ?: return
        val before = ic.getTextBeforeCursor(word.length + 8, 0)?.toString() ?: return
        val idx = before.lastIndexOf(word)
        if (idx < 0) return
        val tail = before.substring(idx + word.length)
        if (tail.any { it.isLetterOrDigit() }) return
        ic.beginBatchEdit()
        ic.deleteSurroundingText(before.length - idx, 0)
        ic.commitText(word + tail, 1)
        ic.endBatchEdit()
    }

    private fun updateAutoShift() {
        if (!::keyboard.isInitialized || mode != Mode.LETTERS || keyboard.shift == ShiftState.LOCK) return
        if (composing.isNotEmpty()) return
        if (!prefs.autoCaps) { keyboard.shift = ShiftState.OFF; return }
        val ei = currentInputEditorInfo ?: return
        val ic = currentInputConnection ?: return
        val caps = if (field == FieldKind.TEXT && suggestionsOn) ic.getCursorCapsMode(ei.inputType) else 0
        keyboard.shift = if (caps != 0) ShiftState.ON else ShiftState.OFF
    }

    private fun lastGraphemeLength(s: String): Int {
        if (s.isEmpty()) return 0
        val it = BreakIterator.getCharacterInstance()
        it.setText(s)
        val end = it.last()
        val start = it.previous()
        return if (start == BreakIterator.DONE) 1 else (end - start).coerceAtLeast(1)
    }

    // ================================================================== Diktieren

    private fun onMicTap() {
        if (voice.isActive) { voice.stop(); return }
        // Läuft noch eine Verbesserung, rechnet sie während der neuen Aufnahme weiter
        settleVoice()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, "Bitte Mikrofon erlauben", Toast.LENGTH_LONG).show()
            openSettings(SettingsActivity.PAGE_VOICE, true)
            return
        }
        if (voice.nurOffline && !voice.offline.ready()) {
            Toast.makeText(this, "In Passwortfeldern nur Offline-Diktat. Dafür in den Einstellungen ein Offline-Modell laden.", Toast.LENGTH_LONG).show()
            return
        }
        commitWord()
        voice.vocabulary = engine.topUserWords(60)
        voice.start()
    }

    override fun onListening(engineName: String) {
        voiceUi = true
        updateBar()
        voiceStatus.text = when {
            engineName != "Whisper" -> "Ich höre zu …"
            voice.engine() == VoiceInput.Engine.OFFLINE -> "Ich höre zu (offline) … ■ oder kurz still sein"
            else -> "Ich höre zu … ■ oder kurz still sein"
        }
        levelView.level = 0f
        updateBoost()
    }

    /** ⚡ in der Diktat-Leiste: vom ersten Moment an sichtbar, gefüllt = dieses Diktat geht online. */
    private fun updateBoost() {
        val on = voice.boost
        voiceBoost.visibility = if (on || voice.canBoost()) View.VISIBLE else View.GONE
        voiceBoost.text = if (on) "⚡ An" else "⚡ Online"
        voiceBoost.setTextColor(if (on) theme.background else theme.accent)
        voiceBoost.background = GradientDrawable().apply {
            setColor(if (on) theme.accent else theme.key)
            cornerRadius = dp(17f).toFloat()
        }
        voiceBoost.contentDescription = if (on) "Online beschleunigen ist an" else "Dieses Diktat online beschleunigen (Groq)"
    }

    private fun onBoostTap() {
        if (voice.isActive) {
            // Beim Sprechen: nur vormerken, gesendet wird erst nach der Aufnahme
            voice.boost = !voice.boost
            voiceStatus.text = if (voice.boost) "Ich höre zu … geht danach an Groq" else "Ich höre zu (offline) … ■ oder kurz still sein"
        } else if (voice.boostNow()) {
            voice.boost = true
            processStart = SystemClock.uptimeMillis()
            processEst = 2500L
            voiceStatus.text = "⚡ Wird online erkannt …"
        }
        updateBoost()
    }

    override fun onBoostFailed(message: String) {
        voice.boost = false
        voiceStatus.text = "$message – Handy erkennt weiter …"
        updateBoost()
    }

    override fun onLevel(level: Float) { levelView.level = level }

    // Diktierter Text erscheint schon beim Sprechen im Textfeld (als vorläufiger Text).
    private var voiceLive = false
    private lateinit var voiceBoost: TextView
    private var voicePrefix = ""
    private var voiceSentenceStart = false

    private fun beginVoiceSegment() {
        val ic = currentInputConnection ?: return
        val before = ic.getTextBeforeCursor(1, 0)?.toString() ?: ""
        voicePrefix = if (before.isNotEmpty() && !before.last().isWhitespace()) " " else ""
        voiceSentenceStart = contextBefore().start
        voiceLive = true
    }

    private fun shapeVoice(text: String): String =
        VoiceText.fitToContext(VoiceText.spokenPunctuation(text), voiceSentenceStart) { engine.dictionaryForm(it) }

    /** Vorläufigen Diktat-Text stehen lassen (z. B. wenn der Nutzer dazwischen tippt). */
    private fun keepVoicePartial() {
        settleVoice()
        if (!voiceLive) return
        voiceLive = false
        currentInputConnection?.finishComposingText()
    }

    override fun onPartial(text: String) {
        voiceStatus.text = text
        val ic = currentInputConnection ?: return
        if (text.isBlank()) return
        if (!voiceLive) beginVoiceSegment()
        ic.setComposingText(voicePrefix + shapeVoice(text), 1)
    }

    /** Zuletzt eingefügter Diktat-Text – wird ersetzt, wenn das genaue Ergebnis kommt. */
    private var lastVoiceInsert: String? = null
    private var lastVoicePrefix = ""
    private var lastVoiceStart = false
    /** Absolute Position, an der der zuletzt diktierte Text beginnt (-1 = unbekannt). */
    private var lastVoicePos = -1

    private fun commitVoice(text: String) {
        val ic = currentInputConnection ?: return
        if (text.isBlank()) { keepVoicePartial(); return }
        if (!voiceLive) beginVoiceSegment()
        val t = shapeVoice(text)
        val inserted = voicePrefix + t + if (t.endsWith("\n")) "" else " "
        lastVoicePos = cursorPos()
        ic.commitText(inserted, 1)
        lastVoiceInsert = inserted
        lastVoicePrefix = voicePrefix
        lastVoiceStart = voiceSentenceStart
        voiceLive = false
        lastAutoSpace = true
        // Diktierte Wörter für Vorhersagen lernen
        var prev: String? = null
        for (w in Regex("[\\p{L}'-]+").findAll(t).map { it.value }) {
            engine.learn(w, prev, prev == null); prev = w
        }
    }

    override fun onSegment(text: String) {
        commitVoice(text)
        voiceStatus.text = "Ich höre weiter zu … tippe ■ zum Beenden"
    }

    override fun onProcessing(estimateMs: Long) {
        levelView.level = 0f
        processStart = SystemClock.uptimeMillis()
        processEst = estimateMs
        voiceStatus.text = if (voice.boost) "⚡ Wird online erkannt …" else "Wird erkannt …"
        updateBoost()
        startVoiceTicker()
    }

    override fun onResult(text: String) {
        processStart = 0L
        commitVoice(text)
        endVoiceUi()
        updateAutoShift()
        refreshSuggestions()
        updateVoiceProgress()
    }

    // ------------------------------------------------- Diktat verbessern („erst schnell, dann genau“)

    /**
     * Ein Diktat, das gerade genauer erkannt wird.
     * @param pos absolute Position im Textfeld, [region] der eingefügte Text ohne das Leerzeichen danach ([tail])
     */
    private class VoiceFix(
        val job: VoiceInput.Refine, val pos: Int, val region: String, val tail: String,
        val prefix: String, val sentenceStart: Boolean,
    ) {
        /** Im Textfeld farbig markiert (als vorläufiger Text): Das wird gleich ersetzt. */
        var highlighted = false
        /** Leiste mit dem Fortschritt sichtbar – bis weitergetippt wird. */
        var rowShown = true
        /** Knopf „⚡ Online“ anbieten (eingeschaltet, Schlüssel und Internet da). */
        var canAccel = false
        /** Fertiges Ergebnis, das wartet, bis das gerade getippte Wort fertig ist. */
        var ready: String? = null
        var note: String? = null
        var noteUntil = 0L
    }

    private var voiceFix: VoiceFix? = null
    /** Letzte Verbesserung rückgängig machen: Position, verbesserter Text, schneller Text. */
    private var voiceUndo: Triple<Int, String, String>? = null
    /** Bis wann das Ergebnis („✓ Diktat verbessert · Rückgängig“) in der Leiste steht. */
    private var fixDoneUntil = 0L
    /** Erkennung nach der Aufnahme: Beginn und geschätzte Dauer (für den Ladebalken). */
    private var processStart = 0L
    private var processEst = 0L

    override fun onRefining(job: VoiceInput.Refine) {
        val old = lastVoiceInsert ?: return
        val ic = currentInputConnection
        val tail = if (old.endsWith(" ")) " " else ""
        val f = VoiceFix(job, lastVoicePos, old.dropLast(tail.length), tail, lastVoicePrefix, lastVoiceStart)
        voiceFix = f
        fixDoneUntil = 0L
        voiceUndo = null
        f.canAccel = voice.canAccelerate(job)
        // Den schnellen Text markieren, solange der Cursor direkt dahinter steht – so sieht man, was gleich ersetzt wird
        if (ic != null && composing.isEmpty() && ic.getTextBeforeCursor(old.length, 0)?.toString() == old) {
            lastEditTime = SystemClock.uptimeMillis()
            ic.beginBatchEdit()
            ic.deleteSurroundingText(old.length, 0)
            ic.setComposingText(marked(f.region, f.prefix.length, f.tail), 1)
            ic.endBatchEdit()
            f.highlighted = true
        }
        suggestToken++   // noch ausstehende Vorschläge nicht mehr anzeigen
        updateBar()
        startVoiceTicker()
    }

    /** Diktat farbig hinterlegt. Die Markierung gehört zum vorläufigen Text und verschwindet beim Abschließen von selbst. */
    private fun marked(region: String, from: Int, tail: String): CharSequence {
        val sp = SpannableString(region + tail)
        val color = (theme.accent and 0x00FFFFFF) or 0x55000000
        if (region.length > from) {
            sp.setSpan(BackgroundColorSpan(color), from, region.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE or Spanned.SPAN_COMPOSING)
        }
        return sp
    }

    /**
     * Vor jeder eigenen Eingabe: Markierung des Diktats beenden (der Text bleibt stehen) und die Leiste
     * wieder für Vorschläge freigeben. Die Verbesserung läuft weiter und wird danach trotzdem eingesetzt.
     */
    private fun settleVoice() {
        val f = voiceFix
        if (f == null) {
            if (fixDoneUntil != 0L) { fixDoneUntil = 0L; updateBar() }
            return
        }
        if (f.highlighted) {
            f.highlighted = false
            lastEditTime = SystemClock.uptimeMillis()
            currentInputConnection?.finishComposingText()
        }
        if (f.rowShown) { f.rowShown = false; updateBar(); updateVoiceProgress() }
    }

    override fun onRefined(job: VoiceInput.Refine, text: String?) {
        val f = voiceFix
        if (f == null || f.job !== job) return          // gehört zu einem älteren Diktat
        if (text == null) {
            if (job.skipped) {
                // Neues Diktat war schneller fertig aufgenommen: der vorige schnelle Text bleibt
                endVoiceFix(null)
                toast("Vorige Verbesserung übersprungen, damit das neue Diktat sofort kommt")
            } else endVoiceFix(if (f.rowShown) "Schon so richtig erkannt ✓" else null)
            return
        }
        voiceSentenceStart = f.sentenceStart
        val better = f.prefix + shapeVoice(text).trimEnd(' ')
        if (better == f.region) { endVoiceFix(if (f.rowShown) "Schon so richtig erkannt ✓" else null); return }
        // Mitten in einem angefangenen Wort nichts verschieben: nach dem Wort einsetzen
        if (composing.isNotEmpty()) { f.ready = better; updateVoiceProgress(); return }
        applyVoiceFix(f, better)
    }

    private fun applyVoiceFix(f: VoiceFix, better: String) {
        val ic = currentInputConnection
        lastEditTime = SystemClock.uptimeMillis()
        val row = f.rowShown
        val ok = when {
            ic == null -> false
            f.highlighted -> {
                ic.beginBatchEdit()
                ic.setComposingText(better + f.tail, 1)
                ic.finishComposingText()
                ic.endBatchEdit()
                f.highlighted = false
                true
            }
            else -> replaceAt(f.pos, f.region, better)
        }
        if (ok) {
            voiceUndo = if (f.pos >= 0) Triple(f.pos, better, f.region) else null
            if (lastVoiceInsert == f.region + f.tail) lastVoiceInsert = better + f.tail
            progressLine.flash()
        } else if (!row) {
            toast("Diktat nicht verbessert – der Text wurde inzwischen geändert")
        }
        endVoiceFix(
            when {
                !ok && row -> "Nicht ersetzt: Der Text wurde inzwischen geändert"
                ok && row -> "✓ Diktat verbessert"
                else -> null
            },
            undo = ok && row && voiceUndo != null,
        )
        updateAutoShift()
        refreshSuggestions()
    }

    /** Verbesserung beenden. [msg] steht danach kurz in der Leiste (nur wenn sie gerade zu sehen war). */
    private fun endVoiceFix(msg: String?, undo: Boolean = false) {
        val f = voiceFix
        voiceFix = null
        if (f != null && f.highlighted) {
            lastEditTime = SystemClock.uptimeMillis()
            currentInputConnection?.finishComposingText()
        }
        if (!::refineRow.isInitialized) return
        if (msg != null) {
            refineText.text = twoLines(msg, if (undo) "Gefällt dir der schnelle Text besser? Rückgängig tippen" else "")
            refineBg.p = if (msg.startsWith("✓")) 1f else 0f
            refineOnline.text = "↶ Rückgängig"
            refineOnline.visibility = if (undo) View.VISIBLE else View.GONE
            refineCancel.visibility = View.VISIBLE
            val until = SystemClock.uptimeMillis() + 6000
            fixDoneUntil = until
            main.postDelayed({
                if (fixDoneUntil == until) { fixDoneUntil = 0L; updateBar(); refreshSuggestions() }
            }, 6100)
        } else {
            fixDoneUntil = 0L
        }
        updateVoiceProgress()
        updateBar()
    }

    private fun undoVoiceFix() {
        val (pos, better, old) = voiceUndo ?: return
        voiceUndo = null
        lastEditTime = SystemClock.uptimeMillis()
        if (composing.isNotEmpty() || !replaceAt(pos, better, old)) toast("Geht nicht mehr – der Text wurde geändert")
        fixDoneUntil = 0L
        updateBar()
        refreshSuggestions()
    }

    override fun onAccelerateFailed(job: VoiceInput.Refine, message: String) {
        val f = voiceFix ?: return
        if (f.job !== job) return
        f.canAccel = false
        f.note = "Online ging nicht ($message) – rechnet auf dem Handy weiter"
        f.noteUntil = SystemClock.uptimeMillis() + 4000
        updateVoiceProgress()
    }

    /** Absolute Cursorposition im Textfeld (-1 = unbekannt). */
    private fun cursorPos(): Int {
        val et = try { currentInputConnection?.getExtractedText(ExtractedTextRequest(), 0) } catch (_: Exception) { null }
        if (et != null && et.selectionStart >= 0) return et.startOffset + et.selectionStart
        return selStart
    }

    /**
     * Text an fester Stelle ersetzen, auch wenn der Cursor inzwischen woanders steht (z. B. weitergetippt).
     * Nur wenn dort noch genau [expect] steht. Der Cursor bleibt an seiner Stelle im Text.
     */
    private fun replaceAt(pos: Int, expect: String, with: String): Boolean {
        val ic = currentInputConnection ?: return false
        if (pos < 0 || composing.isNotEmpty()) return false
        val et = try { ic.getExtractedText(ExtractedTextRequest(), 0) } catch (_: Exception) { null } ?: return false
        val txt = et.text?.toString() ?: return false
        val i = pos - et.startOffset
        if (i < 0 || i + expect.length > txt.length || txt.substring(i, i + expect.length) != expect) return false
        val s = et.startOffset + et.selectionStart
        val e = et.startOffset + et.selectionEnd
        val end = pos + expect.length
        val d = with.length - expect.length
        fun adj(x: Int) = when { x >= end -> x + d; x > pos -> pos + with.length; else -> x }
        lastEditTime = SystemClock.uptimeMillis()
        ic.beginBatchEdit()
        ic.setComposingRegion(pos, end)
        ic.setComposingText(with, 1)
        ic.finishComposingText()
        ic.setSelection(adj(s), adj(e))
        ic.endBatchEdit()
        return true
    }

    private val voiceTicker = object : Runnable {
        override fun run() {
            updateVoiceProgress()
            if (voiceFix != null || processStart != 0L) main.postDelayed(this, 150)
        }
    }

    private fun startVoiceTicker() {
        main.removeCallbacks(voiceTicker)
        main.post(voiceTicker)
    }

    /** Geschätzter Fortschritt 0..1: bis zur geschätzten Zeit gleichmäßig bis 90 %, danach langsam weiter bis knapp unter 100 %. */
    private fun estimatedProgress(start: Long, est: Long, now: Long): Float {
        val x = (now - start).toFloat() / est.coerceAtLeast(300L)
        return if (x < 1f) 0.9f * x else 0.9f + 0.08f * (1f - kotlin.math.exp(-(x - 1f) * 1.5f))
    }

    private fun remaining(start: Long, est: Long, now: Long): String {
        val left = start + est - now
        return when {
            left > 900 -> "noch ${(left + 999) / 1000} s"
            left > -2500 -> "gleich fertig"
            else -> "dauert länger"
        }
    }

    private fun twoLines(head: String, sub: String): CharSequence {
        if (sub.isEmpty()) return head
        val b = SpannableStringBuilder(head).append("\n")
        val from = b.length
        b.append(sub)
        b.setSpan(RelativeSizeSpan(0.82f), from, b.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        b.setSpan(ForegroundColorSpan(theme.hint), from, b.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return b
    }

    /** Ladebalken und Text beim Erkennen und Verbessern auffrischen. */
    private fun updateVoiceProgress() {
        if (!::progressLine.isInitialized) return
        val now = SystemClock.uptimeMillis()
        val f = voiceFix
        when {
            f != null -> {
                val job = f.job
                val p = if (job.online) estimatedProgress(job.onlineStartedAt, 2500L, now)
                else maxOf(estimatedProgress(job.startedAt, job.estimateMs, now), voice.nativeProgress() / 100f * 0.95f)
                refineBg.p = p
                progressLine.indeterminate = false
                progressLine.p = p
                progressLine.visibility = if (f.rowShown) View.GONE else View.VISIBLE
                val pct = (p * 100).toInt()
                val head = when {
                    f.ready != null -> "✨ Fertig – wird nach dem Wort eingesetzt"
                    job.online -> "⚡ Wird online verbessert … $pct %"
                    else -> "✨ Wird genauer · $pct % · ${remaining(job.startedAt, job.estimateMs, now)}"
                }
                val sub = f.note?.takeIf { now < f.noteUntil }
                    ?: if (f.highlighted) "Weitertippen geht · Markiertes wird ersetzt"
                    else "Weitertippen geht · Diktat wird ersetzt"
                refineText.text = twoLines(head, sub)
                refineOnline.text = "⚡ Online"
                refineOnline.visibility = if (f.canAccel && !job.online) View.VISIBLE else View.GONE
                refineCancel.visibility = View.VISIBLE
            }
            processStart != 0L -> {
                val p = if (processEst > 0) estimatedProgress(processStart, processEst, now) else 0f
                progressLine.indeterminate = processEst <= 0
                progressLine.p = p
                progressLine.visibility = View.VISIBLE
                if (voiceUi) {
                    voiceStatus.text = if (processEst > 0) "Wird erkannt … ${(p * 100).toInt()} % · ${remaining(processStart, processEst, now)}"
                    else "Wird erkannt …"
                }
            }
            else -> if (!progressLine.flashing()) progressLine.visibility = View.GONE
        }
    }

    override fun onError(message: String) {
        processStart = 0L
        updateVoiceProgress()
        keepVoicePartial()
        endVoiceUi()
        toolbarForced = false
        updateBar()
        show(emptyList())
        slots[1]?.apply {
            text = message
            setTextColor(theme.hint)
            setTypeface(null, Typeface.NORMAL)
        }
    }

    override fun onIdle() {
        processStart = 0L
        updateVoiceProgress()
        keepVoicePartial()
        endVoiceUi()
        updateAutoShift()
        refreshSuggestions()
    }

    private fun endVoiceUi() {
        voiceUi = false
        updateBar()
    }

    private fun openSettings(page: String?, askMic: Boolean) {
        startActivity(Intent(this, SettingsActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (page != null) putExtra(SettingsActivity.EXTRA_PAGE, page)
            if (askMic) putExtra(SettingsActivity.EXTRA_ASK_MIC, true)
        })
    }

    // ================================================================== UI-Aufbau

    private fun barButton(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        gravity = Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
        setTextColor(theme.barText)
        background = rippleBg()
        setOnClickListener { onClick() }
    }

    private fun iconButton(res: Int, onClick: () -> Unit) = ImageView(this).apply {
        setImageResource(res)
        setColorFilter(theme.text)
        scaleType = ImageView.ScaleType.CENTER
        background = rippleBg()
        setOnClickListener { onClick() }
    }

    /** Mikrofon im Kreis (wie bei Gboard). */
    private fun micView(): View = FrameLayout(this).apply {
        val circle = ImageView(this@KeyboardService).apply {
            setImageResource(R.drawable.ic_mic)
            setColorFilter(theme.text)
            scaleType = ImageView.ScaleType.CENTER
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(theme.key) }
        }
        addView(circle, FrameLayout.LayoutParams(dp(36f), dp(36f), Gravity.CENTER))
        setOnClickListener { onMicTap() }
    }

    /** Welche Zeile der Leiste ist sichtbar: Werkzeuge, Vorschläge, Diktat, Suche oder Größe. */
    private fun updateBar() {
        if (!::suggRow.isInitialized) return
        val fill = fillChips.childCount > 0
        val tools = toolbarForced ?: (!fill && composing.isEmpty() && correctionTarget == null && recentClip() == null &&
            (fieldEmpty || !suggestionsOn || !prefs.showSuggestions))
        val row = when {
            resizing -> resizeRow
            searchTarget != null -> searchRow
            voiceUi -> voiceRow
            voiceFix?.rowShown == true || fixDoneUntil > SystemClock.uptimeMillis() -> refineRow
            toolbarForced == true -> toolRow
            fill -> fillRow
            tools -> toolRow
            else -> suggRow
        }
        for (r in listOf(toolRow, suggRow, voiceRow, searchRow, resizeRow, refineRow, fillRow)) {
            r.visibility = if (r === row) View.VISIBLE else View.GONE
        }
    }

    private fun rippleBg() = android.graphics.drawable.RippleDrawable(
        android.content.res.ColorStateList.valueOf(theme.keyPressed), null,
        GradientDrawable().apply { setColor(0xFFFFFFFF.toInt()); cornerRadius = dp(8f).toFloat() },
    )

    private fun buildBar(): View {
        val frame = FrameLayout(this)
        suggRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        suggRow.addView(iconButton(R.drawable.ic_logo) { toolbarForced = true; updateBar() },
            LinearLayout.LayoutParams(dp(46f), ViewGroup.LayoutParams.MATCH_PARENT))
        for (i in 0..2) {
            val tv = SquiggleTextView(this, theme.typo).apply {
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                setTextColor(theme.barText)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(dp(4f), 0, dp(4f), 0)
                background = rippleBg()
                setOnClickListener { pickSuggestion(i) }
                setOnLongClickListener {
                    val s = shown[i]
                    if (s is Sugg.EarlierTypo) {
                        // Langer Druck: so lassen und in diesem Feld nicht mehr anzeigen
                        ignoredTypos += s.word
                        haptics.play(Haptics.Kind.CONFIRM)
                        refreshSuggestions()
                        return@setOnLongClickListener true
                    }
                    if (s is Sugg.Emoji && s.replace && s.word != null) {
                        // Langer Druck: selbst wählen – „Geige 🎻“, „🎻“ oder mehr Emojis
                        haptics.play(Haptics.Kind.POPUP)
                        val w = s.word
                        val shownWord = if (composing.isNotEmpty()) composing.toString() else w
                        show(listOf(
                            Sugg.EmojiChoice(s.emoji, w, false, "$shownWord ${s.emoji}"),
                            Sugg.EmojiChoice(s.emoji, w, true, s.emoji),
                            Sugg.EmojiMore(w),
                        ))
                        return@setOnLongClickListener true
                    }
                    if (s is Sugg.Emoji || s is Sugg.EmojiReplace) {
                        // Mehr passende Emojis: Suche mit dem Wort öffnen
                        val w = (s as? Sugg.Emoji)?.word ?: ""
                        haptics.play(Haptics.Kind.POPUP)
                        startSearch(MediaPanel.Tab.EMOJI)
                        searchQuery.append(w.lowercase())
                        updateSearchUi()
                        return@setOnLongClickListener true
                    }
                    if (s is Sugg.Word && composing.isNotEmpty() && s.word == composing.toString()) {
                        engine.addWord(s.word)
                        Toast.makeText(this@KeyboardService, "„${s.word}“ ins Wörterbuch aufgenommen", Toast.LENGTH_SHORT).show()
                        refreshSuggestions(); true
                    } else false
                }
            }
            slots[i] = tv
            suggRow.addView(tv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        }
        suggRow.addView(micView(), LinearLayout.LayoutParams(dp(50f), ViewGroup.LayoutParams.MATCH_PARENT))

        // Werkzeugleiste (bei leerem Feld oder über das K-Zeichen oben links)
        toolRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
        }
        // Lang drücken zeigt, was ein Symbol macht
        fun tool(v: View, tip: String) {
            v.tooltipText = tip
            v.contentDescription = tip
            toolRow.addView(v, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        }
        tool(iconButton(R.drawable.ic_logo) { toolbarForced = false; updateBar(); refreshSuggestions() }, "Wortvorschläge")
        tool(iconButton(R.drawable.ic_clipboard) { togglePanel(Panel.CLIPBOARD) }, "Zwischenablage")
        tool(barButton("GIF") { openMedia(MediaPanel.Tab.GIF) }.apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f); setTypeface(null, Typeface.BOLD)
        }, "GIFs")
        tool(iconButton(R.drawable.ic_sticker) { openMedia(MediaPanel.Tab.STICKER) }, "Sticker")
        tool(iconButton(R.drawable.ic_edit) { togglePanel(Panel.EDIT) }, "Text bearbeiten")
        tool(iconButton(R.drawable.ic_onehand) { toggleOneHanded() }, "Einhandmodus")
        tool(iconButton(R.drawable.ic_resize) { startResize() }, "Größe ändern")
        tool(iconButton(R.drawable.ic_settings) { openSettings(null, false) }, "Einstellungen")
        tool(micView().apply { tooltipText = "Diktieren"; contentDescription = "Diktieren" }, "Diktieren")

        // Zeile beim Ändern der Größe
        resizeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
        }
        resizeRow.addView(barButton("Zurücksetzen") {
            setKeyboardSize(100); setBottomPad(0)
        }.apply { setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f) }, LinearLayout.LayoutParams(dp(120f), ViewGroup.LayoutParams.MATCH_PARENT))
        resizeLabel = TextView(this).apply {
            gravity = Gravity.CENTER
            setTextColor(theme.hint)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        }
        resizeRow.addView(resizeLabel, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        resizeRow.addView(barButton("Fertig") { endResize() }.apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f); setTextColor(theme.accent); setTypeface(null, Typeface.BOLD)
        }, LinearLayout.LayoutParams(dp(90f), ViewGroup.LayoutParams.MATCH_PARENT))

        voiceRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
        }
        voiceRow.addView(barButton("✕") {
            if (voiceLive) { voiceLive = false; currentInputConnection?.commitText("", 1) }
            voice.cancel()
        }, LinearLayout.LayoutParams(dp(48f), ViewGroup.LayoutParams.MATCH_PARENT))
        levelView = LevelView(this, theme.recording)
        voiceRow.addView(levelView, LinearLayout.LayoutParams(dp(36f), dp(28f)))
        voiceStatus = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTextColor(theme.barText)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.START
            setPadding(dp(8f), 0, dp(8f), 0)
        }
        voiceRow.addView(voiceStatus, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        voiceBoost = barButton("⚡ Online") { onBoostTap() }.apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(12f), 0, dp(12f), 0)
            visibility = View.GONE
        }
        voiceRow.addView(voiceBoost, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34f)).apply { gravity = Gravity.CENTER_VERTICAL })
        voiceRow.addView(barButton("■") { voice.stop() }.apply { setTextColor(theme.recording) },
            LinearLayout.LayoutParams(dp(52f), ViewGroup.LayoutParams.MATCH_PARENT))

        searchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
        }
        searchRow.addView(barButton("✕") { endSearch(); showPanel(Panel.MEDIA) },
            LinearLayout.LayoutParams(dp(48f), ViewGroup.LayoutParams.MATCH_PARENT))
        searchText = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.START
            setPadding(dp(12f), dp(6f), dp(12f), dp(6f))
            background = GradientDrawable().apply { setColor(theme.key); cornerRadius = dp(18f).toFloat() }
            contentDescription = "Suchfeld"
            // Antippen setzt die Schreibmarke an diese Stelle
            setOnTouchListener { v, e ->
                if (e.action == MotionEvent.ACTION_UP) {
                    val at = getOffsetForPosition(e.x, e.y) - SEARCH_PREFIX.length
                    // Die gezeichnete Schreibmarke ist selbst ein Zeichen
                    searchCaret = (if (at > searchCaret) at - 1 else at).coerceIn(0, searchQuery.length)
                    haptics.tap()
                    updateSearchUi()
                    v.performClick()
                }
                true
            }
        }
        searchRow.addView(searchText, LinearLayout.LayoutParams(0, dp(36f), 1f).apply { gravity = Gravity.CENTER_VERTICAL })
        searchButton = barButton("Suchen") { runSearch() }.apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f); setTextColor(theme.accent); setTypeface(null, Typeface.BOLD)
        }
        searchRow.addView(searchButton, LinearLayout.LayoutParams(dp(76f), ViewGroup.LayoutParams.MATCH_PARENT))
        frame.addView(searchRow, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        frame.addView(suggRow, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        frame.addView(toolRow, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        frame.addView(resizeRow, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        frame.addView(voiceRow, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        // Knopfzeile: Autofill des Handys (Passwörter, Adressen, Karten), „Meine Daten“, frisch Kopiertes
        fillRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
        }
        fillRow.addView(iconButton(R.drawable.ic_logo) { toolbarForced = true; updateBar() },
            LinearLayout.LayoutParams(dp(46f), ViewGroup.LayoutParams.MATCH_PARENT))
        fillChips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        fillScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(fillChips, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        fillRow.addView(fillScroll, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        fillRow.addView(micView(), LinearLayout.LayoutParams(dp(50f), ViewGroup.LayoutParams.MATCH_PARENT))
        frame.addView(fillRow, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        // Während ein Diktat verbessert wird: Fortschritt als Füllung der Leiste, „⚡ Online“ (optional) und „✕“
        refineRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
        }
        refineBg = ProgressBg((theme.accent and 0x00FFFFFF) or 0x2E000000, theme.accent, resources.displayMetrics.density)
        refineRow.background = refineBg
        refineText = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(theme.barText)
            maxLines = 2
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12f), dp(2f), dp(6f), dp(2f))
            // Lieber etwas kleiner als abgeschnitten: keine „…“ in der Leiste
            setAutoSizeTextTypeUniformWithConfiguration(10, 14, 1, TypedValue.COMPLEX_UNIT_SP)
        }
        refineRow.addView(refineText, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        refineOnline = barButton("⚡ Online") {
            val f = voiceFix
            if (f != null) {
                if (voice.accelerate(f.job)) { f.canAccel = false; updateVoiceProgress() }
            } else undoVoiceFix()
        }.apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(theme.accent)
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(10f), 0, dp(10f), 0)
            visibility = View.GONE
            contentDescription = "Online beschleunigen: diese Aufnahme mit Groq verbessern"
        }
        refineRow.addView(refineOnline, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT))
        refineCancel = barButton("✕") {
            val f = voiceFix
            if (f != null) {
                voice.cancelRefine(f.job)
                endVoiceFix("Schneller Text bleibt so")
            } else {
                fixDoneUntil = 0L; updateBar(); refreshSuggestions()
            }
        }.apply { contentDescription = "Nicht verbessern, schnellen Text behalten" }
        refineRow.addView(refineCancel, LinearLayout.LayoutParams(dp(48f), ViewGroup.LayoutParams.MATCH_PARENT))
        frame.addView(refineRow, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        progressLine = ProgressLine(this, theme.accent).apply { visibility = View.GONE }
        frame.addView(progressLine, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3f), Gravity.TOP))
        return frame
    }

    private fun panelHeight(): Int {
        if (keyboard.height <= 0) {
            keyboard.measure(
                View.MeasureSpec.makeMeasureSpec(resources.displayMetrics.widthPixels, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            )
            return maxOf(keyboard.measuredHeight, dp(170f))
        }
        return maxOf(keyboard.height, dp(170f))
    }

    private fun togglePanel(p: Panel) = showPanel(if (panel == p) Panel.KEYBOARD else p)

    private fun openMedia(tab: MediaPanel.Tab) {
        showPanel(Panel.MEDIA)
        mediaPanel?.select(tab)
    }

    private fun showPanel(p: Panel) {
        if (!::content.isInitialized) return
        if (p != Panel.KEYBOARD) { commitWord(); endResize() }
        // Emojis, Zwischenablage und Textbearbeitung nutzen auch den Platz der Vorschlagsleiste –
        // die Gesamthöhe bleibt gleich, es springt nichts.
        val h = panelHeight() + dp(BAR_DP)
        panel = p
        bar.visibility = if (p == Panel.KEYBOARD) View.VISIBLE else View.GONE
        keyboard.visibility = if (p == Panel.KEYBOARD) View.VISIBLE else View.GONE
        mediaPanel?.visibility = View.GONE
        clipPanel?.visibility = View.GONE
        editPanel?.visibility = View.GONE
        fun attach(v: View) {
            if (v.parent == null) content.addView(v, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, h))
            v.layoutParams.height = h
            v.visibility = View.VISIBLE
        }
        when (p) {
            Panel.MEDIA -> {
                val v = mediaPanel ?: MediaPanel(this, theme, gifs, stickers, this).also { mediaPanel = it }
                attach(v)
                onMediaTab(v.tab)
                v.refreshRecents()
                v.prefetch()
            }
            Panel.CLIPBOARD -> {
                clip.capture()
                attach(clipPanel ?: buildClipPanel().also { clipPanel = it })
                clipAdapter?.notifyDataSetChanged()
            }
            Panel.EDIT -> {
                selecting = false
                attach(editPanel ?: buildEditPanel().also { editPanel = it })
                styleSelectCell()
            }
            Panel.KEYBOARD -> {}
        }
        content.requestLayout()
    }

    /** GIFs und Sticker brauchen Platz: Der Bereich wird wie bei Gboard höher als die Tastatur. */
    override fun onMediaTab(tab: MediaPanel.Tab) {
        val v = mediaPanel ?: return
        val lp = v.layoutParams ?: return
        val normal = panelHeight() + dp(BAR_DP)
        val m = resources.displayMetrics
        val big = tab != MediaPanel.Tab.EMOJI && m.heightPixels > m.widthPixels
        val h = if (big) maxOf(normal, (m.heightPixels * 0.56f).toInt()) else normal
        if (lp.height != h) {
            lp.height = h
            v.requestLayout()
        }
    }

    // ---------------------------------------------------------------- Treffhilfe

    /**
     * Unsichtbare Treffhilfe: berechnet, welche Buchstaben als nächstes wahrscheinlich sind.
     * Bis das Ergebnis da ist, gilt die normale Trefferfläche.
     */
    private fun updateTouchAssist() {
        keyboard.touchWeights = emptyMap()
        val strength = prefs.touchAssist / 100f
        keyboard.touchAssist = strength
        if (strength <= 0f || !suggestionsOn || mode != Mode.LETTERS || searchTarget != null) return
        var typed = composing.toString()
        var prev = composingPrev
        var prev2 = composingPrev2
        var start = composingSentenceStart
        if (typed.isEmpty()) {
            val ctx = contextBefore()
            prev = ctx.prev; prev2 = ctx.prev2; start = ctx.start
        } else if (lastWasGesture) {
            // Nach einem gewischten Wort beginnt mit dem nächsten Buchstaben ein neues Wort
            prev2 = prev; prev = typed; typed = ""; start = false
        }
        // Leertaste zählt mit: ist das Wort fertig, wird sie leichter getroffen
        val keys = keyboard.letterKeys() + ' '
        val token = ++assistToken
        worker.execute {
            val weights = TouchModel.weights(engine.nextLetters(typed, prev, prev2, start), keys)
            main.post { if (token == assistToken) keyboard.touchWeights = weights }
        }
    }

    // ---------------------------------------------------------------- Größe ändern

    private fun startResize() {
        if (resizing || !::content.isInitialized) return
        showPanel(Panel.KEYBOARD)
        resizing = true
        val overlay = ResizeOverlay(this)
        resizeOverlay = overlay
        content.addView(overlay, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        updateResizeLabel()
        updateBar()
    }

    private fun endResize() {
        if (!resizing) return
        resizing = false
        resizeOverlay?.let { content.removeView(it) }
        resizeOverlay = null
        updateBar()
    }

    private fun setKeyboardSize(percent: Int) {
        prefs.keyHeightPercent = percent
        keyboard.keyHeightPercent = prefs.keyHeightPercent
        updateResizeLabel()
    }

    private fun setBottomPad(dpValue: Int) {
        prefs.bottomPadDp = dpValue
        applyBottomPadding()
        updateResizeLabel()
    }

    private fun updateResizeLabel() {
        if (!::resizeLabel.isInitialized) return
        val pad = prefs.bottomPadDp
        resizeLabel.text = "Größe ${prefs.keyHeightPercent} %" + if (pad > 0) " · Abstand $pad" else ""
    }

    /** Liegt beim Ändern der Größe über der Tastatur: oben ziehen = Größe, unten ziehen = Abstand zum Rand. */
    private inner class ResizeOverlay(context: Context) : View(context) {
        private val d = resources.displayMetrics.density
        private val frame = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 2 * d; color = theme.accent
        }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = theme.accent }
        private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = theme.text; textAlign = Paint.Align.CENTER; textSize = 15 * d
        }
        private var dragMode = 0
        private var startRaw = 0f
        private var startPercent = 100
        private var startPad = 0
        private var heightAt100 = 1f

        override fun onDraw(canvas: Canvas) {
            canvas.drawColor(0xB3111214.toInt())
            val m = 3 * d
            canvas.drawRoundRect(m, m, width - m, height - m, 12 * d, 12 * d, frame)
            // Griffe oben und unten
            val gw = 28 * d
            val gh = 3 * d
            canvas.drawRoundRect(width / 2f - gw, m - gh, width / 2f + gw, m + gh, gh, gh, fill)
            canvas.drawRoundRect(width / 2f - gw, height - m - gh, width / 2f + gw, height - m + gh, gh, gh, fill)
            canvas.drawText("↕  Ziehen: Größe", width / 2f, height * 0.42f, text)
            canvas.drawText("Unterer Griff: Abstand zum Rand", width / 2f, height - 24 * d, text)
        }

        @android.annotation.SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    // Nur der untere Griff verschiebt die Tastatur, alles andere ändert die Größe –
                    // die Tastatur bleibt unten am Rand
                    dragMode = if (e.y > height - 36 * d) 2 else 1
                    startRaw = e.rawY
                    startPercent = prefs.keyHeightPercent
                    startPad = prefs.bottomPadDp
                    heightAt100 = (keyboard.height * 100f / startPercent).coerceAtLeast(1f)
                }
                MotionEvent.ACTION_MOVE -> {
                    val up = startRaw - e.rawY
                    if (dragMode == 1) setKeyboardSize(Math.round(startPercent + up / heightAt100 * 100f))
                    else if (dragMode == 2) setBottomPad(Math.round(startPad + up / d))
                }
            }
            return true
        }
    }

    // ---------------------------------------------------------------- Einhandmodus

    private fun buildSide(left: Boolean): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        // Pfeil: Tastatur auf diese Seite holen · Doppelpfeil: wieder volle Breite
        addView(iconButton(if (left) R.drawable.ic_chevron_left else R.drawable.ic_chevron_right) {
            prefs.oneHanded = if (left) "left" else "right"; applyOneHanded()
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56f)))
        addView(iconButton(R.drawable.ic_resize) {
            prefs.oneHanded = "off"; applyOneHanded()
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56f)))
    }

    private fun applyOneHanded() {
        if (!::sideLeft.isInitialized) return
        val m = prefs.oneHanded
        // Tastatur rechts -> freier Streifen links (und umgekehrt)
        sideLeft.visibility = if (m == "right") View.VISIBLE else View.GONE
        sideRight.visibility = if (m == "left") View.VISIBLE else View.GONE
    }

    private fun toggleOneHanded() {
        prefs.oneHanded = if (prefs.oneHanded == "off") "right" else "off"
        applyOneHanded()
    }

    // ---------------------------------------------------------------- Textbearbeitung

    private fun sendKey(code: Int, meta: Int = 0, action: Int? = null) {
        val ic = currentInputConnection ?: return
        val t = SystemClock.uptimeMillis()
        fun ev(a: Int) = KeyEvent(
            t, t, a, code, 0, meta, KeyCharacterMap.VIRTUAL_KEYBOARD, 0,
            KeyEvent.FLAG_SOFT_KEYBOARD or KeyEvent.FLAG_KEEP_TOUCH_MODE, InputDevice.SOURCE_KEYBOARD,
        )
        if (action == null) { ic.sendKeyEvent(ev(KeyEvent.ACTION_DOWN)); ic.sendKeyEvent(ev(KeyEvent.ACTION_UP)) }
        else ic.sendKeyEvent(ev(action))
    }

    /** Cursor bewegen – im Auswahlmodus mit gehaltener Umschalttaste (markiert Text). */
    private fun moveCursor(code: Int) {
        if (composing.isNotEmpty()) {
            composing.setLength(0)
            currentInputConnection?.finishComposingText()
        }
        correctionTarget = null
        if (selecting) {
            val m = KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON
            sendKey(KeyEvent.KEYCODE_SHIFT_LEFT, m, KeyEvent.ACTION_DOWN)
            sendKey(code, m)
            sendKey(KeyEvent.KEYCODE_SHIFT_LEFT, 0, KeyEvent.ACTION_UP)
        } else sendKey(code)
    }

    private fun menuAction(id: Int, done: String? = null) {
        settleVoice()
        commitWord()
        currentInputConnection?.performContextMenuAction(id)
        if (done != null) toast(done)
        if (id != android.R.id.selectAll) { selecting = false; styleSelectCell() }
    }

    private fun styleSelectCell() {
        val c = selectCell ?: return
        c.background = GradientDrawable().apply {
            setColor(if (selecting) theme.accent else theme.specialKey); cornerRadius = dp(8f).toFloat()
        }
        c.setTextColor(if (selecting) theme.accentText else theme.text)
    }

    /** Knopf, der beim Gedrückthalten wiederholt (Pfeile, Löschen). */
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private fun repeating(v: View, action: () -> Unit) {
        val r = object : Runnable {
            override fun run() { action(); main.postDelayed(this, 60) }
        }
        v.setOnTouchListener { view, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { view.isPressed = true; haptic(view); action(); main.postDelayed(r, 400) }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { view.isPressed = false; main.removeCallbacks(r) }
            }
            true
        }
    }

    private fun buildEditPanel(): View {
        val grid = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(4f), dp(4f), dp(4f), dp(4f))
        }
        fun bg(color: Int) = android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(theme.keyPressed),
            GradientDrawable().apply { setColor(color); cornerRadius = dp(8f).toFloat() }, null,
        )
        fun label(text: String, size: Float = 14f, color: Int = theme.key) = TextView(this).apply {
            this.text = text
            gravity = Gravity.CENTER
            setTextColor(theme.text)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
            maxLines = 1
            background = bg(color)
        }
        fun icon(res: Int, color: Int = theme.key) = ImageView(this).apply {
            setImageResource(res)
            setColorFilter(theme.text)
            scaleType = ImageView.ScaleType.CENTER
            background = bg(color)
        }
        fun row(vararg cells: Pair<View, Float>) {
            val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for ((v, w) in cells) {
                r.addView(v, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, w).apply {
                    setMargins(dp(3f), dp(3f), dp(3f), dp(3f))
                })
            }
            grid.addView(r, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        fun tap(v: View, action: () -> Unit) = v.apply { setOnClickListener { haptic(it); action() } }
        fun hold(v: View, action: () -> Unit) = v.apply { repeating(this, action) }
        val f = theme.specialKey

        val select = label("Auswählen", 13f, f)
        selectCell = select
        tap(select) { selecting = !selecting; styleSelectCell() }

        row(
            tap(label("Anfang", 13f, f)) { moveCursor(KeyEvent.KEYCODE_MOVE_HOME) } to 1f,
            hold(label("↑", 20f)) { moveCursor(KeyEvent.KEYCODE_DPAD_UP) } to 1f,
            tap(label("Ende", 13f, f)) { moveCursor(KeyEvent.KEYCODE_MOVE_END) } to 1f,
            tap(label("Alles auswählen", 13f, f)) { menuAction(android.R.id.selectAll) } to 1.5f,
        )
        row(
            hold(label("←", 20f)) { moveCursor(KeyEvent.KEYCODE_DPAD_LEFT) } to 1f,
            select to 1f,
            hold(label("→", 20f)) { moveCursor(KeyEvent.KEYCODE_DPAD_RIGHT) } to 1f,
            tap(label("Kopieren", 13f, f)) { menuAction(android.R.id.copy, "Kopiert") } to 1.5f,
        )
        row(
            tap(icon(R.drawable.ic_undo, f)) { menuAction(android.R.id.undo) } to 1f,
            hold(label("↓", 20f)) { moveCursor(KeyEvent.KEYCODE_DPAD_DOWN) } to 1f,
            tap(icon(R.drawable.ic_redo, f)) { menuAction(android.R.id.redo) } to 1f,
            tap(label("Einfügen", 13f, f)) { menuAction(android.R.id.paste) } to 1.5f,
        )
        row(
            tap(label("ABC", 14f, f)) { showPanel(Panel.KEYBOARD) } to 1f,
            tap(label("Ausschneiden", 13f, f)) { menuAction(android.R.id.cut, "Ausgeschnitten") } to 2f,
            hold(icon(R.drawable.ic_backspace, f)) { handleDelete() } to 1.5f,
        )
        return grid
    }

    // ---------------------------------------------------------------- Emoji, GIFs, Sticker

    private fun addRecentEmoji(e: String) {
        val sp = getSharedPreferences("emoji", MODE_PRIVATE)
        val old = sp.getString("recent", "")!!.split('\u0001').filter { it.isNotEmpty() && it != e }
        sp.edit().putString("recent", (listOf(e) + old).take(32).joinToString("\u0001")).apply()
    }

    override fun commitEmoji(e: String) {
        settleVoice()
        commitWord()
        learnEmojiAfterWord(e)
        currentInputConnection?.commitText(e, 1)
        addRecentEmoji(e)
    }

    override fun deleteChar() = handleDelete()

    override fun backToKeyboard() = showPanel(Panel.KEYBOARD)

    override fun haptic(v: View) {
        haptics.tap()
    }

    override fun openSettings(page: String) = openSettings(page, false)

    /** Unterstützt das Eingabefeld Bilder dieses Typs? */
    private fun supportsMime(mime: String): Boolean {
        val types = currentInputEditorInfo?.contentMimeTypes ?: return false
        return types.any { ClipDescription.compareMimeTypes(mime, it) }
    }

    /** Bild als echtes Bild (nicht als Link) in die App einfügen. */
    private fun commitImage(uri: android.net.Uri, mime: String, desc: String, link: String?): Boolean {
        val ic = currentInputConnection ?: return false
        if (!supportsMime(mime)) return false
        settleVoice()
        commitWord()
        val info = InputContentInfo(uri, ClipDescription(desc, arrayOf(mime)), link?.let { android.net.Uri.parse(it) })
        return try {
            ic.commitContent(info, InputConnection.INPUT_CONTENT_GRANT_READ_URI_PERMISSION, null)
        } catch (_: Exception) { false }
    }

    private fun shareDir() = File(cacheDir, "share").apply { mkdirs() }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    override fun commitGif(item: GifClient.Item, sticker: Boolean) {
        settleVoice()
        if (!supportsMime("image/gif")) {
            // App kann keine GIFs empfangen: Link einfügen
            commitWord()
            currentInputConnection?.commitText(item.pageUrl + " ", 1)
            toast("Diese App kann keine GIFs empfangen – Link eingefügt")
            return
        }
        toast(if (sticker) "Sticker wird gesendet …" else "GIF wird eingefügt …")
        ImageLoader.run {
            try {
                val bytes = ImageLoader.cached(item.fullUrl) ?: Net.get(item.fullUrl)
                // Alte Dateien aufräumen
                shareDir().listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 3600_000 }?.forEach { it.delete() }
                val f = File(shareDir(), "gif_${item.id.filter { it.isLetterOrDigit() }}.gif")
                f.writeBytes(bytes)
                main.post {
                    if (!commitImage(MediaProvider.uriFor("share", f.name), "image/gif", "GIF", item.pageUrl)) {
                        currentInputConnection?.commitText(item.pageUrl + " ", 1)
                    }
                }
            } catch (_: Exception) {
                main.post { toast("GIF konnte nicht geladen werden") }
            }
        }
    }

    /** Animiertes Emoji (Noto Animated Emoji von Google, CC BY 4.0) als GIF senden – ohne Schlüssel. */
    override fun commitAnimatedEmoji(e: String) {
        EmojiData.bundledAsset(e)?.let { asset ->
            // In der App eingebaut: kein Internet nötig
            if (!supportsMime("image/gif")) {
                commitEmoji(e)
                toast("Diese App nimmt keine animierten Bilder an – Emoji eingefügt")
                return
            }
            val f = File(shareDir(), "klar_" + asset.substringAfter('/'))
            try {
                if (!f.exists() || f.length() == 0L) assets.open(asset).use { input -> f.outputStream().use { input.copyTo(it) } }
            } catch (_: Exception) { commitEmoji(e); return }
            if (commitImage(MediaProvider.uriFor("share", f.name), "image/gif", "Animiertes Emoji", null)) addRecentEmoji(e)
            else commitEmoji(e)
            return
        }
        if (!prefs.onlineAnimated) {
            // Datenschutz: erst fragen, bevor etwas aus dem Netz geladen wird
            mediaPanel?.askConsent(
                "Animierte Emojis werden von einem Google-Server geladen. Dabei wird übertragen, welches Emoji du auswählst. Tippe hier, um das zu erlauben.",
            ) { prefs.onlineAnimated = true; commitAnimatedEmoji(e) }
            return
        }
        if (!supportsMime("image/gif")) {
            commitEmoji(e)
            toast("Diese App nimmt keine animierten Bilder an – Emoji eingefügt")
            return
        }
        toast("Animation wird geladen …")
        ImageLoader.run {
            val hex = e.codePoints().toArray().map { Integer.toHexString(it) }
            // Erst die volle Zeichenfolge, dann ohne das unsichtbare Darstellungszeichen
            val names = listOf(hex.joinToString("_"), hex.filter { it != "fe0f" }.joinToString("_")).distinct()
            var file: File? = null
            for (n in names) {
                val f = File(shareDir(), "noto_$n.gif")
                if (f.exists() && f.length() > 0) { file = f; break }
                try {
                    f.writeBytes(Net.get("https://fonts.gstatic.com/s/e/notoemoji/latest/$n/512.gif"))
                    file = f
                    break
                } catch (_: Exception) { f.delete() }
            }
            main.post {
                val f = file
                if (f == null) {
                    commitEmoji(e)
                    toast("Animation nicht verfügbar – Emoji eingefügt")
                } else if (commitImage(MediaProvider.uriFor("share", f.name), "image/gif", "Animiertes Emoji", null)) {
                    addRecentEmoji(e)
                } else commitEmoji(e)
            }
        }
    }

    override fun commitStickerFile(f: File) {
        val mime = MediaProvider.mimeOf(f.name)
        if (!commitImage(MediaProvider.uriFor("stickers", f.name), mime, "Sticker", null)) {
            toast("Diese App kann keine Sticker/Bilder empfangen")
        }
    }

    override fun commitEmojiSticker(e: String) {
        val (fmt, ext, mime) = when {
            supportsMime("image/png") -> Triple(Bitmap.CompressFormat.PNG, "png", "image/png")
            supportsMime("image/webp") -> Triple(Bitmap.CompressFormat.WEBP_LOSSLESS, "webp", "image/webp")
            else -> {
                commitEmoji(e)
                toast("Diese App kann keine Sticker empfangen – Emoji eingefügt")
                return
            }
        }
        val name = "emoji_" + e.codePoints().toArray().joinToString("_") { Integer.toHexString(it) } + "." + ext
        val f = File(shareDir(), name)
        if (!f.exists()) StickerStore.renderEmoji(e, fmt, f)
        if (!commitImage(MediaProvider.uriFor("share", f.name), mime, "Sticker", null)) commitEmoji(e)
        else addRecentEmoji(e)
    }

    // ---------------------------------------------------------------- Suche (GIF/Sticker)

    /** Zeile über der Suche: Emoji-Treffer schon beim Tippen, wie bei Gboard. */
    private fun buildSearchHits(): View {
        searchHits = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        searchHitsScroll = android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            visibility = View.GONE
            setPadding(dp(4f), 0, dp(4f), 0)
            addView(searchHits, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        return searchHitsScroll
    }

    private fun searchInsert(text: String) {
        searchQuery.insert(searchCaret, text)
        searchCaret += text.length
        updateSearchUi()
    }

    override fun startSearch(tab: MediaPanel.Tab, query: String) {
        searchTarget = tab
        searchQuery.setLength(0)
        searchQuery.append(query)
        searchCaret = query.length
        showPanel(Panel.KEYBOARD)
        mode = Mode.LETTERS
        applyLayout()
        keyboard.shift = ShiftState.OFF
        updateBar()
        updateSearchUi()
    }

    private fun updateSearchUi() {
        val hint = when {
            searchTarget == MediaPanel.Tab.EMOJI -> "Emojis suchen"
            gifs.source == GifClient.Source.KLIPY -> gifs.source.placeholder
            searchTarget == MediaPanel.Tab.STICKER -> "Sticker suchen"
            else -> gifs.source.placeholder
        }
        searchText.text = SEARCH_PREFIX + if (searchQuery.isEmpty()) "▏$hint" else StringBuilder(searchQuery).insert(searchCaret, "▏")
        searchText.setTextColor(if (searchQuery.isEmpty()) theme.hint else theme.text)
        updateSearchHits()
    }

    /** Emoji-Treffer zur aktuellen Eingabe (ohne Eingabe: zuletzt verwendete); Antippen fügt sofort ein. */
    private fun updateSearchHits() {
        val emoji = searchTarget == MediaPanel.Tab.EMOJI
        val q = searchQuery.toString().trim()
        val found = when {
            !emoji -> emptyList()
            q.isEmpty() -> mediaPanel?.recentEmojis().orEmpty().take(20)
            else -> { EmojiData.ensureLoaded(this); EmojiData.search(q, 40).map { it.text } }
        }
        searchHits.removeAllViews()
        for (e in found) {
            searchHits.addView(TextView(this).apply {
                text = e
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f)
                setTextColor(theme.text)
                background = rippleBg()
                setOnClickListener { haptics.tap(); commitEmoji(e) }
            }, LinearLayout.LayoutParams(dp(46f), ViewGroup.LayoutParams.MATCH_PARENT))
        }
        if (emoji && q.isNotEmpty() && found.isEmpty()) {
            searchHits.addView(TextView(this).apply {
                text = "Kein Emoji für „$q“ gefunden"
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setTextColor(theme.hint)
                setPadding(dp(12f), 0, dp(12f), 0)
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        searchHitsScroll.scrollTo(0, 0)
        searchHitsScroll.visibility = if (emoji && searchHits.childCount > 0) View.VISIBLE else View.GONE
        searchButton.text = if (emoji) "Alle" else "Suchen"
    }

    private fun runSearch() {
        val t = searchTarget ?: return
        val q = searchQuery.toString().trim()
        endSearch()
        showPanel(Panel.MEDIA)
        mediaPanel?.search(t, q)
    }

    private fun endSearch() {
        if (searchTarget == null) return
        searchTarget = null
        searchQuery.setLength(0)
        searchCaret = 0
        searchHitsScroll.visibility = View.GONE
        updateBar()
        applyLayout()
    }

    // ---------------------------------------------------------------- Wischen zum Schreiben

    override fun onGesture(path: List<GestureDecoder.Pt>) {
        val centers = keyboard.letterCenters()
        val keyW = keyboard.letterKeyWidth()
        val ctx = contextBefore()
        engine.setRecentWords(ctx.recent)
        val prev = ctx.prev
        val prev2 = ctx.prev2
        worker.execute {
            val words = decoder.decode(path, centers, keyW, prev, prev2)
            val cased = words.map { engine.displayForm(it, prev, prev2) }
            main.post { applyGesture(cased) }
        }
    }

    private fun applyGesture(words: List<String>) {
        if (searchTarget == null) settleVoice()
        if (words.isEmpty()) {
            haptics.play(Haptics.Kind.REJECT)
            toast("Wort nicht erkannt")
            return
        }
        if (searchTarget != null) {
            val space = searchCaret > 0 && searchQuery[searchCaret - 1] != ' '
            searchInsert((if (space) " " else "") + words[0])
            return
        }
        val ic = currentInputConnection ?: return
        lastEditTime = SystemClock.uptimeMillis()
        lastAutocorrect = null
        correctionTarget = null
        commitWord()
        val before = ic.getTextBeforeCursor(1, 0)?.toString() ?: ""
        if (before.isNotEmpty() && !before.last().isWhitespace() && before.last() !in "([{\"'„‚«") {
            ic.commitText(" ", 1)
        }
        val ctx = contextBefore()
        composingPrev = ctx.prev
        composingPrev2 = ctx.prev2
        composingSentenceStart = ctx.start
        engine.setRecentWords(ctx.recent)
        fun cased(w: String) = when {
            keyboard.shift == ShiftState.LOCK -> w.uppercase()
            keyboard.shift == ShiftState.ON || ctx.start -> w.replaceFirstChar { it.uppercase() }
            else -> w
        }
        val list = words.map { cased(it) }.distinct()
        composing.setLength(0)
        composing.append(list[0])
        ic.setComposingText(composing, 1)
        gestureAlts = list
        lastWasGesture = true
        lastAutoSpace = false
        if (keyboard.shift == ShiftState.ON) keyboard.shift = ShiftState.OFF
        refreshSuggestions()
    }

    /** Autokorrektur rückgängig machen (⌫ direkt danach). */
    private fun undoAutocorrect(undo: Pair<String, String>): Boolean {
        val ic = currentInputConnection ?: return false
        val (orig, fix) = undo
        val before = ic.getTextBeforeCursor(fix.length + 2, 0)?.toString() ?: return false
        val idx = before.lastIndexOf(fix)
        if (idx < 0) return false
        val tail = before.substring(idx + fix.length)
        if (tail.length > 1 || tail.any { it.isLetterOrDigit() }) return false
        ic.beginBatchEdit()
        ic.deleteSurroundingText(before.length - idx, 0)
        ic.commitText(orig, 1)
        ic.endBatchEdit()
        engine.forget(fix)
        engine.learn(orig, null, false)
        toast("Autokorrektur rückgängig gemacht")
        return true
    }

    // ================================================================== Meine Daten, Autofill, Einfügen

    /** Vorschläge aus „Meine Daten“ für das aktuelle Feld bestimmen – oder nach einem @ im Text. */
    private fun updatePersonal() {
        personalShown = emptyList()
        personalPrefix = ""
        if (!::personal.isInitialized || !prefs.personalData || field == FieldKind.PASSWORD || searchTarget != null) return
        val kind = fieldDataKind
        val ic = currentInputConnection ?: return
        val before = ic.getTextBeforeCursor(100, 0)?.toString() ?: return
        if (kind == PersonalData.Kind.EMAIL) noteEmailField(before, ic)
        val prefix = if (kind == null || kind == PersonalData.Kind.EMAIL) before.takeLastWhile { !it.isWhitespace() }
            else before.substringAfterLast('\n').trimStart()
        // Im normalen Text nur nach einem @ mitten im Wort (nicht bei Erwähnungen wie „@Max“)
        if (kind == null && ('@' !in prefix || prefix.startsWith("@"))) return
        if (prefix.length > 80) return
        personalShown = personal.suggest(kind, prefix)
        personalPrefix = prefix
    }

    /** Was im E-Mail-Feld steht, für später notieren – gemerkt wird erst beim Verlassen des Felds. */
    private fun noteEmailField(before: String, ic: InputConnection) {
        if (!prefs.learnEmails || !engine.learning) { emailFieldText = null; return }
        val after = ic.getTextAfterCursor(100, 0)?.toString() ?: ""
        emailFieldText = (before + after).trim().takeIf { PersonalData.isEmail(it) }
    }

    private fun learnEmailField() {
        val t = emailFieldText ?: return
        emailFieldText = null
        if (::personal.isInitialized) personal.learnEmail(t)
    }

    /**
     * Knopfzeile füllen: frisch Kopiertes, Autofill-Knöpfe des Handys und „Meine Daten“.
     * @return true, wenn sie etwas zeigt (dann statt der Wortvorschläge)
     */
    private fun renderFill(): Boolean {
        if (!::fillChips.isInitialized) return false
        val m = manager?.takeIf { searchTarget == null }
        // Im E-Mail-Feld nur, solange es leer ist oder ohnehin etwas in der Zeile steht
        val smsCode = if (codeField && searchTarget == null) SmsCodes.code else null
        val smsWaiting = codeField && searchTarget == null && smsCode == null && SmsCodes.waiting()
        val active = smsCode != null || smsWaiting || inlineViews.isNotEmpty() || personalShown.isNotEmpty() || (m != null && (managerFull || fieldEmpty))
        val clipNow = if (active) recentClip() else null
        val key = buildString {
            append(smsCode).append(smsWaiting).append('|')
            append(clipNow?.time).append('|').append(m?.pkg).append(managerFull).append('|')
            for (v in inlineViews) append(System.identityHashCode(v)).append(',')
            append('|')
            for (s in personalShown) append(s.value).append('\u0001')
        }
        if (key == fillKey) return active
        fillKey = key
        fillChips.removeAllViews()
        if (!active) return false
        if (smsCode != null) {
            fillChips.addView(chip("💬 $smsCode") { enterCode(smsCode); refreshAfterFill() }.apply { contentDescription = "Code aus SMS einfügen" }, chipParams())
        } else if (smsWaiting) {
            fillChips.addView(chip("💬 Code aus SMS") { askForCode() }, chipParams())
        }
        if (clipNow != null) {
            fillChips.addView(chip(pasteSugg(clipNow).label) {
                settleVoice()
                pasteClip(clipNow)
                refreshAfterFill()
            }, chipParams())
        }
        for (v in inlineViews) {
            (v.parent as? ViewGroup)?.removeView(v)
            fillChips.addView(v, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.CENTER_VERTICAL
                marginStart = dp(3f)
                marginEnd = dp(3f)
            })
        }
        if (m != null && managerFull) managerChips(m)
        for (s in personalShown) {
            val c = chip("${s.kind.icon} ${s.label}") { pickPersonal(s) }
            c.contentDescription = "${s.kind.title}: ${s.value}"
            c.setOnLongClickListener { forgetPersonal(s); true }
            fillChips.addView(c, chipParams())
        }
        if (m != null && !managerFull) {
            fillChips.addView(managerIcon(m) { if (m.fills) askManager(m) else openManager(m) }, chipParams())
        }
        fillScroll.scrollTo(0, 0)
        return true
    }

    /** Passwortfeld: „Ausfüllen“ (solange der Dienst noch nichts anbietet) und „Öffnen“. */
    private fun managerChips(m: PasswordManagers.Manager) {
        val fill = m.fills && inlineViews.isEmpty()
        if (fill) {
            fillChips.addView(chip(if (m.launch == null) "Mit ${m.label} ausfüllen" else "Ausfüllen") { askManager(m) }.also { withManagerIcon(it, m) }, chipParams())
        }
        if (m.launch != null) {
            fillChips.addView(chip("${m.label} öffnen") { openManager(m) }.also { if (!fill) withManagerIcon(it, m) }, chipParams())
        }
    }

    private fun managerDrawable(m: PasswordManagers.Manager): android.graphics.drawable.Drawable? =
        (m.icon ?: getDrawable(R.drawable.ic_key)?.mutate()?.apply { setTint(theme.accent) })?.apply { setBounds(0, 0, dp(22f), dp(22f)) }

    private fun withManagerIcon(t: TextView, m: PasswordManagers.Manager) {
        t.setCompoundDrawablesRelative(managerDrawable(m), null, null, null)
        t.compoundDrawablePadding = dp(8f)
        t.setPadding(dp(8f), 0, dp(14f), 0)
    }

    private fun managerIcon(m: PasswordManagers.Manager, onClick: () -> Unit): TextView = chip("", onClick).apply {
        setCompoundDrawablesRelative(managerDrawable(m), null, null, null)
        setPadding(dp(10f), 0, dp(10f), 0)
        contentDescription = if (m.fills) "Mit ${m.label} ausfüllen" else "${m.label} öffnen"
    }

    /** Android bitten, das Feld auszufüllen. Den Rest zeigt der Passwort-Manager selbst. */
    private fun askManager(m: PasswordManagers.Manager) {
        currentInputConnection?.performContextMenuAction(android.R.id.autofill)
        main.postDelayed({
            if (manager === m && isInputViewShown && inlineViews.isEmpty()) {
                toast(if (m.launch == null) "${m.label} bietet hier nichts an" else "Kommt nichts? Tipp auf „${m.label} öffnen“, kopieren und hier einfügen")
            }
        }, 2500)
    }

    private fun openManager(m: PasswordManagers.Manager) {
        val i = m.launch ?: return
        try {
            startActivity(Intent(i).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) { toast("${m.label} ließ sich nicht öffnen") }
    }

    private fun chip(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        gravity = Gravity.CENTER
        maxLines = 1
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        setTextColor(theme.barText)
        setPadding(dp(14f), 0, dp(14f), 0)
        background = android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(theme.keyPressed),
            GradientDrawable().apply { setColor(theme.key); cornerRadius = dp(17f).toFloat() },
            null,
        )
        setOnClickListener { haptics.tap(); onClick() }
    }

    private fun chipParams() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34f)).apply {
        gravity = Gravity.CENTER_VERTICAL
        marginStart = dp(3f)
        marginEnd = dp(3f)
    }

    /** Eigenen Vorschlag einsetzen: ersetzt das schon Getippte („sepp@g“ -> „sepp@gmail.com“). */
    private fun pickPersonal(s: PersonalData.Suggestion) {
        val ic = currentInputConnection ?: return
        settleVoice()
        lastEditTime = SystemClock.uptimeMillis()
        val prefix = personalPrefix
        ic.beginBatchEdit()
        if (composing.isNotEmpty()) {
            ic.finishComposingText()
            composing.setLength(0)
        }
        if (prefix.isNotEmpty() && ic.getTextBeforeCursor(prefix.length, 0)?.toString() == prefix) {
            ic.deleteSurroundingText(prefix.length, 0)
        }
        // Im normalen Text danach ein Leerzeichen, in Formularfeldern nicht
        ic.commitText(s.value + if (fieldDataKind == null) " " else "", 1)
        ic.endBatchEdit()
        lastAutoSpace = fieldDataKind == null
        correctionTarget = null
        personal.used(s.value)
        refreshAfterFill()
    }

    /** Langer Druck auf einen eigenen Vorschlag: gemerkte E-Mail vergessen, sonst „Meine Daten“ öffnen. */
    private fun forgetPersonal(s: PersonalData.Suggestion) {
        haptics.play(Haptics.Kind.POPUP)
        val e = personal.find(s.value)
        if (e != null && e.learned) {
            personal.remove(e)
            toast("„${s.value}“ vergessen")
            fillKey = null
            refreshSuggestions()
        } else {
            openSettings(SettingsActivity.PAGE_DATA, false)
        }
    }

    private fun refreshAfterFill() {
        if (keyboard.shift == ShiftState.ON) keyboard.shift = ShiftState.OFF
        updateAutoShift()
        refreshSuggestions()
    }

    private fun pasteSugg(c: ClipboardStore.Current): Sugg.Paste {
        // Im Passwortfeld den kopierten Text nicht offen zeigen
        val label = if (field == FieldKind.PASSWORD && c.kind == ClipboardStore.Kind.TEXT) "🔒 Einfügen"
            else ClipboardStore.chipLabel(c)
        return Sugg.Paste(c, label)
    }

    /** Frisch Kopiertes einfügen. Passwörter werden erst jetzt aus der Zwischenablage gelesen. */
    private fun pasteClip(c: ClipboardStore.Current) {
        val ic = currentInputConnection ?: return
        lastEditTime = SystemClock.uptimeMillis()
        when (c.kind) {
            ClipboardStore.Kind.IMAGE -> pasteImage(c)
            ClipboardStore.Kind.SECRET -> {
                val t = clip.readText() ?: return
                commitWord()
                ic.commitText(t, 1)
            }
            ClipboardStore.Kind.TEXT -> {
                val t = c.text ?: return
                commitWord()
                ic.commitText(t, 1)
            }
        }
        clip.markUsed()
    }

    /** Kopiertes Bild als echtes Bild einfügen (wenn die App an dieser Stelle Bilder annimmt). */
    private fun pasteImage(c: ClipboardStore.Current) {
        val mime = c.mime ?: return
        if (!supportsMime(mime)) { toast("Diese App nimmt hier keine Bilder an"); return }
        val dir = shareDir()
        worker.execute {
            val f = clip.copyImage(c, dir)
            main.post {
                val ok = f != null && commitImage(MediaProvider.uriFor("share", f.name), MediaProvider.mimeOf(f.name), "Bild aus der Zwischenablage", null)
                if (!ok) toast("Bild konnte nicht eingefügt werden")
            }
        }
    }

    /** Android fragt: Zeigt die Tastatur Autofill-Vorschläge? (ab Android 11, wie Gboard) */
    @TargetApi(Build.VERSION_CODES.R)
    override fun onCreateInlineSuggestionsRequest(uiExtras: Bundle): InlineSuggestionsRequest? {
        if (!::prefs.isInitialized || !prefs.autofillBar) return null
        return try { inlineAutofill().request() } catch (_: Exception) { null }
    }

    /** Vorschläge vom Autofill-Dienst: Passwörter, Adressen, Karten – als fertige Knöpfe. */
    @TargetApi(Build.VERSION_CODES.R)
    override fun onInlineSuggestionsResponse(response: InlineSuggestionsResponse): Boolean {
        if (!::prefs.isInitialized || !prefs.autofillBar) return false
        val token = ++inlineToken
        return try {
            inlineAutofill().inflate(response) { views ->
                if (token == inlineToken) {
                    inlineViews = views
                    fillKey = null
                    refreshSuggestions()
                }
            }
            true
        } catch (_: Exception) { false }
    }

    @TargetApi(Build.VERSION_CODES.R)
    private fun inlineAutofill(): InlineAutofill =
        (inlineHelper as? InlineAutofill) ?: InlineAutofill(this).also { inlineHelper = it }

    // ---------------------------------------------------------------- Zwischenablage

    private inner class ClipAdapter : BaseAdapter() {
        override fun getCount() = clip.items.size
        override fun getItem(position: Int) = clip.items[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val item = clip.items[position]
            val row = LinearLayout(this@KeyboardService).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(6f), dp(3f), dp(6f), dp(3f))
            }
            val text = TextView(this@KeyboardService).apply {
                this.text = item.text
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(theme.text)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
                background = GradientDrawable().apply { setColor(theme.key); cornerRadius = dp(10f).toFloat() }
                setOnClickListener {
                    settleVoice()
                    commitWord()
                    currentInputConnection?.commitText(item.text, 1)
                    clip.markUsed()
                    showPanel(Panel.KEYBOARD)
                    refreshSuggestions()
                }
            }
            row.addView(text, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(barButton(if (item.pinned) "📌" else "📍") {
                clip.togglePin(item); notifyDataSetChanged()
            }.apply { alpha = if (item.pinned) 1f else 0.5f; setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f) },
                LinearLayout.LayoutParams(dp(40f), dp(44f)))
            row.addView(barButton("✕") { clip.remove(item); notifyDataSetChanged() }.apply {
                setTextColor(theme.hint); setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            }, LinearLayout.LayoutParams(dp(36f), dp(44f)))
            return row
        }
    }

    private fun buildClipPanel(): View {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(barButton("ABC") { showPanel(Panel.KEYBOARD) }.apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f); setTypeface(null, Typeface.BOLD)
        }, LinearLayout.LayoutParams(dp(56f), dp(40f)))
        header.addView(TextView(this).apply {
            text = "Zwischenablage"
            setTextColor(theme.text)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTypeface(null, Typeface.BOLD)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (prefs.managerButton) PasswordManagers.current(this)?.takeIf { it.launch != null }?.let { m ->
            header.addView(managerIcon(m) { openManager(m) }.apply { contentDescription = "${m.label} öffnen" },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34f)))
        }
        header.addView(barButton("Leeren") {
            clip.clearUnpinned(); clipAdapter?.notifyDataSetChanged()
        }.apply { setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f) }, LinearLayout.LayoutParams(dp(72f), dp(40f)))
        header.addView(barButton("⚙") { openSettings(null, false) }, LinearLayout.LayoutParams(dp(44f), dp(40f)))
        root.addView(header)

        val list = ListView(this).apply {
            divider = null
            dividerHeight = 0
        }
        val adapter = ClipAdapter()
        clipAdapter = adapter
        list.adapter = adapter
        list.emptyView = TextView(this).apply {
            text = "Noch nichts kopiert.\nKopierter Text erscheint hier – 📌 heftet Einträge dauerhaft an."
            gravity = Gravity.CENTER
            setTextColor(theme.hint)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        }
        val frame = FrameLayout(this)
        frame.addView(list)
        frame.addView(list.emptyView)
        root.addView(frame, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        return root
    }

    /** Pegelanzeige beim Diktieren. */
    /** Hintergrund der Leiste beim Verbessern: füllt sich von links wie ein Ladebalken. */
    private class ProgressBg(fillColor: Int, lineColor: Int, private val d: Float) : android.graphics.drawable.Drawable() {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fillColor }
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = lineColor }
        var p = 0f
            set(v) { field = v.coerceIn(0f, 1f); invalidateSelf() }

        override fun draw(canvas: Canvas) {
            val b = bounds
            val w = b.width() * p
            canvas.drawRect(b.left.toFloat(), b.top.toFloat(), b.left + w, b.bottom.toFloat(), fill)
            canvas.drawRect(b.left.toFloat(), b.bottom - 2.5f * d, b.left + w, b.bottom.toFloat(), line)
        }

        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {}
        @Deprecated("Deprecated in Java")
        override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
    }

    /** Dünner Ladebalken oben an der Leiste: beim Erkennen und beim Verbessern, auch wenn man schon weitertippt. */
    private class ProgressLine(context: Context, color: Int) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
        private val track = Paint().apply { this.color = (color and 0x00FFFFFF) or 0x33000000 }
        private var flashUntil = 0L
        var p = 0f
            set(v) { field = v.coerceIn(0f, 1f); invalidate() }
        var indeterminate = false
            set(v) { if (field != v) { field = v; invalidate() } }

        /** Kurz voll aufleuchten: „fertig“. */
        fun flash() {
            flashUntil = SystemClock.uptimeMillis() + 700
            indeterminate = false
            p = 1f
            visibility = VISIBLE
            postDelayed({ if (SystemClock.uptimeMillis() >= flashUntil) visibility = GONE }, 750)
        }

        fun flashing() = SystemClock.uptimeMillis() < flashUntil

        override fun onDraw(canvas: Canvas) {
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), track)
            if (indeterminate) {
                val t = (SystemClock.uptimeMillis() % 1200) / 1200f
                val w = width * 0.3f
                val x = -w + (width + w) * t
                canvas.drawRect(x, 0f, x + w, height.toFloat(), paint)
                postInvalidateOnAnimation()
            } else {
                canvas.drawRect(0f, 0f, width * p, height.toFloat(), paint)
            }
        }
    }

    private class LevelView(context: Context, color: Int) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
        var level = 0f
            set(v) { field = field * 0.5f + v * 0.5f; invalidate() }

        override fun onDraw(canvas: Canvas) {
            val bars = 4
            val bw = width / (bars * 2f)
            for (i in 0 until bars) {
                val f = (level * (1.2f - kotlin.math.abs(i - 1.5f) * 0.25f)).coerceIn(0.12f, 1f)
                val h = height * f
                val x = bw / 2 + i * bw * 2
                canvas.drawRoundRect(x, (height - h) / 2, x + bw, (height + h) / 2, bw / 2, bw / 2, paint)
            }
        }
    }
}
