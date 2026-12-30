package org.imdtv.iptvtv.data.epg

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
class XmltvParserTest {
    private fun ms(iso: String) = Instant.parse(iso).toEpochMilli()

    @Test
    fun rejectsHiddenProgrammesBeforeDecodingTimestamps() {
        val programmes = mutableListOf<XProgramme>()
        val timed = mutableListOf<String>()
        val channels = mutableListOf<XChannel>()
        val xml = """<tv><channel id="hidden"><display-name>Hidden</display-name></channel>
            <channel id="shown"><display-name>Shown</display-name></channel>
            <programme channel="hidden" start="garbage"><title>Hidden</title></programme>
            <programme channel="shown" start="20261108180000 +0000" stop="20261108190000 +0000"><title>Shown</title></programme></tv>"""
        val skipped = XmltvParser().parseSelected(xml.byteInputStream(), channels::add, programmes::add,
            acceptChannel = { it == "shown" }, acceptProgramme = { id, _, _ -> timed += id; true })
        assertEquals(0, skipped)
        assertEquals(listOf("hidden", "shown"), channels.map { it.id })
        assertEquals(listOf("shown"), timed)
        assertEquals(listOf("Shown"), programmes.map { it.title })
    }

    @Test
    fun parsesChannelsAndProgrammes() {
        val channels = mutableListOf<XChannel>()
        val programmes = mutableListOf<XProgramme>()
        val skipped = XmltvParser().parse(javaClass.getResourceAsStream("/xmltv/guide.xml")!!, channels::add, programmes::add)

        assertEquals(0, skipped)
        assertEquals(
            listOf(XChannel("bbc1.uk", listOf("BBC One", "BBC One HD"), "http://i/bbc1.png"), XChannel("itv1.uk", listOf("ITV 1"), null)),
            channels,
        )
        assertEquals(listOf("News at Six", "Regional News", "Quiz"), programmes.map { it.title })
        val news = programmes[0]
        assertEquals("bbc1.uk", news.channelId)
        assertEquals(ms("2026-11-08T18:00:00Z"), news.start)
        assertEquals(ms("2026-11-08T18:30:00Z"), news.stop)
        assertEquals("The latest & greatest news.", news.desc)
        assertEquals("S1E5", news.episodeNum)
        assertEquals("http://i/news.png", news.icon)
        assertNull(programmes[1].desc)
        assertEquals(ms("2026-11-08T18:00:00Z"), programmes[2].start)
        assertEquals("Questions.", programmes[2].desc)
    }

    @Test
    fun ratingBecomesAnAge() {
        val xml = """<tv><programme start="20261108180000 +0000" stop="20261108190000 +0000" channel="c"><title>Film</title>
            <rating system="BBFC"><value>15</value><icon src="x"/></rating></programme>
            <programme start="20261108190000 +0000" stop="20261108200000 +0000" channel="c"><title>News</title></programme></tv>"""
        val programmes = mutableListOf<XProgramme>()
        XmltvParser().parse(xml.byteInputStream(), {}, programmes::add)
        assertEquals(listOf(15, null), programmes.map { it.ageRating })
    }

    @Test
    fun subTitleStandsInForAMissingDesc() {
        val xml = """<tv><programme start="20261124170000 +0000" stop="20261124200000 +0000" channel="TNT.Sports.2.HD.uk"><title>Live UEFA Champions League</title>
            <sub-title>Galatasaray v Aston Villa (Kick-off 5.45pm)</sub-title></programme>
            <programme start="20261124200000 +0000" stop="20261124210000 +0000" channel="c"><title>Quiz</title><sub-title>Round 1</sub-title><desc>Questions.</desc></programme></tv>"""
        val programmes = mutableListOf<XProgramme>()
        XmltvParser().parse(xml.byteInputStream(), {}, programmes::add)
        assertEquals(listOf("Galatasaray v Aston Villa (Kick-off 5.45pm)", "Questions."), programmes.map { it.desc })
    }

