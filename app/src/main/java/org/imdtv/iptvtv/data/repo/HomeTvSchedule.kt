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
import org.imdtv.iptvtv.data.sports.GameState
import org.imdtv.iptvtv.data.sports.League
import org.imdtv.iptvtv.data.sports.Region
import org.imdtv.iptvtv.data.sports.Sport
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


/** Channel origin, not the sport's origin or the language of the programme. */
internal val HOME_SPORT_COUNTRIES = listOf("DK", "GB", "CA", "US")
private val HOME_COUNTRY_PREFIX = Regex("""^(?:[\[(|]\s*)?([A-Za-z]{2,3})(?:$|[\s:|_\-\])])""")
private val HOME_COUNTRY_ALIASES = mapOf(
    "DNK" to "DK", "GBR" to "GB", "CAN" to "CA", "USA" to "US", "UK" to "GB",
)
private val HOME_COUNTRY_NAMES: Map<String, String> = buildMap {
    for (code in Locale.getISOCountries()) {
        for (locale in listOf(Locale.ENGLISH, Locale.forLanguageTag("da"))) {
            put(Locale("", code).getDisplayCountry(locale).uppercase(Locale.ROOT), code)
        }
    }
    putAll(mapOf(
        "DANMARK" to "DK", "DANSK" to "DK", "DANSKE" to "DK", "DANISH" to "DK",
        "ENGLAND" to "GB", "BRITAIN" to "GB", "GREAT BRITAIN" to "GB", "BRITISH" to "GB", "STORBRITANNIEN" to "GB",
        "AMERICA" to "US", "AMERICAN" to "US", "AMERIKANSKE" to "US", "CANADIAN" to "CA", "CANADISKE" to "CA",
        "SVERIGE" to "SE", "SWEDISH" to "SE", "NORSK" to "NO", "NORWEGIAN" to "NO",
        "DEUTSCHLAND" to "DE", "GERMAN" to "DE", "FRANCE" to "FR", "FRENCH" to "FR",
    ))
}
private val HOME_COUNTRY_NAME_PATTERN = Regex(
    "^(?:" + HOME_COUNTRY_NAMES.keys.sortedByDescending { it.length }.joinToString("|") { Regex.escape(it) } + ")(?=$|[\\s:|_\\-\\])])"
)
private fun homeCountryCode(code: String): String? {
    val upper = code.uppercase(Locale.ROOT)
    return HOME_COUNTRY_ALIASES[upper] ?: detectCountry("$upper:")?.takeIf { it.length == 2 }
}

/** Recognise structured prefixes, flags and familiar country labels; never infer a country from English alone. */
private fun explicitHomeChannelCountry(text: String): String? {
    val label = text.trim().trimStart { it.isWhitespace() || it in "[|(" }
    val cps = label.codePoints().limit(2).toArray()
    if (cps.size == 2 && cps.all { it in 0x1F1E6..0x1F1FF }) {
        return cps.map { ('A'.code + it - 0x1F1E6).toChar() }.joinToString("")
    }
    detectCountry(text)?.takeIf { it.length == 2 }?.let { return it }
    HOME_COUNTRY_PREFIX.find(text.trim())?.groupValues?.get(1)?.let { code ->
        // Bare lower-case words aren't country codes. Explicit separators make lower-case labels safe.
        val next = label.drop(code.length).trimStart().firstOrNull()
        if (code == code.uppercase(Locale.ROOT) || next in listOf(':', '|', '_', '-', ']', ')')) {
            homeCountryCode(code)?.let { return it }
        }
    }
    val upper = label.uppercase(Locale.ROOT)
    return HOME_COUNTRY_NAME_PATTERN.find(upper)?.value?.let(HOME_COUNTRY_NAMES::get)
}

internal fun homeSportChannelCountry(row: AutoRow): String? =
    explicitHomeChannelCountry(row.name)
        ?: row.country?.let(::homeCountryCode)
        ?: explicitHomeChannelCountry(row.category.orEmpty())
        ?: "DK".takeIf { DANISH_UNAMBIGUOUS.containsMatchIn(row.name.trim()) }

