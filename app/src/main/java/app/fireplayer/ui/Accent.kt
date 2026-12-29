package app.fireplayer.ui

import app.fireplayer.R
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The app's accent colour (Settings › Look › Accent color): what's on, chosen, playing or under way and, paler, the
 * selected look ([FocusLook]). Blue unless the viewer picks another: where a comment elsewhere calls such a thing blue,
 * it's in the accent in use.
 *
 * A choice is one colour, [main]. Its other shades ([shades]) are made from it as the blue's stand to the blue, so a red
 * accent's selected button is as much paler than the red as Icy Mist + Sky Rim is than the blue. A new choice needs its
 * line here and its [theme], a style (res/values/accents.xml: the few shades layouts and drawable files name).
 */
enum class Accent(val label: String, val key: String, val main: Int, val theme: Int) {
    BLUE("Blue", "blue", 0xFF3D8BFF.toInt(), R.style.Accent_Blue),
    TEAL("Teal", "teal", 0xFF00A295.toInt(), R.style.Accent_Teal),
    GREEN("Green", "green", 0xFF1EA652.toInt(), R.style.Accent_Green),
    ORANGE("Orange", "orange", 0xFFE87000.toInt(), R.style.Accent_Orange),
    RED("Red", "red", 0xFFFF4B47.toInt(), R.style.Accent_Red),
    PINK("Pink", "pink", 0xFFF5478F.toInt(), R.style.Accent_Pink),
    PURPLE("Purple", "purple", 0xFFA06CFF.toInt(), R.style.Accent_Purple),
    GRAY("Gray", "gray", 0xFF8A919C.toInt(), R.style.Accent_Gray),
    ;

    /** Worked out once, the first time this accent is used. */
    val shades: Shades by lazy(LazyThreadSafetyMode.PUBLICATION) { Shades(main) }

    companion object {
        const val LABEL = "Accent color"

        /** The accent in use ([AccentLook] puts it on a screen). */
        @Volatile var now: Accent = BLUE
            private set

        /** Its shades: read as things are drawn, so what's drawn next has the accent in use. */
        val shades: Shades get() = now.shades

        /** The accent saved as [key]: Blue when none is, or it's one this version doesn't know. */
        fun of(key: String?): Accent = entries.firstOrNull { it.key == key } ?: BLUE

        /** [accent] is in use from now on; whether that changed it. */
        fun use(accent: Accent): Boolean {
            if (accent == now) return false
            now = accent
            return true
        }
    }
}

/**
 * An accent's shades. Each is listed once, as the blue's own: the blue takes it as it is, another accent the shade that
 * stands to it as that one does to the blue ([shade]).
 *
 * Gray has some of its own. A colour stands out from the app's grays by its hue, gray only by how light it is: there
 * what's on, chosen or played is lighter than what isn't (on the mist, darker), or the two would look the same.
 */
class Shades(private val main: Int) {

    private fun of(blues: Long, gray: Long? = null): Int =
        if (gray != null && main == Accent.GRAY.main) gray.toInt() else shade(blues.toInt(), main)

    // ---- The accent itself: one colour, but for gray, by what it's seen against ----
    /** Behind white words ("LIVE", "Playing"), and a switch that's on. */
    val accent = of(0xFF3D8BFF)
    /** Words, icons and lines on dark: the current choice, what's playing. */
    val ink = of(0xFF3D8BFF, gray = 0xFFB4BBC6)
    /** Against a gray track or a picture: a bar's filled part, the outline of what's selected where that's all that shows it. */
    val bright = of(0xFF3D8BFF, gray = 0xFFDCE0E6)
    /** On white or the mist: the Resume line on the selected button, the collapsed rail's icon. */
    val onLight = of(0xFF3D8BFF, gray = 0xFF5B626C)

    // ---- The selected look: Icy Mist + Sky Rim ([FocusLook]) ----
    /** The pale rim, the dark band inside it, the mist, and the mist's bright edge. */
    val focusRim = of(0xFF86B8EC)
    val focusBand = of(0xFF1B2F4B)
    val focusFill = of(0xFFDFEBFA)
    val focusShine = of(0xFFF4F9FF)
    /** Selected glass: its mist is a gentle frost ([focusFill] in its middle), with a soft shade inside. */
    val mistTop = of(0xFFEEF5FF)
    val mistFoot = of(0xFFCCDDF4)
    val mistShade = of(0x3386B8EC)
    /** Words in the accent on the mist: deeper, so they stay readable there. */
    val onMist = of(0xFF1556C9, gray = 0xFF343A43)

    // ---- Words and icons on dark ----
    /** An "On" setting's word (without the glass look); an episode card's "S2 E10". */
    val on = of(0xFF62A0FF, gray = 0xFFC6CBD3)
    /** A stepper's value and arrows. */
    val step = of(0xFF7FB2FF, gray = 0xFFC6CBD3)
    /** An episode's number before its name. */
    val number = of(0xFF8FB8FF)
    /** A heading's icon. */
    val headingIcon = of(0xFF9CC3FF)

