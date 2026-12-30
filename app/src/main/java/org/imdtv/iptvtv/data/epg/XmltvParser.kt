package org.imdtv.iptvtv.data.epg

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.InputStream
import java.time.LocalDateTime
import java.time.ZoneOffset

data class XChannel(val id: String, val displayNames: List<String>, val icon: String?)

data class XProgramme(
    val channelId: String,
    val start: Long,
    val stop: Long,
    val title: String,
    val desc: String?,
    val episodeNum: String?,
    val icon: String?,
    val ageRating: Int? = null,
    val categories: List<String> = emptyList(),
)

object XmltvTime {
    private val FORMAT = Regex("""^\s*(\d{4})(\d{2})(\d{2})(\d{2})(\d{2})(\d{2})?\s*(?:([+-])(\d{2}):?(\d{2}))?""")

    /** `yyyyMMddHHmm[ss][ ±HHMM]` → epoch millis; a missing offset means UTC. */
    fun parse(s: String): Long? {
        val m = FORMAT.find(s) ?: return null
        val g = m.groupValues
        return try {
            val local = LocalDateTime.of(g[1].toInt(), g[2].toInt(), g[3].toInt(), g[4].toInt(), g[5].toInt(), g[6].ifEmpty { "0" }.toInt())
            val offset = if (g[7].isEmpty()) ZoneOffset.UTC else {
                val sign = if (g[7] == "-") -1 else 1
                ZoneOffset.ofHoursMinutes(sign * g[8].toInt(), sign * g[9].toInt())
            }
            local.toInstant(offset).toEpochMilli()
        } catch (e: java.time.DateTimeException) {
            null
        }
    }
}

/** Streaming XMLTV reader: memory use is independent of document size. */
class XmltvParser {

    /** Returns the number of programmes skipped as malformed. */
    fun parse(input: InputStream, onChannel: (XChannel) -> Unit, onProgramme: (XProgramme) -> Unit): Int =
        parse(input, onChannel, onProgramme) { _, _, _ -> true }

    /** Reject unwanted channel/time windows before parsing titles, descriptions, categories or ratings. */
    fun parse(input: InputStream, onChannel: (XChannel) -> Unit, onProgramme: (XProgramme) -> Unit,
              acceptProgramme: (String, Long, Long) -> Boolean): Int =
        parseSelected(input, onChannel, onProgramme, { true }, acceptProgramme)

    /** Fast path for a known directory: skip unwanted channel bodies without decoding their timestamps. */
    fun parseSelected(input: InputStream, onChannel: (XChannel) -> Unit, onProgramme: (XProgramme) -> Unit,
                      acceptChannel: (String) -> Boolean, acceptProgramme: (String, Long, Long) -> Boolean): Int =
        parseInternal(input, onChannel, onProgramme, acceptProgramme, null, acceptChannel)

    /** First pass over interleaved XMLTV: read channel names and IDs without decoding any programme timestamps or bodies. */
    fun scanDirectory(input: InputStream, onChannel: (XChannel) -> Unit, onProgrammeId: (String) -> Unit) {
        parseInternal(input, onChannel, {}, { _, _, _ -> false }, onProgrammeId, { true })
    }

