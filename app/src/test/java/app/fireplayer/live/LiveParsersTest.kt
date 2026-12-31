package app.fireplayer.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.json.JSONArray
import org.kxml2.io.KXmlParser
import java.io.IOException
import java.io.Reader
import java.io.StringReader

class LiveParsersTest {

    // ---- M3U ------------------------------------------------------------------------------------------------------

    private val m3u = """
        #EXTM3U url-tvg="http://epg.example/guide.xml,http://epg.example/other.xml"
        #EXTINF:-1 tvg-id="news.one" tvg-name="News One" tvg-logo="http://logo/1.png" tvg-chno="7" group-title="News, Local",News One HD
        http://stream.example/1.ts?token=a
        #EXTINF:-1 tvg-id="" group-title="Sports",Sports, Live
        http://stream.example/2.ts
        #EXTINF:-1 group-title="Sports",Sports, Live
        http://stream.example/3.ts
        #EXTINF:-1 catchup-days="3",Plain
        #EXTGRP:Extra
        http://stream.example/4.ts
    """.trimIndent()

    @Test fun m3uReadsAttributesNamesAndEpgLink() {
        val parsed = M3uParser.parse(m3u)
        assertEquals("http://epg.example/guide.xml", parsed.epgUrl)
        assertEquals(4, parsed.entries.size)
        val first = parsed.entries[0]
        assertEquals("News One", first.name)
        assertEquals("News, Local", first.group) // a comma inside a quoted attribute isn't the name separator
        assertEquals("news.one", first.tvgId)
        assertEquals(7, first.number)
        assertEquals("http://logo/1.png", first.logo)
        assertEquals("Sports, Live", parsed.entries[1].name) // the display name keeps its own commas
        assertNull(parsed.entries[1].tvgId)
        assertEquals("Extra", parsed.entries[3].group)
        assertEquals(3, parsed.entries[3].archiveDays)
    }

    @Test fun m3uChannelIdsAreStableAndNeverTheStreamLink() {
        val a = M3uParser.toPlaylist("p", M3uParser.parse(m3u))
        // The same playlist with new stream tokens and a reordered list: ids don't change.
        val moved = m3u.replace("token=a", "token=b").replace("stream.example", "cdn2.example")
        val b = M3uParser.toPlaylist("p", M3uParser.parse(moved))
        assertEquals(a.channels.map { it.id }, b.channels.map { it.id })
        assertTrue(a.channels.none { it.id.contains("stream.example") })
        // tvg-id when unique; name + group otherwise; exact duplicates numbered.
        assertEquals("t:news.one", a.channels[0].id)
        assertEquals("n:sports, live|sports", a.channels[1].id)
        assertEquals("n:sports, live|sports#2", a.channels[2].id)
        assertEquals(a.channels.size, a.channels.map { it.id }.toSet().size)
    }

    @Test fun m3uGroupsKeepPlaylistOrder() {
        val p = M3uParser.toPlaylist("p", M3uParser.parse(m3u))
        assertEquals(listOf("News, Local", "Sports", "Extra"), p.groups.map { it.name })
        assertEquals(listOf(0, 1, 2), p.groups.map { it.position })
        assertEquals(7, p.channels[0].number)
        assertEquals(2, p.channels[1].number) // no tvg-chno: playlist position + 1
    }

    @Test fun m3uDuplicateTvgIdsFallBackToNames() {
        val text = "#EXTM3U\n#EXTINF:-1 tvg-id=\"x\",A\nhttp://a\n#EXTINF:-1 tvg-id=\"x\",B\nhttp://b\n"
        val p = M3uParser.toPlaylist("p", M3uParser.parse(text))
        assertNotEquals(p.channels[0].id, p.channels[1].id)
        assertEquals("x", p.channels[0].epgRef) // still listed under that EPG id
    }

    // ---- Xtream ---------------------------------------------------------------------------------------------------

    @Test fun xtreamAccountActiveAndExpiry() {
        val a = XtreamParser.account("""{"user_info":{"auth":1,"status":"Active","exp_date":"1800000000","max_connections":"2","active_cons":"1"}}""")!!
        assertTrue(a.active)
        assertEquals(1_800_000_000_000L, a.expiresAt)
        assertEquals(2, a.maxConnections)
        assertEquals(1, a.activeConnections)
        val expired = XtreamParser.account("""{"user_info":{"auth":1,"status":"Expired"}}""")!!
        assertFalse(expired.active)
        assertNull(XtreamParser.account("""{"error":"no"}"""))
        assertNull(XtreamParser.account("<html>"))
    }