/** Keep the EPG query bounded without letting a large Danish/UK group crowd out all NHL channels. */
internal fun homeSportCandidates(rows: List<AutoRow>, limit: Int = MAX_SPORT_CHANNELS): List<Pair<AutoRow, String>> {
    val eligible = rows.distinctBy { it.id }.mapNotNull { row ->
        homeSportChannelCountry(row)?.takeIf { it in HOME_SPORT_COUNTRIES }?.let { row to it }
    }
    val base = HOME_SPORT_COUNTRIES.flatMap { country ->
        eligible.filter { it.second == country }.take(limit / HOME_SPORT_COUNTRIES.size)
    }
    val selected = base.mapTo(hashSetOf()) { it.first.id }
    val extra = eligible.filterNot { it.first.id in selected }.sortedBy { it.second != "DK" }
        .take((limit - base.size).coerceAtLeast(0))
    return (base + extra).sortedBy { it.second != "DK" }
}

internal fun isHomeSportChannel(row: AutoRow): Boolean =
    row.guideGenre == Genre.SPORTS.name || genreOf(row.name) == Genre.SPORTS || genreOf(row.category.orEmpty()) == Genre.SPORTS

internal data class HomeTvScheduleOptions(val danish: Boolean, val sport: Boolean, val evening: Boolean) {
    val enabled get() = danish || sport || evening
    companion object {
        fun from(s: AppSettings) = HomeTvScheduleOptions("soon" !in s.homeHidden, "sport" !in s.homeHidden || "sport_soon" !in s.homeHidden, false)
    }
}

internal data class HomeTvSchedule(
    val danish: List<ChannelEntity> = emptyList(),
    val sports: List<ChannelEntity> = emptyList(),
    val sportIds: Set<Long> = emptySet(),
    val near: Map<Long, List<GuideProgramme>> = emptyMap(),
    val evening: Map<Long, List<GuideProgramme>> = emptyMap(),
    val ready: Boolean = false,
    val sportCountryById: Map<Long, String> = emptyMap(),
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
        // Filter before querying the EPG, and reserve room for each of the four allowed countries.
        val sportCandidates = if (options.sport) homeSportCandidates(sportsRows) else emptyList()
        val sportIds = sportCandidates.map { it.first.id }
        val sportCountryById = sportCandidates.associate { it.first.id to it.second }.toMutableMap()
        // Danish general channels can also air live football or hockey; keep only verified Danish ones.
        val sportDanishIds = if (options.sport) dkRows.take(MAX_DANISH_CHANNELS)
            .filter { homeSportChannelCountry(it) == "DK" }.map { it.id } else emptyList()
        sportDanishIds.forEach { sportCountryById[it] = "DK" }
        val wanted = (danishIds + if (options.sport) sportIds else emptyList()).distinct()
        val channels = wanted.chunked(SQL_CHUNK).flatMap { db.channelDao().byIds(it) }
            .filter { !it.hidden && !it.parentalLock && it.mergedInto == null }.associateBy { it.id }
        val danish = danishIds.mapNotNull(channels::get)
        val sports = if (options.sport) (sportIds + sportDanishIds).distinct().mapNotNull(channels::get) else emptyList()
        ensureActive()
        val nearChannels = ((if (options.danish) danish else emptyList()) + sports).distinctBy { it.id }
        // Refresh every 5 min; allow the rolling one-hour UI window to extend five minutes without a new query.
        val near = guide.programmes(nearChannels, now, now + HOME_SOON_WINDOW + 5 * MINUTE)
        ensureActive()
        val (from, until) = homeEveningWindow(now)
        val tonight = if (options.evening && until > now) guide.programmes(danish, maxOf(now, from), until) else emptyMap()
        HomeTvSchedule(danish, sports, sportsRows.mapTo(hashSetOf()) { it.id }, near, tonight, ready = true,
            sportCountryById = sportCountryById)
    }
}

