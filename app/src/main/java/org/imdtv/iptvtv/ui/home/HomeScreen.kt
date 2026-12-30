package org.imdtv.iptvtv.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import kotlinx.coroutines.delay
import org.imdtv.iptvtv.R
import org.imdtv.iptvtv.data.catalogue.displayName
import org.imdtv.iptvtv.data.db.ChannelEntity
import org.imdtv.iptvtv.data.model.Kind
import org.imdtv.iptvtv.data.repo.GuideProgramme
import org.imdtv.iptvtv.data.repo.isHomeLiveSportEvent
import org.imdtv.iptvtv.data.sports.Game
import org.imdtv.iptvtv.ui.dayDate
import org.imdtv.iptvtv.ui.sports.Badge
import org.imdtv.iptvtv.ui.sports.RaceCardLines
import org.imdtv.iptvtv.ui.sports.raceTitle
import org.imdtv.iptvtv.ui.ChannelLogo
import org.imdtv.iptvtv.ui.FocusBox
import org.imdtv.iptvtv.ui.live.LiveViewModel
import org.imdtv.iptvtv.ui.live.Preview
import org.imdtv.iptvtv.data.search.GuideHit
import org.imdtv.iptvtv.ui.clockTime
import org.imdtv.iptvtv.ui.live.PreviewEdge
import org.imdtv.iptvtv.ui.live.backgroundBitmap
import org.imdtv.iptvtv.ui.theme.LocalGlassBackdrop
import org.imdtv.iptvtv.ui.theme.LocalTheme
import org.imdtv.iptvtv.ui.theme.drawPremiumDetails
import org.imdtv.iptvtv.ui.theme.glass
import org.imdtv.iptvtv.ui.vod.Poster
import org.imdtv.iptvtv.ui.vod.VodItem
import org.imdtv.iptvtv.ui.vod.detailKey
import org.imdtv.iptvtv.ui.vod.VodViewModel

private const val HOUR = 3_600_000L

/**
 * Sport On Now shows events, not a sport channel's news or magazine shows (user, 18 Dec): a title marked live, a fixture
 * ("Arsenal v Spurs"), or a game SportsHub has in progress. Highlights, reviews and replays never.
 */
internal fun isSportEvent(p: GuideProgramme, playing: List<org.imdtv.iptvtv.data.sports.Game>): Boolean = isHomeLiveSportEvent(p, true, playing)

/** The programme on [ch] at [now], from now-and-next [progs]. */
internal fun onNow(progs: Map<Long, List<GuideProgramme>>, ch: ChannelEntity, now: Long) = progs[ch.id]?.firstOrNull { it.start <= now && now < it.stop }

/** Each of [channels]' first programme of 20 minutes or more starting from [from] until [until], soonest first. */
internal fun startingIn(progs: Map<Long, List<GuideProgramme>>, channels: List<ChannelEntity>, from: Long, until: Long): List<GuideHit> =
    channels.distinctBy { it.id }.mapNotNull { ch -> progs[ch.id]?.firstOrNull { it.start in from until until && it.stop - it.start >= 20 * 60_000L && !it.fromName }?.let { GuideHit(ch, it) } }
        .sortedBy { it.p.start }.take(20)

/** This evening, 7 pm to midnight where the TV is. */
internal fun evening(now: Long, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): Pair<Long, Long> =
    java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate().let { d -> d.atTime(19, 0).atZone(zone).toInstant().toEpochMilli() to d.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() }

/** How far through [p] [now] is, 0..1. */
internal fun progressOf(p: GuideProgramme, now: Long): Float = if (p.stop <= p.start) 0f else ((now - p.start).toFloat() / (p.stop - p.start)).coerceIn(0f, 1f)