    @Test fun xtreamLiveStreams() {
        val cats = """[{"category_id":"1","category_name":"News"},{"category_id":"2","category_name":"Sports"}]"""
        val streams = """[
            {"num":5,"name":" News One ","stream_id":101,"stream_icon":"http://l/1.png","epg_channel_id":"news.one","category_id":"1","tv_archive":1,"tv_archive_duration":"3"},
            {"num":"6","name":"Orphan","stream_id":"102","stream_icon":"","epg_channel_id":null,"category_id":"99"},
            {"num":7,"name":"Twice","stream_id":101}
        ]"""
        val p = XtreamParser.live("pl", cats, StringReader(streams)) { id, _ -> "http://s/live/u/p/$id.ts" }!!
        assertEquals(2, p.groups.size)
        assertEquals(2, p.channels.size) // the repeated stream_id is dropped
        val a = p.channels[0]
        assertEquals("101", a.id)
        assertEquals(5, a.number)
        assertEquals("News One", a.name)
        assertEquals("1", a.groupId)
        assertEquals("news.one", a.epgRef)
        assertEquals(3, a.archiveDays)
        assertEquals("http://s/live/u/p/101.ts", a.url)
        val b = p.channels[1]
        assertNull(b.groupId) // an unknown category isn't invented
        assertNull(b.logo)
        assertNull(b.epgRef)
    }

    @Test fun xtreamAnswersThatArentListsAreAFailedUpdateNotAnEmptyPlaylist() {
        assertNull(live("[]", "<html>Login failed</html>"))
        assertNull(live("[]", """{"user_info":{"auth":0}}"""))
        assertNull(live("[]", ""))
        assertNull(live("{\"error\":1}", "[]"))
        assertNull(live("", "[]"))
        // A real empty answer is still allowed (a provider with no live channels).
        assertEquals(0, live("[]", " [] ")!!.channels.size)
    }

    @Test fun xtreamACutOffListIsAFailedUpdateNotAShorterOne() {
        assertNull(live("[]", """[{"stream_id":1,"name":"A"},{"stream_id":2,"name":"B"}"""))
        assertNull(live("[]", """[{"stream_id":1,"name":"A"},{"stream_id":2,"na"""))
        assertNull(live("[]", """[{"stream_id":1,"name":"A"},"""))
    }

    @Test fun xtreamStreamsReadAsTheyArriveGiveWhatTheWholeAnswerGave() {
        val before = liveAsBefore("pl", XTREAM_CATS, XTREAM_STREAMS, EXT_URL)!!
        // What the sample is: what the whole answer read as a tree made of it.
        assertEquals(listOf("1", "2", "3"), before.groups.map { it.id })
        assertEquals(
            listOf("1001", "1002", "1003", "1004", "1005", "1006", "1007", "12345678901", "1009", "1010", "1011", "1012", "1013"),
            before.channels.map { it.id },
        )
        for (reader in listOf(StringReader(XTREAM_STREAMS), Trickle(XTREAM_STREAMS, 1), Trickle(XTREAM_STREAMS, 5))) {
            val now = XtreamParser.live("pl", XTREAM_CATS, reader, EXT_URL)!!
            assertEquals(before.groups, now.groups)
            assertEquals(before.channels, now.channels)
        }
    }

    @Test fun xtreamABigListGivesWhatTheWholeAnswerGave() {
        val streams = bigStreams(3_000)
        val before = liveAsBefore("pl", XTREAM_CATS, streams, EXT_URL)!!
        assertTrue(before.channels.size > 2_500)
        for (reader in listOf(StringReader(streams), Trickle(streams, 3), Trickle(streams, 4_099))) {
            assertEquals(before.channels, XtreamParser.live("pl", XTREAM_CATS, reader, EXT_URL)!!.channels)
        }
    }

    @Test fun xtreamChannelsAreMadeAsTheListArrivesNotOnceItsAllIn() {
        val streams = bigStreams(2_000)
        val reader = Trickle(streams, 256)
        var readAtFirst = -1
        val p = XtreamParser.live("pl", XTREAM_CATS, reader) { id, _ -> if (readAtFirst < 0) readAtFirst = reader.at; id }!!
        assertTrue(p.channels.size > 1_500)
        // The first channel was made with a few hundred characters read, not the whole list (about 500 KB).
        assertTrue("$readAtFirst of ${streams.length}", readAtFirst in 1..20_000)
    }

