package io.github.hiaselabs.tastatur

import android.annotation.TargetApi
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.Icon
import android.os.Build
import android.util.Size
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InlineSuggestion
import android.view.inputmethod.InlineSuggestionsRequest
import android.view.inputmethod.InlineSuggestionsResponse
import android.widget.inline.InlinePresentationSpec
import androidx.autofill.inline.UiVersions
import androidx.autofill.inline.common.TextViewStyle
import androidx.autofill.inline.common.ViewStyle
import androidx.autofill.inline.v1.InlineSuggestionUi

/**
 * Vorschläge des Autofill-Dienstes in der Leiste (ab Android 11), genau wie bei Gboard:
 * gespeicherte Passwörter, Adressen und Zahlungskarten von Google, Bitwarden, 1Password usw.
 *
 * Die Tastatur bekommt dabei nur fertige Knöpfe zum Anzeigen – die Daten selbst sieht sie nie.
 * Tippt man einen an, füllt der Autofill-Dienst das Feld selbst aus (bei Karten mit Bestätigung).
 */
@TargetApi(Build.VERSION_CODES.R)
class InlineAutofill(private val ctx: Context) {

    private fun dp(v: Float) = (v * ctx.resources.displayMetrics.density).toInt()

    /** Wie die Knöpfe aussehen sollen: dunkle Pillen wie die übrigen Vorschläge. */
    private fun styles(): android.os.Bundle {
        val chip = ViewStyle.Builder()
            .setBackground(Icon.createWithResource(ctx, R.drawable.autofill_chip))
            .setPadding(dp(12f), 0, dp(12f), 0)
            .build()
        val title = TextViewStyle.Builder()
            .setLayoutMargin(dp(4f), 0, dp(4f), 0)
            .setTextColor(Color.parseColor("#E6ECEE"))
            .setTextSize(15f)
            .build()
        val subtitle = TextViewStyle.Builder()
            .setLayoutMargin(0, 0, dp(4f), 0)
            .setTextColor(Color.parseColor("#A9B6BC"))
            .setTextSize(13f)
            .build()
        val style = InlineSuggestionUi.newStyleBuilder()
            .setChipStyle(chip)
            .setTitleStyle(title)
            .setSubtitleStyle(subtitle)
            .build()
        return UiVersions.newStylesBuilder().addStyle(style).build()
    }

    /** Anfrage an Android: „ja, diese Tastatur zeigt Autofill-Vorschläge in ihrer Leiste“. */
    fun request(): InlineSuggestionsRequest {
        val h = dp(34f)
        val maxW = (ctx.resources.displayMetrics.widthPixels * 0.8f).toInt().coerceAtLeast(dp(120f))
        val spec = InlinePresentationSpec.Builder(Size(dp(40f), h), Size(maxW, h))
            .setStyle(styles())
            .build()
        return InlineSuggestionsRequest.Builder(listOf(spec))
            .setMaxSuggestionCount(8)
            .build()
    }

    /** Knöpfe aus der Antwort erzeugen; [done] bekommt sie in der richtigen Reihenfolge (angeheftete hinten). */
    fun inflate(response: InlineSuggestionsResponse, done: (List<View>) -> Unit) {
        val list: List<InlineSuggestion> = response.inlineSuggestions
        if (list.isEmpty()) { done(emptyList()); return }
        val views = arrayOfNulls<View>(list.size)
        var left = list.size
        val size = Size(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        fun finished() {
            if (--left > 0) return
            val normal = ArrayList<View>()
            val pinned = ArrayList<View>()
            for (i in list.indices) {
                val v = views[i] ?: continue
                if (list[i].info.isPinned) pinned += v else normal += v
            }
            done(normal + pinned)
        }
        for (i in list.indices) {
            try {
                list[i].inflate(ctx, size, ctx.mainExecutor) { v ->
                    views[i] = v
                    finished()
                }
            } catch (_: Exception) {
                finished()
            }
        }
    }
}