    @Test
    fun timeOffsets() {
        assertEquals(ms("2026-10-25T00:30:00Z"), XmltvTime.parse("20261025013000 +0100"))
        assertEquals(ms("2026-10-25T01:30:00Z"), XmltvTime.parse("20261025013000 +0000"))
        assertEquals(ms("2026-10-25T01:30:00Z"), XmltvTime.parse("20261025013000"))
        assertEquals(ms("2026-10-25T06:00:00Z"), XmltvTime.parse("20261025013000 -0430"))
        assertNull(XmltvTime.parse("garbage"))
        assertNull(XmltvTime.parse("20261345013000"))
    }

    @Test
    fun toleratesBareAmpersandAndHtmlEntities() {
        val xml = """
            <tv>
              <channel id="a"><display-name>M&S TV</display-name></channel>
              <programme start="20261108180000 +0000" stop="20261108183000 +0000" channel="a"><title>Tom & Jerry</title><desc>Cat&nbsp;and mouse</desc></programme>
            </tv>
        """.trimIndent()
        val channels = mutableListOf<XChannel>()
        val programmes = mutableListOf<XProgramme>()
        val skipped = XmltvParser().parse(xml.byteInputStream(), channels::add, programmes::add)
        assertEquals(0, skipped)
        assertEquals("M&S TV", channels.single().displayNames.single())
        assertEquals("Tom & Jerry", programmes.single().title)
        assertEquals(true, programmes.single().desc!!.startsWith("Cat"))
    }

    @Test(expected = org.xmlpull.v1.XmlPullParserException::class)
    fun rejectsAnHtmlErrorPageReturnedAs200() {
        XmltvParser().parse("<html><body>Access denied</body></html>".byteInputStream(), {}, {})
    }

    @Test(expected = Exception::class)
    fun truncatedBeforeRootEndThrows() {
        val xml = """<tv><programme start="20261108180000 +0000" stop="20261108183000 +0000" channel="a"><title>T</title></programme>"""
        XmltvParser().parse(xml.byteInputStream(), {}, {})
    }

    @Test
    fun skipsBadProgramme() {
        val xml = """
            <tv>
              <programme start="garbage" stop="20261108183000 +0000" channel="a"><title>Bad</title></programme>
              <programme start="20261108180000 +0000" stop="20261108183000 +0000" channel="a"><title>Good</title></programme>
            </tv>
        """.trimIndent()
        val programmes = mutableListOf<XProgramme>()
        val skipped = XmltvParser().parse(xml.byteInputStream(), {}, programmes::add)
        assertEquals(1, skipped)
        assertEquals(listOf("Good"), programmes.map { it.title })
    }

    @Test
    fun titleLineBreaksBecomeSpaces() {
        val xml = "<tv><programme start=\"20261108180000 +0000\" stop=\"20261108183000 +0000\" channel=\"a\"><title>Line One:\n   The Second  Line\r\n</title></programme></tv>"
        val programmes = mutableListOf<XProgramme>()
        XmltvParser().parse(xml.byteInputStream(), {}, programmes::add)
        assertEquals("Line One: The Second Line", programmes.single().title)
    }
    @Test fun rejectsUnusedProgrammeBodiesButKeepsMetadataAndMalformedCount() {
        val xml = """<tv>
            <channel id="dk"><display-name>DR1</display-name></channel>
            <channel id="other"><display-name>Other</display-name></channel>
            <programme start="20261108180000 +0000" stop="20261108183000 +0000" channel="other"><title>Unused</title></programme>
            <programme start="20261108180000 +0000" stop="20261108183000 +0000" channel="dk"><title>TV Avisen</title><desc>Nyheder</desc><category>News</category></programme>
            <programme start="20261108100000 +0000" stop="20261108110000 +0000" channel="dk"><title>Too early</title></programme>
            <programme start="bad" stop="20261108183000 +0000" channel="dk"><title>Invalid</title></programme>
            </tv>"""
        val programmes = mutableListOf<XProgramme>()
        val skipped = XmltvParser().parse(xml.byteInputStream(), {}, programmes::add) { channel, start, _ ->
            channel == "dk" && start >= ms("2026-11-08T18:00:00Z")
        }
        assertEquals(1, skipped)
        assertEquals("TV Avisen", programmes.single().title)
        assertEquals("Nyheder", programmes.single().desc)
        assertEquals(listOf("News"), programmes.single().categories)
    }

}
