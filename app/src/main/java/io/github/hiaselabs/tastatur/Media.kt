package io.github.hiaselabs.tastatur

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.util.LruCache
import android.widget.ImageView
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.util.concurrent.Executors

/**
 * GIFs aus dem Netz – ohne dass man sich irgendwo anmelden muss:
 *  - Standard ist Wikimedia Commons: offen, frei lizenziert, ohne Schlüssel, dafür kleinere Auswahl
 *  - KLIPY (Filme, Memes, Reaktionen) zum Einschalten, wenn beim Bauen der App ein Schlüssel eingebaut wurde
 *  - GIPHY zum Einschalten mit eigenem kostenlosem Schlüssel
 */
class GifClient(private val prefs: Prefs, private val klipyKey: String = BuildConfig.KLIPY_KEY) {

    class Item(val id: String, val previewUrl: String, val fullUrl: String, val pageUrl: String, val ratio: Float)

    enum class Source(val title: String, val credit: String, val placeholder: String, val privacy: String) {
        // „Search KLIPY“ im Suchfeld ist eine Vorgabe von KLIPY
        KLIPY("KLIPY", "Powered by KLIPY", "Search KLIPY",
            "KLIPY (Kikliko Inc., USA) bekommt dein Suchwort, deine IP-Adresse und welche GIFs du ansiehst. Laut seiner " +
                "Datenschutzerklärung darf KLIPY das auch nutzen, um passende Werbung auszuwählen."),
        GIPHY("GIPHY", "Powered by GIPHY", "GIFs suchen",
            "GIPHY (USA, gehört zu Shutterstock) bekommt dein Suchwort, deine IP-Adresse und deinen eigenen Schlüssel, der zu " +
                "deinem GIPHY-Konto gehört. Es gilt die Datenschutzerklärung von GIPHY."),
        COMMONS("Wikimedia Commons", "Wikimedia Commons · freie Lizenzen", "GIFs suchen",
            "Wikimedia (gemeinnützig, USA) bekommt nur dein Suchwort und wie jede Webseite deine IP-Adresse. Kein Konto, keine Werbung."),
    }

    /** Geht diese Quelle gerade? KLIPY braucht den eingebauten, GIPHY den eigenen Schlüssel. */
    fun usable(s: Source) = when (s) {
        Source.KLIPY -> klipyKey.isNotBlank()
        Source.GIPHY -> prefs.giphyKey.isNotBlank()
        Source.COMMONS -> true
    }

    /** Quellen, die in den Einstellungen zur Wahl stehen. */
    val choices: List<Source> get() = Source.entries.filter { it != Source.KLIPY || usable(it) }

    /** Die gewählte Quelle. Ohne eigene Wahl oder ohne Schlüssel immer die offene. */
    val source: Source get() = Source.entries.firstOrNull { it.name == prefs.gifSource && usable(it) } ?: Source.COMMONS

    /** Quelle wechseln. In den Einstellungen steht davor der Datenschutzhinweis, das zählt als Zustimmung. */
    fun choose(s: Source) {
        prefs.gifSource = s.name
        if (usable(s)) allowed = true
    }

    val hasTrending get() = source != Source.COMMONS
    val hasStickers get() = source != Source.COMMONS

    /** Darf die Tastatur GIFs von dieser Quelle laden? Wird je Quelle einmal gefragt. */
    var allowed: Boolean
        get() = prefs.gifSourceAllowed == source.name
        set(v) { prefs.gifSourceAllowed = if (v) source.name else "" }

    private val results = HashMap<String, Pair<Long, List<Item>>>()

    private fun cacheKey(kind: String, query: String?, page: Int = 1) = "${source.name}|${prefs.gifSafe}|$kind|$page|${query.orEmpty()}"

    /** Ergebnis schon im Speicher? (dann ohne Warten anzeigen) */
    @Synchronized
    fun cachedResult(kind: String, query: String?, page: Int = 1): List<Item>? {
        val r = results[cacheKey(kind, query, page)] ?: return null
        return if (System.currentTimeMillis() - r.first < CACHE_MS) r.second else null
    }