/** Lightweight Home: only the three local EPG rows. The live preview is independent of the rows. */
@Composable
fun HomeScreen(live: LiveViewModel, sports: org.imdtv.iptvtv.ui.sports.SportsViewModel, nav: @Composable () -> Unit,
               onFullScreen: (ChannelEntity) -> Unit) {
    val settings by live.settings.collectAsStateWithLifecycle()
    val tvSchedule by live.homeTvSchedule.collectAsStateWithLifecycle()
    val progs by live.homeProgrammes.collectAsStateWithLifecycle()
    val now by live.now.collectAsStateWithLifecycle()
    val strip by live.strip.collectAsStateWithLifecycle()
    val logoSource by live.logoSource.collectAsStateWithLifecycle()
    val previewingId by live.previewingId.collectAsStateWithLifecycle()
    val rows = homeTvWidgets(tvSchedule, settings, sports, now)
    val menus = remember(live) { org.imdtv.iptvtv.ui.live.GuideState(live, 0, androidx.compose.foundation.lazy.LazyListState(), false, previews = false) }
    org.imdtv.iptvtv.ui.live.GuideMenus(live, menus)

    var hero by remember { mutableStateOf<GuideHit?>(null) }
    val heroCh = live.previewing
    val heroLive = hero?.takeIf { it.p.start <= now && now < it.p.stop }?.ch
    // Keep the existing preview; deliberate focus dwell is required before switching channels.
    heroLive?.let { ch -> if (settings.autoplayOnScroll) LaunchedEffect(ch.id) { delay(1_000); if (previewingId != ch.id) live.preview(ch) } }

    fun keyOf(row: HomeTvStartRow, pick: GuideHit) = "${row.key}:${pick.ch.id}:${pick.p.start}"
    val back = remember { live.homeKey }
    val first = remember { FocusRequester() }
    val target = remember(rows, back) {
        back?.takeIf { k -> rows.any { row -> row.picks.any { keyOf(row, it) == k } } }
            ?: rows.firstOrNull()?.let { keyOf(it, it.picks.first()) }
    }
    val targetRow = rows.indexOfFirst { target?.startsWith(it.key + ":") == true }.coerceAtLeast(0)
    val col = rememberLazyListState()
    var touched by remember { mutableStateOf(false) }
    // Seed focus at most once per opening; refreshes must never steal the remote's focus.
    var focusedOnce by remember { mutableStateOf(false) }
    LaunchedEffect(target, targetRow) {
        if (!focusedOnce && !touched && target != null && rows.isNotEmpty()) {
            col.scrollToItem(targetRow)
            androidx.compose.runtime.withFrameNanos { }
            if (!touched) focusedOnce = runCatching { first.requestFocus() }.isSuccess
        }
    }
    val backdrop = LocalGlassBackdrop.current
    val theme = LocalTheme.current
    val colors = theme.colors
    val friend = theme.id == org.imdtv.iptvtv.data.settings.ThemeId.TV_FRIEND
    val start = if (friend) 8.dp else 24.dp
    var screen by remember { mutableStateOf(Size.Zero) }
    Box(Modifier.fillMaxSize().onPreviewKeyEvent { if (it.type == androidx.compose.ui.input.key.KeyEventType.KeyDown) touched = true; false }
        .onSizeChanged { screen = Size(it.width.toFloat(), it.height.toFloat()) }.then(if (friend) Modifier else Modifier.drawWithCache {
            val img = backdrop?.sharp ?: backgroundBitmap(colors, this, size, Offset.Zero, size)
            onDrawBehind { drawImage(img); drawPremiumDetails(theme) }
        })) {
        Preview(live, visible = previewingId != null, screen = screen, edge = if (backdrop != null) PreviewEdge.RIM else PreviewEdge.FADE,
            flatBg = colors.bg.first().takeIf { friend },
            modifier = Modifier.align(Alignment.TopEnd).then(if (backdrop != null) Modifier.padding(top = 80.dp, end = 30.dp).size(352.dp, 198.dp) else Modifier.size(530.dp, 300.dp)))
        Box(Modifier.padding(start = start, top = 22.dp).offset(x = if (friend) (-14).dp else 0.dp)) { nav() }
        HomeHero(hero, heroCh, heroCh?.let { onNow(progs, it, now) ?: onNow(tvSchedule.near, it, now) }, now, strip,
            Modifier.padding(start = start, top = 84.dp).width(if (friend) 456.dp else 520.dp))
        LazyColumn(Modifier.padding(top = 260.dp).fillMaxSize(), col, contentPadding = PaddingValues(bottom = 120.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (tvSchedule.ready && rows.isEmpty()) item("empty") {
                Text(stringResource(R.string.q_home_empty), fontSize = 14.sp, color = Color.White, modifier = Modifier.padding(start = start, top = 8.dp, end = 40.dp))
            }
            rows.forEach { row ->
                item(row.key) {
                    Text(stringResource(row.title), fontSize = 15.sp, fontWeight = FontWeight.Medium, color = Color.White, maxLines = 1,
                        modifier = Modifier.padding(start = start, top = 10.dp))
                    val firstCard = row.picks.indexOfFirst { keyOf(row, it) == target }.coerceAtLeast(0)
                    LazyRow(state = rememberLazyListState(firstCard), horizontalArrangement = Arrangement.spacedBy(12.dp),
                        contentPadding = PaddingValues(start = start, end = 48.dp, top = 6.dp, bottom = 6.dp)) {
                        items(row.picks, key = { keyOf(row, it) }) { pick ->
                            val (ch, p) = pick
                            val key = keyOf(row, pick)
                            val timing = if (row.live) "" else clockTime(p.start) + " · "
                            val ctx = androidx.compose.ui.platform.LocalContext.current
                            ChannelCard(ch, p, now, timing + ch.displayName(strip), logoSource,
                                if (key == target) Modifier.focusRequester(first) else Modifier,
                                liveSport = row.live, onFocused = { hero = pick }) {
                                live.homeKey = key
                                val at = System.currentTimeMillis()
                                when {
                                    p.stop <= at -> android.widget.Toast.makeText(ctx, R.string.radar_expired, android.widget.Toast.LENGTH_SHORT).show()
                                    p.start > at -> menus.menu = org.imdtv.iptvtv.ui.live.GuideMenu.Programme(ch, p)
                                    else -> onFullScreen(ch)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeHero(hero: GuideHit?, ch: ChannelEntity?, programme: GuideProgramme?, now: Long, strip: List<String>, modifier: Modifier) {
    Column(modifier) {
        if (hero != null) {
            Text(clockTime(hero.p.start) + " · " + hero.ch.displayName(strip), fontSize = 14.sp, color = LocalTheme.current.colors.muted, maxLines = 1)
            Text(hero.p.title, fontSize = 26.sp, fontWeight = FontWeight.Medium, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
            hero.p.desc?.let { org.imdtv.iptvtv.ui.ScrollingText(it, fontSize = 13.sp, lineHeight = 18.sp, color = Color.White.copy(alpha = .85f), maxLines = 6, modifier = Modifier.padding(top = 8.dp)) }
        } else if (ch != null) {
            Text(ch.displayName(strip), fontSize = 14.sp, color = LocalTheme.current.colors.muted, maxLines = 1)
            Text(programme?.title ?: ch.displayName(strip), fontSize = 26.sp, fontWeight = FontWeight.Medium, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
            programme?.let { Text(stringResource(R.string.live_overlay_min_left, ((it.stop - now) / 60_000).toInt().coerceAtLeast(0)), fontSize = 13.sp, color = Color.White.copy(alpha = .8f), modifier = Modifier.padding(top = 4.dp)) }
            programme?.desc?.let { org.imdtv.iptvtv.ui.ScrollingText(it, fontSize = 13.sp, lineHeight = 18.sp, color = Color.White.copy(alpha = .85f), maxLines = 5, modifier = Modifier.padding(top = 8.dp)) }
        }
    }
}

/** Scheduled game from a followed competition, not a TV programme; its date/time is local. */
@Composable
internal fun UpcomingGameCard(game: Game, modifier: Modifier, onFocused: () -> Unit, onClick: () -> Unit) {
    FocusBox(onClick = onClick, onFocused = onFocused, modifier = modifier) { focused ->
        val colors = LocalTheme.current.colors
        val fg = if (focused) colors.onFocus else Color.White
        val secondary = if (focused) fg else colors.muted
        val shape = RoundedCornerShape(10.dp)
        Column(Modifier.size(224.dp, 110.dp).clip(shape).then(if (focused) Modifier.background(Color.White) else Modifier.glass(shape).background(colors.cell))
            .border(if (focused) 2.dp else 1.dp, if (focused) Color.White else Color(0x40FFFFFF), shape).padding(horizontal = 10.dp, vertical = 7.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(dayDate(game.start) + " · " + clockTime(game.start), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (game.race != null) RaceCardLines(game, fg)
            else for (side in listOf(game.home, game.away)) Row(verticalAlignment = Alignment.CenterVertically) {
                Badge(side.logo, 18.dp)
                Text(side.short, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 6.dp).weight(1f))
            }
            Text(game.leagueName, fontSize = 11.sp, color = secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** A channel on Home: its logo on a glass tile, then its name, the programme on now and how far through it is. */
@Composable
internal fun ChannelCard(ch: ChannelEntity, p: GuideProgramme?, now: Long, name: String, logoSource: List<org.imdtv.iptvtv.data.settings.LogoKind>, modifier: Modifier,
                        note: String? = null, liveSport: Boolean = false, onFocused: () -> Unit, onClick: () -> Unit) {
    FocusBox(onClick = onClick, onFocused = onFocused, modifier = modifier) { f ->
        Column(Modifier.width(196.dp)) {
            Box(Modifier.fillMaxWidth().height(110.dp).clip(RoundedCornerShape(10.dp)).glass(RoundedCornerShape(10.dp)).background(LocalTheme.current.let { if (it.id.isPremium) it.colors.vodCard else Color(0x26FFFFFF) })
                .border(if (f) 3.dp else 1.dp, if (f) LocalTheme.current.let { if (it.id.isPremium) it.colors.focus else Color.White } else Color(0x40FFFFFF), RoundedCornerShape(10.dp))) {
                // The programme's own picture when the guide has one (the logo small in its corner), else the logo.
                val pic = p?.icon
                if (pic != null) {
                    coil.compose.AsyncImage(pic, null, contentScale = androidx.compose.ui.layout.ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    Box(Modifier.padding(6.dp).size(width = 44.dp, height = 26.dp).clip(RoundedCornerShape(4.dp)).background(Color(0x99000000)).padding(3.dp)) {
                        ChannelLogo(ch, logoSource, Modifier.fillMaxSize())
                    }
                } else ChannelLogo(ch, logoSource, Modifier.fillMaxSize().padding(18.dp))
                if (liveSport) Text(stringResource(R.string.radar_live).uppercase(), fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color.White,
                    modifier = Modifier.align(Alignment.TopEnd).padding(7.dp).clip(RoundedCornerShape(5.dp)).background(Color(0xFFC62828)).padding(horizontal = 7.dp, vertical = 3.dp))
            }
            Text(p?.title ?: name, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
            Text(name, fontSize = 11.sp, color = LocalTheme.current.colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            note?.let { Text(it, fontSize = 10.sp, color = LocalTheme.current.colors.accent, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            p?.takeIf { it.start <= now }?.let {
                Box(Modifier.padding(top = 4.dp).fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)).background(Color(0x33FFFFFF))) {
                    Box(Modifier.fillMaxWidth(progressOf(it, now)).fillMaxHeight().background(LocalTheme.current.let { if (it.id.isPremium) it.colors.accent else Color.White }))
                }
            }
        }
    }
}
