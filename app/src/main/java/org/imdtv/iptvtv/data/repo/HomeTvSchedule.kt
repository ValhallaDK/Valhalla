package org.imdtv.iptvtv.data.repo

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.imdtv.iptvtv.data.catalogue.detectCountry
import org.imdtv.iptvtv.data.db.AppDatabase
import org.imdtv.iptvtv.data.db.ChannelEntity
import org.imdtv.iptvtv.data.db.SQL_CHUNK
import org.imdtv.iptvtv.data.search.GuideHit
import org.imdtv.iptvtv.data.settings.AppSettings
import org.imdtv.iptvtv.data.sports.Game
import org.imdtv.iptvtv.data.sports.gameMatch
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

private const val MINUTE = 60_000L
internal const val HOME_SOON_WINDOW = 60 * MINUTE
private const val MAX_DANISH_CHANNELS = 240
private const val MAX_SPORT_CHANNELS = 240
private const val MAX_CARDS = 20

private val DANISH_PREFIX = Regex("""^(?:[\[(|]\s*)?(?:DK|DNK|DANMARK|DENMARK|DANISH|DANSKE?)(?:$|[\s:|_\-\])])""", RegexOption.IGNORE_CASE)
private val DANISH_UNAMBIGUOUS = Regex("""^DR\s*(?:1|2|3|ULTRA|RAMASJANG)(?:$|\s|[-|:])|^RAMASJANG(?:$|\s)""", RegexOption.IGNORE_CASE)
private fun danishMarker(text: String): Boolean {
    val s = text.trim().removePrefix("🇩🇰").trim()
    return text.trim().startsWith("🇩🇰") || DANISH_PREFIX.containsMatchIn(s) || detectCountry(s) == "DK"
}

/** Explicit country on the channel wins over the category. Only unambiguous DR names are inferred without country metadata. */
internal fun isDanishHomeChannel(row: AutoRow): Boolean {
    val nameCountry = detectCountry(row.name)
    if (danishMarker(row.name)) return true
    if (nameCountry != null && nameCountry.length == 2) return false
    val country = row.country?.uppercase(Locale.ROOT)
    if (country == "DK") return true
    if (country != null && country.length == 2) return false
    if (danishMarker(row.category.orEmpty())) return true
    return DANISH_UNAMBIGUOUS.containsMatchIn(row.name.trim())
}

internal fun isHomeSportChannel(row: AutoRow): Boolean =
    row.guideGenre == Genre.SPORTS.name || genreOf(row.name) == Genre.SPORTS || genreOf(row.category.orEmpty()) == Genre.SPORTS

internal data class HomeTvScheduleOptions(val danish: Boolean, val sport: Boolean, val evening: Boolean) {
    val enabled get() = danish || sport || evening
    companion object {
        fun from(s: AppSettings) = HomeTvScheduleOptions("soon" !in s.homeHidden, "sport" !in s.homeHidden || "sport_soon" !in s.homeHidden, "tonight" !in s.homeHidden)
    }
}

internal data class HomeTvSchedule(
    val danish: List<ChannelEntity> = emptyList(),
    val sports: List<ChannelEntity> = emptyList(),
    val sportIds: Set<Long> = emptySet(),
    val near: Map<Long, List<GuideProgramme>> = emptyMap(),
    val evening: Map<Long, List<GuideProgramme>> = emptyMap(),
    val ready: Boolean = false,
)

internal fun homeEveningWindow(now: Long, zone: ZoneId = ZoneId.systemDefault()): Pair<Long, Long> =
    Instant.ofEpochMilli(now).atZone(zone).toLocalDate().let { day ->
        day.atTime(19, 0).atZone(zone).toInstant().toEpochMilli() to day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    }

/** This repository only uses the already imported local EPG. No external requests or guessed programme times. */
internal class HomeTvScheduleRepository(private val db: AppDatabase) {
    private val guide = GuideRepository(db) // deliberately no fallback from channel names