    /** Trend-GIFs samt Vorschaubildern vorladen (nur nach Zustimmung). */
    fun prefetchTrending() {
        if (!allowed || !hasTrending) return
        val items = cachedResult("gifs", null) ?: try { search("gifs", null) } catch (_: Exception) { return }
        items.take(18).forEach { ImageLoader.prefetch(it.previewUrl) }
    }

    /** @param kind "gifs" oder "stickers"; ohne Suchbegriff: Trends. [page] ab 1, zum Nachladen beim Blättern. */
    fun search(kind: String, query: String?, page: Int = 1): List<Item> {
        cachedResult(kind, query, page)?.let { return it }
        val key = cacheKey(kind, query, page)
        val list = when (source) {
            Source.KLIPY -> klipy(kind, query, page)
            Source.GIPHY -> giphy(kind, query, page)
            Source.COMMONS -> commons(query.orEmpty(), page)
        }
        // Leeres nicht merken: Beim nächsten Antippen soll wirklich neu gesucht werden
        if (list.isNotEmpty()) synchronized(this) { results[key] = System.currentTimeMillis() to list }
        return list
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun klipy(kind: String, query: String?, page: Int): List<Item> {
        val base = "https://api.klipy.com/api/v1/${enc(klipyKey)}/$kind/"
        val opts = "page=$page&per_page=48&locale=de_DE&content_filter=${if (prefs.gifSafe) "medium" else "off"}"
        return parseKlipy(String(Net.get(if (query.isNullOrBlank()) "${base}trending?$opts" else "${base}search?$opts&q=${enc(query)}")), kind)
    }

    private fun giphy(kind: String, query: String?, page: Int): List<Item> {
        val key = enc(prefs.giphyKey)
        val url = if (query.isNullOrBlank()) {
            "https://api.giphy.com/v1/$kind/trending?api_key=$key&limit=48&offset=${(page - 1) * 48}&rating=${if (prefs.gifSafe) "pg-13" else "r"}"
        } else {
            "https://api.giphy.com/v1/$kind/search?api_key=$key&limit=48&offset=${(page - 1) * 48}&rating=${if (prefs.gifSafe) "pg-13" else "r"}&lang=de&q=" + enc(query)
        }
        val data = JSONObject(String(Net.get(url))).getJSONArray("data")
        val out = ArrayList<Item>()
        for (i in 0 until data.length()) {
            val o = data.getJSONObject(i)
            val images = o.getJSONObject("images")
            val small = images.optJSONObject("fixed_width_small") ?: images.optJSONObject("fixed_width") ?: continue
            val full = images.optJSONObject("fixed_width") ?: small
            val w = small.optString("width").toFloatOrNull() ?: 1f
            val h = small.optString("height").toFloatOrNull() ?: 1f
            out += Item(o.optString("id"), small.optString("url"), full.optString("url"), o.optString("url"), h / w)
        }
        return out
    }

    /** Die Beschreibungen dort sind meist englisch: erst übersetzt suchen, dann mit dem deutschen Wort auffüllen. */
    private fun commons(query: String, page: Int): List<Item> {
        val words = listOfNotNull(english(query), query)
            // Anführungszeichen und Doppelpunkte hätten in der Suche dort eine Sonderbedeutung
            .map { it.replace(Regex("[^\\p{L}\\p{N} ]"), " ").trim() }
            .filter { it.isNotEmpty() }.distinct()
        val out = LinkedHashMap<String, Item>()
        var busy = commonsSearch(words, page, out)
        // Die Suche dort ist oft überlastet. Die festen Sammlungen („Animations of cats“) gehen trotzdem.
        if (busy && page == 1) for (c in commonsCategories(words)) {
            if (out.size >= 24) break
            val url = "$COMMONS_API&generator=categorymembers&gcmtype=file&gcmlimit=50&gcmtitle=" + enc("Category:$c")
            try { for (i in parseCommons(String(Net.get(url)), prefs.gifSafe)) out.putIfAbsent(i.id, i) } catch (_: java.io.IOException) { }
        }
        for (wait in listOf(1200L, 2500L)) {
            if (!busy || out.isNotEmpty()) break
            Thread.sleep(wait)
            busy = commonsSearch(words, page, out)
        }
        if (busy && out.isEmpty()) throw Busy()
        return out.values.toList()
    }

    /** Die Suche der Quelle ist gerade überlastet (nicht das Internet des Handys). */
    class Busy : java.io.IOException("überlastet")

    /** Erst die Sammlung „Animated GIF files“, dann alle GIFs. @return true, wenn die Suche dort überlastet war */
    private fun commonsSearch(words: List<String>, page: Int, out: MutableMap<String, Item>): Boolean {
        for (filter in listOf("filemime:gif incategory:\"Animated GIF files\"", "filemime:gif")) {
            for (w in words) {
                val body = String(Net.get("$COMMONS_API&generator=search&gsrnamespace=6&gsrlimit=30&gsroffset=${(page - 1) * 30}&gsrsearch=" +
                    enc("$filter $w")))
                if (JSONObject(body).optJSONObject("error") != null) return true
                for (i in parseCommons(body, prefs.gifSafe)) out.putIfAbsent(i.id, i)
                if (out.size >= 12) return false
            }
        }
        return false
    }

    companion object {
        private const val COMMONS_API = "https://commons.wikimedia.org/w/api.php?action=query&format=json&formatversion=2" +
            "&prop=imageinfo&iiprop=url%7Csize&iiurlwidth=250"

        /** Wikimedia hat keinen Jugendschutz-Filter wie KLIPY und GIPHY: solche Dateien am Namen erkennen und weglassen. */
        private val NOT_SAFE = Regex(
            "masturbat|ejaculat|orgasm|penis|vagina|vulva|clitor|genital|erection|scrot|foreskin|circumcis|nude|naked|nudity|nackt|" +
                "breast|boob|nipple|topless|sexual|\\bsex|\\bcum|coitus|intercourse|fellatio|cunnilingus|porn|erotic|erotik|striptease|" +
                "\\banal\\b|\\banus|semen|sperm|testic|pubic",
            RegexOption.IGNORE_CASE)

        /** Gräueltaten und Leichen haben in einer GIF-Auswahl nichts verloren, egal wie der Schalter steht. */
        private val GRUESOME = Regex("auschwitz|execution|lynch|corpse|autopsy|surgery|suicide|beheading", RegexOption.IGNORE_CASE)

        /** Feste Sammlungen, die auch ohne die Suche abrufbar sind. */
        fun commonsCategories(words: List<String>): List<String> {
            val w = words.firstOrNull()?.lowercase() ?: return emptyList()
            return when (w) {
                "dance" -> listOf("Animations of ballet", "Animations of stick figures")
                "laugh" -> listOf("Animations of facial expressions")
                "bird" -> listOf("Animations of Aves")
                "space" -> listOf("Animations of outer space", "Animations of the Moon")
                "water" -> listOf("Animations of waterfalls", "Animations of water")
                else -> listOf("Animations of ${w}s", "Animations of $w")
            }
        }

        private const val CACHE_MS = 10 * 60_000L

        /** Themen, zu denen es bei Wikimedia Commons bewegte Bilder gibt. */
        val COMMONS_TOPICS = linkedMapOf(
            "Tanzen" to "dance", "Katze" to "cat", "Hund" to "dog", "Lachen" to "laugh", "Feuerwerk" to "fireworks",
            "Feuer" to "fire", "Blumen" to "flower", "Pferd" to "horse", "Vogel" to "bird", "Weltraum" to "space",
            "Wasser" to "water", "Blitz" to "lightning",
        )

        /** Deutsches Suchwort übersetzen – mit den Themen oben und den Emoji-Namen, alles auf dem Handy. */
        fun english(query: String): String? {
            val q = query.trim().lowercase()
            COMMONS_TOPICS.entries.firstOrNull { it.key.lowercase() == q }?.let { return it.value }
            if (q == "blume") return "flower"
            return EmojiData.englishFor(q)
        }

        fun parseKlipy(body: String, kind: String): List<Item> {
            val data = JSONObject(body).getJSONObject("data").getJSONArray("data")
            val out = ArrayList<Item>()
            for (i in 0 until data.length()) {
                val o = data.getJSONObject(i)
                if (o.optString("type") == "ad") continue
                val file = o.optJSONObject("file") ?: continue
                fun f(size: String, format: String) =
                    file.optJSONObject(size)?.optJSONObject(format)?.takeIf { it.optString("url").startsWith("https://") }
                // Vorschau klein als WebP, gesendet wird das größte GIF, das noch flott lädt
                val gifs = listOf("hd", "md", "sm", "xs").mapNotNull { f(it, "gif") }
                val full = gifs.firstOrNull { it.optLong("size") in 1..2_500_000L } ?: gifs.lastOrNull() ?: continue
                val small = f("sm", "webp") ?: f("sm", "gif") ?: full
                val slug = o.optString("slug")
                out += Item(o.optString("id"), small.optString("url"), full.optString("url"),
                    "https://klipy.com/$kind/$slug", small.optInt("height", 1).toFloat() / small.optInt("width", 1).coerceAtLeast(1))
            }
            return out
        }

        fun parseCommons(body: String, safe: Boolean = true): List<Item> {
            val pages = JSONObject(body).optJSONObject("query")?.optJSONArray("pages") ?: return emptyList()
            val out = ArrayList<Pair<Int, Item>>()
            for (i in 0 until pages.length()) {
                val p = pages.getJSONObject(i)
                val info = p.optJSONArray("imageinfo")?.optJSONObject(0) ?: continue
                val title = p.optString("title").replace('_', ' ')
                if (GRUESOME.containsMatchIn(title) || (safe && NOT_SAFE.containsMatchIn(title))) continue
                // Ohne Dauer ist es ein Standbild; winzige Symbole taugen nicht zum Verschicken
                if (info.optDouble("duration", 0.0) <= 0.0) continue
                val w = info.optInt("width")
                val h = info.optInt("height")
                if (w < 90 || h < 60) continue
                val size = info.optLong("size")
                val url = info.optString("url").substringBefore('?')
                // In den Sammlungen liegen auch Videos
                if (!url.endsWith(".gif", ignoreCase = true)) continue
                val thumb = info.optString("thumburl").substringBefore('?').ifEmpty { url }
                val large = info.optJSONObject("responsiveUrls")?.optString("2").orEmpty().substringBefore('?')
                // Verkleinerte Fassungen nehmen, wenn das Original zu groß zum Verschicken ist
                val full = when {
                    size <= 2_500_000L -> url
                    size <= 8_000_000L && large.isNotEmpty() -> large
                    else -> thumb
                }
                if (!thumb.startsWith("https://") || (thumb == url && size > 8_000_000L)) continue
                out += p.optInt("index", i) to Item(p.optString("pageid"), thumb, full, info.optString("descriptionurl"), h.toFloat() / w)
            }
            return out.sortedBy { it.first }.map { it.second }
        }
    }
}

object Net {
    /**
     * Passwort- oder Inkognito-Feld: Solange es offen ist, lädt die Tastatur gar nichts aus dem Netz
     * (keine GIFs, Trends oder animierten Emojis). Setzt der KeyboardService je Feld.
     */
    @Volatile var gesperrt = false

