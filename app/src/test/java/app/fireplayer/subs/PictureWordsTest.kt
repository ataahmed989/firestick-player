package app.fireplayer.subs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Letters that are the same stroke go by their word. */
class PictureWordsTest {

    private fun check(language: String, vararg cases: Pair<String, String>) {
        val wrong = cases.mapNotNull { (read, meant) -> PictureWords.mend(read, language).takeIf { it != meant }?.let { "$read → $it, not $meant" } }
        assertEquals("", wrong.joinToString("\n"))
    }

    private fun stays(language: String, vararg words: String) = check(language, *words.map { it to it }.toTypedArray())

    /** The original's cases. */
    @Test
    fun `strokes that are the same go by their word`() = check(
        "en",
        "World War I11" to "World War III",
        "HENRY Vll" to "HENRY VII",
        "Henry Ill and World War ll" to "Henry III and World War II",
        "Ill winds. He is ill." to "Ill winds. He is ill.",
        "Henry Iv." to "Henry IV.",
        "We' ll see. That 's it. 'Tis so." to "We'll see. That's it. 'Tis so.",
        "lV. BlLL." to "IV. BILL.",
        "All well, Ill Lloyd." to "All well, Ill Lloyd.",
        "EIIie phiIosophy McIntyre" to "Ellie philosophy McIntyre",
        "1O%, 2OO1, 7:3O, IOO" to "10%, 2001, 7:30, IOO",
        "iHola! iPhone! iMac!" to "¡Hola! iPhone! iMac!",
        "<<Oui.>>" to "«Oui.»",
        ">> It's him." to ">> It's him.",
        "I'II go. She'II go." to "I'll go. She'll go.",
        "0K, 007." to "OK, 007.",
        "5l of H2O" to "5l of H2O",
        "NoëI. NoëI" to "Noël. Noël",
    )

    /** The original's cases. */
    @Test
    fun `in other languages only what holds for all`() {
        check("es", "iHola! El 1o de mayo de 2OO1." to "¡Hola! El 1o de mayo de 2001.")
        check("it", "Che fai, Iuca? Il 2o piano." to "Che fai, Iuca? Il 2o piano.")
        check("fr", "<<BeIIe viIIe.>> l'amour" to "«Belle ville.» l'amour")
        check("de", "Ich wiII. HlLFE!" to "Ich will. HILFE!", "ÖI, bitte. AI." to "Öl, bitte. AI.")
    }

    /** What this app's recognition, or the shapes with it, take for something else. */
    @Test
    fun `what Android's recognition mistakes`() = check(
        "en",
        "viLLage, alL, ILLness" to "village, all, Illness",
        "I'LL be there. You'LL see." to "I'll be there. You'll see.",
        "AlL right." to "All right.",
        "I<ay, let's go." to "Kay, let's go.",
        "[♪I" to "[♪]",
        "E♪♪♪]" to "[♪♪♪]",
        "[ ♪]" to "[♪]",
        "[sighs ]" to "[sighs]",
        "ªHello there.\"" to "“Hello there.\"",
        "EI Niño" to "El Niño",
        "0.J. is here." to "O.J. is here.",
        "CI... clever." to "Cl... clever.",
        "Maclntyre and Mclvor" to "MacIntyre and McIvor",
        "1, for one, agree." to "I, for one, agree.",
        "You didn't 1?" to "You didn't I?",
        "1-I think so." to "I-I think so.",
        "ANN: 1 will." to "ANN: I will.",
        "lan is here." to "Ian is here.",
        "Paral•lel" to "Paral·lel",
        "It costs £5. 1'l1 pay." to "It costs £5. I'll pay.",
        "Where am 1? Am 1 late?" to "Where am I? Am I late?",
        "The FBl and the CIA" to "The FBI and the CIA",
        "“I will,’ he said." to "“I will,” he said.",
        "\"I'll go,' she said." to "\"I'll go,\" she said.",
    )

    @Test
    fun `what is written so stays`() = stays(
        "en",
        "Maclean, McLean and DeLuca", "Lloyd's llama", "5 mL of water", "YOU'LL see", "ALI: Hello.", "ALL RIGHT", "AI is here. Al is not.",
        "[ ♪ ]", "[ Man ]", "[Man]", "f(x) = 2", "1, 2, 3", "1 of 2", "Chapter 1, page 2", "Is it 1?", "B-1 bomber", "Apollo 11", "Room 101", "$1,000.",
        "The 1st, the 2nd", "Henry VIII", "Will I?", "I'll, I'm, I'd, I've", "ILSA: Rick!", "Illinois", "Ilya", "Ivy", "4K", "1ª", "20 °C", "a < b", "x <3",
        "\"Quote.\" ‘Quote.’ “Quote.”", "«Oui.»", "Petrović, Škoda, Wałęsa", "What the f***!", "No. 1", "I, Claudius", "¿Qué? ¡No!", "10:30 a.m.",
        "I am 1 of them. It was 5 am 1 day.", "“He said, ‘No.’ Right?", "\"He said 'No.' Right?", "“My friends' house,", "“Rock 'n' roll.”",
    )