    suspend fun load(rows: List<AutoRow>, options: HomeTvScheduleOptions, now: Long): HomeTvSchedule = withContext(Dispatchers.Default) {
        if (!options.enabled) return@withContext HomeTvSchedule(ready = true)
        val dkRows = rows.filter(::isDanishHomeChannel)
        val sportsRows = rows.filter(::isHomeSportChannel)
        val danishIds = dkRows.take(MAX_DANISH_CHANNELS).map { it.id }
        // Prefer Danish sport channels when the pool is large. Include Danish general channels for live sport aired there.
        val sportIds = sportsRows.sortedBy { !isDanishHomeChannel(it) }.take(MAX_SPORT_CHANNELS).map { it.id }
        val wanted = (danishIds + if (options.sport) sportIds else emptyList()).distinct()
        val channels = wanted.chunked(SQL_CHUNK).flatMap { db.channelDao().byIds(it) }
            .filter { !it.hidden && !it.parentalLock && it.mergedInto == null }.associateBy { it.id }
        val danish = danishIds.mapNotNull(channels::get)
        val sports = if (options.sport) (sportIds + danishIds).distinct().mapNotNull(channels::get) else emptyList()
        ensureActive()
        val nearChannels = ((if (options.danish) danish else emptyList()) + sports).distinctBy { it.id }
        // Refresh every 5 min; allow the rolling one-hour UI window to extend five minutes without a new query.
        val near = guide.programmes(nearChannels, now, now + HOME_SOON_WINDOW + 5 * MINUTE)
        ensureActive()
        val (from, until) = homeEveningWindow(now)
        val tonight = if (options.evening && until > now) guide.programmes(danish, maxOf(now, from), until) else emptyMap()
        HomeTvSchedule(danish, sports, sportsRows.mapTo(hashSetOf()) { it.id }, near, tonight, ready = true)
    }
}

private val PLACEHOLDER = Regex("""^(?:no (?:programme|program|epg|guide|information|data)(?: available| information| data)?|(?:programme|program|epg|guide) (?:unavailable|not available)|tba|tbd|to be (?:announced|confirmed)|(?:ingen|manglende) (?:program(?:oplysninger|data|information)?|information|epg|tv-guide|data)|program(?:met)? (?:følger|kommer)|ikke tilgængelig|off air|no signal|kanalen sender ikke|unknown|ukendt|coming soon|programinformation følger|ingen information tilgængelig|sport|sports|live sport|sport live|live event|sports event|sportscenter|sports centre)\s*[.!…-]*$""", RegexOption.IGNORE_CASE)
private val SPORT_FILLER = Regex("""\b(?:highlights?|hlts|replay|rewind|classics?|review|preview|reaction|genudsendelse|sammendrag|sportsnyheder|sport news|sports news|optakt|nedtakt|magasin|reprise|gentagelse|klassikere|fantasy|sportscenter|sports centre)\b""", RegexOption.IGNORE_CASE)
private val SPORT_WORD = Regex("""(?iu)\b(?:fodbold|håndbold|haandbold|ishockey|cykling|cykelløb|superliga(?:en)?|champions league|premier league|europa league|la liga|bundesliga|serie a|tour de france|giro d'italia|vuelta|formel ?1|formula ?1|motogp|nascar|nfl|nba|nhl|mlb|ufc|boksning|tennis|golf|badminton|atletik|svømning|volleyball|rugby|cricket|basketball|football|soccer|world cup|olympic(?:s)?|darts|snooker)\b""")
private val FIXTURE = Regex("""(?i)\S\s+(?:v|vs\.?|versus|mod|–|—|-)\s+\S""")
private val LIVE_MARK = Regex("""(?iu)^\W*(?:live|direkte)\b|\b(?:live|direkte)\s*[:|–-]|\b(?:live coverage|direkte fra|sendes direkte|transmitteres direkte)\b""")
private val RECORDED = Regex("""(?iu)\b(?:genudsend(?:else|es)|tidligere optaget|forskudt transmission|recorded earlier|tape delayed|on demand|encore|replay)\b""")
private fun norm(s: String) = s.lowercase(Locale.ROOT).replace(Regex("""[^\p{L}\p{N}]+"""), " ").trim()
private val QUALITY = Regex("""(?i)\b(?:4k|uhd|fhd|hd|sd)\b""")
private fun channelTitle(s: String) = norm(nameGuideTitle(s).replace(QUALITY, ""))