    fun get(url: String): ByteArray {
        if (gesperrt) throw java.io.IOException("In Passwort- und Inkognito-Feldern bleibt die Tastatur offline")
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10000
        c.readTimeout = 20000
        c.instanceFollowRedirects = true
        // Wikimedia möchte wissen, welche App anfragt (nur der App-Name, keine Kennung)
        c.setRequestProperty("User-Agent", "KlarTastatur (https://github.com/Hiaselabs/KlarTastatur)")
        val code = c.responseCode
        if (code != 200) throw RuntimeException("HTTP $code")
        return c.inputStream.use { it.readBytes() }
    }
}

/** Lädt (animierte) Bilder im Hintergrund in ImageViews. */
object ImageLoader {
    private val pool = Executors.newFixedThreadPool(4)
    private val main = Handler(Looper.getMainLooper())
    private val cache = object : LruCache<String, ByteArray>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ByteArray) = value.size
    }

    fun load(view: ImageView, url: String) {
        view.tag = url
        view.setImageDrawable(null)
        pool.execute {
            try {
                val bytes = cache.get(url) ?: Net.get(url).also { cache.put(url, it) }
                val d = decode(bytes)
                main.post {
                    if (view.tag == url) {
                        view.setImageDrawable(d)
                        (d as? AnimatedImageDrawable)?.start()
                    }
                }
            } catch (_: Exception) { }
        }
    }

    fun loadFile(view: ImageView, file: File) {
        val key = file.absolutePath
        view.tag = key
        view.setImageDrawable(null)
        pool.execute {
            try {
                val d = ImageDecoder.decodeDrawable(ImageDecoder.createSource(file)) { dec, info, _ ->
                    val max = 256
                    val w = info.size.width
                    val h = info.size.height
                    if (w > max || h > max) {
                        val s = max.toFloat() / maxOf(w, h)
                        dec.setTargetSize((w * s).toInt().coerceAtLeast(1), (h * s).toInt().coerceAtLeast(1))
                    }
                }
                main.post {
                    if (view.tag == key) {
                        view.setImageDrawable(d)
                        (d as? AnimatedImageDrawable)?.start()
                    }
                }
            } catch (_: Exception) { }
        }
    }

    /** Eingebaute Animation (aus der App selbst, ohne Internet). */
    fun loadAsset(view: ImageView, context: Context, path: String) {
        view.tag = path
        view.setImageDrawable(null)
        pool.execute {
            try {
                val d = ImageDecoder.decodeDrawable(ImageDecoder.createSource(context.assets, path))
                main.post {
                    if (view.tag == path) {
                        view.setImageDrawable(d)
                        (d as? AnimatedImageDrawable)?.start()
                    }
                }
            } catch (_: Exception) { }
        }
    }

    /** Im Hintergrund schon mal laden, damit es beim Öffnen sofort da ist. */
    fun prefetch(url: String) {
        if (cache.get(url) != null) return
        pool.execute { try { if (cache.get(url) == null) cache.put(url, Net.get(url)) } catch (_: Exception) { } }
    }

    fun cached(url: String): ByteArray? = cache.get(url)

    fun decode(bytes: ByteArray): Drawable =
        ImageDecoder.decodeDrawable(ImageDecoder.createSource(ByteBuffer.wrap(bytes)))

    fun run(task: () -> Unit) = pool.execute(task)
}