private val PLACEHOLDER = Regex("""^(?:no (?:programme|program|epg|guide|information|data)(?: available| information| data)?|(?:programme|program|epg|guide) (?:unavailable|not available)|tba|tbd|to be (?:announced|confirmed)|(?:ingen|manglende) (?:program(?:oplysninger|data|information)?|information|epg|tv-guide|data)|program(?:met)? (?:følger|kommer)|ikke tilgængelig|off air|no signal|kanalen sender ikke|unknown|ukendt|coming soon|programinformation følger|ingen information tilgængelig|sport|sports|live sport|sport live|live event|sports event|sportscenter|sports centre)\s*[.!…-]*$""", RegexOption.IGNORE_CASE)
private val SPORT_FILLER = Regex("""\b(?:highlights?|hlts|replay|rewind|classics?|review|preview|reaction|genudsendelse|sammendrag|sportsnyheder|sport news|sports news|optakt|nedtakt|magasin|reprise|gentagelse|klassikere|fantasy|sportscenter|sports centre)\b""", RegexOption.IGNORE_CASE)
private val SPORT_WORD = Regex("""(?iu)\b(?:fodbold|håndbold|haandbold|ishockey|cykling|cykelløb|superliga(?:en)?|champions league|premier league|europa league|la liga|bundesliga|serie a|tour de france|giro d'italia|vuelta|formel ?1|formula ?1|motogp|nascar|nfl|nba|nhl|mlb|ufc|boksning|tennis|golf|badminton|atletik|svømning|volleyball|rugby|cricket|basketball|football|soccer|world cup|olympic(?:s)?|darts|snooker)\b""")
private val FIXTURE = Regex("""(?i)\S\s+(?:v|vs\.?|versus|mod|–|—|-)\s+\S""")
private val LIVE_MARK = Regex("""(?iu)^\W*(?:live|direkte)\b|\b(?:live|direkte)\s*[:|–-]|\b(?:live coverage|direkte fra|sendes direkte|transmitteres direkte)\b""")
private val RECORDED = Regex("""(?iu)\b(?:genudsend(?:else|es)|tidligere optaget|forskudt transmission|recorded earlier|tape delayed|on demand|encore|replay)\b""")

/** The two Home sports widgets have a deliberately narrower scope than the TV guide and SportsHub.
 * Match the competition, not the channel name: a sports channel can show many unrelated sports. */
private val HOME_EUROPEAN_REGIONS = setOf(
    Region.ENGLAND, Region.SCOTLAND, Region.IRELAND, Region.SPAIN, Region.GERMANY, Region.ITALY,
    Region.FRANCE, Region.NETHERLANDS, Region.PORTUGAL, Region.BELGIUM, Region.TURKEY, Region.GREECE,
    Region.AUSTRIA, Region.DENMARK, Region.NORWAY, Region.SWEDEN, Region.EUROPE,
)
internal fun isPreferredHomeLeague(league: League): Boolean = when (league.sport) {
    Sport.FOOTBALL -> league.region in HOME_EUROPEAN_REGIONS || league.slug in setOf("uefa.euro", "uefa.euroq", "uefa.nations", "fifa.worldq.uefa")
    Sport.HOCKEY -> league.slug == "nhl" || league.region in setOf(Region.DENMARK, Region.SWEDEN, Region.NORWAY)
    Sport.F1 -> league.slug == "f1"
    Sport.MMA -> league.slug == "ufc"
    else -> false
}