    @Test
    fun `other languages`() {
        check("de", "lch bin lngo." to "Ich bin Ingo.", "llse, komm!" to "Ilse, komm!")
        check("de", ",Ja\", sagte er." to "„Ja\", sagte er.", "Er schrie: ,Nein!“" to "Er schrie: „Nein!“", "Das ist ,gut', oder?" to "Das ist ‚gut', oder?", "„Neinª, sagte er." to "„Nein“, sagte er.")
        check("fr", "ll est là." to "Il est là.", "lls sont là." to "Ils sont là.", "I'heure" to "l'heure", "lci." to "Ici.")
        check("it", "ltalia" to "Italia", "lo non lo so." to "Io non lo so.", "ll capo" to "Il capo", "l ragazzi" to "I ragazzi", "I'amore" to "l'amore")
        check("sv", "l morgon" to "I morgon", "lnte nu." to "Inte nu.")
        check("nl", "lemand" to "Iemand", "lJs" to "IJs", "lk weet het." to "Ik weet het.")
        check("id", "lya, benar." to "Iya, benar.", "lni dia." to "Ini dia.", "uangmu, Rp5.OOO." to "uangmu, Rp5.000.")
        check("pt", "lsso é bom." to "Isso é bom.")
        check("no", "lngen, lkke nå." to "Ingen, Ikke nå.")
    }

    @Test
    fun `other languages keep what they write so`() {
        stays("es", "Llámame. ¿Llueve? Luis, lee.", "El lobo")
        stays("pt", "Não lhe diga. Lhe digo.", "ouro", "Srª Lima, a 1ª vez")
        stays("sv", "Ljuset. ljus, ljud", "Lars")
        stays("da", "lys, lidt, livet", "»Kom nu,« sagde han.")
        stays("fr", "l'homme, l'ami, la", "I'm singing, I'll go", "le lycée")
        stays("it", "Lo so. lo so", "l'ho visto", "gli altri", "la luna")
        stays("fi", "USB:llä", "Illalla", "lapsi")
        stays("de", "„Ja“, sagte er.", "Ja, ich komme.", "1,5 Liter", "»Komm!«", "Hallo ,du")
        stays("nl", "lief, laat", "„Ik ga”, zei hij.")
        stays("id", "Lihat! lari")
    }

    private fun line(text: String, left: Int, top: Int, right: Int, foot: Int) = Heard(text, left.toDouble(), top.toDouble(), right.toDouble(), foot.toDouble())

    @Test
    fun `lines are put in reading order`() {
        val lines = listOf(line("in Spanish]", 40, 52, 200, 92), line("speaking", 130, 3, 260, 44), line("[man", 10, 0, 100, 40))
        assertEquals("[man speaking\nin Spanish]", PictureWords.assemble(lines))
        assertEquals("", PictureWords.assemble(emptyList()))
    }

    /** What was seen: "[wailing]" shown as "[wailingI". */
    @Test
    fun `a bar closes the bracket that was opened`() {
        assertEquals("[wailing]", PictureWords.clean("[wailing|"))
        assertEquals("(laughs)", PictureWords.clean("(laughs|"))
        assertEquals("[sighs] I know.", PictureWords.clean("[sighs| | know."))
        assertEquals("I know. [sighs]", PictureWords.clean("|  know. [sighs]"))
        assertEquals("[If only]", PictureWords.clean("[|f only]"))
    }

    /** What is left of another alphabet, read as this one. */
    @Test
    fun `what no language writes so`() {
        for (odd in listOf("MocKBa, 1945", "KAK BAC 3OBYT?", "MaMa", "TO H9 Ba2a")) assertTrue(odd, PictureWords.looksOdd(odd))
        for (plain in listOf("McDonald, MacIntyre, DeLuca", "iPhone", "3D", "1st, 2nd", "U.S. Army", "10 a.m.", "Mm-hmm.", "[♪]", "B-1", "1 + 1 = 2.")) assertFalse(plain, PictureWords.looksOdd(plain))
    }

    @Test
    fun `what looks like writing`() {
        for (yes in listOf("Where are you?", "[wailing]", "Mr. Smith, 7:30", "No.", "Il est là.")) assertTrue(yes, PictureWords.looksWritten(yes))
        for (no in listOf("", "♪", "Hbl zgk pTr", "KaK Bbl", "xqz")) assertFalse(no, PictureWords.looksWritten(no))
    }
}