/** Eigene Sticker (aus der Galerie) und Emoji-Sticker. */
class StickerStore(private val context: Context) {
    val dir = File(context.filesDir, "stickers").apply { mkdirs() }

    fun list(): List<File> = dir.listFiles()?.filter { it.isFile }?.sortedByDescending { it.lastModified() } ?: emptyList()

    /** Bild aus der Galerie übernehmen (verkleinert auf max. 512 px; animierte GIFs bleiben unverändert). */
    fun import(uri: Uri): Boolean {
        return try {
            val type = context.contentResolver.getType(uri) ?: ""
            val name = "s" + System.currentTimeMillis() + "_" + (0..999).random()
            if (type == "image/gif") {
                context.contentResolver.openInputStream(uri)!!.use { inp ->
                    File(dir, "$name.gif").outputStream().use { inp.copyTo(it) }
                }
            } else {
                val bmp = ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { dec, info, _ ->
                    dec.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val w = info.size.width
                    val h = info.size.height
                    if (w > 512 || h > 512) {
                        val s = 512f / maxOf(w, h)
                        dec.setTargetSize((w * s).toInt().coerceAtLeast(1), (h * s).toInt().coerceAtLeast(1))
                    }
                }
                File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
            true
        } catch (_: Exception) { false }
    }

    fun clear() { dir.listFiles()?.forEach { it.delete() } }

    /**
     * Eigene Sticker und die eingebauten animierten Emojis in die Galerie kopieren
     * (Ordner „Bilder/KlarTastatur“). Bleibt auf dem Handy, nichts wird hochgeladen.
     * @return Anzahl gespeicherter Bilder
     */
    fun exportToGallery(): Int {
        var n = 0
        val resolver = context.contentResolver
        fun save(name: String, mime: String, open: () -> java.io.InputStream) {
            try {
                val values = android.content.ContentValues().apply {
                    put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, name)
                    put(android.provider.MediaStore.Images.Media.MIME_TYPE, mime)
                    put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/KlarTastatur")
                    put(android.provider.MediaStore.Images.Media.IS_PENDING, 1)
                }
                val uri = resolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return
                resolver.openOutputStream(uri)?.use { out -> open().use { it.copyTo(out) } }
                values.clear()
                values.put(android.provider.MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                n++
            } catch (_: Exception) { }
        }
        for (f in list()) save("Sticker_" + f.name, MediaProvider.mimeOf(f.name)) { f.inputStream() }
        EmojiData.ensureLoaded(context)
        for (e in EmojiData.bundledOrder) {
            val asset = EmojiData.bundledAsset(e) ?: continue
            save("Emoji_" + asset.substringAfter('/'), "image/gif") { context.assets.open(asset) }
        }
        return n
    }

    companion object {
        /** Emoji als großes Sticker-Bild (512 px, transparent). */
        fun renderEmoji(emoji: String, format: Bitmap.CompressFormat, out: File) {
            val size = 512
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = size * 0.78f
                textAlign = Paint.Align.CENTER
            }
            val y = size / 2f - (p.descent() + p.ascent()) / 2f
            c.drawText(emoji, size / 2f, y, p)
            out.outputStream().use { bmp.compress(format, 100, it) }
        }
    }
}