// Explicit competition names in broadcasters' EPG, including common Danish/Swedish/Norwegian labels.
// A bare "football", "hockey", "MMA" or "live" is not sufficient geographic/competition evidence.
private val HOME_ALLOWED = Regex("""(?iu)\b(?:uefa|champions league|europa league|conference league|premier league|efl(?: championship| league (?:one|two)| cup| trophy)?|english championship|fa cup|carabao cup|community shield|scottish (?:premiership|cup|league cup)|(?:3f )?superliga(?:en)?|danish superliga|nordicbet liga(?:en)?|(?:dansk |danish )1\.?\s*division|1\.?\s*division i fodbold|oddset pokalen|dbu pokalen|la ?liga(?: 2)?|copa del rey|supercopa|bundesliga|dfb.pokal|serie [ab]|coppa italia|supercoppa|ligue [12]|coupe de france|eredivisie|primeira liga|taça de portugal|jupiler pro league|belgian pro league|süper lig|super lig|greek super league|allsvenskan|superettan|eliteserien|obos.ligaen|svenska cupen|scottish football|european championship|european (?:world cup |euro )?qualif\w*|euro (?:qualif\w*|20\d\d)|em.kvalifikation|nations league|nhl|national hockey league|shl|swedish hockey league|hockeyallsvenskan|hockeyettan|metal liga(?:en)?|metalligaen|dansk ishockey|danish ice hockey|svensk ishockey|norsk ishockey|norwegian (?:ice )?hockey|elitehockeyligaen|fjordkraft.ligaen|get.ligaen|formula[ -]?1|formel[ -]?1|f1|ufc|ultimate fighting championship)\b""")
private val HOME_OTHER_SPORT = Regex("""(?iu)\b(?:håndbold|haandbold|handboll|håndball|handball|ehf|rugby|cricket|basketball|nba|wnba|nfl|american football|amerikansk fodbold|baseball|mlb|darts|pdc|snooker|tennis|golf|badminton|cykling|cycling|boksning|boxing|wwe|wrestling|pfl|bellator|one championship|motogp|nascar|indycar|formula[ -]?(?:2|3|e)|formel[ -]?(?:2|3|e)|f1 academy|f2|f3|volleyball|floorball|innebandy|bandy|atletik|athletics|ski jumping|skiskydning|biathlon|khl|ahl|echl|ncaa|college hockey|liiga|mestis|del hockey|swiss hockey|iihf|hockey world cup|ishockey.vm)\b""")
private val HOME_OTHER_FOOTBALL = Regex("""(?iu)\b(?:afc champions league|caf champions league|concacaf|conmebol|afc asian cup|asia(?:n)? cup|africa cup|copa america|copa américa|copa libertadores|copa sudamericana|club world cup|mls|nwsl|liga mx|saudi (?:pro|arabian) league|j[ .-]?league|a[ .-]?league|chinese super league|indian (?:super|premier) league|south african premiership|brasileir[aã]o|brazilian serie [ab]|argentine liga|mexican liga|fifa world cup|world cup|vm i fodbold|fifa club world cup)\b""")
private val HOME_EURO_QUALIFIER = Regex("""(?iu)\b(?:uefa|european|europ(?:æisk|ean|a))\b.*\b(?:qualif\w*|kvalif\w*)\b|\b(?:world cup|vm)\b.*\b(?:qualif\w*|kvalif\w*)\b.*\b(?:uefa|europe|europa)\b""")
private val HOME_STUDIO = Regex("""(?iu)\b(?:countdown|race in review|race review|press conference|pressekonference|weigh.in|vejning|documentary|dokumentar|talk show|magazine|behind the scenes|season review|best of|top 10|checkered flag|chequered flag|post.race show|post.match show)\b""")

private fun outsideHomeSports(text: String): Boolean =
    HOME_OTHER_SPORT.containsMatchIn(text) ||
        (HOME_OTHER_FOOTBALL.containsMatchIn(text) && !HOME_EURO_QUALIFIER.containsMatchIn(text))