    private fun parseInternal(input: InputStream, onChannel: (XChannel) -> Unit, onProgramme: (XProgramme) -> Unit,
                              acceptProgramme: (String, Long, Long) -> Boolean, directoryId: ((String) -> Unit)?, acceptChannel: (String) -> Boolean): Int {
        // Channel schedules repeat timestamps. Cache within a single file, with a bound on memory.
        val times = HashMap<String, Long?>()
        fun time(value: String?): Long? {
            if (value == null) return null
            if (value in times) return times[value]
            if (times.size >= 8192) times.clear()
            return XmltvTime.parse(value).also { times[value] = it }
        }
        val p = Xml.newPullParser()
        p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        // Real feeds contain bare '&' and HTML entities; relaxed mode keeps them as text instead of failing.
        p.setFeature(RELAXED, true)
        p.setInput(input, null)
        var skipped = 0
        var sawRoot = false
        var sawRootEnd = false
        var event = p.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.END_TAG && p.depth == 1 && p.name == "tv") sawRootEnd = true
            if (event == XmlPullParser.START_TAG) {
                if (p.depth == 1) {
                    if (p.name != "tv" || sawRoot) throw org.xmlpull.v1.XmlPullParserException("Response is not an XMLTV guide")
                    sawRoot = true
                }
                when (p.name) {
                    "channel" -> readChannel(p)?.let(onChannel)
                    "programme" -> {
                        val channel = p.getAttributeValue(null, "channel")?.trim()
                        if (directoryId != null) {
                            if (!channel.isNullOrEmpty()) directoryId(channel)
                            skip(p)
                            event = p.next()
                            continue
                        }
                        if (!channel.isNullOrEmpty() && !acceptChannel(channel)) {
                            skip(p)
                            event = p.next()
                            continue
                        }
                        val start = time(p.getAttributeValue(null, "start"))
                        val stop = time(p.getAttributeValue(null, "stop"))
                        if (channel.isNullOrEmpty() || start == null || stop == null) {
                            skipped++
                            skip(p)
                        } else if (acceptProgramme(channel, start, stop)) {
                            onProgramme(readProgramme(p, channel, start, stop))
                        } else skip(p)
                    }
                }
            }
            event = p.next()
        }
        // Relaxed mode tolerates EOF anywhere; a missing root end tag means a truncated download.
        if (!sawRoot || !sawRootEnd) throw org.xmlpull.v1.XmlPullParserException("Truncated XMLTV document")
        return skipped
    }

    private companion object {
        const val RELAXED = "http://xmlpull.org/v1/doc/features.html#relaxed"
    }

    private fun readChannel(p: XmlPullParser): XChannel? {
        val id = p.getAttributeValue(null, "id")?.trim()
        val names = ArrayList<String>(2)
        var icon: String? = null
        children(p) { name ->
            when (name) {
                "display-name" -> p.nextText().trim().takeIf { it.isNotEmpty() }?.let(names::add)
                "icon" -> { icon = icon ?: p.getAttributeValue(null, "src"); skip(p) }
                else -> skip(p)
            }
        }
        return id?.takeIf { it.isNotEmpty() }?.let { XChannel(it, names, icon) }
    }

    private fun readProgramme(p: XmlPullParser, channel: String, start: Long, stop: Long): XProgramme {
        var title: String? = null
        var desc: String? = null
        var subTitle: String? = null
        var episode: String? = null
        var onscreen: String? = null
        var icon: String? = null
        var age: Int? = null
        var categories = emptyList<String>()
        children(p) { name ->
            when (name) {
                "rating" -> children(p) { v -> if (v == "value") org.imdtv.iptvtv.data.parental.ageOf(p.nextText()).let { a -> if (age == null) age = a } else skip(p) }
                "category" -> p.nextText().trim().let { if (it.isNotEmpty()) categories = categories + it }
                "title" -> p.nextText().replace(SPACES, " ").trim().let { if (title == null) title = it } // a line break in a title hides the rest in a one-line cell
                "desc" -> p.nextText().trim().let { if (desc == null && it.isNotEmpty()) desc = it }
                "sub-title" -> p.nextText().trim().let { if (subTitle == null && it.isNotEmpty()) subTitle = it }
                "episode-num" -> {
                    val system = p.getAttributeValue(null, "system")
                    val text = p.nextText().trim().takeIf { it.isNotEmpty() }
                    if (system == "onscreen") onscreen = onscreen ?: text else episode = episode ?: text
                }
                "icon" -> { icon = icon ?: p.getAttributeValue(null, "src"); skip(p) }
                else -> skip(p)
            }
        }
        // No desc: the sub-title stands in (some guides name a game's teams only there, e.g. "Galatasaray v Aston Villa").
        return XProgramme(channel, start, stop, title.orEmpty(), desc ?: subTitle, onscreen ?: episode, icon, age, categories)
    }

    /** Calls [onChild] for each direct child start tag; [onChild] must consume the child up to its end tag. */
    private inline fun children(p: XmlPullParser, onChild: (String) -> Unit) {
        val depth = p.depth
        while (true) {
            val e = p.next()
            if (e == XmlPullParser.END_DOCUMENT) throw org.xmlpull.v1.XmlPullParserException("Unexpected end of document")
            if (e == XmlPullParser.END_TAG && p.depth == depth) return
            if (e == XmlPullParser.START_TAG) onChild(p.name)
        }
    }

    private fun skip(p: XmlPullParser) {
        var depth = 1
        while (depth > 0) {
            when (p.next()) {
                XmlPullParser.START_TAG -> depth++
                XmlPullParser.END_TAG -> depth--
                XmlPullParser.END_DOCUMENT -> throw org.xmlpull.v1.XmlPullParserException("Unexpected end of document")
            }
        }
    }
}

private val SPACES = Regex("\\s+")