/**
 * Stellt Bilder für andere Apps bereit (GIFs/Sticker werden per commitContent übergeben).
 * Nicht exportiert – Apps bekommen nur für das einzelne Bild eine Leseberechtigung.
 */
class MediaProvider : ContentProvider() {
    override fun onCreate() = true

    private fun fileFor(uri: Uri): File {
        val ctx = context ?: throw FileNotFoundException()
        val seg = uri.pathSegments
        if (seg.size != 2) throw FileNotFoundException()
        val base = when (seg[0]) {
            "share" -> File(ctx.cacheDir, "share")
            "stickers" -> File(ctx.filesDir, "stickers")
            else -> throw FileNotFoundException()
        }
        val f = File(base, seg[1])
        if (!f.canonicalPath.startsWith(base.canonicalPath + File.separator) || !f.exists()) throw FileNotFoundException()
        return f
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor =
        ParcelFileDescriptor.open(fileFor(uri), ParcelFileDescriptor.MODE_READ_ONLY)

    override fun getType(uri: Uri): String = mimeOf(uri.lastPathSegment ?: "")

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
        val f = fileFor(uri)
        val cols = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val c = MatrixCursor(cols)
        c.addRow(cols.map { col ->
            when (col) {
                OpenableColumns.DISPLAY_NAME -> f.name
                OpenableColumns.SIZE -> f.length()
                else -> null
            }
        })
        return c
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0

    companion object {
        const val AUTHORITY = "io.github.hiaselabs.tastatur.media"

        fun uriFor(kind: String, name: String): Uri = Uri.parse("content://$AUTHORITY/$kind/$name")

        fun mimeOf(name: String) = when (name.substringAfterLast('.').lowercase()) {
            "gif" -> "image/gif"
            "png" -> "image/png"
            "webp" -> "image/webp"
            "jpg", "jpeg" -> "image/jpeg"
            else -> "application/octet-stream"
        }
    }
}
