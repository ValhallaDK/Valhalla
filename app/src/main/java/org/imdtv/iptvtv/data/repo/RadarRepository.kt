package org.imdtv.iptvtv.data.repo

import androidx.annotation.StringRes
import androidx.room.Embedded
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.imdtv.iptvtv.R
import org.imdtv.iptvtv.data.db.AppDatabase
import org.imdtv.iptvtv.data.db.ChannelEntity
import org.imdtv.iptvtv.data.model.Kind
import org.imdtv.iptvtv.data.settings.AppSettings
import java.util.Locale

/** Lightweight, local interests. Keywords cover common Danish and English EPG descriptions. */
enum class RadarTopic(@StringRes val titleRes: Int, private vararg val prefixes: String) {
    NEWS(R.string.radar_topic_news, "nyhed", "news", "tvavis", "avisen", "aktualitet", "bulletin", "headlines", "newshour", "breaking"),
    HISTORY(R.string.radar_topic_history, "historie", "historisk", "history", "historical", "viking", "arkæolog", "archaeolog", "ancient", "heritage", "wwii"),
    DOCUMENTARY(R.string.radar_topic_documentary, "dokumentar", "documentar", "investigati", "reportage", "truecrime", "biografi"),
    NATURE(R.string.radar_topic_nature, "natur", "nature", "wildlife", "dyreliv", "animal", "science", "videnskab", "planet", "ocean", "astronom", "universet"),
    SPORTS(R.string.radar_topic_sport, "sport", "fodbold", "football", "soccer", "håndbold", "handball", "tennis", "golf", "cykling", "cycling", "motorsport", "basketball", "superliga", "hockey"),
    MOVIES(R.string.radar_topic_movies, "film", "movie", "cinema", "serie", "series", "drama", "thriller", "komedie", "comedy", "krimi", "actionfilm"),
    ENTERTAINMENT(R.string.radar_topic_entertainment, "underholdning", "entertain", "quiz", "talkshow", "reality", "gameshow", "talentshow", "madlavning", "cooking"),
    FAMILY(R.string.radar_topic_family, "familie", "family", "børn", "kids", "cartoon", "tegnefilm", "children");

    internal fun matches(words: List<String>): Boolean = prefixes.any { prefix -> words.any { it.startsWith(prefix) } }
}

private val WORDS = Regex("[^\\p{L}\\p{N}]+")
private fun topics(text: String): Set<RadarTopic> {
    if (text.isBlank()) return emptySet()
    val words = text.lowercase(Locale.ROOT).split(WORDS)
    return RadarTopic.entries.filterTo(linkedSetOf()) { it.matches(words) }
}

private fun guideTopic(genre: String?): RadarTopic? = when (genre) {
    Genre.NEWS.name -> RadarTopic.NEWS
    Genre.DOCUMENTARIES.name -> RadarTopic.DOCUMENTARY
    Genre.SPORTS.name -> RadarTopic.SPORTS
    Genre.MOVIES.name -> RadarTopic.MOVIES
    Genre.ENTERTAINMENT.name -> RadarTopic.ENTERTAINMENT
    Genre.KIDS.name -> RadarTopic.FAMILY
    else -> null
}

/** A bounded set of visible, unlocked channels with actual EPG links, including category/context. */
data class RadarChannel(
    @Embedded val channel: ChannelEntity,
    val categoryName: String?,
    val country: String?,
    val guideGenre: String?,
)

data class RadarOptions(
    val enabled: Boolean,
    val interests: Set<RadarTopic>,
    val protect: Boolean,
    val ageLimit: Int,
    val lockUnrated: Boolean,
) {
    fun permits(p: GuideProgramme): Boolean =
        !protect || (p.ageRating?.let { it < ageLimit } ?: !lockUnrated)

    companion object {
        fun from(s: AppSettings) = RadarOptions((s.homePage || s.theme == org.imdtv.iptvtv.data.settings.ThemeId.CELESTIAL_Q) && "radar" !in s.homeHidden,
            RadarTopic.entries.filterTo(linkedSetOf()) { it.name in s.radarInterests },
            s.parentalOn && s.parentalPin != null, s.ageLimit.age, s.lockUnrated)
    }
}

enum class RadarReason(@StringRes val labelRes: Int) {
    INTEREST(R.string.radar_reason_interest),
    FAVOURITE(R.string.radar_reason_favourite),
    RECENT(R.string.radar_reason_recent),
    SIMILAR(R.string.radar_reason_similar),
    DISCOVERY(R.string.radar_reason_discovery),
}

data class RadarFeed(val picks: List<RadarPick> = emptyList(), val ready: Boolean = false)

data class RadarPick(val channel: ChannelEntity, val programme: GuideProgramme, val topic: RadarTopic?, val reason: RadarReason, val score: Int)

private const val MINUTE = 60_000L
internal const val RADAR_WINDOW = 120 * MINUTE
private const val MAX_CANDIDATES = 360

private fun channelTopics(row: RadarChannel): Set<RadarTopic> =
    topics(row.channel.customName ?: row.channel.name) + topics(row.categoryName.orEmpty()) + listOfNotNull(guideTopic(row.guideGenre))

/**
 * Deterministic recommendations from local guide data only. Recent channels/favourites are weak signals;
 * manually selected interests take precedence. No watches, provider URLs or metadata are sent elsewhere.
 */
