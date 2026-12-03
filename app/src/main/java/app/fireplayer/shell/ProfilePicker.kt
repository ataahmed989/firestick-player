package app.fireplayer.shell

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import app.fireplayer.R
import app.fireplayer.profiles.Profile
import app.fireplayer.profiles.ProfileRules
import app.fireplayer.ui.Buttons
import app.fireplayer.ui.ProfileCircle

/**
 * "Who's watching?": the FirePlayer mark at the top left, the question, one row of the profiles' round pictures with
 * their names under them (and an "Add profile" circle while there's room for one more), then "Manage profiles". No
 * other words. It covers the whole screen on the app's dark surface; the settings window and small windows open over it.
 *
 * Left and Right move along the row (never round), Down goes to Manage profiles and Up comes back to the circle left
 * last. The selected circle grows a little and gets the white ring, and its name turns white. Back is the screen's
 * ([HomeActivity][app.fireplayer.HomeActivity] closes it, or leaves the app when it was shown at the start).
 */
@SuppressLint("ViewConstructor")
class ProfilePicker(
    context: Context,
    private val t: Tokens,
    private val onPick: (String) -> Unit,
    private val onAdd: () -> Unit,
    private val onManage: () -> Unit,
) : FrameLayout(context) {

    private val row = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        clipChildren = false
        clipToPadding = false
    }
    private val manage: TextView = Buttons.textPill(context, t, "Manage profiles", TextStyle(16f, TextStyle.Weight.SEMIBOLD), 22f, 10f)
    /** The circles from the left (the profiles', then Add profile's) and the profile each is (null: Add profile). */
    private val circles = ArrayList<Pair<ProfileCircle, String?>>()
    /** The circle selected last, for Up from Manage profiles. */
    private var lastCircle = 0
    /** The pictures decoded for the circles, by profile and picture stamp: kept while the picker shows, let go with it. */
    private val pictures = HashMap<String, Pair<Long, Bitmap?>>()
    private var released = false

    init {
        setBackgroundColor(t.panelFill or (0xFF shl 24))
        // Touches stay here: nothing under the picker is pressed by mistake.
        isClickable = true
        clipChildren = false

        // The rail's brand: its mark and name, the same size.
        val brand = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            addView(ImageView(context).apply { setImageResource(R.drawable.ic_brand) }, LinearLayout.LayoutParams(t.dp(RailShape.MARK_WIDE_DP), t.dp(RailShape.MARK_WIDE_DP)))
            addView(t.label(context, RailShape.NAME_SP, t.bold).apply { text = "FirePlayer" }, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { leftMargin = t.dp(12) })
        }
        addView(brand, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START).apply {
            leftMargin = t.dp(BRAND_SIDE_DP)
            topMargin = t.dp(BRAND_TOP_DP)
        })

        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            clipChildren = false
            clipToPadding = false
        }
        column.addView(t.label(context, 32f, t.bold).apply { text = "Who's watching?" }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { bottomMargin = t.dp(TITLE_GAP_DP) })
        column.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        manage.setOnClickListener { onManage() }
        Tokens.focusEffect(manage, Tokens.GROW_PILL, null)
        manage.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_UP) focusCircle(lastCircle)
            keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_DOWN ||
                keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
        }
        column.addView(manage, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = t.dp(MANAGE_GAP_DP)
        })
        addView(column, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER))
    }

    /**
     * Shows [list] (made again for a change: added, renamed, a new picture, deleted). Selection stays on the circle it
     * was on, by profile, while it's still there; [focus] moves it to that profile's circle.
     */
    fun show(list: List<Profile>, focus: String? = null) {
        val had = circles.indexOfFirst { it.first.hasFocus() }.takeIf { it >= 0 }?.let { circles[it].second ?: ADD }
        row.removeAllViews()
        circles.clear()
        val gap = t.dp(ITEM_GAP_DP)
        for (p in list) addItem(p.name, p.id, p).layoutParams.let { (it as LinearLayout.LayoutParams).leftMargin = if (circles.size > 1) gap else 0 }
        if (ProfileRules.canAdd(list.size)) addItem("Add profile", null, null).layoutParams.let { (it as LinearLayout.LayoutParams).leftMargin = if (circles.size > 1) gap else 0 }
        // Pictures no longer shown go.
        pictures.keys.retainAll(list.map { it.id }.toSet())
        val target = focus ?: had
        if (target != null) {
            val i = circles.indexOfFirst { (it.second ?: ADD) == target }
            focusCircle(if (i >= 0) i else ProfileRules.firstFocus(list, focus))
        }
    }

    private fun addItem(name: String, id: String?, p: Profile?): View {
        val item = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            clipChildren = false
            clipToPadding = false
        }
        val room = t.dpf(RING_ROOM_DP)
        val circle = ProfileCircle(context, ringRoom = room, asAdd = p == null).apply {
            isFocusable = true
            contentDescription = name
        }
        if (p != null) showPicture(circle, p)
        val label = t.label(context, NAME_SP, t.regular, t.textMuted).apply {
            text = name
            gravity = Gravity.CENTER_HORIZONTAL
        }
        val index = circles.size
        circles += circle to id
        Tokens.focusEffect(circle, Tokens.GROW_CIRCLE, null) { has ->
            circle.ring = if (has) 1f else 0f
            label.setTextColor(if (has) Color.WHITE else t.textMuted)
            if (has) lastCircle = index
        }
        circle.setOnClickListener { if (id != null) onPick(id) else onAdd() }
        circle.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN) when (keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> if (index > 0) focusCircle(index - 1)
                KeyEvent.KEYCODE_DPAD_RIGHT -> if (index < circles.size - 1) focusCircle(index + 1)
                KeyEvent.KEYCODE_DPAD_DOWN -> manage.requestFocus()
            }
            keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_DOWN ||
                keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
        }
        val size = t.dp(CIRCLE_DP) + 2 * room.toInt()
        item.addView(circle, LinearLayout.LayoutParams(size, size))
        item.addView(label, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = t.dp(NAME_GAP_DP) - room.toInt()
        })
        // A kids profile says so under its name (the items are top-aligned: the circles stay in one line).
        if (p?.kids == true) item.addView(t.label(context, KIDS_SP, t.regular, t.textMuted).apply {
            text = "Kids"
            gravity = Gravity.CENTER_HORIZONTAL
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        row.addView(item, LinearLayout.LayoutParams(t.dp(ITEM_DP), LinearLayout.LayoutParams.WRAP_CONTENT))
        return item
    }

    /** [p]'s picture on [circle]: the one decoded already for its stamp, or its colour and initials until it's decoded. */
    private fun showPicture(circle: ProfileCircle, p: Profile) {
        val kept = pictures[p.id]?.takeIf { it.first == p.pic }
        circle.set(p, kept?.second)
        if (kept != null || p.pic == 0L) return
        ProfileCircle.load(context, p, 1) { bmp ->
            if (released) return@load
            pictures[p.id] = p.pic to bmp
            if (circle.isAttachedToWindow) circle.set(p, bmp)
        }
    }

    /** Selection on circle [i] (kept within the row). */
    fun focusCircle(i: Int) {
        circles.getOrNull(i.coerceIn(0, (circles.size - 1).coerceAtLeast(0)))?.first?.requestFocus()
    }

    /** Selection on [id]'s circle (or the first, if it isn't there). */
    fun focusProfile(id: String?) {
        focusCircle(circles.indexOfFirst { it.second == id }.coerceAtLeast(0))
    }

    /** Selection back on Manage profiles (its window closed). */
    fun focusManage() {
        manage.requestFocus()
    }

    /** The pictures go with the picker (removed from the screen). */
    fun release() {
        released = true
        for ((circle, _) in circles) circle.animate().cancel()
        manage.animate().cancel()
        pictures.clear()
    }

    private companion object {
        const val ADD = "+"
        const val BRAND_SIDE_DP = 40
        const val BRAND_TOP_DP = 24
        const val TITLE_GAP_DP = 40
        const val MANAGE_GAP_DP = 48
        /** A circle, the room round it for its ring, and its column (so names up to the column's width show whole). */
        const val CIRCLE_DP = 96
        const val RING_ROOM_DP = 3f
        /** 136 + 6: the circles' edges 40 dp apart. Six columns (five profiles and Add profile): 846 dp, inside 960. */
        const val ITEM_DP = 136
        const val ITEM_GAP_DP = 6
        const val NAME_SP = 18f
        const val NAME_GAP_DP = 12
        const val KIDS_SP = 13f
    }
}