    // ---- Badges ([Rows.badge]): on, and a lighter step before it. On the mist the same colour, as easy to see there as on
    // a dark row, under deeper words ----
    val onText = of(0xFFBBD6FF, gray = 0xFF14171B)
    val onFill = of(0x613D8BFF, gray = 0xFFC9CED6)
    val onRim = of(0xA678AFFF, gray = 0xFFE3E6EB)
    val onTextOnMist = of(0xFF0C409B, gray = 0xFFF4F6F9)
    val onFillOnMist = of(0x733D8BFF, gray = 0xFF4A515C)
    val lightText = of(0xFFE4EFFF, gray = 0xFFFFFFFF)
    val lightFill = of(0x4D8DB9FF, gray = 0xFF727985)
    val lightRim = of(0xB3BCD8FF, gray = 0xFFA2A8B2)
    val lightTextOnMist = of(0xFF1950A7, gray = 0xFF1E2329)
    val lightFillOnMist = of(0x998DB9FF, gray = 0xA65B626C)

    // ---- The glass look's switch ----
    /** On: its track from top to foot ([accent] in its middle), and its glow. */
    val trackTop = of(0xFF5C9DFF)
    val trackFoot = of(0xFF2F78EE)
    val glow = of(0x803D8BFF)
    /** Off, on the mist: its dark track. */
    val offOnMist = of(0x330D1630)
    /** The white knob's edge. */
    val knobEdge = of(0xFFE8EEFC)

    // ---- Bars and fills ----
    /** The seek bar's played part while it isn't selected ([bright] while it is). */
    val seekRest = of(0xFF4B87E0, gray = 0xFFBCC1C9)
    /** The lighter end of a progress bar in the glass look ([bright] is its start). */
    val barEnd = of(0xFF6AA8FF, gray = 0xFFF4F6F9)
    /** The season shown, behind its words ([ink] round it). */
    val seasonFill = of(0x663D8BFF)
    /** The glossy white that fills a counting button in the glass look: its middle and its foot. */
    val glossMiddle = of(0xF0F2F5FF)
    val glossFoot = of(0xE6DCE6FF)

    /** Under a bar over a picture: [white], as see-through as the app has it; dark for gray, whose light bar would be lost on it. */
    fun track(white: Int): Int = if (main == Accent.GRAY.main) GRAY_TRACK else white

    /** [accent] as a web page names it: the button on the pages a phone opens ([PhoneUpload]). */
    val css: String get() = "#%06x".format(accent and RGB)

    companion object {
        private val BLUE = Accent.BLUE.main
        private const val GRAY_TRACK = 0x99101318.toInt()

        /**
         * The shade of [accent] that stands to it as [blues] does to the blue, as see-through as it. As much of the way
         * lighter to white, or darker to black, and as strong for its accent as the blue's is for the blue (OKLCH, where a
         * step looks the same size in every colour), in the accent's own hue; no stronger than a TV can show there.
         */
        internal fun shade(blues: Int, accent: Int): Int {
            if (accent == BLUE) return blues
            val alpha = blues and 0xFF000000.toInt()
            if (blues and RGB == BLUE and RGB) return alpha or (accent and RGB)
            val from = Oklch.of(BLUE)
            val to = Oklch.of(accent)
            val s = Oklch.of(blues)
            val light = if (s.light >= from.light) to.light + (s.light - from.light) / (1 - from.light) * (1 - to.light)
            else to.light * s.light / from.light
            return alpha or (Oklch(light, s.strength / from.strength * to.strength, to.hue).rgb() and RGB)
        }

        private const val RGB = 0xFFFFFF
    }
}

/** A colour as it looks: how light it is (0 black, 1 white), how strong, and its [hue] (radians). */
private class Oklch(val light: Double, val strength: Double, val hue: Double) {

    /** Its red, green and blue, 0 to 1 of the light each gives (not yet as a screen's numbers). */
    private fun linear(strength: Double): DoubleArray {
        val a = strength * cos(hue)
        val b = strength * sin(hue)
        val l = (light + 0.3963377774 * a + 0.2158037573 * b).pow(3)
        val m = (light - 0.1055613458 * a - 0.0638541728 * b).pow(3)
        val s = (light - 0.0894841775 * a - 1.2914855480 * b).pow(3)
        return doubleArrayOf(
            4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s,
            -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s,
            -0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s,
        )
    }

    private fun shows(strength: Double): Boolean = linear(strength).all { it in -EDGE..1 + EDGE }

    /** The nearest a screen shows: as strong as it can be there when it can't be as strong as asked. */
    fun rgb(): Int {
        var most = strength
        if (!shows(most)) {
            var least = 0.0
            repeat(24) {
                val middle = (least + most) / 2
                if (shows(middle)) least = middle else most = middle
            }
            most = least
        }
        val (r, g, b) = linear(most).map { v ->
            val c = v.coerceIn(0.0, 1.0)
            (255 * (if (c <= 0.0031308) 12.92 * c else 1.055 * c.pow(1 / 2.4) - 0.055)).roundToInt()
        }
        return (r shl 16) or (g shl 8) or b
    }

    companion object {
        private const val EDGE = 1e-4

        fun of(rgb: Int): Oklch {
            fun part(shift: Int): Double {
                val c = (rgb shr shift and 0xFF) / 255.0
                return if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
            }
            val r = part(16)
            val g = part(8)
            val b = part(0)
            val l = cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b)
            val m = cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b)
            val s = cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)
            val a = 1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s
            val y = 0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s
            return Oklch(0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s, hypot(a, y), atan2(y, a))
        }
    }
}
