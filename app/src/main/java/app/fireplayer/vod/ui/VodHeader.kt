package app.fireplayer.vod.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.ComposeShader
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import app.fireplayer.R
import app.fireplayer.data.Prefs
import app.fireplayer.shell.Tokens
import app.fireplayer.ui.Buttons
import app.fireplayer.ui.DrawnSpan
import app.fireplayer.ui.Glass
import app.fireplayer.ui.ImageLoader
import app.fireplayer.ui.InfoPods
import app.fireplayer.vod.Cancel
import app.fireplayer.vod.Card
import app.fireplayer.vod.Title
import app.fireplayer.vod.data.TitleFacts
import app.fireplayer.vod.data.type
import app.fireplayer.ui.Perf
import kotlin.math.min

/**
 * A page's banner ([VodSizes.HEADER_H]; My List's 186): the title's picture, sharp ([HeaderArt]), in a box at the
 * card's right with its left edge eased into the dark side ([VodSizes.backdropW]), under a separate dark shading
 * ([Shade]: round the words at the top left and down behind the buttons, the rest of the picture left clear), and on
 * it, at the top left, the title as its logo ([HeaderTitle]; its name where it has none), a facts line (12.5 sp: year,
 * genres, rating, length) and two lines of story; at the bottom left the Watch now and Details buttons ([actions]);
 * and, centred near the bottom, dots for the rotation. A fine outline is drawn over the picture ([Glass.edge]).
 *
 * Home's banner has two widths: beside Recent channels, and narrower beside the live picture's 16:9 window
 * ([VodSizes.homeHeaderW]). It changes from one to the other in one motion with nothing laid out on the way
 * ([drawAt]: its surface is drawn to a moving right edge, its picture's box and dots move with it, its words fade out),
 * and is laid out once for the new width at the end ([setNarrow]), its words fading back in ([veilWords]).
 *
 * While idle it goes through the page's feed (Top 10, or Popular's first 10) every few seconds ([HeaderRotation];
 * Settings › Home Header › Time on each title, 8 s by default), the words and the logo fading out and in together
 * and the picture crossfading; while focus is in the page's Continue row it shows the chosen card's title instead (only there: [HeaderFollow]; the page decides): the words at once, the
 * picture half a second later (so a held D-pad decodes nothing). With focus on one of its buttons it goes on turning
 * once no key has been pressed for that long; the buttons act on the title whose words are showing ([shownCard],
 * [HeaderPress]); Up there moves on to the next title at once ([stepUp]). Its words have fixed boxes, so new ones
 * only redraw them. The buttons' keys go to the page ([Listener]).
 *
 * A title made from TMDB's lists (a service's rows; My List entries added from them) has only its year and story: its
 * other facts (a series' years, genres, rating, length) are asked for once ([completeFacts], the page's repository),
 * ahead for the feed's titles and the page's ([askFacts]), and the facts line changes in place when they come. So is
 * the story of a title Cinemeta has none for, and every title's parental rating ([findRating]), shown after the year as
 * the details window's badge.
 *
 * On every page with a banner ([hero]) its picture is the page's full-bleed hero ([VodSizes.heroH],
 * [HeaderArt.ArtSpec.HERO]): it and its shading are the page's to lay out behind its rows ([heroViews], [placeHero]),
 * across the whole page from the screen's top, scrolling with the banner ([scrollHero]). The shading fades in across
 * the banner's left edge ([VodSizes.headerShadeRamp]), so the page's background meets it there with no line.
 *
 * Home's, Movies' and TV Shows' banners narrow beside the live picture at the top right ([narrowW]): Home's beside
 * Recent channels' place, the others from the content's left ([VodSizes.pipHeaderW]). My List's, a service's and a
 * studio's keep their whole width under it ([pipOverAt]): only their dots move clear of its window, and their hero
 * darkens towards it ([HeaderArt.setSideShare]). Either way the hero's middle moves to the screen's centre as it comes
 * ([VodSizes.heroShift]), and all of it moves back as it goes, in the same motion ([drawAt]).
 */