    @Test fun xtreamAFailedReadGoesOnToTheCaller() {
        class Reset : IOException()
        val reset = object : Reader() {
            var n = 0
            override fun read(cbuf: CharArray, off: Int, len: Int): Int {
                if (n++ > 0) throw Reset()
                val part = """[{"stream_id":1,"name":"A"},"""
                part.toCharArray().copyInto(cbuf, off)
                return part.length
            }
            override fun close() {}
        }
        // Said as the download's failure (cut off), not taken for a garbled list.
        assertThrows(Reset::class.java) { XtreamParser.live("pl", "[]", reset) { id, _ -> id } }
        // Nor is running out of memory: never swallowed as "no list".
        val full = object : Reader() {
            override fun read(cbuf: CharArray, off: Int, len: Int): Int = throw OutOfMemoryError()
            override fun close() {}
        }
        assertThrows(OutOfMemoryError::class.java) { XtreamParser.live("pl", "[]", full) { id, _ -> id } }
    }

    private fun live(cats: String, streams: String) = XtreamParser.live("pl", cats, StringReader(streams)) { id, _ -> id }

    private val EXT_URL = { id: String, ext: String? -> "http://s/live/u/p/$id.${ext ?: "ts"}" }

    private val XTREAM_CATS = """[{"category_id":"1","category_name":"News"},{"category_id":"2","category_name":"Sports \u00e9"},""" +
        """{"category_id":3,"category_name":"Kids","parent_id":0},{"category_id":"1","category_name":"Again"},{"category_name":"No id"}]"""

    /**
     * An Xtream get_live_streams answer as providers write it (PHP's escapes: \/ and \u), and every form the fields
     * read come in: numbers and strings, nulls, empty, missing, true, repeated or missing ids, nested values, items
     * that aren't channels. Only what org.json read alike on the TV and here (a null name differs: "null" there).
     */
    private val XTREAM_STREAMS = """
        [{"num":1,"name":"BBC One HD","stream_type":"live","stream_id":1001,"stream_icon":"http:\/\/logo.example\/bbc1.png",
          "epg_channel_id":"bbc1.uk","added":"1690000000","is_adult":"0","category_id":"1","category_ids":[1,2],"custom_sid":"",
          "tv_archive":1,"direct_source":"","tv_archive_duration":7,"thumbnail":""},
         {"num":"2","name":"  Sky News \u2605 ","stream_id":"1002","stream_icon":"","epg_channel_id":"","category_id":2,
          "tv_archive":"1","tv_archive_duration":"3","container_extension":"m3u8"},
         {"num":null,"name":"Fran\u00e7ais \ud83d\ude00 \"Quoted\" back\\slash\ttab","stream_id":1003,"stream_icon":null,
          "epg_channel_id":null,"category_id":null,"tv_archive":null,"container_extension":null},
         {"num":"","name":"","stream_id":1004,"category_id":"","tv_archive":0,"tv_archive_duration":"9"},
         {"stream_id":1005},
         {"num":4,"name":"Repeated id","stream_id":1001},
         {"num":5,"name":"No id"},
         {"num":6,"name":"Null id","stream_id":null},
         {"num":7,"name":"Blank id","stream_id":"  "},
         null, 5, "text", [1,{"stream_id":9}], true,
         {"num":-3,"name":"Unknown group","stream_id":1006,"category_id":"99","epg_channel_id":"null","tv_archive":true,"tv_archive_duration":2},
         {"num":3.0,"name":24,"stream_id":1007,"category_id":3,"tv_archive":"1","tv_archive_duration":2.5,"meta":{"a":[1,{"b":"]"}]}},
         {"num":12345678901,"name":"Big id","stream_id":12345678901,"epg_channel_id":"big.id","stream_icon":"http:\/\/l\/x.png?a=1&b=é"},
         {"name":"Ελληνικά 中文","stream_id":"1009","num":"0009","tv_archive":"0","container_extension":"ts"},
         {"name":"Booleans","stream_id":1010,"num":true,"stream_icon":false,"epg_channel_id":true,"tv_archive":"1","tv_archive_duration":null},
         {"name":"Spaces","stream_id":1011,"num":" 8 ","category_id":" 1 ","epg_channel_id":"  ","stream_icon":" "},
         {"name":"Last","stream_id":1012,"num":1012,"category_id":"1","epg_channel_id":"last.one","tv_archive":1,"tv_archive_duration":"x"},
         {"name":"Last","stream_id":1013,"num":1013}
        ]
    """.trimIndent()

