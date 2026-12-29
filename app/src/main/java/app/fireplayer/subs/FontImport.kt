package app.fireplayer.subs

import android.app.Activity
import android.graphics.Typeface
import app.fireplayer.data.Prefs
import app.fireplayer.ui.PhoneUpload
import java.io.ByteArrayInputStream
import java.io.File
import java.util.zip.ZipInputStream

/**
 * Lets the user send a font file from their phone to the Fire TV over Wi-Fi ([PhoneUpload]).
 * The TV shows an address; the phone opens it, picks a .ttf/.otf/.zip, and uploads it.
 * The font is kept only in the app's private storage.
 */
class FontImport(private val activity: Activity, private val prefs: Prefs, private val onImported: () -> Unit) {

    fun show() {
        PhoneUpload(
            activity,
            title = "Send a font from your phone",
            intro = "On your phone, connected to the same Wi-Fi, scan the code with the camera or open this address, then choose the font file or zip.",
            introNoLink = "On your phone, connected to the same Wi-Fi, open this address and choose the font file or zip.",
            note = null,
            page = page(),
            maxBytes = MAX_BYTES,
            receiving = { name -> "Receiving $name…" },
            failed = "That file isn't a font.",
            save = { name, body -> "${save(name, body)} is ready for your subtitles." },
            onSaved = onImported,
        ).show()
    }

    /** Stores the font (or the best weight from a zip) and returns its display name. */
    private fun save(name: String, body: ByteArray): String {
        val (fontBytes, fontName) = if (name.endsWith(".zip", ignoreCase = true)) pickFromZip(body) else body to name
        val dir = File(activity.filesDir, "fonts").apply { mkdirs() }
        val temp = File(dir, "incoming.ttf")
        temp.writeBytes(fontBytes)
        // Make sure Android can actually use it before replacing the current font.
        val ok = runCatching { Typeface.createFromFile(temp) }.getOrNull()?.let { it != Typeface.DEFAULT } ?: false
        if (!ok) {
            temp.delete()
            error("That file isn't a font Android can use.")
        }
        val target = customFontFile(activity)
        target.delete()
        temp.renameTo(target)
        val display = fullName(fontBytes) ?: prettyFileName(fontName)
        prefs.customFontName = display
        return display
    }

    /** "NetflixSans-Md.otf" → "Netflix Sans Medium", for fonts without a readable name. */
    private fun prettyFileName(file: String): String {
        val weights = mapOf("Md" to "Medium", "Rg" to "Regular", "Bd" to "Bold", "Lt" to "Light", "Bk" to "Black", "Th" to "Thin")
        val base = file.substringAfterLast('/').substringBeforeLast('.')
        return base.split('-', '_', ' ').filter { it.isNotEmpty() }
            .joinToString(" ") { part -> weights[part] ?: part.replace(Regex("(?<=[a-z])(?=[A-Z])"), " ") }
    }

    /** The font's own full name from its 'name' table (ID 4), e.g. "Netflix Sans Medium". */
    private fun fullName(font: ByteArray): String? = runCatching {
        val buf = java.nio.ByteBuffer.wrap(font)
        val tables = buf.getShort(4).toInt() and 0xFFFF
        var nameOffset = -1
        for (t in 0 until tables) {
            val record = 12 + t * 16
            val tag = String(font, record, 4, Charsets.US_ASCII)
            if (tag == "name") nameOffset = buf.getInt(record + 8)
        }
        if (nameOffset < 0) return@runCatching null
        val count = buf.getShort(nameOffset + 2).toInt() and 0xFFFF
        val strings = nameOffset + (buf.getShort(nameOffset + 4).toInt() and 0xFFFF)
        var best: String? = null
        for (r in 0 until count) {
            val rec = nameOffset + 6 + r * 12
            val platform = buf.getShort(rec).toInt() and 0xFFFF
            val nameId = buf.getShort(rec + 6).toInt() and 0xFFFF
            if (nameId != 4) continue
            val len = buf.getShort(rec + 8).toInt() and 0xFFFF
            val off = strings + (buf.getShort(rec + 10).toInt() and 0xFFFF)
            val value = if (platform == 3 || platform == 0) String(font, off, len, Charsets.UTF_16BE) else String(font, off, len, Charsets.ISO_8859_1)
            if (value.isNotBlank()) {
                best = value.trim()
                if (platform == 3) break
            }
        }
        best
    }.getOrNull()

    /** Prefers a Medium or Regular upright weight, which read best as subtitles. */
    private fun pickFromZip(zip: ByteArray): Pair<ByteArray, String> {
        val fonts = LinkedHashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(zip)).use { z ->
            while (true) {
                val entry = z.nextEntry ?: break
                val n = entry.name
                if (!entry.isDirectory && (n.endsWith(".ttf", true) || n.endsWith(".otf", true)) && !n.contains("__MACOSX")) {
                    fonts[n] = z.readBytes()
                }
            }
        }
        if (fonts.isEmpty()) error("No fonts in that zip.")
        val upright = fonts.keys.filterNot { Regex("""(?i)(italic|It\.|Obl)""").containsMatchIn(it.substringAfterLast('/')) }
        val preference = listOf("Md", "Medium", "Rg", "Regular", "Bd", "Bold")
        val best = preference.firstNotNullOfOrNull { weight ->
            upright.firstOrNull { Regex("""(?i)[-_ ]$weight\.(ttf|otf)$""").containsMatchIn(it) }
        } ?: upright.firstOrNull() ?: fonts.keys.first()
        return fonts.getValue(best) to best
    }

    companion object {
        private const val MAX_BYTES = 20 * 1024 * 1024

        fun customFontFile(activity: android.content.Context) = File(File(activity.filesDir, "fonts"), "subtitle_font")

        /** Closes the upload page, e.g. when the player closes while its window is still up. */
        fun stopAll() = PhoneUpload.stopAll()

        private fun page() = """
<!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1">
<title>FirePlayer font</title>
<style>
body{margin:0;min-height:100vh;display:flex;align-items:center;justify-content:center;background:#0b0e12;color:#f4f2ee;font:16px -apple-system,system-ui,sans-serif}
.card{width:min(88vw,380px);padding:28px 24px;border-radius:20px;background:#15191f;border:1px solid #ffffff1f;text-align:center}
h1{font-size:20px;margin:0 0 8px}p{color:#c9cdd0;margin:0 0 22px;line-height:1.4}
label{display:block;padding:14px;border-radius:12px;background:${app.fireplayer.ui.Accent.shades.css};color:#fff;font-weight:600}
input{display:none}#s{margin-top:16px;color:#c9cdd0;min-height:22px}
</style></head><body><div class="card"><h1>Send a subtitle font</h1>
<p>Choose a .ttf, .otf or a .zip of fonts. FirePlayer keeps it only on your Fire TV.</p>
<label>Choose file<input id="f" type="file" accept=".ttf,.otf,.zip"></label><div id="s"></div></div>
<script>
const s=document.getElementById('s');
document.getElementById('f').onchange=async e=>{const f=e.target.files[0];if(!f)return;s.textContent='Sending…';
try{const r=await fetch('/upload?name='+encodeURIComponent(f.name),{method:'POST',body:f});
s.textContent=r.ok?'Done. Look at your TV.':await r.text();}catch(x){s.textContent='Couldn\'t reach the TV.';}};
</script></body></html>
""".trimIndent()
    }
}
