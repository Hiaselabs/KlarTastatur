package io.github.hiaselabs.tastatur

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.text.InputType
import android.view.inputmethod.EditorInfo
import com.google.android.gms.auth.api.phone.SmsRetriever
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Status

/**
 * Bestätigungscodes aus SMS anbieten, ohne SMS lesen zu dürfen.
 *
 * Die App hat keine SMS-Berechtigung. Kommt eine SMS mit Code, melden die Google-Play-Dienste nur, DASS eine da ist.
 * Erst wenn man in der Leiste darauf tippt und im Fenster von Android zustimmt, bekommt die App genau diese eine
 * Nachricht. Daraus wird der Code gelesen und nur kurz im Arbeitsspeicher gehalten, der Rest sofort verworfen.
 */
class SmsCodes(private val context: Context, private val changed: () -> Unit) {

    private var registered = false
    private var listeningUntil = 0L

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, intent: Intent) {
            if (intent.action != SmsRetriever.SMS_RETRIEVED_ACTION) return
            listeningUntil = 0L
            val extras = intent.extras ?: return
            @Suppress("DEPRECATION")
            val status = extras.get(SmsRetriever.EXTRA_STATUS) as? Status ?: return
            if (status.statusCode != CommonStatusCodes.SUCCESS) return
            @Suppress("DEPRECATION")
            val ask = extras.getParcelable<Intent>(SmsRetriever.EXTRA_CONSENT_INTENT) ?: return
            // Nur das echte Zustimmungsfenster der Play-Dienste öffnen
            if (ask.resolveActivity(context.packageManager)?.packageName != PLAY_SERVICES) return
            consent = ask
            consentAt = SystemClock.elapsedRealtime()
            changed()
        }
    }

    /** Fünf Minuten lang auf eine SMS mit Code achten (die Play-Dienste beenden das von selbst). */
    fun listen() {
        val now = SystemClock.elapsedRealtime()
        if (now < listeningUntil) return
        listeningUntil = now + 4 * 60_000L
        try {
            if (!registered) {
                val filter = IntentFilter(SmsRetriever.SMS_RETRIEVED_ACTION)
                // SEND_PERMISSION: nur die Play-Dienste dürfen diese Meldung schicken
                if (Build.VERSION.SDK_INT >= 33) {
                    context.registerReceiver(receiver, filter, SmsRetriever.SEND_PERMISSION, null, Context.RECEIVER_EXPORTED)
                } else {
                    context.registerReceiver(receiver, filter, SmsRetriever.SEND_PERMISSION, null)
                }
                registered = true
            }
            SmsRetriever.getClient(context).startSmsUserConsent(null).addOnFailureListener { listeningUntil = 0L }
        } catch (_: Throwable) {
            // Handy ohne Google-Play-Dienste: dann gibt es die Funktion einfach nicht
        }
    }

    fun stop() {
        if (registered) try { context.unregisterReceiver(receiver) } catch (_: Exception) { }
        registered = false
        forget()
    }

    companion object {
        private const val PLAY_SERVICES = "com.google.android.gms"
        private const val KEEP_MS = 5 * 60_000L

        private var consent: Intent? = null
        private var consentAt = 0L
        private var codeAt = 0L

        /** Freigegebener Code, nur im Arbeitsspeicher. */
        var code: String? = null
            get() = field?.takeIf { SystemClock.elapsedRealtime() - codeAt < KEEP_MS }
            private set

        /** Es ist eine SMS mit Code da, die man freigeben kann. */
        fun waiting(): Boolean = consent != null && SystemClock.elapsedRealtime() - consentAt < KEEP_MS

        fun takeConsent(): Intent? = consent.also { consent = null }

        fun deliver(message: String?) {
            code = message?.let { parse(it) }
            codeAt = SystemClock.elapsedRealtime()
        }

        fun forget() {
            consent = null
            code = null
        }

        private val WORDS = Regex("code|\\btan\\b|\\w*tan\\b|\\bpin\\b|\\botp\\b|passwor[td]|kennwort|bestätig|verif|freigabe", RegexOption.IGNORE_CASE)
        private val DIGITS = Regex("(?<![\\p{L}\\d+.,*])(?:[A-Z]{1,3}-)?(\\d{3}[- ]\\d{3}|\\d{4,10})(?![\\p{L}\\d]|[.,:/]\\d|\\s?(?:€|EUR|Uhr|Min))")
        private val MIXED = Regex("(?i:code|tan|pin|otp)\\s*(?:ist|lautet|is)?\\s*:?\\s*(?=[A-Z]*\\d)([A-Z0-9]{4,10})\\b")

        /** Den Code in der Nachricht finden: die Zahl, die am nächsten bei „Code“, „TAN“ usw. steht. */
        fun parse(message: String): String? {
            val words = WORDS.findAll(message).map { it.range }.toList()
            val best = DIGITS.findAll(message).minByOrNull { m ->
                val r = m.groups[1]!!.range
                words.minOfOrNull { w -> if (w.first > r.last) w.first - r.last else maxOf(r.first - w.last, 0) } ?: r.first
            }
            return best?.groupValues?.get(1)?.filter { it.isDigit() }
                ?: MIXED.find(message)?.groupValues?.get(1)
        }

        private val CODE_HINT = Regex("\\botp\\b|\\btan\\b|\\w+tan\\b|\\btoken\\b|\\b2fa\\b|\\bpin\\b|einmal|one.?time|verif|bestätigung|sicherheitscode|sms|\\bcode\\b")
        private val NO_CODE = Regex("gutschein|rabatt|promo|coupon|voucher|post.?code|zip|country|vorwahl|barcode|qr|e-?mail")

        /** Kann in dieses Feld ein Bestätigungscode gehören? Webseiten melden oft nur „Zahlenfeld“. */
        fun isCodeField(info: EditorInfo): Boolean {
            val hint = listOfNotNull(info.hintText, info.label, info.fieldName).joinToString(" ").lowercase()
            if (NO_CODE.containsMatchIn(hint)) return false
            if (CODE_HINT.containsMatchIn(hint)) return true
            return info.inputType and InputType.TYPE_MASK_CLASS == InputType.TYPE_CLASS_NUMBER && PersonalData.detect(info) == null
        }
    }
}

/** Durchsichtiges Fenster, das nur die Zustimmung von Android anzeigt und die eine SMS entgegennimmt. */
class SmsCodeActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return
        val ask = SmsCodes.takeConsent()
        if (ask == null) { finish(); return }
        // Keine weiteren Rechte mitgeben
        ask.removeFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(ask, 1)
        } catch (_: Exception) { finish() }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (resultCode == RESULT_OK) SmsCodes.deliver(data?.getStringExtra(SmsRetriever.EXTRA_SMS_MESSAGE))
        finish()
    }
}