    /** [n] channels in every form the fields come in (see [XTREAM_STREAMS]), with a few repeats and non-channels. */
    private fun bigStreams(n: Int): String = buildString {
        append("[\n")
        for (i in 0 until n) {
            if (i > 0) append(",\n")
            if (i % 211 == 7) { append(if (i % 2 == 0) "null" else "[{\"stream_id\":$i}]"); continue }
            val id = when {
                i % 97 == 5 -> "\"stream_id\":${i - 1},"
                i % 101 == 9 -> ""
                i % 103 == 11 -> "\"stream_id\":null,"
                i % 3 == 0 -> "\"stream_id\":$i,"
                else -> "\"stream_id\":\"$i\","
            }
            val num = when (i % 6) { 0 -> "$i"; 1 -> "\"$i\""; 2 -> "null"; 3 -> "\"\""; 4 -> "-$i"; else -> "\"x$i\"" }
            val name = when (i % 7) {
                0 -> "\"Channel $i\""
                1 -> "\" Spaced \\u00e9 $i \""
                2 -> "\"Quote \\\" and \\\\ $i \\ud83d\\ude00\""
                3 -> "\"\""
                4 -> "$i"
                5 -> "\"Ελληνικά $i\""
                else -> "\"Tab\\t$i\""
            }
            val icon = when (i % 4) { 0 -> "\"http:\\/\\/logo.example\\/$i.png\""; 1 -> "\"\""; 2 -> "null"; else -> "\"null\"" }
            val epg = when (i % 5) { 0 -> "\"ch$i.epg\""; 1 -> "null"; 2 -> "\"\""; 3 -> "\"null\""; else -> "\"e\\u00e9$i\"" }
            val cat = when (i % 8) { 0 -> "\"1\""; 1 -> "2"; 2 -> "\"3\""; 3 -> "null"; 4 -> "\"\""; 5 -> "\"9\""; 6 -> "3"; else -> "\"2\"" }
            val archive = when (i % 9) {
                0 -> "\"tv_archive\":1,\"tv_archive_duration\":$i,"
                1 -> "\"tv_archive\":\"1\",\"tv_archive_duration\":\"${i % 30}\","
                2 -> "\"tv_archive\":0,\"tv_archive_duration\":5,"
                3 -> "\"tv_archive\":true,"
                4 -> "\"tv_archive\":\"1\",\"tv_archive_duration\":null,"
                5 -> "\"tv_archive\":null,"
                else -> ""
            }
            val ext = when (i % 3) { 0 -> "\"container_extension\":\"m3u8\","; 1 -> "\"container_extension\":null,"; else -> "" }
            append("{\"num\":$num,\"name\":$name,$id\"stream_type\":\"live\",\"stream_icon\":$icon,\"epg_channel_id\":$epg,")
            append("\"added\":\"${1_690_000_000 + i}\",\"category_id\":$cat,\"category_ids\":[1,2,{\"x\":\"}\"}],$archive$ext")
            append("\"direct_source\":\"http:\\/\\/src.example\\/$i\",\"thumbnail\":\"\",\"custom_sid\":null}")
        }
        append("\n]")
    }

