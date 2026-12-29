package app.fireplayer.ui

import app.fireplayer.data.MemoryPrefs
import app.fireplayer.data.Prefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * The accent colour (Settings › Look › Accent color): the blue exactly as it always was, every other accent's shades
 * standing to it as the blue's do to the blue (gray's own ones telling on from off instead), and nowhere in the app a
 * blue that wouldn't follow.
 */
class AccentTest {

    private fun main(path: String): File = listOf(File("src/main/$path"), File("app/src/main/$path")).first { it.exists() }

    private fun hex(argb: Int) = "%08X".format(argb)

    /** Every shade by its name. */
    private fun all(s: Shades): Map<String, Int> = s.javaClass.declaredFields
        .filter { it.type == Int::class.javaPrimitiveType && it.name != "main" && !java.lang.reflect.Modifier.isStatic(it.modifiers) }
        .associate { it.isAccessible = true; it.name to it.getInt(s) }

    /**
     * What the app had before there was a choice, as it was written in colors.xml and in the drawing code; the pods on the
     * selected row (…OnMist) as they've been since their fills were made stronger ([aPodShowsOnTheSelectedRowAsOnADarkOne]).
     */
    private val before = mapOf(
        "accent" to "FF3D8BFF", "ink" to "FF3D8BFF", "bright" to "FF3D8BFF", "onLight" to "FF3D8BFF", "focusRim" to "FF86B8EC", "focusBand" to "FF1B2F4B", "focusFill" to "FFDFEBFA", "focusShine" to "FFF4F9FF",
        "mistTop" to "FFEEF5FF", "mistFoot" to "FFCCDDF4", "mistShade" to "3386B8EC", "onMist" to "FF1556C9",
        "on" to "FF62A0FF", "step" to "FF7FB2FF", "number" to "FF8FB8FF", "headingIcon" to "FF9CC3FF",
        "onText" to "FFBBD6FF", "onFill" to "613D8BFF", "onRim" to "A678AFFF", "onTextOnMist" to "FF0C409B", "onFillOnMist" to "733D8BFF",
        "lightText" to "FFE4EFFF", "lightFill" to "4D8DB9FF", "lightRim" to "B3BCD8FF", "lightTextOnMist" to "FF1950A7",
        "lightFillOnMist" to "998DB9FF",
        "trackTop" to "FF5C9DFF", "trackFoot" to "FF2F78EE", "glow" to "803D8BFF", "offOnMist" to "330D1630", "knobEdge" to "FFE8EEFC",
        "seekRest" to "FF4B87E0", "barEnd" to "FF6AA8FF", "seasonFill" to "663D8BFF", "glossMiddle" to "F0F2F5FF", "glossFoot" to "E6DCE6FF",
    )

    private val others = Accent.entries - Accent.BLUE

    /** What gray has of its own: there on and off, chosen and not, played and to come are told apart by light alone. */
    private val graysOwn = setOf(
        "ink", "bright", "onLight", "onMist", "on", "step", "onText", "onFill", "onRim", "onTextOnMist", "onFillOnMist",
        "lightText", "lightFill", "lightRim", "lightTextOnMist", "lightFillOnMist", "seekRest", "barEnd",
    )

    /** Whether [a]'s shade called [name] is made from the blue's. */
    private fun made(a: Accent, name: String) = a != Accent.GRAY || name !in graysOwn

    // ---- The choices ------------------------------------------------------------------------------------------------

    @Test fun blueComesFirstAndIsWhatsUsedUntilAnotherIsPicked() {
        assertEquals(listOf("Blue", "Teal", "Green", "Orange", "Red", "Pink", "Purple", "Gray"), Accent.entries.map { it.label })
        assertEquals(Accent.BLUE, Accent.now)
    }

    @Test fun theChoiceIsKeptAndAnythingUnknownIsBlue() {
        val saved = MemoryPrefs()
        assertEquals(Accent.BLUE, Prefs.accentIn(saved))
        for (a in Accent.entries) {
            Prefs.keepAccent(saved, a)
            assertEquals(a, Prefs.accentIn(saved))
        }
        // One a later version had, or anything else.
        assertEquals(Accent.BLUE, Accent.of("chartreuse"))
        assertEquals(Accent.BLUE, Accent.of(""))
        assertEquals("each is kept under its own word", Accent.entries.size, Accent.entries.map { it.key }.toSet().size)
    }

