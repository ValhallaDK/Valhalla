package org.imdtv.iptvtv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil.compose.SubcomposeAsyncImage
import kotlinx.coroutines.delay
import org.imdtv.iptvtv.R



import org.imdtv.iptvtv.data.model.Kind
import org.imdtv.iptvtv.data.repo.SyncStage
import org.imdtv.iptvtv.ui.settings.PillButton
import org.imdtv.iptvtv.ui.theme.LocalTheme
import org.imdtv.iptvtv.work.EpgRefreshWorker
import java.util.Locale

enum class LoadRow { CONNECT, CHANNELS, MOVIES, SERIES }

/** A line of the loading screen: waiting ([startedAt] null), running, or [finished]. */
data class LoadStep(val row: LoadRow, val startedAt: Long? = null, val finished: Boolean = false, val done: Int? = null, val total: Int? = null, val count: Int? = null)

/** The loading screen's lines, as the importer reports them. */
data class LoadState(val steps: List<LoadStep>) {
    val liveReady: Boolean get() = steps.any { it.row == LoadRow.CHANNELS && it.finished && (it.count ?: 0) > 0 }
    private fun start(row: LoadRow, now: Long, done: Int? = null, total: Int? = null) = LoadState(steps.map {
        when {
            it.row == row -> it.copy(startedAt = it.startedAt ?: now, done = done, total = total)
            it.row < row && it.startedAt != null -> it.copy(finished = true)
            else -> it
        }
    })

    fun after(stage: SyncStage, now: Long): LoadState = when (stage) {
        SyncStage.Connecting -> start(LoadRow.CONNECT, now)
        is SyncStage.Loading -> start(stage.kind.row, now, stage.done, stage.total)
        is SyncStage.Loaded ->
            if (stage.items == null) LoadState(steps.filter { it.row != stage.kind.row }) // not loaded for this playlist
            else LoadState(steps.map { if (it.row == stage.kind.row) it.copy(finished = true, count = stage.items) else it })
    }

    private val Kind.row get() = when (this) { Kind.LIVE -> LoadRow.CHANNELS; Kind.MOVIE -> LoadRow.MOVIES; Kind.SERIES -> LoadRow.SERIES }

    companion object {
        fun of() = LoadState(LoadRow.entries.map { LoadStep(it) })
    }
}

private val EDGE = PaddingValues(horizontal = 48.dp, vertical = 28.dp)

/** What a heading leaves free on its right for [SetupLogo]. */
internal val LOGO_ROOM = 112.dp

/** Where Settings has it. */
@Composable
internal fun SetupLogo() = Box(Modifier.fillMaxSize()) { AppLogo(Modifier.align(Alignment.TopEnd).padding(top = 44.dp, end = 48.dp).height(24.dp)) }

@Composable
internal fun Heading(title: String, text: String) {
    Column(Modifier.padding(end = LOGO_ROOM)) {
        Text(title, style = MaterialTheme.typography.headlineSmall, color = Color.White)
        if (text.isNotEmpty()) Text(text, fontSize = 14.sp, color = LocalTheme.current.colors.muted, modifier = Modifier.widthIn(max = 800.dp).padding(top = 4.dp))
    }
}