    /** [XtreamParser.live] as it was before the list was read as it arrives: the whole answer read as one org.json tree. */
    private fun liveAsBefore(playlistId: String, categoriesJson: String, streamsJson: String, streamUrl: (String, String?) -> String): ParsedPlaylist? {
        val categories = runCatching { JSONArray(categoriesJson.trim()) }.getOrNull() ?: return null
        val streamsArr = runCatching { JSONArray(streamsJson.trim()) }.getOrNull() ?: return null
        val groups = ArrayList<ChannelGroup>()
        val known = HashSet<String>()
        categories.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("category_id").takeIf { it.isNotBlank() } ?: continue
                if (known.add(id)) groups += ChannelGroup(playlistId, id, o.optString("category_name", id), groups.size)
            }
        }
        val channels = ArrayList<Channel>()
        val seen = HashSet<String>()
        streamsArr.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.opt("stream_id")?.toString()?.takeIf { it.isNotBlank() && it != "null" } ?: continue
                if (!seen.add(id)) continue
                val cat = o.opt("category_id")?.toString()?.takeIf { it.isNotBlank() && it != "null" }
                val epg = o.optString("epg_channel_id", "").takeIf { it.isNotBlank() && it != "null" }
                channels += Channel(
                    playlistId = playlistId,
                    id = id,
                    number = o.optString("num", "").toIntOrNull() ?: (channels.size + 1),
                    name = o.optString("name", id).trim(),
                    logo = o.optString("stream_icon", "").takeIf { it.isNotBlank() && it != "null" },
                    groupId = cat?.takeIf { it in known },
                    url = streamUrl(id, o.optString("container_extension", "").takeIf { it.isNotBlank() && it != "null" }),
                    epgRef = epg,
                    archiveDays = if (o.optString("tv_archive", "0") == "1") o.optString("tv_archive_duration", "0").toIntOrNull() ?: 0 else 0,
                    position = channels.size,
                )
            }
        }
        return ParsedPlaylist(groups, channels)
    }

    // ---- XMLTV ----------------------------------------------------------------------------------------------------

    @Test fun xmltvProgrammesWithoutStopEndAtTheNextOne() {
        val doc = """<tv>
          <programme start="20261117180000 +0000" channel="a"><title>First</title></programme>
          <programme start="20261117183000 +0000" channel="b"><title>Other</title></programme>
          <programme start="20261117190000 +0000" channel="a"><title>Second</title></programme>
        </tv>"""
        val from = XmltvReader.epoch("20261117000000 +0000")
        val until = XmltvReader.epoch("20261120000000 +0000")
        val items = read(doc, setOf("a", "b"), from, until).associateBy { it.programme.title }
        assertEquals(XmltvReader.epoch("20261117190000 +0000"), items["First"]!!.programme.stop)
        // The last one of a channel gets an hour.
        assertEquals(XmltvReader.epoch("20261117200000 +0000"), items["Second"]!!.programme.stop)
        assertEquals(XmltvReader.epoch("20261117193000 +0000"), items["Other"]!!.programme.stop)
    }


    private fun read(xml: String, wanted: Set<String>, from: Long, until: Long): List<XmltvReader.Item> {
        val parser = KXmlParser()
        parser.setInput(StringReader(xml))
        val out = ArrayList<XmltvReader.Item>()
        XmltvReader.read(parser, wanted, from, until) { out += it }
        return out
    }

    private val xml = """<?xml version="1.0"?>
        <tv>
          <channel id="a"><display-name>A</display-name></channel>
          <programme start="20261117090000 +0000" stop="20261117100000 +0000" channel="a"><title>Old</title></programme>
          <programme start="20261117180000 +0100" stop="20261117190000 +0100" channel="a"><title lang="en">Evening</title><desc>About <b>it</b></desc><category>News</category><category>Talk</category></programme>
          <programme start="20261117180000 +0000" stop="20261117190000 +0000" channel="b"><title>Other channel</title></programme>
          <programme start="20261125180000 +0000" stop="20261125190000 +0000" channel="a"><title>Far future</title></programme>
          <programme start="20261117200000" stop="20261117190000" channel="a"><title>Bad times</title></programme>
        </tv>"""

    @Test fun xmltvKeepsOnlyWantedChannelsInsideTheWindow() {
        val from = XmltvReader.epoch("20261117120000 +0000")
        val until = XmltvReader.epoch("20261120000000 +0000")
        val items = read(xml, setOf("a"), from, until)
        // "Old" ended before the window (retention enforced while reading), "Other channel" isn't wanted,
        // "Far future" is past the horizon, "Bad times" ends before it starts.
        assertEquals(listOf("Evening"), items.map { it.programme.title })
        val p = items[0].programme
        assertEquals(XmltvReader.epoch("20261117170000 +0000"), p.start) // +0100 is an hour ahead of UTC
        assertEquals("About it", p.description)
        assertEquals("News", p.category)
    }

    @Test fun xmltvTimes() {
        assertEquals(0L, XmltvReader.epoch(""))
        assertEquals(0L, XmltvReader.epoch("garbage"))
        val utc = XmltvReader.epoch("20261117180000 +0000")
        assertEquals(utc, XmltvReader.epoch("20261117180000"))
        assertEquals(utc, XmltvReader.epoch("20261117130000 -0500"))
        assertEquals(utc, XmltvReader.epoch("20261117190000 +01:00"))
        assertEquals(utc, XmltvReader.epoch("202611171800 +0000"))
    }

    // ---- Keys and scopes ------------------------------------------------------------------------------------------

    @Test fun keysAndScopesRoundTrip() {
        val k = ChannelKey("pl-1", "t:a/b")
        assertEquals(k, ChannelKey.parse(k.toString()))
        assertNull(ChannelKey.parse("nope"))
        assertNull(ChannelKey.parse(null))
        for (s in listOf(GuideScope.AllPlaylists, GuideScope.AllFavorites, GuideScope.AllChannels("p"), GuideScope.Favorites("p"), GuideScope.Group("p", "g|1"))) {
            assertEquals(s, GuideScope.decode(s.encode()))
        }
        assertEquals(GuideScope.Saved("sports"), GuideScope.decode("s|sports"))
        assertEquals("s|sports", GuideScope.Saved("sports").encode())
        assertFalse(GuideScope.Saved("sports").isFavorites)
        assertNull(GuideScope.decode("x|y"))
    }

    @Test fun everyPlaylistsFavoritesIsStoredAsFav() {
        assertEquals("fav", GuideScope.AllFavorites.encode())
        assertEquals(GuideScope.AllFavorites, GuideScope.decode("fav"))
        assertEquals(GuideScope.AllPlaylists, GuideScope.decode("all"))
        // Anything else is no scope (the guide then opens on All playlists), as an older FirePlayer reads "fav".
        assertNull(GuideScope.decode("fav|x"))
        assertNull(GuideScope.decode("favorites"))
        assertNull(GuideScope.decode(""))
        assertNull(GuideScope.decode(null))
    }

    @Test fun bothFavoritesListsAreFavorites() {
        assertTrue(GuideScope.Favorites("p").isFavorites)
        assertTrue(GuideScope.AllFavorites.isFavorites)
        assertFalse(GuideScope.AllPlaylists.isFavorites)
        assertFalse(GuideScope.AllChannels("p").isFavorites)
        assertFalse(GuideScope.Group("p", "g").isFavorites)
    }

    @Test
    fun fastXmltvTimesMatchTheDateFormatter() {
        // The digit-by-digit reader must agree with the formatter it replaces, across years, leap days, month ends,
        // offsets in both spellings and both directions, and with or without seconds.
        val utc = java.util.TimeZone.getTimeZone("UTC")
        fun reference(body: String, pattern: String, offsetMin: Int): Long =
            java.text.SimpleDateFormat(pattern, java.util.Locale.US).apply { timeZone = utc; isLenient = false }.parse(body)!!.time - offsetMin * 60_000L
        val dates = listOf("19991231", "20000229", "20240229", "20260101", "20261117", "20261231", "20380119", "21000301")
        val clocks = listOf("000000", "235959", "120000", "093015")
        val offsets = listOf("" to 0, " +0000" to 0, " -0500" to -300, "+0530" to 330, " +05:30" to 330, " -1200" to -720, " Z" to 0, "Z" to 0)
        for (d in dates) for (c in clocks) for ((o, min) in offsets) {
            val text = d + c + o
            assertEquals(text, reference(d + c, "yyyyMMddHHmmss", min), XmltvReader.epoch(text))
            val short = d + c.substring(0, 4) + o
            assertEquals(short, reference(d + c.substring(0, 4), "yyyyMMddHHmm", min), XmltvReader.epoch(short))
        }
        // Impossible dates aren't times (the formatter isn't lenient either), nor is trailing junk.
        assertEquals(0L, XmltvReader.epoch("20260230120000 +0000"))
        assertEquals(0L, XmltvReader.epoch("20261317120000 +0000"))
        assertEquals(0L, XmltvReader.epoch("20261117120000 +0000 x"))
        // Other spellings still go the long way.
        assertEquals(reference("2026-11-17T12:00:00", "yyyy-MM-dd'T'HH:mm:ss", 60), XmltvReader.epoch("2026-11-17T12:00:00+01:00"))
    }
}
