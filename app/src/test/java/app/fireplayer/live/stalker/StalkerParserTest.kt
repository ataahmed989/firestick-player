package app.fireplayer.live.stalker

import app.fireplayer.live.Programme
import app.fireplayer.live.stalker.StalkerParser.ChannelRules
import app.fireplayer.live.stalker.StalkerProtocol.Placeholder
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class StalkerParserTest {
    private val pid = "2d0c6a3e-1111-2222-3333-444455556666"
    private val base = "http://portal.test/stalker_portal"
    private val rules = ChannelRules(pid, base, setOf("1", "2"))

    private fun channels(name: String, r: ChannelRules = rules) = StalkerParser.channels(TreeJsonIn.of(Fixtures.text(name)), r)

    @Test fun `genres skip all, dvb and pvr, and repeats`() {
        val g = StalkerParser.genres(pid, JSONObject(Fixtures.text("genres.json")))!!
        assertEquals(listOf("1" to "News", "2" to "Sports"), g.map { it.id to it.name })
        assertEquals(listOf(0, 1), g.map { it.position })
        assertNull(StalkerParser.genres(pid, JSONObject("""{"js":false}""")))
    }

    @Test fun `channels from js data`() {
        val list = channels("all_channels.json")!!
        assertEquals(listOf("101", "102", "104"), list.map { it.id })
        val news = list[0]
        assertEquals(5, news.number)
        assertEquals("News One", news.name)
        assertEquals("$base/misc/logos/320/101.png", news.logo)
        assertEquals("1", news.groupId)
        assertEquals("news.one", news.epgRef)
        assertEquals(3, news.archiveDays)
        assertEquals(0, news.position)
        val sports = list[1]
        assertEquals(7, sports.number) // a number given as a number
        assertEquals("http://img.portal.test/s.png", sports.logo)
        assertEquals(StalkerParser.syntheticRef(pid, "102"), sports.epgRef)
        assertEquals("sp:2d0c6a3e:102", sports.epgRef)
        val odd = list[2]
        assertNull(odd.groupId) // genre 99 isn't listed
        assertEquals("http://portal.test/stalker_portal/misc/logos/320/104.png", odd.logo)
        assertEquals(3, odd.number) // no number: position + 1
    }

    @Test fun `the cmds pick is the lowest priority then id`() {
        val p = Placeholder.parse(channels("all_channels.json")!![0].url)!!
        assertEquals("ffrt http://localhost/ch/103_", p.cmd)
        assertTrue(p.needsLink)
        assertEquals("ts", p.ext)
        assertEquals("101", p.channelId)
        assertEquals(pid, p.playlistId)
    }

    @Test fun `direct channels keep their format and need no link`() {
        val list = channels("all_channels.json")!!
        val sports = Placeholder.parse(list[1].url)!!
        assertFalse(sports.needsLink)
        assertEquals("m3u8", sports.ext)
        val odd = Placeholder.parse(list[2].url)!!
        assertEquals("ts", odd.ext)
        val forced = Placeholder.parse(channels("all_channels.json", ChannelRules(pid, base, setOf("1"), output = "m3u8"))!![0].url)!!
        assertEquals("m3u8", forced.ext)
    }

    @Test fun `channels from a bare js array`() {
        val list = channels("all_channels_bare.json")!!
        assertEquals(listOf("201", "202"), list.map { it.id })
        assertEquals(listOf(1, 2), list.map { it.number })
        assertTrue(Placeholder.parse(list[0].url)!!.needsLink) // no flags at all
    }

    @Test fun `synthetic refs differ between playlists`() {
        val other = ChannelRules("9f9f9f9f-0000", base, setOf("1", "2"))
        assertNotEquals(channels("all_channels.json")!![1].epgRef, channels("all_channels.json", other)!![1].epgRef)
    }

    @Test fun `no list is null, never empty`() {
        assertNull(StalkerParser.channels(TreeJsonIn.of("""{"js":false}"""), rules))
        assertNull(StalkerParser.channels(TreeJsonIn.of("""{"js":{"error":"x"}}"""), rules))
        assertEquals(0, StalkerParser.channels(TreeJsonIn.of("""{"js":{"data":[]}}"""), rules)!!.size)
    }

    @Test fun `the row cap`() {
        val list = channels("all_channels.json", ChannelRules(pid, base, emptySet(), max = 2))!!
        assertEquals(2, list.size)
    }

    // ---- Paging ----

    private fun page(name: String) = StalkerParser.page(JSONObject(Fixtures.text(name)))

    @Test fun `paging stops at total_items`() {
        val p = StalkerParser.Paging(rules)
        assertTrue(p.accept(page("ordered_p1.json")))
        assertFalse(p.accept(page("ordered_p2.json")))
        assertEquals(listOf("1", "2", "3"), p.channels.list.map { it.id })
    }

    @Test fun `paging stops on an empty page`() {
        val p = StalkerParser.Paging(rules)
        assertTrue(p.accept(page("ordered_repeat.json")))
        assertFalse(p.accept(StalkerParser.page(JSONObject("""{"js":{"total_items":0,"data":[]}}"""))))
        assertFalse(StalkerParser.Paging(rules).accept(null))
    }

    @Test fun `paging stops on a page with no new id`() {
        val p = StalkerParser.Paging(rules)
        assertTrue(p.accept(page("ordered_repeat.json")))
        assertFalse(p.accept(page("ordered_repeat.json")))
        assertEquals(2, p.channels.list.size)
    }

    private fun rows(ids: IntRange, total: Int) = StalkerParser.page(
        JSONObject("""{"js":{"total_items":$total,"data":[${ids.joinToString(",") { """{"id":"$it","name":"C$it","number":"$it","cmd":"ffrt http://localhost/ch/${it}_"}""" }}]}}"""),
    )

    @Test fun `an empty page long before the portal's count is a list cut short`() {
        val p = StalkerParser.Paging(rules)
        assertTrue(p.accept(rows(1..14, 100)))
        assertFalse("the end isn't known while pages come", p.emptyEarly)
        assertTrue(p.accept(rows(15..28, 100)))
        assertFalse(p.accept(rows(IntRange.EMPTY, 0)))
        assertTrue(p.cutShort)
        assertTrue("worth asking for again", p.emptyEarly)
        // The page came after all: on it goes, to the end.
        for (from in 29..85 step 14) assertTrue(p.accept(rows(from until from + 14, 100)))
        assertFalse(p.accept(rows(99..100, 100)))
        assertFalse(p.cutShort)
        assertFalse(p.emptyEarly)
        assertEquals(100, p.channels.list.size)
    }

    @Test fun `a last page that isn't full ends the list, whatever the portal counts`() {
        val p = StalkerParser.Paging(rules)
        assertTrue(p.accept(rows(1..14, 100)))
        assertTrue(p.accept(rows(15..20, 100)))
        assertFalse(p.accept(rows(IntRange.EMPTY, 100)))
        assertFalse(p.cutShort)
        assertFalse(p.emptyEarly)
    }

    @Test fun `a portal that doesn't count is taken at its word`() {
        val p = StalkerParser.Paging(rules)
        assertTrue(p.accept(rows(1..14, 0)))
        assertFalse(p.accept(null))
        assertFalse(p.cutShort)
        assertFalse(p.emptyEarly)
    }

    @Test fun `a portal that sends one page over and over has more than it gave`() {
        val p = StalkerParser.Paging(rules)
        assertTrue(p.accept(rows(1..14, 100)))
        assertFalse(p.accept(rows(1..14, 100)))
        assertTrue(p.cutShort)
        assertFalse("asking again brings nothing new", p.emptyEarly)
    }

    @Test fun `as many pages are read as the portal's count needs`() {
        fun read(p: StalkerParser.Paging, total: Int): Int {
            var n = 1
            while (p.accept(rows((n - 1) * 2 + 1..minOf(n * 2, 9), total))) n++
            return p.channels.list.size
        }
        val counted = StalkerParser.Paging(rules, atLeast = 3)
        assertEquals("nine channels, two a page", 9, read(counted, 9))
        assertFalse(counted.cutShort)
        val uncounted = StalkerParser.Paging(rules, atLeast = 3)
        assertEquals("three pages where the portal doesn't say", 6, read(uncounted, 0))
        // A wild count doesn't make it read for ever: never more pages than the most channels kept would fill.
        assertEquals(StalkerParser.MAX_CHANNELS / 14 + 1, StalkerParser.pagesFor(Int.MAX_VALUE, 14))
        assertEquals(1_848, StalkerParser.pagesFor(25_866, 14))
        assertEquals(0, StalkerParser.pagesFor(0, 14))
        assertEquals(0, StalkerParser.pagesFor(100, 0))
    }

    // ---- Guide ----

    private val from = 1_767_225_600_000L // 2026-01-01 00:00 UTC
    private val until = from + 24 * 3_600_000L

    private fun epg(refs: Map<String, String>, tz: TimeZone = TimeZone.getTimeZone("UTC")): Map<String, List<Programme>> {
        val out = LinkedHashMap<String, MutableList<Programme>>()
        val n = StalkerParser.epg(TreeJsonIn.of(Fixtures.text("epg_info.json")), refs, from, until, tz) { ref, p ->
            out.getOrPut(ref) { ArrayList() } += p
        }
        assertEquals(out.values.sumOf { it.size }, n)
        return out
    }

    @Test fun `guide timestamps, time strings, window, unknown channels`() {
        val got = epg(mapOf("101" to "news.one", "102" to "sp:2d0c6a3e:102"))
        val news = got.getValue("news.one").sortedBy { it.start }
        assertEquals(2, news.size) // "Old" is before the window
        assertEquals(Programme(1_767_254_400_000L, 1_767_258_000_000L, "Morning", "News", null), news[0])
        assertEquals(1_767_258_000_000L, news[1].start) // 09:00 UTC from the time string
        assertNull(news[1].description)
        val match = got.getValue("sp:2d0c6a3e:102").single()
        assertEquals(1_767_261_600_000L, match.stop)
        assertNull(match.description)
        assertEquals(setOf("news.one", "sp:2d0c6a3e:102"), got.keys)
    }

    @Test fun `time strings are read in the given zone`() {
        val got = epg(mapOf("101" to "news.one"), TimeZone.getTimeZone("Europe/Berlin"))
        val byTime = got.getValue("news.one").single { it.title == "By time" }
        assertEquals(1_767_254_400_000L, byTime.start) // 09:00 Berlin is 08:00 UTC
    }

    @Test fun `a ref shared by two channels is written from one only`() {
        val got = epg(mapOf("101" to "shared", "105" to "shared"))
        val titles = got.getValue("shared").map { it.title }.toSet()
        assertTrue(titles == setOf("Morning", "By time") || titles == setOf("Twin"))
    }

    // ---- Account ----

    @Test fun `expiry formats`() {
        val utc = TimeZone.getTimeZone("UTC")
        assertEquals(1_801_439_999_000L, StalkerParser.expiry(JSONObject(Fixtures.text("main_info.json")), utc))
        assertEquals(1_801_353_600_000L, StalkerParser.expiry(JSONObject("""{"js":{"expire_billing_date":"2027-01-31"}}"""), utc))
        assertEquals(
            1_801_434_000_000L,
            StalkerParser.expiry(JSONObject("""{"js":{"end_date":"0000-00-00 00:00:00","phone":"January 31, 2027, 10:20 PM"}}"""), utc),
        )
        assertEquals(0L, StalkerParser.expiry(JSONObject("""{"js":{"phone":"+44 1234"}}"""), utc))
        assertEquals(0L, StalkerParser.expiry(JSONObject("""{"js":false}"""), utc))
    }
}