/** First run: the phone's QR code, or on with the remote; or a backup (#37), or another box, instead. */
@Composable
fun WelcomeScreen(phoneForm: @Composable (Modifier) -> Unit, onRemote: () -> Unit, onRestore: () -> Unit, onFollow: () -> Unit) {
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { withFrameNanos { }; runCatching { first.requestFocus() } }
    BoxWithConstraints(Modifier.fillMaxSize().background(
        Brush.linearGradient(listOf(Color(0xFF121416), Color(0xFF25201B), Color(0xFF382D21))))) {
        val wide = maxWidth >= 720.dp
        val short = maxHeight < 440.dp
        val formWidth = if (maxWidth < 960.dp) 240.dp else 280.dp
        val intro: @Composable (Modifier) -> Unit = { modifier ->
            Column(modifier, verticalArrangement = Arrangement.spacedBy(if (short) 9.dp else 13.dp)) {
                AppLogo(Modifier.height(if (short) 40.dp else 52.dp), onLight = false)
                DanishIdentity(color = Color(0xFFEACD94))
                Text(stringResource(R.string.pl_welcome), style = MaterialTheme.typography.headlineLarge, color = Color.White)
                Text(stringResource(R.string.pl_welcome_expl), fontSize = 16.sp, color = Color(0xFFE3D9C8))
                Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    PillButton(stringResource(R.string.pl_enter_remote), Modifier.focusRequester(first), onRemote)
                    PillButton(stringResource(R.string.pl_restore_backup), onClick = onRestore)
                    PillButton(stringResource(R.string.pl_sync_follower), onClick = onFollow)
                }
            }
        }
        if (wide) {
            Row(Modifier.fillMaxSize().padding(horizontal = if (maxWidth < 960.dp) 40.dp else 64.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(if (maxWidth < 960.dp) 28.dp else 48.dp)) {
                intro(Modifier.weight(1f))
                phoneForm(Modifier.width(formWidth))
            }
        } else {
            // Portrait devices and unusually small displays keep every action and the QR reachable.
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                intro(Modifier.fillMaxWidth())
                phoneForm(Modifier.widthIn(max = 280.dp).fillMaxWidth())
            }
        }
    }
}

/** A playlist being added or imported again. Back is as the button. */
@Composable
fun LoadingScreen(state: FormState, onLeave: () -> Unit) {
    val load = state.load ?: return
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { withFrameNanos { }; runCatching { first.requestFocus() } }
    // Cancel undoes the import, so one press only asks. Leaving an edit or finishing setup loses nothing.
    val undoes = state.job != FormJob.EDIT && state.result == null
    var asking by remember { mutableStateOf(false) }
    val leave = { if (undoes) asking = true else onLeave() }
    BackHandler(onBack = leave)
    if (asking && undoes) MenuFrame(stringResource(when (state.job) { FormJob.RESTORE -> R.string.pl_cancel_restore_q; FormJob.FOLLOW -> R.string.pl_cancel_copy_q; else -> R.string.pl_cancel_add_q }),
        onDismiss = { asking = false }) { f ->
        Text(stringResource(R.string.pl_cancel_expl), fontSize = 14.sp, color = Color.White, modifier = Modifier.padding(bottom = 10.dp))
        MenuItem(stringResource(R.string.pl_keep_loading), Modifier.focusRequester(f)) { asking = false }
        MenuItem(stringResource(R.string.pl_yes_cancel), Modifier) { asking = false; onLeave() }
    }
    val now by produceState(System.currentTimeMillis()) { while (true) { delay(500); value = System.currentTimeMillis() } }
    Column(Modifier.fillMaxSize().padding(EDGE).padding(top = 36.dp)) {
        val finding = state.result != null // the playlist is added
        Heading(when {
            state.discoveringCategories -> stringResource(R.string.setup_discover_title)
            finding || state.job == FormJob.ADD -> stringResource(R.string.pl_loading_title)
            state.job == FormJob.EDIT -> stringResource(R.string.pl_updating_title, state.name)
            state.job == FormJob.RESTORE -> stringResource(R.string.pl_restoring_title, state.name)
            else -> stringResource(R.string.pl_copying_title, state.name)
        }.trim(), when {
            state.discoveringCategories -> stringResource(R.string.setup_discover_expl)
            state.job == FormJob.ADD -> stringResource(R.string.setup_loading_selected_expl)
            finding -> state.name
            else -> stringResource(R.string.pl_loading_expl)
        })
        Column(Modifier.padding(vertical = 26.dp).width(560.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (state.discoveringCategories) LoadLine(stringResource(R.string.setup_discover_title), null, running = true, done = false)
            else load.steps.forEach { s ->
                val value = when {
                    s.count != null -> count(s.count)
                    s.finished || s.startedAt == null -> null
                    s.done != null && s.total != null -> stringResource(R.string.pl_of, count(s.done), count(s.total))
                    s.done != null -> count(s.done)
                    else -> ((now - s.startedAt) / 1000).coerceAtLeast(0).let { "%d:%02d".format(it / 60, it % 60) }
                }
                LoadLine(stringResource(when (s.row) {
                    LoadRow.CONNECT -> if (state.m3u) R.string.pl_download else R.string.pl_connect // an M3U comes whole, before anything in it is known
                    LoadRow.CHANNELS -> R.string.pl_channels
                    LoadRow.MOVIES -> R.string.pl_movies
                    LoadRow.SERIES -> R.string.pl_series
                }), value, running = s.startedAt != null && !s.finished, done = s.finished)
            }
            if (state.guide && !finding && !state.discoveringCategories) LoadLine(stringResource(R.string.pl_guide),
                stringResource(if (state.job == FormJob.ADD) R.string.setup_guide_wait else R.string.pl_background), running = false, done = false)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            PillButton(stringResource(when { finding -> R.string.set_b_skip; state.job == FormJob.EDIT -> R.string.pl_continue_background; else -> R.string.set_b_cancel }), Modifier.focusRequester(first), leave)
        }
    }
}

@Composable
private fun LoadLine(label: String, value: String?, running: Boolean, done: Boolean) {
    val c = LocalTheme.current.colors
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
            when {
                done -> Text("✓", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = c.accent)
                running -> Spinner(size = 16.dp)
                else -> Box(Modifier.size(10.dp).border(1.5.dp, c.muted, RoundedCornerShape(5.dp)))
            }
        }
        Text(label, fontSize = 18.sp, color = if (done || running) Color.White else c.muted, modifier = Modifier.weight(1f).padding(start = 12.dp))
        value?.let { Text(it, fontSize = 16.sp, color = c.muted) }
    }
}

