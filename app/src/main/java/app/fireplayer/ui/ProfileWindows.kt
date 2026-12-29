package app.fireplayer.ui

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.media.ExifInterface
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import app.fireplayer.R
import app.fireplayer.data.Prefs
import app.fireplayer.live.ChannelGroup
import app.fireplayer.live.LiveDb
import app.fireplayer.live.Playlist
import app.fireplayer.profiles.GroupRef
import app.fireplayer.profiles.Profile
import app.fireplayer.profiles.ProfileData
import app.fireplayer.profiles.ProfileRules
import app.fireplayer.profiles.Profiles
import app.fireplayer.shell.Tokens
import app.fireplayer.vod.data.VodRepositories
import java.io.File
import java.util.concurrent.Executors

/**
 * The profiles' settings windows, built from the settings window's rows ([SidePanel]): Settings › Profiles (the profile
 * to start with, and Manage profiles), Manage profiles (each profile, and Add profile), and a profile's Edit profile
 * (name, initials, colour or picture, the picture sent from a phone, start with it, a kids profile and its Live TV,
 * delete it). Every change is one [Profiles] write; the rail and the picker follow through its listeners. Nothing here
 * is logged.
 */
class ProfileWindows(private val activity: Activity, private val prefs: Prefs) {

    /** The profile in use's Simple / Advanced Mode was switched here: the screen follows, as from Settings › App. */
    var onModeChanged: () -> Unit = {}