@SuppressLint("ViewConstructor")
class VodHeader(
    context: Context,
    private val t: Tokens,
    /** Its width, dp (Home's: beside Recent channels). */
    private val wideW: Float,
    private val heightDp: Float = VodSizes.HEADER_H,
    /** Whether it has the Watch now and Details buttons (My List's follows the chosen poster and has none). */
    private val actions: Boolean = true,
    /** Its width beside the live picture ([setNarrow], [drawAt]); the same as [wideW] where it never narrows. */
    private val narrowW: Float = wideW,
    /** The picture is the page's full-bleed hero ([placeHero]): every page's banner now. */
    private val hero: Boolean = false,
    /**
     * Where the live picture's window starts over the banner, dp from its left edge, on a page whose banner keeps its
     * width under it ([app.fireplayer.live.ui.PipRules.Banner.UNDER]: My List's, a service's, a studio's): as the
     * window comes its dots move left of it ([VodSizes.pipOverDotsX]) and its hero darkens towards it
     * ([VodSizes.pipOverShade]). Null where the banner narrows beside the window instead ([narrowW]).
     */
    private val pipOverAt: Float? = null,
) : FrameLayout(context) {

    /** The width it's laid out at now, dp. */
    private var cardW = wideW

    enum class Button { WATCH, DETAILS }

    interface Listener {
        /** Focus came to the banner's buttons, or left them altogether. */
        fun onHeaderFocus(has: Boolean)
        fun onHeaderKey(button: Button, keyCode: Int, event: KeyEvent): Boolean
        /** The banner has no title left to show while one of its buttons holds focus: focus must move on first. */
        fun onHeaderEmptied()
    }

    var listener: Listener? = null

    private val main = Handler(Looper.getMainLooper())
    private val prefs = Prefs(context)
    /** Its idle time read from Settings at the start of each wait: a change applies from the next one. */
    private val rotation = HeaderRotation(everyMs = { HeaderIdle.ms(prefs.headerIdleSec) })
    private var feed: List<Title> = emptyList()
    /** The feed's logos have been asked for ahead ([fetchLogosAhead]). */
    private var logosAhead = false
    private var following: Card? = null

    /** Whether anything else (a window, the settings window) asks it to hold still; asked at each turn. */
    var blocked: () -> Boolean = { false }

    /** Completes a title's facts ([app.fireplayer.vod.VodRepository.headerTitle]); null: shown as they are. */
    var completeFacts: ((Title, (Title) -> Unit) -> Cancel?)? = null
    /** Titles with their facts completed, by kind and id: shown so from then on. */
    private val withFacts = HashMap<String, Title>()
    /** Titles whose facts were asked for (answered or not: asked once while the banner holds its pictures). */
    private val factsAsked = HashMap<String, Cancel?>()

    /** Finds a title's parental rating ([app.fireplayer.vod.VodRepository.ageRating]); null: none is shown. */
    var findRating: ((Title, (String) -> Unit) -> Cancel?)? = null
    /** Parental ratings known, by kind and id ("" for none): shown so from then on. */
    private val ratings = HashMap<String, String>()
    /** Titles whose rating was asked for (answered or not: asked once while the banner holds its pictures). */
    private val ratingsAsked = HashMap<String, Cancel?>()

    /**
     * The picture fills the card, or is a box at its right whose left edge is eased away (every page's card now; at
     * both of Home's widths the same box, so the picture isn't decoded again as it changes).
     */
    private val whole = VodSizes.backdropW(wideW) >= wideW
    private val art = HeaderArt(context, if (hero) HeaderArt.ArtSpec.HERO else HeaderArt.ArtSpec.BANNER)

    /**
     * Borderless and full-bleed: no card behind it (no surface, outline or backing in either look); its picture, the
     * size it always was, melts into the page at its left edge, at its right beside Home's window ([setArtRightFade])
     * and at its bottom, and on Home, Movies and TV Shows reaches up to the screen's top ([liftArt]).
     */
    private var artRightFade = 0f

    private fun applyArtEdges() {
        // The hero's fades are baked into it.
        if (hero) return
        art.setClearFades(if (whole) 0f else VodSizes.BANNER_FADE_LEFT_TO, artRightFade, VodSizes.BANNER_FADE_BOTTOM)
    }

    /** The share of the picture eased away at its right: beside Home's window; 0 where it meets the screen's edge. */
    fun setArtRightFade(share: Float) {
        if (artRightFade == share) return
        artRightFade = share
        applyArtEdges()
    }

    private val shade = Shade(context, t, wideW)

    /** The hero's picture and its shading, for the page to lay out behind its rows ([placeHero]); none for other banners. */
    val heroViews: List<View> get() = if (hero) listOf(art, shade) else emptyList()
    /** Whether Home's window is beside the hero (its frame then moves with the live picture's coming: [drawAt]). */
    private var heroWindow = false

    /**
     * The hero laid out by the page ([heroViews]: from the page's top left, its width, [VodSizes.heroH] tall), the
     * banner's top left [cardLeft], [cardTop] px from there; [window]: Home's window is beside it.
     */
    fun placeHero(cardLeft: Int, cardTop: Int, window: Boolean) {
        if (!hero) return
        heroWindow = window
        shade.bleedFrom(cardLeft.toFloat(), cardTop.toFloat())
        pipOverAt?.let { at ->
            art.setSideShade(cardLeft + t.dpf(at - VodSizes.PIP_SHADE_BEFORE), cardLeft + t.dpf(at + VodSizes.PIP_SHADE_INTO))
        }
        moveHero(drawnShare)
    }

    /** How far the top right was drawn towards the live picture's layout last ([drawAt]): 0 without it, 1 with it. */
    private var drawnShare = 0f

    /** The dots' box beside the live picture: left of its window over the banner, or at the narrowed banner's right. */
    private val dotsBeside: Float = pipOverAt?.let { VodSizes.pipOverDotsX(it) } ?: VodSizes.headerDotsX(narrowW)

    /** The hero's frame for Home's top right [p] of the way to the live picture's layout ([VodSizes.heroShift]). */
    private fun moveHero(p: Float) {
        // In the hero's own place: it starts at the page's left edge, right of the rail's strip.
        val left = t.dpf(VodSizes.heroShift(heroWindow, p) - VodSizes.RAIL)
        // Its decoded band's shape: the top of the 16:9 frame, all that's ever seen of it.
        art.moveFrame(left, 0f, left + t.dpf(VodSizes.HERO_FRAME_W), t.dpf(VodSizes.HERO_FRAME_H * VodSizes.ART_BAND))
    }

    /** The page scrolled [px] down: the hero goes up with the banner (translations only). */
    fun scrollHero(px: Float) {
        if (!hero) return
        val y = -px
        if (art.translationY != y) {
            art.translationY = y
            shade.translationY = y
        }
    }

    /**
     * The live picture's place on Home, in the page at rest ([rect], null: it isn't there), its corners [radius] round,
     * only below [cutAbove] (where the page has taken it up to): the hero leaves it clear (the picture is behind the
     * window). Drawing only.
     */
    fun setHeroHole(rect: android.graphics.RectF?, radius: Float, cutAbove: Float) {
        if (!hero) return
        art.setHole(rect, radius, cutAbove)
        // The shading round the words reaches under the window where the banner keeps its width under it.
        shade.setHole(rect, radius, cutAbove)
    }

    /** The hero shows and hides with the page's rows. */
    fun heroVisibility(v: Int) {
        if (!hero) return
        art.visibility = v
        shade.visibility = v
    }

    /**
     * The card's surface (glass or classic) and, over everything, its glass outline: drawn here rather than as the
     * view's background and foreground, so they can be drawn to the moving right edge ([DrawnSpan], [drawAt]).
     */
    private var surface: Drawable? = null
    private var outline: Drawable? = null
    /** How much wider (px; narrower below 0) the card is drawn than it's laid out: 0 at rest. */
    private var drawnShift = 0f
    private val backingNow = RectF()

    /**
     * The card left of the picture's box, in the one colour the picture's left edge is eased into ([HeaderArt.leftFade],
     * [Glass.windowSolid]: the card's glass over the wallpaper): the see-through panel there would meet that colour in a
     * faint line where the box begins. It reaches two corners' width under the box, so it's whole behind the picture's
     * own rounded corners.
     */
    private val backing = RectF()
    private val backingPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var backingRadius = 0f

    /** Fades as one without an offscreen layer: its texts don't overlap. */
    private val words = object : LinearLayout(context) {
        override fun hasOverlappingRendering() = false
    }.apply { orientation = LinearLayout.VERTICAL }

    /**
     * The words' own fade while the card changes width ([veilWords]), apart from the rotation's (on [words]), so
     * neither undoes the other. The whole card, so the words move inside it as they always did ([setHiddenTop]).
     */
    private val veil = object : FrameLayout(context) {
        override fun hasOverlappingRendering() = false
    }

    /**
     * The words' fade while the page lifts the card further than they can move clear of the cut ([setHiddenTop]), apart
     * from the other two fades.
     */
    private val cutFade = object : FrameLayout(context) {
        override fun hasOverlappingRendering() = false
    }

    /**
     * The facts and the story, under the title: on a banner that [keepsTitle] they fade as one while the title stays
     * ([setHiddenTop]), without an offscreen layer (they don't overlap).
     */
    private val factsAndStory = object : LinearLayout(context) {
        override fun hasOverlappingRendering() = false
    }.apply { orientation = LinearLayout.VERTICAL }

    /**
     * Whether the banner keeps its title as the page lifts it to show a first row of posters (the pages that open on
     * their banner, [app.fireplayer.vod.data.Services.startsOnBanner]; the user's request of 2026-12-11): the title stays
     * whole in the room above the buttons, the facts and story fade out. Elsewhere all the words fade as before.
     */
    var keepsTitle = false

    /** The words' column: the title's box, the facts and the story are all this wide. */
    private var textW = t.dp(VodSizes.storyW(cardW))
    /** The logo's box is the same at both of Home's widths ([VodSizes.headerLogoW]): made once. */
    private val title = HeaderTitle(context, t, wideW)
    /** The facts under the title, a rounded pod each ([InfoPods]): only whole pods show, the last ones going first. */
    private val facts = InfoPods(context, t, VodSizes.HEADER_PODS, solid = true)
    private val story = t.label(context, VodSizes.STORY).apply {
        // Always two lines, in a box two lines tall (see init): new words never change its height, so they're only
        // redrawn (a wrapped height would lay the page out again whenever one line became two).
        setLines(VodSizes.HEADER_STORY_LINES)
    }
    /**
     * Watch now and Details: at rest the rail's glass over the picture behind them, as the rail is, in the glass look
     * (Rail, cards & header's settings), and the rail's solid fill in the classic look.
     */
    private val pillSpec = Buttons.PillSpec(
        height = VodSizes.HEADER_BUTTON_H,
        pad = VodSizes.HEADER_BUTTON_PAD,
        text = VodSizes.HEADER_BUTTON,
        icon = VodSizes.HEADER_BUTTON_ICON,
        iconGap = VodSizes.HEADER_BUTTON_ICON_GAP,
        classic = R.drawable.bg_pill_matte_solid,
    )
    private val watch = Buttons.ActionPill(context, t, pillSpec).apply { set(WATCH_NOW, R.drawable.ic_play) }
    private val details = Buttons.ActionPill(context, t, pillSpec).apply { set(DETAILS, null) }
    private val buttons = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        clipChildren = false
        visibility = INVISIBLE
    }
    private val dots = Dots(context, t)
    /** What the words show now: the buttons act on it. */
    private var shown: Title? = null
    /** The followed Continue card's line for its facts (its episode), with [shown]. */
    private var shownCaption: String? = null

    init {
        clipChildren = true
        setWillNotDraw(false)
        // The hero's are the page's to lay out ([heroViews]).
        if (!hero) {
            addView(art)
            addView(shade)
        }
        // The bench build's "noshadow" flag: none, to measure what it costs.
        val shadow = if (Perf.noShadow) 0f else t.dpf(VodSizes.HEADER_TEXT_SHADOW)
        val shadowDy = t.dpf(VodSizes.HEADER_TEXT_SHADOW_DY)
        story.setShadowLayer(shadow, 0f, shadowDy, VodSizes.HEADER_TEXT_SHADOW_COLOR)
        // The pods' glass draws its soft shadow a little past them.
        words.clipChildren = false
        words.clipToPadding = false
        words.addView(title, LinearLayout.LayoutParams(textW, t.dp(VodSizes.HEADER_TITLE_H)))
        factsAndStory.clipChildren = false
        factsAndStory.clipToPadding = false
        factsAndStory.addView(facts, LinearLayout.LayoutParams(textW, t.dp(VodSizes.HEADER_PODS_H)))
        factsAndStory.addView(story, LinearLayout.LayoutParams(textW, story.lineHeight * VodSizes.HEADER_STORY_LINES).apply { topMargin = t.dp(VodSizes.HEADER_STORY_GAP) })
        words.addView(factsAndStory, LinearLayout.LayoutParams(textW, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = t.dp(VodSizes.HEADER_FACTS_GAP) })
        // The words at the card's top left, whatever its height; the buttons at its bottom left.
        cutFade.addView(words, LayoutParams(textW, LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.TOP or Gravity.START
            leftMargin = t.dp(VodSizes.HEADER_INSET)
            topMargin = t.dp(VodSizes.HEADER_TOP)
        })
        veil.addView(cutFade, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(veil, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        if (actions) {
            buttons.addView(watch, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, t.dp(VodSizes.HEADER_BUTTON_H)))
            buttons.addView(details, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, t.dp(VodSizes.HEADER_BUTTON_H)).apply {
                leftMargin = t.dp(VodSizes.HEADER_BUTTON_GAP)
            })
            // The row reaches the card's left and bottom edges round the pills (as padding, not margins): the card clips
            // each of its parts to that part's own bounds, and a focused pill's growth, glow and shadow lie outside
            // the pill. Inside the row's padding they are drawn whole.
            buttons.clipToPadding = false
            buttons.setPadding(
                t.dp(VodSizes.HEADER_INSET), t.dp(VodSizes.HEADER_BUTTON_ROOM), t.dp(VodSizes.HEADER_INSET), t.dp(VodSizes.HEADER_BUTTONS_BOTTOM),
            )
            addView(buttons, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.BOTTOM or Gravity.START
            })
            for ((which, pill) in listOf(Button.WATCH to watch, Button.DETAILS to details)) {
                Tokens.focusEffect(pill, Tokens.GROW_PILL, null) { has -> onButtonFocus(has) }
                pill.setOnKeyListener { _, keyCode, event ->
                    // Any key here: the wait for the next title starts again.
                    rotation.key(now())
                    schedule()
                    listener?.onHeaderKey(which, keyCode, event) ?: false
                }
            }
        }
        addView(dots, LayoutParams(t.dp(VodSizes.DOTS_W), t.dp(VodSizes.DOTS_H)).apply {
            gravity = Gravity.BOTTOM or Gravity.START
            leftMargin = t.dp(VodSizes.headerDotsX(cardW))
            bottomMargin = t.dp(VodSizes.DOTS_BOTTOM)
        })
        applyLook()
    }

    /**
     * The look's surface: a glass panel with its outline drawn over the picture, or the classic dark one with the
     * picture 1 dp inside its border. The picture and the shading follow the card's corners.
     */
    fun applyLook() {
        surface?.callback = null
        outline?.callback = null
        // Borderless in both looks: the page shows round the words, the picture melts into it.
        surface = null
        outline = null
        placeParts()
        watch.applyLook()
        details.applyLook()
        facts.applyLook()
    }

    /** The picture, the shading and the backing for the width it's laid out at ([cardW]). */
    private fun placeParts() {
        // Borderless: the picture flush with the banner's right edge, square, at the size it always had; nothing
        // behind the words but the page.
        art.radius = 0f
        shade.radius = 0f
        if (hero) {
            moveHero(drawnShare)
        } else {
            val h = t.dp(heightDp)
            val artW = t.dp(VodSizes.backdropW(cardW))
            place(art, artW, h, 0)
            place(shade, t.dp(cardW), h, 0)
        }
        backingRadius = 0f
        backing.setEmpty()
        applyArtEdges()
        invalidate()
    }

    override fun draw(canvas: Canvas) {
        val right = width + drawnShift
        surface?.let { drawSurface(canvas, it, right) }
        super.draw(canvas)
        outline?.let { drawSurface(canvas, it, right) }
    }

    private fun drawSurface(canvas: Canvas, d: Drawable, right: Float) {
        val b = d.bounds
        if (b.left != 0 || b.top != 0 || b.right != width || b.bottom != height) d.setBounds(0, 0, width, height)
        DrawnSpan.draw(canvas, d, 0f, right)
    }

    override fun verifyDrawable(who: Drawable): Boolean = who === surface || who === outline || super.verifyDrawable(who)

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (backing.isEmpty) return
        // It ends under the picture's box, so it moves with it.
        backingNow.set(backing)
        backingNow.right += drawnShift
        backingPaint.color = Glass.windowSolid
        if (backingNow.right > backingNow.left) canvas.drawRoundRect(backingNow, backingRadius, backingRadius, backingPaint)
    }

    // ---- Home's two widths ---------------------------------------------------------------------------------------

    /**
     * Drawn [p] of the way from its width beside Recent channels (0) to its width beside the live picture (1),
     * whatever width it's laid out at: the surface's right edge, the picture's box and the backing that move with it,
     * the shading (its oval round the words easing to the new width's) and the dots. Translations and drawing only.
     */
    fun drawAt(p: Float) {
        drawnShare = p
        val shift = VodSizes.mix(t.dp(wideW).toFloat(), t.dp(narrowW).toFloat(), p) - t.dp(cardW)
        val dotsAt = VodSizes.mix(t.dp(VodSizes.headerDotsX(wideW)).toFloat(), t.dp(dotsBeside).toFloat(), p)
        val shadeX = VodSizes.mix(VodSizes.headerShadeX(wideW), VodSizes.headerShadeX(narrowW), p)
        dots.translationX = dotsAt - t.dp(VodSizes.headerDotsX(cardW))
        // The hero's middle moves towards the screen's centre as the live picture comes (and, under its window, the
        // hero darkens towards it); the banner's box moves with its right edge.
        if (hero) {
            moveHero(p)
            if (pipOverAt != null) art.setSideShare(p)
        } else {
            art.translationX = shift
        }
        shade.drawAs(shift, shadeX / VodSizes.headerShadeX(cardW))
        // Drawn wider than it's laid out, the shading reaches past its own bounds.
        clipChildren = shift <= 0f
        if (drawnShift != shift) {
            drawnShift = shift
            invalidate()
        }
    }

    /** Laid out beside the live picture ([narrow]) or beside Recent channels: once, as a motion between them ends. */
    fun setNarrow(narrow: Boolean) {
        val w = if (narrow) narrowW else wideW
        if (w == cardW) return
        cardW = w
        textW = t.dp(VodSizes.storyW(w))
        for (v in listOf(words, title, factsAndStory, facts, story)) {
            val lp = v.layoutParams
            lp.width = textW
            v.layoutParams = lp
        }
        (dots.layoutParams as LayoutParams).let {
            it.leftMargin = t.dp(VodSizes.headerDotsX(w))
            dots.layoutParams = it
        }
        shade.cardW = w
        shade.refit()
        // A wide banner's logo drawn at Home's size beside the picture (its column is narrower than its box).
        title.fitTo(VodSizes.headerLogoW(w) / VodSizes.headerLogoW(wideW))
        layoutParams?.let {
            it.width = t.dp(w)
            layoutParams = it
        }
        placeParts()
        // The pods that fit the new column show (the pods work that out as they're laid out at its width).
        facts.set(factsOf(shown, shownCaption))
    }

    /**
     * The words fade out while the card changes width ([hidden]) and back in once it's laid out for the new one; a
     * banner that keeps its width under the live picture ([narrowW] its width) keeps its words as they are.
     */
    fun veilWords(hidden: Boolean, animate: Boolean) {
        val to = if (hidden && narrowW != wideW) 0f else 1f
        veil.animate().cancel()
        if (!animate) {
            veil.alpha = to
            return
        }
        if (veil.alpha != to) veil.animate().alpha(to).setDuration(VodSizes.HEADER_TEXT_FADE_MS).start()
    }

    /** [v] at the card's right, [inset] inside its top and right edges; laid out again only when that changes. */
    private fun place(v: View, w: Int, h: Int, inset: Int) {
        val lp = v.layoutParams as LayoutParams
        if (lp.width == w && lp.height == h && lp.topMargin == inset && lp.rightMargin == inset && lp.gravity == (Gravity.END or Gravity.TOP)) return
        lp.width = w
        lp.height = h
        lp.gravity = Gravity.END or Gravity.TOP
        lp.topMargin = inset
        lp.rightMargin = inset
        v.layoutParams = lp
    }

    // ---- The buttons ---------------------------------------------------------------------------------------------

    /**
     * The title whose words the banner shows, as a card (the Continue card it follows, with its episode): what its
     * buttons act on. While it turns, this changes with the words, in the middle of their fade ([showText]).
     */
    val shownCard: Card? get() = following?.takeIf { it.title.id == shown?.id } ?: shown?.let { Card(it) }

    /**
     * The page has moved the card's top [px] out of view (a first row of posters lifts the page a little): the words
     * move down to stay clear of the cut ([VodSizes.headerWordsShift]), and fade out once they can't
     * ([VodSizes.headerWordsAlpha]). A banner that [keepsTitle] keeps its title, which goes on down to stay under the cut
     * ([VodSizes.headerTitleShift]), the facts and story fading out first ([VodSizes.headerDetailsAlpha]). Translations
     * and alphas only; nothing is laid out.
     */
    fun setHiddenTop(px: Float) {
        val hidden = px / t.density
        val y = t.dpf(VodSizes.headerWordsShift(hidden))
        if (words.translationY != y) words.translationY = y
        val a = if (keepsTitle) VodSizes.headerTitleAlpha(hidden) else VodSizes.headerWordsAlpha(hidden)
        if (cutFade.alpha != a) cutFade.alpha = a
        val titleY = if (keepsTitle) t.dpf(VodSizes.headerTitleShift(hidden)) else 0f
        if (title.translationY != titleY) title.translationY = titleY
        val d = if (keepsTitle) VodSizes.headerDetailsAlpha(hidden) else 1f
        if (factsAndStory.alpha != d) factsAndStory.alpha = d
    }

    /** Whether one of the buttons has focus. */
    val hasButtonFocus: Boolean get() = watch.isFocused || details.isFocused

    /** Focus to [button]; false when the banner shows no title (or has no buttons). */
    fun focusButton(button: Button): Boolean {
        if (!actions || shown == null || buttons.visibility != VISIBLE) return false
        return (if (button == Button.WATCH) watch else details).requestFocus()
    }

    private val buttonsLeft = Runnable {
        if (hasButtonFocus) return@Runnable
        rotation.leaveButtons(now())
        schedule()
        listener?.onHeaderFocus(false)
    }

    private fun onButtonFocus(has: Boolean) {
        main.removeCallbacks(buttonsLeft)
        if (!has) {
            // To the other button: that one takes over at once. Elsewhere: the rotation's full wait starts again.
            main.post(buttonsLeft)
            return
        }
        // From one button to the other: the key that did it has started the wait again already.
        if (rotation.onButtons) return
        // It goes on turning here, after a full wait with no key pressed.
        rotation.focusButtons(now())
        schedule()
        listener?.onHeaderFocus(true)
    }

    // ---- The feed and the title followed -----------------------------------------------------------------------------

    /** The page's idle titles (up to 10). The title on screen stays when it's still among them. */
    fun setFeed(titles: List<Title>) {
        val list = titles.take(MAX_FEED)
        if (list.map { it.id } == feed.map { it.id }) {
            feed = list
            return
        }
        val showing = feed.getOrNull(rotation.index)?.id
        feed = list
        logosAhead = false
        fetchLogosAhead()
        rotation.setFeed(list.size, now(), keepIndex = false)
        val keep = list.indexOfFirst { it.id == showing }
        if (keep > 0) rotation.jumpTo(keep, now())
        if (following == null) showFeedTitle(fadeText = false)
        updateDots()
        schedule()
    }

    /** Focus is on [card] in the Continue row: its title shows, the picture after half a second. */
    fun follow(card: Card) {
        following = card
        rotation.follow(now())
        main.removeCallbacks(followArt)
        showText(card.title, card.caption)
        updateDots()
        // No turn while it follows, unless focus is on the buttons.
        schedule()
        main.postDelayed(followArt, FOLLOW_ART_MS)
    }

    /** The Continue card the banner follows (its title, episode and line), or null while it shows its feed. */
    val followed: Card? get() = following

    /**
     * The Continue card followed, as the row has it now (the row read again with focus out of it: on Watch now, back
     * from the episode it played): the same title at its new episode and time left. The words' line and what the buttons
     * act on ([shownCard]) change in place; the picture, the logo and the wait for the next turn stay as they are.
     */
    fun refollow(card: Card) {
        val was = following ?: return
        if (was.title.kind != card.title.kind || was.title.id != card.title.id || was == card) return
        following = card
        val now = shown ?: return
        if (now.id != card.title.id) return
        shownCaption = card.caption
        facts.set(factsOf(now, card.caption))
    }

    /** Focus left the Continue row: back to the feed's title, the wait for the next one starting again. */
    fun unfollow() {
        if (following == null) return
        following = null
        main.removeCallbacks(followArt)
        rotation.unfollow(now())
        showFeedTitle(fadeText = false)
        updateDots()
        schedule()
    }

    fun pause() {
        rotation.pause()
        main.removeCallbacks(turn)
        main.removeCallbacks(followArt)
        // The next picture isn't decoded ahead for a hidden, stopped or closed page.
        main.removeCallbacks(warmNext)
    }

    fun resume() {
        if (!rotation.paused) return
        rotation.resume(now())
        // The picture and the logo let go while hidden come back.
        val c = following
        if (c != null) art.show(c.title.background) else feed.getOrNull(rotation.index)?.let { art.show(it.background) }
        title.show(shown)
        fetchLogosAhead()
        // Facts asks let go by [release] go out again (titles answered or still asked are skipped).
        askFacts(feed)
        schedule()
    }

    /** Lets the pictures and the logo go (the page is hidden or stopped). */
    fun release() {
        pause()
        art.release()
        title.release()
        for (c in factsAsked.values) c?.cancel()
        factsAsked.clear()
        for (c in ratingsAsked.values) c?.cancel()
        ratingsAsked.clear()
    }

    /**
     * D-pad Up on one of the buttons ([repeat]: a held key's repeat): the next feed title now, with the usual change,
     * the wait starting again; a Continue card's title shown is left for the feed's next. False when nothing changed
     * (one title or none, or a repeat while the last change is under way).
     */
    fun stepUp(repeat: Boolean): Boolean {
        if (!rotation.step(now(), repeat, followedIsCurrent())) return false
        following = null
        main.removeCallbacks(followArt)
        showFeedTitle(fadeText = true)
        updateDots()
        schedule()
        return true
    }

    private val followArt = Runnable { following?.let { art.show(it.title.background) } }

    /**
     * The feed's logos reach the disk ahead of their turns (bytes only, on the loader's background thread), once per
     * feed and only while the banner shows: a turn then never waits on the network for one.
     */
    private fun fetchLogosAhead() {
        if (logosAhead || rotation.paused) return
        logosAhead = true
        for (i in feed.indices) ImageLoader.prefetch(HeaderLogo.urlOf(feed[i]))
        askFacts(feed)
    }

    /** The facts [titles] lack, asked for ahead (each once): a title's turn then shows them whole. */
    fun askFacts(titles: List<Title>) {
        for (i in titles.indices) askFacts(titles[i])
    }

    private fun askFacts(t: Title) {
        askRating(t)
        if (!TitleFacts.lacks(t) && !TitleFacts.lacksStory(t)) return
        val key = factsKey(t)
        if (withFacts.containsKey(key) || factsAsked.containsKey(key)) return
        val complete = completeFacts ?: return
        // Marked before asking: an answer can't come back into this call, but a second ask must never go out.
        factsAsked[key] = null
        factsAsked[key] = complete(t) { whole -> onFacts(key, whole) }
    }

    /** A title's facts came: kept, and the facts line (and an empty story) changes in place if it shows now. */
    private fun onFacts(key: String, whole: Title) {
        withFacts[key] = whole
        val now = shown ?: return
        if (factsKey(now) != key) return
        shown = whole
        facts.set(factsOf(whole, shownCaption))
        if (story.text.isNullOrEmpty()) story.text = whole.description.orEmpty()
    }

    /** [t]'s parental rating, asked for once (unless known): the facts change in place when it comes. */
    private fun askRating(t: Title) {
        val key = factsKey(t)
        if (ratings.containsKey(key) || ratingsAsked.containsKey(key)) return
        val find = findRating ?: return
        // Marked before asking, as the facts are: a second ask never goes out.
        ratingsAsked[key] = null
        ratingsAsked[key] = find(t) { rating -> onRating(key, rating) }
    }

    private fun onRating(key: String, rating: String) {
        ratings[key] = rating
        val now = shown ?: return
        if (factsKey(now) != key) return
        facts.set(factsOf(now, shownCaption))
    }

    private fun factsKey(t: Title) = "${t.kind.type}|${t.id}"

    private val turn = Runnable {
        if (blocked()) {
            // A window over the page: try again a turn later.
            rotation.restart(now())
            schedule()
            return@Runnable
        }
        if (rotation.advanceIfDue(now(), followedIsCurrent())) {
            // With focus on a button it has left the Continue card it was on: the feed goes on.
            following = null
            showFeedTitle(fadeText = true)
            updateDots()
        }
        schedule()
    }

    /** Whether the Continue card followed is the very title the feed is on (a turn from it then goes one further). */
    private fun followedIsCurrent(): Boolean = following?.title?.id.let { it != null && it == feed.getOrNull(rotation.index)?.id }

    private val warmNext = Runnable {
        val next = feed.getOrNull(rotation.nextIndex(followedIsCurrent())) ?: return@Runnable
        art.warm(next.background)
        title.warm(next)
    }

    private fun schedule() {
        main.removeCallbacks(turn)
        main.removeCallbacks(warmNext)
        val wait = rotation.delayFrom(now())
        if (wait < 0) return
        main.postDelayed(turn, wait)
        // The next picture and logo decoded ahead, so the switch never waits on them.
        main.postDelayed(warmNext, (wait - WARM_AHEAD_MS).coerceAtLeast(0))
    }

    private fun showFeedTitle(fadeText: Boolean) {
        val title = feed.getOrNull(rotation.index)
        if (title == null) {
            showText(null, null)
            art.show(null)
            return
        }
        // Off screen (paused), the picture waits: [resume] shows the title's then.
        if (!rotation.paused) art.show(title.background)
        if (!fadeText) {
            showText(title, null)
            return
        }
        words.animate().cancel()
        // The old words fade out, the title changes with nothing showing ([showText]: the logo, the words and what the
        // buttons act on, together), the new ones fade in.
        words.animate().alpha(0f).setDuration(TEXT_FADE_MS).withEndAction {
            // Unless the banner has turned to something else meanwhile (a card followed).
            if (following == null) showText(feed.getOrNull(rotation.index), null)
            words.alpha = 0f
            words.animate().alpha(1f).setDuration(TEXT_FADE_MS).start()
        }.start()
    }

    private fun showText(given: Title?, caption: String?) {
        words.animate().cancel()
        words.alpha = 1f
        // With its facts when they've come; else asked for now (they change the facts line in place).
        val title = given?.let { g -> withFacts[factsKey(g)] ?: g.also { askFacts(it) } }
        shown = title
        shownCaption = caption
        // Off screen (paused) the logo waits, as the picture does: [resume] shows it then.
        if (rotation.paused) this.title.release() else this.title.show(title)
        facts.set(factsOf(title, caption))
        story.text = title?.description.orEmpty()
        // No title, no buttons (and nothing for focus to land on); focus on one moves on before they hide (a hidden
        // view holding focus would hand it anywhere).
        if (actions) {
            if (title == null && hasButtonFocus) listener?.onHeaderEmptied()
            buttons.visibility = if (title == null) INVISIBLE else VISIBLE
        }
    }

    private fun factsOf(title: Title?, caption: String?): List<InfoPods.Fact> =
        title?.let { RowRules.factList(it, caption, ratings[factsKey(it)]) }.orEmpty()

    private fun now() = SystemClock.uptimeMillis()

    private fun updateDots() {
        dots.set(feed.size, rotation.index)
        dots.visibility = if (following == null && feed.size > 1) VISIBLE else INVISIBLE
    }

    /**
     * The banner's dark shading, a layer of its own over the picture (which stays sharp and whole under it), in the
     * card's own colour ([Glass.windowSolid]): an oval of shade round the words at the top left, reaching down the left
     * side behind the buttons ([VodSizes.HEADER_SHADE_ALPHAS]). It eases out to nothing and is dithered, so it never ends
     * in a line and the rest of the picture is left clear. The banner is borderless now, so the band that once rose along
     * the card's bottom is gone: the picture's own eased bottom edge does that work ([HeaderArt.setClearFades]). Its
     * shader is made once per size and colour; it never moves.
     */
    private class Shade(context: Context, private val t: Tokens, var cardW: Float) : View(context) {
        var radius = 0f
            set(v) {
                if (field == v) return
                field = v
                invalidate()
            }
        private val round = Paint(Paint.ANTI_ALIAS_FLAG).apply { isDither = true }
        /** The oval's gradient, and the fade across the card's left edge it's drawn through ([VodSizes.headerShadeRamp]). */
        private var radial: RadialGradient? = null
        private var ramp: LinearGradient? = null
        private val box = RectF()
        /** The oval's own stretch, and that stretch widened [across] times while the card changes width ([drawAs]). */
        private val oval = Matrix()
        private val ovalNow = Matrix()
        private var across = 1f
        /** How much wider (px; narrower below 0) than its bounds it's drawn. */
        private var shift = 0f
        /** The colour its shaders were made in: made again, once, when the card's tint or charcoal changes (Settings › Look). */
        private var shadeColor = 0
        /**
         * The hero's ([bleedFrom]): over the whole hero (as far as its oval reaches) rather than to the card's moving
         * right edge, the card's top left [ox], [oy] px into it.
         */
        private var bleed = false
        private var ox = 0f
        private var oy = 0f

        /** The live picture's place, left clear as the hero's picture leaves it ([HoleCut]); none while it isn't here. */
        private val hole = HoleCut()

        /** The live picture's place ([HeaderArt.setHole]): drawn again only when it reaches into the shading. */
        fun setHole(rect: RectF?, radius: Float, cutAbove: Float) {
            val met = hole.meets(box)
            if (hole.set(rect, radius, cutAbove) && (met || hole.meets(box))) invalidate()
        }

        /** Drawn over the hero, the card's top left [cardLeft], [cardTop] px into it. */
        fun bleedFrom(cardLeft: Float, cardTop: Float) {
            if (bleed && ox == cardLeft && oy == cardTop) return
            bleed = true
            ox = cardLeft
            oy = cardTop
            if (width > 0 && height > 0) {
                makeShaders(height)
                fitBox()
            }
            invalidate()
        }

        /** The card's width changed ([cardW]): the hero's shading is made again for it (its own size doesn't change). */
        fun refit() {
            if (!bleed || width <= 0 || height <= 0) return
            makeShaders(height)
            fitBox()
            invalidate()
        }

        /** The hero's: as far right as the oval reaches ([HEADER_SHADE_CX] + [HEADER_SHADE_RX] of the block), at most its width. */
        private fun fitBox() {
            val reach = ox + (VodSizes.HEADER_SHADE_CX + VodSizes.HEADER_SHADE_RX) * t.dpf(VodSizes.headerShadeX(cardW)) * across
            box.set(0f, 0f, min(width.toFloat(), reach), height.toFloat())
        }

        /**
         * Drawn [shift] px wider than it's laid out (narrower below 0), with its oval round the words [across] times as
         * wide (scaled from the card's left edge, where it's centred): what's drawn changes, nothing is made.
         */
        fun drawAs(shift: Float, across: Float) {
            if (this.shift == shift && this.across == across) return
            this.shift = shift
            if (this.across != across) {
                this.across = across
                ovalNow.set(oval)
                ovalNow.postScale(across, 1f, ox, 0f)
                setOval()
            }
            if (bleed) fitBox() else box.right = width + shift
            invalidate()
        }

        init {
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            box.set(0f, 0f, w + shift, h.toFloat())
            makeShaders(h)
            if (bleed) fitBox()
        }

        private fun makeShaders(h: Int) {
            shadeColor = Glass.windowSolid
            val rgb = shadeColor and 0x00FFFFFF
            // The oval: a circle of shade about its centre, stretched down to its reach ([VodSizes.headerShadeAt]).
            val bx = t.dpf(VodSizes.headerShadeX(cardW))
            val by = t.dpf(VodSizes.headerShadeY())
            val cx = ox + VodSizes.HEADER_SHADE_CX * bx
            val cy = oy + VodSizes.HEADER_SHADE_CY * by
            val rx = VodSizes.HEADER_SHADE_RX * bx
            val ry = VodSizes.HEADER_SHADE_RY * by
            oval.setScale(1f, ry / rx, cx, cy)
            ovalNow.set(oval)
            ovalNow.postScale(across, 1f, ox, 0f)
            radial = RadialGradient(
                cx, cy, rx,
                IntArray(VodSizes.HEADER_SHADE_ALPHAS.size) { (VodSizes.HEADER_SHADE_ALPHAS[it] shl 24) or rgb }, null, Shader.TileMode.CLAMP,
            )
            // Clear at the card's left edge, whole where the words start: the page's background meets it unseen.
            ramp = LinearGradient(
                ox, 0f, ox + t.dpf(VodSizes.HEADER_INSET), 0f,
                IntArray(VodSizes.HEADER_SHADE_RAMP_ALPHAS.size) { VodSizes.HEADER_SHADE_RAMP_ALPHAS[it] shl 24 }, null, Shader.TileMode.CLAMP,
            )
            round.shader = null
            setOval()
        }

        /**
         * The oval's stretch now ([ovalNow]) on its gradient, drawn through the ramp. From Android 9 a gradient's new
         * stretch reaches the shader it's drawn through by itself; before, that shader is made again with it (only
         * while the card changes width).
         */
        private fun setOval() {
            val r = radial ?: return
            r.setLocalMatrix(ovalNow)
            val f = ramp
            if (f == null) {
                round.shader = r
            } else if (round.shader == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
                round.shader = ComposeShader(r, f, PorterDuff.Mode.DST_IN)
            }
        }

        override fun onDraw(canvas: Canvas) {
            // The bench build's "noshade" flag: not drawn, to measure what it costs.
            if (width <= 0 || Perf.noShade) return
            if (shadeColor != Glass.windowSolid) makeShaders(height)
            // Round the live picture's place where the shading reaches it (a banner under its window).
            if (hole.meets(box)) hole.drawRound(canvas, box.left, box.top, box.right, box.bottom, round)
            else canvas.drawRoundRect(box, radius, radius, round)
            // The band along the bottom (behind the buttons) ended at the card's edges: with no card it would show
            // them, and the buttons sit on the page now, clear of the picture's eased bottom.
        }
    }

    /** Draws the rotation's dots, centred: the current one a 14 dp white bar, the others 5 dp dots at 35% white. */
    private class Dots(context: Context, private val t: Tokens) : View(context) {
        private var count = 0
        private var index = 0
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val r = RectF()

        fun set(count: Int, index: Int) {
            if (this.count == count && this.index == index) return
            this.count = count
            this.index = index
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            if (count <= 1) return
            val h = height.toFloat()
            val gap = t.dpf(VodSizes.DOT_GAP)
            val bar = t.dpf(VodSizes.DOT_BAR)
            var x = (width - (bar + (count - 1) * (h + gap))) / 2f
            for (i in 0 until count) {
                val w = if (i == index) bar else h
                paint.color = if (i == index) VodSizes.DOT_ON else VodSizes.DOT_OFF
                r.set(x, 0f, x + w, h)
                canvas.drawRoundRect(r, h / 2, h / 2, paint)
                x += w + gap
            }
        }
    }

    companion object {
        private const val MAX_FEED = 10
        private const val TEXT_FADE_MS = VodSizes.HEADER_TEXT_FADE_MS
        private const val FOLLOW_ART_MS = VodSizes.FOLLOW_ART_MS
        private const val WARM_AHEAD_MS = VodSizes.WARM_AHEAD_MS
        private const val WATCH_NOW = "Watch now"
        private const val DETAILS = "Details"
    }
}