@Composable
private fun count(n: Int): String = String.format(LocalConfiguration.current.locales[0], "%,d", n)

/** One line on each theme for first run's theme page. */
private fun themeDescRes(t: org.imdtv.iptvtv.data.settings.ThemeId) = when (t) {
    org.imdtv.iptvtv.data.settings.ThemeId.VALHALLA_GOLD -> R.string.theme_valhalla_gold_desc
    org.imdtv.iptvtv.data.settings.ThemeId.NORDIC_FROST -> R.string.theme_nordic_frost_desc
    org.imdtv.iptvtv.data.settings.ThemeId.RAGNAROK -> R.string.theme_ragnarok_desc
    org.imdtv.iptvtv.data.settings.ThemeId.BIFROST -> R.string.theme_bifrost_desc
    org.imdtv.iptvtv.data.settings.ThemeId.ODINS_SHADOW -> R.string.theme_odins_shadow_desc
    org.imdtv.iptvtv.data.settings.ThemeId.DANISH_HERITAGE -> R.string.theme_danish_heritage_desc
    org.imdtv.iptvtv.data.settings.ThemeId.VALHALLA_NORDIC -> R.string.theme_valhalla_nordic_desc
    org.imdtv.iptvtv.data.settings.ThemeId.VALHALLA_SIGNATURE -> R.string.theme_valhalla_signature_desc
    org.imdtv.iptvtv.data.settings.ThemeId.CELESTIAL_GLASS -> R.string.pl_theme_desc_celestial_glass
    org.imdtv.iptvtv.data.settings.ThemeId.CELESTIAL_Q -> R.string.pl_theme_desc_celestial_q
    org.imdtv.iptvtv.data.settings.ThemeId.CELESTIAL_PLUS -> R.string.pl_theme_desc_celestial_plus
    org.imdtv.iptvtv.data.settings.ThemeId.CELESTIAL_RETRO -> R.string.pl_theme_desc_celestial_retro
    org.imdtv.iptvtv.data.settings.ThemeId.TV_FRIEND -> R.string.pl_theme_desc_tv_friend
    org.imdtv.iptvtv.data.settings.ThemeId.TELETEXT -> R.string.pl_theme_desc_teletext
    org.imdtv.iptvtv.data.settings.ThemeId.LIQUID_GLASS -> R.string.pl_theme_desc_liquid_glass
    org.imdtv.iptvtv.data.settings.ThemeId.XCUBE_180 -> R.string.pl_theme_desc_xcube
    org.imdtv.iptvtv.data.settings.ThemeId.GAMESTATION -> R.string.pl_theme_desc_gamestation
}