    @Test fun pickingOneSaysWhetherAnythingChanged() {
        try {
            assertFalse(Accent.use(Accent.BLUE))
            assertTrue(Accent.use(Accent.RED))
            assertEquals(Accent.RED.shades.accent, Accent.shades.accent)
            assertFalse(Accent.use(Accent.RED))
        } finally {
            assertTrue(Accent.use(Accent.BLUE))
        }
        assertEquals("FF3D8BFF", hex(Accent.shades.accent))
    }

    // ---- The shades -------------------------------------------------------------------------------------------------

    @Test fun theBlueIsExactlyWhatItAlwaysWas() {
        assertEquals(before, all(Accent.BLUE.shades).mapValues { hex(it.value) })
    }

    @Test fun anAccentIsItsOwnColourWhereTheBlueIsTheBlue() {
        for (a in others) {
            val s = a.shades
            assertEquals(a.main, s.accent)
            for ((name, blue) in before) if (blue.endsWith("3D8BFF") && made(a, name)) {
                assertEquals("${a.label} $name", blue.take(2) + hex(a.main).drop(2), hex(all(s).getValue(name)))
            }
        }
    }

    @Test fun everyShadeIsAsSeeThroughAsTheBlues() {
        for (a in others) for ((name, c) in all(a.shades)) if (made(a, name)) assertEquals("${a.label} $name", before.getValue(name).take(2), hex(c).take(2))
    }

    /** How light a colour looks (OKLab's L), worked out here again, not with the app's own code. */
    private fun light(c: Int): Double = lab(c)[0]