internal fun isRealHomeProgramme(ch: ChannelEntity, p: GuideProgramme): Boolean {
    val title = p.title.trim()
    if (p.fromName || title.isEmpty() || PLACEHOLDER.matches(title) || p.stop - p.start < 10 * MINUTE) return false
    val key = channelTitle(title)
    return key.isNotEmpty() && key != channelTitle(ch.name) && key != ch.customName?.let(::channelTitle)
}

/** A sport channel's real programmes count unless explicitly a replay/news/magazine.
 * On general Danish channels require an actual sport indication to avoid unrelated TV. */
internal fun isHomeSportProgramme(p: GuideProgramme, sportChannel: Boolean): Boolean {
    if (SPORT_FILLER.containsMatchIn(p.title)) return false
    if (sportChannel) return true
    return SPORT_WORD.containsMatchIn(p.title) ||
        (FIXTURE.containsMatchIn(p.title) && SPORT_WORD.containsMatchIn(p.desc.orEmpty()))
}

/** Evidence that an airing programme is a sporting event, rather than a studio show or replay.
 * EPG live labels, fixture names and confirmed cached SportsHub games are accepted. General channels also need a sport hint. */
internal fun isHomeLiveSportEvent(p: GuideProgramme, sportChannel: Boolean, playing: List<Game> = emptyList()): Boolean {
    if (p.fromName || SPORT_FILLER.containsMatchIn(p.title) || RECORDED.containsMatchIn(p.title)) return false
    val description = p.desc.orEmpty()
    if (RECORDED.containsMatchIn(description)) return false
    if (SPORT_FILLER.containsMatchIn(description) && !LIVE_MARK.containsMatchIn(p.title) && !FIXTURE.containsMatchIn(p.title)) return false
    val text = p.title + ". " + description
    if (playing.any { gameMatch(text, it.home, it.away) != null }) return true
    val sportHint = sportChannel || SPORT_WORD.containsMatchIn(text)
    if (!sportHint) return false
    return LIVE_MARK.containsMatchIn(p.title) || FIXTURE.containsMatchIn(p.title) ||
        (!SPORT_FILLER.containsMatchIn(description) && (LIVE_MARK.containsMatchIn(description) || FIXTURE.containsMatchIn(description)))
}

/** Only events currently on air, preserving channel order for equal start times and removing quality copies. */
internal fun homeLiveSport(
    channels: List<ChannelEntity>, programmes: Map<Long, List<GuideProgramme>>, now: Long, sportIds: Set<Long>,
    playing: List<Game> = emptyList(), permits: (GuideProgramme) -> Boolean = { true },
): List<GuideHit> = channels.distinctBy { it.id }.mapNotNull { ch ->
    programmes[ch.id].orEmpty().filter { p -> p.start <= now && now < p.stop && isRealHomeProgramme(ch, p) &&
        permits(p) && isHomeLiveSportEvent(p, ch.id in sportIds, playing) }.maxByOrNull { it.start }?.let { GuideHit(ch, it) }
}.sortedByDescending { it.p.start }
    .distinctBy { norm(it.p.title) to (it.p.start / (5 * MINUTE)) }.take(MAX_CARDS)

/** One real upcoming show per channel; chronological, deduplicated across HD/4K copies. */
internal fun homeTvStarts(
    channels: List<ChannelEntity>, programmes: Map<Long, List<GuideProgramme>>, from: Long, until: Long,
    sportIds: Set<Long>, onlySport: Boolean = false, excludeSport: Boolean = false,
    permits: (GuideProgramme) -> Boolean = { true },
): List<GuideHit> =
    channels.distinctBy { it.id }.mapNotNull { ch ->
        programmes[ch.id].orEmpty().filter { p ->
            p.start in from until until && isRealHomeProgramme(ch, p) && permits(p) &&
                (!onlySport || isHomeSportProgramme(p, ch.id in sportIds)) &&
                (!excludeSport || (ch.id !in sportIds && !isHomeSportProgramme(p, false)))
        }.minByOrNull { it.start }?.let { GuideHit(ch, it) }
    }.sortedBy { it.p.start }
        .distinctBy { norm(it.p.title) to (it.p.start / (5 * MINUTE)) }.take(MAX_CARDS)