    private val profiles: Profiles get() = Profiles.of(activity)
    private val tokens by lazy { Tokens(activity) }
    /** Reads the Live TV playlists and groups for a kids profile's Live TV window, off the main thread. */
    private val liveIo by lazy { Executors.newSingleThreadExecutor { r -> Thread(r, "FirePlayerProfileLive") } }
    private val main by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }

    /** Settings › Profiles. */
    fun renderSettings(panel: SidePanel): Unit = with(panel) {
        header("Profiles", R.drawable.ic_head_profiles)
        val list = profiles.list()
        val start = profiles.start()
        val selected = start?.let { s -> list.indexOfFirst { it.id == s } + 1 } ?: 0
        choice("Start with", listOf(ASK) + list.map { it.name }, selected) { i ->
            profiles.setStart(if (i == 0) null else list.getOrNull(i - 1)?.id)
        }
        row(MANAGE) { openSub(MANAGE) { renderManage(this) } }
    }

    /** Manage profiles: a row for each (its small circle and name), opening its Edit profile; then Add profile. */
    fun renderManage(panel: SidePanel): Unit = with(panel) {
        val list = profiles.list()
        for (p in list) viewRow(p.name, smallCircle(p), SMALL_DP) { openSub(EDIT, wide = true) { renderEdit(this, p.id) } }
        if (ProfileRules.canAdd(list.size)) {
            viewRow(ADD, ProfileCircle(activity, asAdd = true), SMALL_DP) { add { made -> openSub(EDIT, wide = true) { renderEdit(this, made.id) } } }
        }
    }

    /** Asks for the new profile's name, adds it (with the first colour free, initials shown), then [then] with it. */
    fun add(then: (Profile) -> Unit) {
        SidePanel.prompt(activity, "Name", "", inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS) { typed ->
            profiles.add(typed)?.let(then)
        }
    }

    /** A profile's Edit profile, with its big circle and name pinned at the top. A wide window: the colours fit in one line. */
    fun renderEdit(panel: SidePanel, id: String): Unit = with(panel) {
        val p = profiles.list().firstOrNull { it.id == id } ?: return@with
        pinned(head(p))
        val initials = ProfileRules.initialsOf(p.name)
        row("Name", p.name) {
            SidePanel.prompt(activity, "Name", p.name, inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS) { typed ->
                save(p.copy(name = typed))
                refresh()
            }
        }
        choice(
            "Initials", listOf(SHOWN, HIDDEN), if (p.initials) 0 else 1,
            valueText = if (!p.initials) HIDDEN else if (initials.isEmpty()) SHOWN else "$initials · $SHOWN",
        ) { i -> save(p.copy(initials = i == 0)) }

        header("Picture", null)
        val hasPicture = p.pic != 0L
        val swatches = ArrayList<View>()
        var entry: View? = null
        for (c in 0 until ProfileRules.COLORS) {
            val chosen = !hasPicture && p.color == c
            swatches += swatch(chosen).apply {
                if (chosen) entry = this
                set(ProfileRules.colorValue(c), "", null)
                setOnClickListener {
                    if (!chosen) {
                        // A colour in place of the picture: the picture goes.
                        runCatching { ProfileData.picture(activity, p.id).delete() }
                        save(p.copy(color = c, pic = 0L))
                    }
                    refresh()
                }
            }
        }
        if (hasPicture) swatches += swatch(chosen = true).also { s ->
            entry = s
            s.set(ProfileRules.colorValue(p.color), "", null)
            ProfileCircle.load(activity, p, PICTURE_SAMPLE) { bmp -> s.set(ProfileRules.colorValue(p.color), "", bmp) }
            s.setOnClickListener { }
        }
        // Up and Down into the line land on the one chosen, ringed, as in the picker.
        inLine(swatches, SWATCH_DP, SWATCH_GAP_DP, entry)
        row("Use your own picture", "From your phone") { sendPicture(this, p.id) }
        val startsWith = profiles.start() == p.id
        row("Start with this profile", if (startsWith) "On" else "Off") {
            profiles.setStart(if (startsWith) null else p.id)
            refresh()
        }
        // This profile's own Simple / Advanced Mode: the setting Settings › App switches for the profile in use.
        val simple = prefs.simpleModeOf(p.id)
        row(ModeRules.LABEL, ModeRules.label(simple)) {
            prefs.setSimpleModeOf(p.id, !simple)
            refresh()
            if (p.id == profiles.current().id) onModeChanged()
        }
        // On starts with Live TV hidden; Off forgets the Live TV choice. Focus stays here as the rows under it come and go.
        header(KIDS_HEADING, null)
        row(KIDS, if (p.kids) "On" else "Off") {
            save(p.copy(kids = !p.kids, liveGroups = null))
            refresh()
        }
        if (p.kids) {
            cardNote("Films rated G or PG and shows rated TV-Y, TV-Y7 or TV-G only. Titles that don't pass are hidden, not removed.")
            row(LIVE, ProfileRules.liveValue(p)) { openLive(this, p.id) }
            if (VodRepositories.existing()?.hasTmdbKey() == false) {
                message("A kids profile finds its films and shows on TMDB: add a TMDB API key in Settings › Accounts & services.", accent = true)
            }
        }
        if (p.id != ProfileRules.FIRST) row("Delete profile") {
            FireDialog.ask(
                activity,
                "Delete ${p.name}? Their Continue Watching and My List go too.",
                listOf("Delete" to { ProfileData.delete(activity, p.id); back() }, "Keep" to {}),
                focus = 1,
                fromPanel = true,
            )
        }
    }

    /**
     * Every Live TV playlist, in order, with its shown groups (a group hidden in Manage groups is never in the guide);
     * [existing]: every group there is, hidden ones too (a chosen group hidden for now is kept, not let go of).
     */
    private class LiveData(val lists: List<Pair<Playlist, List<ChannelGroup>>>, val existing: Set<GroupRef>)

    /** A read for the Live TV window is on its way (a second OK meanwhile does nothing). */
    private var liveReading = false

    /**
     * Edit profile's Live TV row: its window, once the playlists and groups are read behind the screen. Only into the
     * window it was asked from: a late answer with another window showing (Back, another profile) opens nothing.
     */
    private fun openLive(panel: SidePanel, id: String) {
        if (liveReading) return
        liveReading = true
        val from = panel.session
        liveIo.execute {
            val data = try {
                val db = LiveDb.get(activity)
                val pls = db.playlists()
                val existing = HashSet<GroupRef>()
                val lists = pls.map { pl ->
                    db.allGroups(pl.id).forEach { existing += GroupRef(pl.id, it.id) }
                    pl to db.groups(pl.id)
                }
                LiveData(lists, existing)
            } catch (e: RuntimeException) {
                LiveData(emptyList(), emptySet())
            }
            main.post {
                liveReading = false
                if (activity.isFinishing || activity.isDestroyed || !panel.isOpen || panel.session != from) return@post
                panel.openSub(LIVE, wide = true) { kidsLive(this, id, data) }
            }
        }
    }

    /**
     * A kids profile's Live TV: Hidden (no Live TV at all), or Chosen groups, with a switch for each playlist's shown
     * groups. Every switch is saved at once; the profile is read again on each redraw.
     */
    private fun kidsLive(panel: SidePanel, id: String, data: LiveData): Unit = with(panel) {
        val p = profiles.list().firstOrNull { it.id == id } ?: return@with
        val chosen = p.liveGroups != null
        if (chosen && data.lists.isNotEmpty()) {
            longList(KidsGroupSwitches(panel, id, data))
            return@with
        }
        choice(LIVE, LIVE_CHOICES, if (chosen) 1 else 0) { i -> pickLive(id, i) }
        message(
            if (!chosen) "Live TV isn't on the rail for ${p.name}, and its channels can't be opened."
            else "No Live TV playlists yet. Add one in Settings › ${SettingsCategory.PLAYLISTS_EPG.title}.",
            maxLines = 3,
        )
    }

    /** Hidden ([i] 0) or Chosen groups (1, keeping the groups chosen before). */
    private fun pickLive(id: String, i: Int) {
        val p = profiles.list().firstOrNull { it.id == id } ?: return
        save(p.copy(liveGroups = if (i == 0) null else p.liveGroups ?: emptyList()))
    }

    /** Chosen groups' window: Live TV's choice, a note, then each playlist's shown groups as switches under its name. */
    private inner class KidsGroupSwitches(private val panel: SidePanel, private val id: String, data: LiveData) : LongList {
        private val existing = data.existing
        /** Every entry after the first two: a playlist's heading (group null) or one of its groups. */
        private val items: List<Pair<Playlist, ChannelGroup?>> = data.lists.flatMap { (pl, gs) -> listOf(pl to null) + gs.map { pl to it } }

        private fun profile(): Profile? = profiles.list().firstOrNull { it.id == id }

        override val size: Int get() = FIRST_ITEM + items.size

        override fun entry(index: Int): ListEntry = when (index) {
            0 -> ListEntry("live", LIVE, LIVE_CHOICES[1])
            1 -> ListEntry(
                "note",
                "Only these groups show in Live TV for ${profile()?.name.orEmpty()}: the guide, Favorites, All channels, " +
                    "channel up and down, Multiview, search and recent channels.",
                kind = ListEntry.Kind.NOTE,
            )
            else -> items[index - FIRST_ITEM].let { (pl, g) ->
                if (g == null) ListEntry("pl|${pl.id}", pl.name, kind = ListEntry.Kind.HEADING)
                else ListEntry("g|${pl.id}|${g.id}", g.name, SettingsPanels.onOff(profile()?.liveGroups?.contains(GroupRef(pl.id, g.id)) == true), sub = true)
            }
        }

        override fun onClick(index: Int) {
            if (index == 0) {
                FireDialog.choose(activity, LIVE, LIVE_CHOICES, 1, besidePanel = true) { i ->
                    if (i != 1) pickLive(id, i)
                    panel.refresh()
                }
                return
            }
            val g = items.getOrNull(index - FIRST_ITEM)?.takeIf { it.second != null } ?: return
            val p = profile() ?: return
            val ref = GroupRef(g.first.id, g.second!!.id)
            // Groups gone since (deleted, or renamed by the provider) are let go of as the list is saved; one only hidden
            // in Manage groups stays chosen.
            val kept = p.liveGroups.orEmpty().filter { it in existing }
            save(p.copy(liveGroups = if (ref in kept) kept - ref else kept + ref))
            panel.changed(index)
        }
    }

    /** [p] as it is to be kept. A picture whose file is gone (a restore never brings pictures back) is let go of now. */
    private fun save(p: Profile) {
        val fixed = if (p.pic != 0L && !ProfileData.picture(activity, p.id).exists()) p.copy(pic = 0L) else p
        profiles.update(fixed)
    }

    /** The big circle and the name over Edit profile's rows. */
    private fun head(p: Profile): View = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(0, tokens.dp(4), 0, tokens.dp(8))
        val circle = ProfileCircle(activity).apply { set(p, null) }
        ProfileCircle.load(activity, p, 1) { bmp -> circle.set(p, bmp) }
        addView(circle, LinearLayout.LayoutParams(tokens.dp(BIG_DP), tokens.dp(BIG_DP)))
        addView(TextView(activity).apply {
            text = p.name
            setTextColor(ContextCompat.getColor(activity, R.color.text))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            typeface = ResourcesCompat.getFont(activity, R.font.figtree_700)
            gravity = Gravity.CENTER_HORIZONTAL
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = tokens.dp(8)
        })
    }

    private fun smallCircle(p: Profile): ProfileCircle = ProfileCircle(activity).apply {
        set(p, null)
        ProfileCircle.load(activity, p, PICTURE_SAMPLE) { bmp -> set(p, bmp) }
    }

    /** A colour (or the picture) to choose: its white ring shows on the one chosen, and it grows with the ring full while selected. */
    private fun swatch(chosen: Boolean): ProfileCircle = ProfileCircle(activity, ringRoom = tokens.dpf(RING_ROOM_DP)).apply {
        ring = if (chosen) CHOSEN_RING else 0f
        Tokens.focusEffect(this, SWATCH_GROW, null) { has -> ring = if (has) 1f else if (chosen) CHOSEN_RING else 0f }
    }

    /** Use your own picture: the address and QR code for the phone; the picture it sends becomes [id]'s. */
    private fun sendPicture(panel: SidePanel, id: String) {
        PhoneUpload(
            activity,
            title = "Send a picture",
            intro = "Scan with your phone, or open:",
            introNoLink = null,
            note = "Pick a photo. It's made small and kept on this TV.",
            page = picturePage(),
            maxBytes = PICTURE_MAX_BYTES,
            receiving = { "Receiving your picture…" },
            failed = UNREADABLE,
            save = { _, body ->
                savePicture(id, body)
                "Your picture is ready."
            },
            onSaved = { if (panel.isOpen) panel.refresh() },
        ).show()
    }

    /**
     * On the upload's thread: the photo read at about [PhotoFit.DECODE] px, turned upright, its middle square scaled to
     * [PhotoFit.SIDE] px and kept as a small JPEG in private storage that no backup takes ([ProfileData.picture]); then
     * the profile's picture stamp. Throws with [UNREADABLE] for anything that isn't a picture Android can read.
     */
    private fun savePicture(id: String, body: ByteArray) {
        val app = activity.applicationContext
        val upload = File(app.cacheDir, "profile_upload.tmp")
        try {
            upload.writeBytes(body)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(upload.path, bounds)
            check(bounds.outWidth > 0 && bounds.outHeight > 0)
            val sample = ImageFit.sampleSize(bounds.outWidth, bounds.outHeight, PhotoFit.DECODE, PhotoFit.DECODE)
            val source = checkNotNull(BitmapFactory.decodeFile(upload.path, BitmapFactory.Options().apply { inSampleSize = sample }))
            // The file's own form: ExifInterface(InputStream) needs Android 7, and this runs on 5.1 too.
            val turn = PhotoFit.rotation(
                runCatching { ExifInterface(upload.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) }.getOrDefault(1),
            )
            val (left, top, side) = PhotoFit.square(source.width, source.height)
            val size = PhotoFit.SIDE
            val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val scale = size / side.toFloat()
            val m = Matrix().apply {
                setTranslate(-left.toFloat(), -top.toFloat())
                postScale(scale, scale)
                postRotate(turn.toFloat(), size / 2f, size / 2f)
            }
            Canvas(out).drawBitmap(source, m, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
            source.recycle()
            val target = ProfileData.picture(app, id)
            target.parentFile?.mkdirs()
            val temp = File(target.path + ".tmp")
            temp.outputStream().use { check(out.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it)) }
            out.recycle()
            if (!temp.renameTo(target)) {
                target.delete()
                check(temp.renameTo(target))
            }
        } catch (e: Throwable) {
            throw IllegalStateException(UNREADABLE)
        } finally {
            upload.delete()
        }
        val p = profiles.list().firstOrNull { it.id == id }
        // Deleted while its picture was on its way: the picture goes too.
        if (p == null) ProfileData.picture(app, id).delete() else profiles.update(p.copy(pic = System.currentTimeMillis()))
    }

    companion object {
        const val MANAGE = "Manage profiles"
        const val EDIT = "Edit profile"
        const val ADD = "Add profile"
        const val KIDS = "Kids profile"
        /** Edit profile's heading over Kids profile and its Live TV. */
        private const val KIDS_HEADING = "Kids"
        private const val LIVE = "Live TV"
        private val LIVE_CHOICES = listOf("Hidden", "Chosen groups")
        /** Kids Live TV's window: its choice and note come before the playlists and groups. */
        private const val FIRST_ITEM = 2
        const val ASK = "Ask every time"
        private const val SHOWN = "Shown"
        private const val HIDDEN = "Hidden"
        const val UNREADABLE = "That picture couldn't be read. Try a JPEG or PNG."

        /** The circles in Manage profiles' rows, Edit profile's big one, and the colours to choose. */
        private const val SMALL_DP = 28
        private const val BIG_DP = 96
        private const val SWATCH_DP = 34
        private const val SWATCH_GAP_DP = 6
        private const val RING_ROOM_DP = 3f
        private const val SWATCH_GROW = 1.15f
        private const val CHOSEN_RING = 0.55f
        /** The saved 320 px picture at a small circle's size. */
        private const val PICTURE_SAMPLE = 4
        private const val JPEG_QUALITY = 85
        private const val PICTURE_MAX_BYTES = 15 * 1024 * 1024

        // accept: an iPhone then sends a JPEG rather than its own HEIC.
        private fun picturePage() = """
<!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1">
<title>FirePlayer picture</title>
<style>
body{margin:0;min-height:100vh;display:flex;align-items:center;justify-content:center;background:#0b0e12;color:#f4f2ee;font:16px -apple-system,system-ui,sans-serif}
.card{width:min(88vw,380px);padding:28px 24px;border-radius:20px;background:#15191f;border:1px solid #ffffff1f;text-align:center}
h1{font-size:20px;margin:0 0 8px}p{color:#c9cdd0;margin:0 0 22px;line-height:1.4}
label{display:block;padding:14px;border-radius:12px;background:${Accent.shades.css};color:#fff;font-weight:600}
input{display:none}#s{margin-top:16px;color:#c9cdd0;min-height:22px}
</style></head><body><div class="card"><h1>Send a picture</h1>
<p>Pick a photo. FirePlayer makes it small and keeps it only on your TV.</p>
<label>Choose a photo<input id="f" type="file" accept="image/jpeg,image/png,image/webp"></label><div id="s"></div></div>
<script>
const s=document.getElementById('s');
document.getElementById('f').onchange=async e=>{const f=e.target.files[0];if(!f)return;s.textContent='Sending…';
try{const r=await fetch('/upload?name=picture',{method:'POST',body:f});
s.textContent=r.ok?'Done. Look at your TV.':await r.text();}catch(x){s.textContent='Couldn\'t reach the TV.';}};
</script></body></html>
""".trimIndent()
    }
}