    private fun lab(c: Int): DoubleArray {
        fun lin(v: Int) = (v / 255.0).let { if (it <= 0.04045) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
        val (r, g, b) = listOf(lin(c shr 16 and 0xFF), lin(c shr 8 and 0xFF), lin(c and 0xFF))
        val l = Math.cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b)
        val m = Math.cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b)
        val s = Math.cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)
        return doubleArrayOf(
            0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s,
            1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s,
            0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s,
        )
    }

    private fun strength(c: Int) = lab(c).let { Math.hypot(it[1], it[2]) }

    private fun hue(c: Int) = lab(c).let { Math.toDegrees(kotlin.math.atan2(it[2], it[1])) }

    @Test fun theSelectedLookIsPalerThanItsAccentByTheBluesOwnStep() {
        // What was asked for: as the sky blue of the rim is to the blue, so is every accent's rim to it (and its mist).
        fun way(accent: Int, shade: Int) = (light(shade) - light(accent)) / (1 - light(accent))
        fun share(accent: Int, shade: Int) = strength(shade) / strength(accent)
        val blue = Accent.BLUE.shades
        for (a in others) {
            val s = a.shades
            for ((name, mine, blues) in listOf(
                Triple("rim", s.focusRim, blue.focusRim), Triple("mist", s.focusFill, blue.focusFill),
                Triple("shine", s.focusShine, blue.focusShine), Triple("heading icon", s.headingIcon, blue.headingIcon),
            )) {
                assertEquals("${a.label} $name's lightness", way(blue.accent, blues), way(s.accent, mine), 0.01)
                // Gray has hardly any strength to share: a hint of it, as the app's grays have.
                if (a == Accent.GRAY) {
                    assertTrue("$name is a gray too", strength(mine) < 0.02)
                    continue
                }
                // A pale pink or orange can't be as strong as a pale blue on a screen; none is ever stronger.
                val most = share(blue.accent, blues)
                assertTrue("${a.label} $name's strength", share(s.accent, mine) in most * 0.6..most + 0.02)
            }
        }
    }

    @Test fun everyShadeKeepsItsAccentsHue() {
        for (a in others) {
            val h = hue(a.main)
            for ((name, c) in all(a.shades)) {
                // Nearly white or nearly black: a hue there is rounding.
                if (strength(c) < 0.03) continue
                val off = abs((hue(c) - h + 540) % 360 - 180)
                assertTrue("${a.label} $name is $off degrees off", off < 4)
            }
        }
    }

    @Test fun theShadesRunFromDarkToLightInTheBluesOrder() {
        fun order(s: Shades) = all(s).entries.sortedBy { light(it.value) }.map { it.key }
        // By whole steps: two of the blue's that look the same may come either way round.
        val blue = all(Accent.BLUE.shades)
        for (a in others) {
            val mine = all(a.shades)
            for ((x, cx) in blue) for ((y, cy) in blue) if (light(cx) < light(cy) - 0.02 && made(a, x) && made(a, y)) {
                assertTrue("${a.label}: $x is darker than $y ${order(a.shades)}", light(mine.getValue(x)) < light(mine.getValue(y)))
            }
        }
    }

    // ---- Readable ---------------------------------------------------------------------------------------------------

    private fun luma(rgb: Int): Double {
        fun lin(c: Int): Double = (c / 255.0).let { if (it <= 0.04045) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
        return 0.2126 * lin(rgb shr 16 and 0xFF) + 0.7152 * lin(rgb shr 8 and 0xFF) + 0.0722 * lin(rgb and 0xFF)
    }

    private fun contrast(a: Int, b: Int): Double = (max(luma(a), luma(b)) + 0.05) / (min(luma(a), luma(b)) + 0.05)

    /** [argb] over the opaque [under]. */
    private fun over(argb: Int, under: Int): Int {
        val a = (argb ushr 24) / 255f
        fun ch(s: Int) = ((argb shr s and 0xFF) * a + (under shr s and 0xFF) * (1 - a)).toInt()
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    @Test fun wordsReadOnEveryAccentAsTheyDoOnTheBlue() {
        val white = 0xFFFFFFFF.toInt()
        val dark = 0xFF111315.toInt()
        val row = 0xFF1A1E24.toInt()
        for (a in Accent.entries) {
            val s = a.shades
            // "LIVE", "Playing": white on the accent. The chosen row's words and a bar: the accent on a dark row.
            assertTrue("${a.label}: white on it", contrast(white, s.accent) >= 3.1)
            assertTrue("${a.label}: words on a row", contrast(s.ink, row) >= 4.5)
            assertTrue("${a.label}: a bar on a row", contrast(s.bright, row) >= 4.5)
            // The rail's icon on white, the Resume line on the mist: as clear as the blue there.
            assertTrue("${a.label}: on the mist", contrast(s.onLight, s.focusFill) >= 2.6)
            // A selected button's or row's dark words, at the mist's darkest.
            assertTrue("${a.label}: dark words on the mist", contrast(dark, s.mistFoot) >= 12)
            // "Active" and "On" on a selected row, over their own pale pill.
            assertTrue("${a.label}: its deep words on the mist", contrast(s.onMist, s.mistFoot) >= 4.2)
            // The same pills on a dark row.
            assertTrue("${a.label}: Active on a row", contrast(s.onText, over(s.onFill, row)) >= 4.5)
            assertTrue("${a.label}: the lighter badge on a row", contrast(s.lightText, over(s.lightFill, row)) >= 4.2)
            for (c in listOf(s.on, s.step, s.number, s.headingIcon)) assertTrue("${a.label}: ${hex(c)} on a row", contrast(c, row) >= 6)
            // The rim stands out from the dark page and the band from both sides of it.
            assertTrue("${a.label}: the rim on the page", contrast(s.focusRim, 0xFF10131A.toInt()) >= 8)
            assertTrue("${a.label}: the band by the mist", contrast(s.focusBand, s.focusFill) >= 9)
        }
    }

    /** How far apart two colours look (OKLab). */
    private fun far(a: Int, b: Int): Double = lab(a).zip(lab(b)) { x, y -> (x - y) * (x - y) }.sum().let(::sqrt)

    @Test fun aPodShowsOnTheSelectedRowAsOnADarkOne() {
        // Asked for: "more noticeable when a button is focused, but keep it the same size and color". Its fill was hardly
        // there on the mist (0.02 to 0.05 from it); on a dark row it's 0.13 to 0.19.
        for (a in Accent.entries) {
            val s = a.shades
            for ((name, fill, words) in listOf(
                Triple("Active", s.onFillOnMist, s.onTextOnMist),
                Triple("the lighter step", s.lightFillOnMist, s.lightTextOnMist),
                Triple("Inactive", colour("badge_off_fill_focused"), colour("badge_off_focused")),
                Triple("a problem", colour("badge_problem_fill_focused"), colour("badge_problem_focused")),
            )) {
                val pod = over(fill, s.focusFill)
                val seen = far(pod, s.focusFill)
                assertTrue("${a.label}: $name is $seen from the mist", seen >= if (name == "the lighter step") 0.095 else 0.14)
                // And its words read on it.
                val read = contrast(words, pod)
                assertTrue("${a.label}: $name reads at $read", read >= 4.5)
            }
            // The colour it has on a dark row, but for gray, which has only light and dark to go by.
            if (a != Accent.GRAY) {
                assertEquals(a.label, s.onFill and 0xFFFFFF, s.onFillOnMist and 0xFFFFFF)
                assertEquals(a.label, s.lightFill and 0xFFFFFF, s.lightFillOnMist and 0xFFFFFF)
            }
        }
        assertEquals(colour("badge_problem_fill") and 0xFFFFFF, colour("badge_problem_fill_focused") and 0xFFFFFF)
    }

    @Test fun graysOnAndOffDontLookTheSame() {
        val s = Accent.GRAY.shades
        val row = 0xFF1A1E24.toInt()
        val words = 0xFFF4F2EE.toInt()
        fun apart(what: String, a: Int, b: Int, least: Double) {
            val c = contrast(a, b)
            assertTrue("$what: ${hex(a)} and ${hex(b)} are $c apart", c >= least)
        }
        // "Active" (light, dark words), the step before it, "Inactive" (dark, light words), on a row and on a selected one.
        val on = over(s.onFill, row)
        val some = over(s.lightFill, row)
        val off = over(colour("badge_off_fill"), row)
        apart("Active and the lighter badge", on, some, 2.0)
        // The middle of three steps (its rim and its white words are brighter than Inactive's as well).
        apart("the lighter badge and Inactive", some, off, 1.8)
        val onMist = over(s.onFillOnMist, s.focusFill)
        val someMist = over(s.lightFillOnMist, s.focusFill)
        val offMist = over(colour("badge_off_fill_focused"), s.focusFill)
        apart("the same two on a selected row", onMist, someMist, 2.0)
        apart("the lighter badge and Inactive there", someMist, offMist, 1.6)
        apart("Active and Inactive there", onMist, offMist, 2.0)
        // "On" and "Off" without the glass look; the switch's track on and off with it.
        apart("On and Off", s.on, colour("value_off"), 2.0)
        apart("On and Off on a selected row", s.onMist, colour("value_off_focused"), 2.0)
        apart("the switch", s.accent, over(0x29FFFFFF, row), 2.0)
        // The chosen row's words by the others': a tick stands beside them too.
        apart("the chosen row", s.ink, words, 1.6)
        // The seek bar: what's played by what's only loaded, selected and not.
        apart("played and loaded", s.bright, 0xFF9499A3.toInt(), 2.0)
        apart("played and loaded at rest", s.seekRest, 0xFF6E7684.toInt(), 2.0)
        // A film's bar over its picture: the track under it is dark, whatever it's over.
        assertEquals("99101318", hex(s.track(0x4DFFFFFF)))
        for (a in Accent.entries - Accent.GRAY) assertEquals(a.label, 0x4DFFFFFF, a.shades.track(0x4DFFFFFF))
    }

    /** One of colors.xml's. */
    private fun colour(name: String): Int = value("@color/$name").toLong(16).toInt()

    @Test fun aPhonesPageHasTheAccentInUse() {
        assertEquals("#3d8bff", Accent.BLUE.shades.css)
        assertEquals("#00a295", Accent.TEAL.shades.css)
    }

    // ---- What's drawn ahead and kept --------------------------------------------------------------------------------

    @Test fun drawingsInTheAccentBeforeGoAndTheOthersStay() {
        val pill = Glass.Kind.PILL
        fun key(style: Int, focused: Boolean, tint: Int) = GlassBakes.Key(style, focused, 100, 40, GlassBakes.CALM, 2f, tint)
        fun selected(a: Accent) = key(pill.ordinal, true, a.main)
        fun switch(a: Accent) = key(GlassBakes.TOGGLE, false, a.main)
        val plain = key(pill.ordinal, false, GlassBakes.tintOf(pill, GlassBakes.CALM))
        try {
            Accent.use(Accent.RED)
            assertTrue(GlassBakes.stale(selected(Accent.BLUE)))
            assertTrue(GlassBakes.stale(switch(Accent.BLUE)))
            assertFalse(GlassBakes.stale(selected(Accent.RED)))
            assertFalse(GlassBakes.stale(switch(Accent.RED)))
            assertFalse("a button that isn't selected has no accent in it", GlassBakes.stale(plain))
        } finally {
            Accent.use(Accent.BLUE)
        }
        assertFalse(GlassBakes.stale(selected(Accent.BLUE)))
        assertTrue(GlassBakes.stale(selected(Accent.RED)))
    }

    // ---- Layouts and drawable files ---------------------------------------------------------------------------------

    private val named = mapOf<String, (Shades) -> Int>(
        "colorAccent" to { it.ink }, "focusRim" to { it.focusRim }, "focusBand" to { it.focusBand },
        "focusFill" to { it.focusFill }, "focusShine" to { it.focusShine }, "headingIcon" to { it.headingIcon },
    )

    private fun items(file: String, style: String): Map<String, String> {
        val text = main("res/values/$file").readText()
        val body = Regex("<style name=\"${Regex.escape(style)}\"[^>]*>(.*?)</style>", RegexOption.DOT_MATCHES_ALL).find(text)
        assertNotNull("$style is in $file", body)
        return Regex("<item name=\"([^\"]+)\">([^<]+)</item>").findAll(body!!.groupValues[1]).associate { it.groupValues[1] to it.groupValues[2] }
    }

    /** A theme's value: a colour, or one of colors.xml's by name. */
    private fun value(v: String): String =
        if (v.startsWith("#")) v.drop(1).uppercase()
        else Regex("<color name=\"${v.removePrefix("@color/")}\">#([0-9A-Fa-f]{8})</color>")
            .find(main("res/values/colors.xml").readText())!!.groupValues[1].uppercase()

    @Test fun everyAccentsThemeHasItsOwnShades() {
        for (a in Accent.entries) {
            val style = items("accents.xml", "Accent.${a.label}")
            assertEquals(a.label, named.keys, style.keys)
            for ((attr, shade) in named) assertEquals("${a.label} $attr", hex(shade(a.shades)), value(style.getValue(attr)))
        }
    }

    @Test fun theAppsThemeIsTheBlueUntilAnotherIsLaidOverIt() {
        val theme = items("themes.xml", "Theme.FirePlayer")
        for ((attr, shade) in named) assertEquals(attr, hex(shade(Accent.BLUE.shades)), value(theme.getValue(attr)))
    }

    @Test fun theSelectedShapesTakeTheThemesColours() {
        for (name in listOf("focus_button", "focus_circle", "focus_pill", "focus_row")) {
            val colours = Regex("android:color=\"([^\"]+)\"").findAll(main("res/drawable/$name.xml").readText()).map { it.groupValues[1] }.toList()
            assertEquals(name, listOf("?attr/focusBand", "?attr/focusRim", "?attr/focusFill", "?attr/focusShine"), colours)
        }
    }

    // ---- Nowhere left out -------------------------------------------------------------------------------------------

    /** The first glass look's row, which nothing shows any more. */
    private val unused = setOf("glass_row.xml")

    @Test fun noBlueOfTheAccentsIsWrittenAnywhereElse() {
        val blues = before.values.map { it.drop(2) }.toSet()
        val found = ArrayList<String>()
        val files = main("java").walk().filter { it.extension == "kt" && it.name != "Accent.kt" } +
            main("res").walk().filter { it.extension == "xml" && it.name !in setOf("colors.xml", "accents.xml") && it.name !in unused }
        for (f in files) f.readLines().forEachIndexed { i, line ->
            val hexes = Regex("(?:0x|#)([0-9A-Fa-f]{8}|[0-9A-Fa-f]{6})\\b").findAll(line).map { it.groupValues[1].uppercase().takeLast(6) }
            val rgb = Regex("rgb\\(0x([0-9A-Fa-f]{2}), 0x([0-9A-Fa-f]{2}), 0x([0-9A-Fa-f]{2})\\)").findAll(line)
                .map { m -> m.groupValues.drop(1).joinToString("").uppercase() }
            for (c in hexes + rgb) if (c in blues) found += "${f.name}:${i + 1} $c"
        }
        assertEquals("a shade of the accent written here never changes with it: read Accent.shades", emptyList<String>(), found)
    }

    @Test fun nothingReadsTheBluesOwnResourcesByName() {
        val fixed = "accent|focus_fill|focus_rim|focus_band|focus_shine|heading_icon|sel_text_row"
        val code = main("java").walk().filter { it.extension == "kt" }
            .flatMap { f -> f.readLines().mapIndexedNotNull { i, l -> if (Regex("R\\.color\\.($fixed)\\b").containsMatchIn(l)) "${f.name}:${i + 1}" else null } }
        val files = listOf("layout", "drawable", "color").flatMap { main("res/$it").walk().toList() }.filter { it.extension == "xml" && it.name !in unused }
            .flatMap { f -> f.readLines().mapIndexedNotNull { i, l -> if (Regex("@color/($fixed)\"").containsMatchIn(l)) "${f.name}:${i + 1}" else null } }
            // The one list of colours left as a file: only the theme's dialog buttons name it, and the app has no such dialog.
            .filter { !it.startsWith("sel_text_row.xml") }
        assertEquals("the blue whatever the accent", emptyList<String>(), code.toList() + files)
    }
}