internal fun isPreferredHomeSportProgramme(p: GuideProgramme, games: List<Game> = emptyList()): Boolean {
    val title = p.title
    val desc = p.desc.orEmpty()
    if (p.fromName || SPORT_FILLER.containsMatchIn(title) || RECORDED.containsMatchIn(title) ||
        RECORDED.containsMatchIn(desc) || HOME_STUDIO.containsMatchIn(title) || outsideHomeSports(title)) return false
    // Generic "Champions League" / "Premier League" still needs its description checked for other sports/regions.
    if (outsideHomeSports(desc)) return false
    if (HOME_ALLOWED.containsMatchIn(title)) return true
    if (SPORT_FILLER.containsMatchIn(desc) || HOME_STUDIO.containsMatchIn(desc) || outsideHomeSports(desc)) return false
    if (HOME_ALLOWED.containsMatchIn(desc)) return true
    // Terse fixture names can be identified by the existing local scores cache, at the same scheduled time.
    // Require two real sides; for races the competition must be named directly in the EPG.
    val text = "$title. $desc"
    return games.any { g ->
        g.timed && g.state != GameState.POST && isPreferredHomeLeague(g.league) &&
            g.home.id != g.away.id && kotlin.math.abs(g.start - p.start) <= 90 * MINUTE &&
            gameMatch(text, g.home, g.away) != null
    }
}

private val NORMALIZE_WORDS = Regex("""[^\p{L}\p{N}]+""")
private fun norm(s: String) = s.lowercase(Locale.ROOT).replace(NORMALIZE_WORDS, " ").trim()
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
    val sportHint = sportChannel || SPORT_WORD.containsMatchIn(text) || isPreferredHomeSportProgramme(p)
    if (!sportHint) return false
    return LIVE_MARK.containsMatchIn(p.title) || FIXTURE.containsMatchIn(p.title) ||
        (!SPORT_FILLER.containsMatchIn(description) && (LIVE_MARK.containsMatchIn(description) || FIXTURE.containsMatchIn(description)))
}

/** Only events currently on air, preserving channel order for equal start times and removing quality copies. */
internal fun homeLiveSport(
    channels: List<ChannelEntity>, programmes: Map<Long, List<GuideProgramme>>, now: Long, sportIds: Set<Long>,
    playing: List<Game> = emptyList(), preferChannelIds: Set<Long> = emptySet(), permits: (GuideProgramme) -> Boolean = { true },
): List<GuideHit> = channels.distinctBy { it.id }.mapNotNull { ch ->
    programmes[ch.id].orEmpty().filter { p -> p.start <= now && now < p.stop && isRealHomeProgramme(ch, p) &&
        permits(p) && isHomeLiveSportEvent(p, ch.id in sportIds, playing) }.maxByOrNull { it.start }?.let { GuideHit(ch, it) }
}.sortedWith(compareBy<GuideHit> { it.ch.id !in preferChannelIds }.thenByDescending { it.p.start })
    .distinctBy { norm(it.p.title) to (it.p.start / (5 * MINUTE)) }.take(MAX_CARDS)

/** One real upcoming show per channel; chronological, deduplicated across HD/4K copies. */
internal fun homeTvStarts(
    channels: List<ChannelEntity>, programmes: Map<Long, List<GuideProgramme>>, from: Long, until: Long,
    sportIds: Set<Long>, onlySport: Boolean = false, excludeSport: Boolean = false,
    preferChannelIds: Set<Long> = emptySet(), permits: (GuideProgramme) -> Boolean = { true },
): List<GuideHit> =
    channels.distinctBy { it.id }.mapNotNull { ch ->
        programmes[ch.id].orEmpty().filter { p ->
            p.start in from until until && isRealHomeProgramme(ch, p) && permits(p) &&
                (!onlySport || isHomeSportProgramme(p, ch.id in sportIds)) &&
                (!excludeSport || (ch.id !in sportIds && !isHomeSportProgramme(p, false)))
        }.minByOrNull { it.start }?.let { GuideHit(ch, it) }
    }.sortedWith(compareBy<GuideHit> { it.ch.id !in preferChannelIds }.thenBy { it.p.start })
        .distinctBy { norm(it.p.title) to (it.p.start / (5 * MINUTE)) }.take(MAX_CARDS)