/** First run, after the playlist loads and before the summary: every theme with its picture and a line on it. OK picks it; Back keeps [current]. */
@Composable
fun ThemePickScreen(current: org.imdtv.iptvtv.data.settings.ThemeId, onPick: (org.imdtv.iptvtv.data.settings.ThemeId) -> Unit, onDone: () -> Unit) {
    val c = LocalTheme.current.colors
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { for (i in 0 until 10) { withFrameNanos { }; if (runCatching { first.requestFocus() }.isSuccess) break } }
    BackHandler { onDone() }
    Column(Modifier.fillMaxSize().padding(vertical = 24.dp)) {
        Column(Modifier.padding(horizontal = 48.dp).heightIn(min = 64.dp)) { Heading(stringResource(R.string.pl_theme_title), stringResource(R.string.pl_theme_expl)) }
        LazyColumn(Modifier.weight(1f).padding(top = 10.dp), contentPadding = PaddingValues(start = 48.dp, end = 48.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(org.imdtv.iptvtv.data.settings.ThemeId.selectable, key = { it.name }) { t ->
                val on = t == current
                val shape = RoundedCornerShape(12.dp)
                FocusBox(onClick = { onPick(t); onDone() }, modifier = if (on) Modifier.focusRequester(first) else Modifier) { f ->
                    Row(Modifier.fillMaxWidth().clip(shape).background(if (f) Color(0x33FFFFFF) else Color(0x14FFFFFF))
                        .border(if (f) 3.dp else 1.5.dp, if (f) c.focus else if (on) c.accent else Color.Transparent, shape).padding(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(org.imdtv.iptvtv.ui.settings.themePreviewRes(t)), null,
                            Modifier.width(192.dp).height(108.dp).clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Crop)
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(t.labelRes) + if (on) "  ✓" else "", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                            Text(stringResource(themeDescRes(t)), fontSize = 14.sp, color = c.muted, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
                        }
                    }
                }
            }
        }
    }
}

/** What was loaded, then on to watching (or back to Settings after an edit). */
@Composable
fun PlaylistDoneScreen(state: FormState, onFinish: () -> Unit, onBack: (() -> Unit)?) {
    val r = state.result ?: return
    val c = LocalTheme.current.colors
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { withFrameNanos { }; runCatching { first.requestFocus() } }
    if (onBack != null) BackHandler(onBack = onBack)
    val context = LocalContext.current
    val guide by remember { EpgRefreshWorker.updating(context) }.collectAsState(true)
    Column(Modifier.fillMaxSize().padding(EDGE).padding(top = 36.dp)) {
        Heading(stringResource(when (state.job) {
            FormJob.ADD -> R.string.pl_done_title; FormJob.EDIT -> R.string.pl_updated_title; FormJob.RESTORE -> R.string.pl_restored_title; FormJob.FOLLOW -> R.string.pl_following_title
        }), if (state.job == FormJob.ADD || state.job == FormJob.EDIT) state.name else "")
        Row(Modifier.padding(vertical = 28.dp), horizontalArrangement = Arrangement.spacedBy(48.dp)) {
            listOf(R.string.set_a_page_channels to r.channels, R.string.live_tab_movies to r.movies, R.string.live_tab_series to r.series)
                .filter { it.second > 0 }.forEach { (label, n) ->
                    Column {
                        Text(count(n), fontSize = 30.sp, fontWeight = FontWeight.Bold, color = Color.White)
                        Text(stringResource(label), fontSize = 14.sp, color = c.muted)
                    }
                }
        }
        state.notice?.let { Text(it, fontSize = 14.sp, color = c.muted, modifier = Modifier.widthIn(max = 800.dp)) }
        if (r.newlyHidden > 0) Text(stringResource(R.string.pl_hidden, count(r.newlyHidden)), fontSize = 14.sp, color = c.muted)
        if (r.skipped > 0) Text(stringResource(R.string.pl_skipped, count(r.skipped)), fontSize = 14.sp, color = c.muted)
        if (state.guide && guide) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 4.dp)) {
            Spinner(size = 16.dp)
            Text(stringResource(R.string.set_b_guide_loading).trim(), fontSize = 14.sp, color = c.muted)
        }
        PillButton(stringResource(if (state.job != FormJob.EDIT) R.string.set_b_watch else R.string.set_b_finish), Modifier.padding(top = 22.dp).focusRequester(first), onFinish)
    }
}