internal fun rankRadar(
    channels: List<RadarChannel>, programmes: Map<Long, List<GuideProgramme>>, now: Long,
    favourites: Set<Long>, recent: List<Long>, options: RadarOptions, limit: Int = 18,
): List<RadarPick> {
    if (!options.enabled || limit <= 0) return emptyList()
    val rows = channels.distinctBy { it.channel.id }.filterNot { it.channel.hidden || it.channel.parentalLock || it.channel.mergedInto != null }
    val channelTopics = rows.associate { it.channel.id to channelTopics(it) }
    val recentRank = recent.withIndex().associate { it.value to (8 - it.index).coerceIn(1, 8) }
    val learned = mutableMapOf<RadarTopic, Int>()
    for (row in rows) {
        val id = row.channel.id
        val weight = (if (id in favourites) 4 else 0) + (recentRank[id] ?: 0)
        if (weight > 0) for (topic in channelTopics[id].orEmpty()) learned[topic] = ((learned[topic] ?: 0) + weight).coerceAtMost(18)
    }

    val ranked = ArrayList<RadarPick>()
    for (row in rows) {
        val ch = row.channel
        val channelHints = channelTopics[ch.id].orEmpty()
        for (p in programmes[ch.id].orEmpty()) {
            if (p.fromName || p.title.isBlank() || p.stop <= now + 5 * MINUTE || p.start >= now + RADAR_WINDOW || p.stop <= p.start || !options.permits(p)) continue
            val titleTopics = topics(p.title)
            val descriptionTopics = topics(p.desc.orEmpty().take(1200))
            // Programme words win; a genre from the channel is a weaker fallback (e.g. news on a general channel).
            val explicit = titleTopics + descriptionTopics
            val known = explicit.ifEmpty { channelHints }
            val chosen = known.maxByOrNull { (if (it in options.interests) 40 else 0) + (learned[it] ?: 0) + (if (it in titleTopics) 5 else 0) }
            val interest = chosen != null && chosen in options.interests
            val familiarity = chosen?.let { learned[it] } ?: 0
            val favourite = ch.id in favourites
            val watched = recentRank[ch.id] ?: 0
            val live = p.start <= now
            val remaining = ((p.stop - now) / MINUTE).coerceAtMost(120).toInt()
            val soon = if (live) 0 else ((p.start - now) / MINUTE).toInt()
            val score = (if (interest) 38 else 0) + familiarity + (if (favourite) 12 else 0) + watched +
                (if (row.country == "DK") 6 else 0) + (if (live) 10 else (8 - soon / 15).coerceAtLeast(0)) +
                (if (chosen != null && chosen in titleTopics) 4 else if (chosen != null) 2 else 0) + remaining / 30
            val reason = when {
                interest -> RadarReason.INTEREST
                favourite -> RadarReason.FAVOURITE
                watched > 0 -> RadarReason.RECENT
                familiarity > 0 -> RadarReason.SIMILAR
                else -> RadarReason.DISCOVERY
            }
            ranked += RadarPick(ch, p, chosen, reason, score)
        }
    }

    val ordered = ranked.sortedWith(compareByDescending<RadarPick> { it.score }.thenBy { it.programme.start }.thenBy { it.channel.id })
    val out = ArrayList<RadarPick>(limit)
    val seenChannelPeriod = mutableSetOf<Pair<Long, Boolean>>()
    val seenTitle = mutableSetOf<Pair<String, Long>>()
    fun addFrom(live: Boolean?, quota: Int) {
        var added = 0
        for (pick in ordered) {
            if (out.size >= limit || added >= quota) break
            val onAir = pick.programme.start <= now
            if (live != null && live != onAir) continue
            val period = pick.channel.id to onAir
            val title = pick.programme.title.lowercase(Locale.ROOT).replace(WORDS, " ").trim() to (pick.programme.start / (10 * MINUTE))
            if (period in seenChannelPeriod || title in seenTitle) continue
            seenChannelPeriod += period
            seenTitle += title
            out += pick
            added++
        }
    }
    // Reserve room for upcoming programmes. A channel can appear at most once in each period.
    addFrom(true, (limit * 2 / 3).coerceAtLeast(1))
    addFrom(false, (limit - out.size).coerceAtLeast(0))
    addFrom(null, (limit - out.size).coerceAtLeast(0))
    return out.sortedWith(compareBy<RadarPick> { it.programme.start > now }.thenByDescending { it.score }.thenBy { it.programme.start })
}

class RadarRepository(private val db: AppDatabase) {
    private val guide = GuideRepository(db)

    /** At most 360 channel schedules for two hours. No network calls, no database writes. */
    suspend fun recommendations(providerId: Long, now: Long, favourites: Set<Long>, recent: List<Long>, options: RadarOptions): List<RadarPick> =
        withContext(Dispatchers.Default) {
            if (!options.enabled) return@withContext emptyList()
            val categories = if (options.interests.isEmpty()) emptyList() else db.categoryDao().all(providerId, Kind.LIVE)
                .filter { !it.hidden && !it.parentalLock && topics(it.customName ?: it.name).any(options.interests::contains) }
                .map { it.id }.take(200)
            val rows = db.channelDao().radarChannels(providerId, categories, MAX_CANDIDATES)
            if (rows.isEmpty()) return@withContext emptyList()
            ensureActive()
            val schedules = guide.programmes(rows.map { it.channel }, now, now + RADAR_WINDOW)
            ensureActive()
            rankRadar(rows, schedules, now, favourites, recent, options)
        }
}
