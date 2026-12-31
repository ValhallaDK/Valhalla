package org.imdtv.iptvtv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import kotlinx.coroutines.launch
import org.imdtv.iptvtv.R
import org.imdtv.iptvtv.data.catalogue.countryLabel
import org.imdtv.iptvtv.data.db.CategoryEntity
import org.imdtv.iptvtv.data.model.Kind
import org.imdtv.iptvtv.data.repo.SetupMove
import org.imdtv.iptvtv.data.repo.alphabetiseSetupCategories
import org.imdtv.iptvtv.data.repo.moveSetupCategories
import org.imdtv.iptvtv.data.repo.setupVisibility
import org.imdtv.iptvtv.ui.settings.PillButton
import org.imdtv.iptvtv.ui.theme.LocalTheme
import java.util.Locale

private data class SetupCountry(val all: Boolean = true, val code: String? = null)
private fun setupCountryName(code: String?, locale: Locale, other: String): String = when {
    code == null -> other
    code.startsWith("lang:") -> code.removePrefix("lang:")
    ':' in code -> countryLabel(code)
    else -> Locale("", code).getDisplayCountry(locale).ifBlank { code }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CategorySetupScreen(state: FormState, onSave: (List<CategoryEntity>) -> Unit, onCountries: (List<CategoryEntity>) -> Unit,
                        automaticSort: Boolean = false, onUseManual: () -> Unit = {}) {
    val initial = state.setupCategories ?: return
    var draft by remember(initial) { mutableStateOf(initial) }
    val kinds = remember(initial) { Kind.entries.filter { k -> initial.any { it.kind == k } } }
    var kind by remember(initial) { mutableStateOf(kinds.firstOrNull() ?: Kind.LIVE) }
    var country by remember { mutableStateOf(SetupCountry()) }
    var countryMenu by remember { mutableStateOf(false) }
    var sortMode by remember { mutableStateOf(false) }
    // Keep excluded countries out of the default refinement view. The country page still lists all of them.
    val initialCountries = remember(initial) { initial.filterNot { it.hidden }.mapTo(HashSet()) { it.country } }
    var showExcluded by remember(initial) { mutableStateOf(false) }
    var selected by remember { mutableStateOf(emptySet<Long>()) }
    val colors = LocalTheme.current.colors
    val locale = LocalConfiguration.current.locales[0]
    val other = stringResource(R.string.pl_other)
    val allCountries = stringResource(R.string.setup_all_countries)
    val rows = remember(draft, kind) { draft.filter { it.kind == kind } }
    val eligibleRows = remember(rows, draft, initialCountries, showExcluded, sortMode) {
        if (sortMode) rows.filterNot { it.hidden }
        else if (showExcluded || initialCountries.isEmpty()) rows
        else {
            val included = initialCountries + draft.filterNot { it.hidden }.map { it.country }
            rows.filter { it.country in included }
        }
    }
    val filtered = remember(eligibleRows, country) { eligibleRows.filter { country.all || it.country == country.code } }
    val scopeIds = remember(filtered) { filtered.mapTo(HashSet()) { it.id } }
    val countryOptions = remember(eligibleRows, locale) {
        eligibleRows.map { it.country }.distinct().sortedBy { setupCountryName(it, locale, other) }
    }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val saveFocus = remember { FocusRequester() }
    val countryFocus = remember { FocusRequester() }
    val moveTopFocus = remember { FocusRequester() }

    fun move(action: SetupMove) {
        draft = moveSetupCategories(draft, kind, selected, action)
        val newRows = draft.filter { it.kind == kind && !it.hidden && (country.all || it.country == country.code) }
        val index = newRows.indexOfFirst { it.id in selected }
        if (index >= 0) scope.launch { listState.scrollToItem(index) }
    }
    fun back() {
        if (sortMode) { sortMode = false; selected = emptySet() }
        else if (state.setupCountryCounts.isNotEmpty()) onCountries(draft) else onSave(draft)
    }
    BackHandler { back() }
    LaunchedEffect(Unit) { withFrameNanos { }; runCatching { saveFocus.requestFocus() } }
    LaunchedEffect(kind, country) { if (filtered.isNotEmpty()) listState.scrollToItem(0) }

    Column(Modifier.fillMaxSize().padding(horizontal = 48.dp, vertical = 22.dp)) {
        Heading(stringResource(R.string.setup_categories_title), stringResource(R.string.setup_categories_expl))
        state.error?.let { Text(it, color = Color(0xFFFF8A80), fontSize = 14.sp) }
        FlowRow(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            PillButton(stringResource(R.string.setup_save_continue), Modifier.focusRequester(saveFocus)) { onSave(draft) }
            kinds.forEach { k ->
                val label = stringResource(when (k) {
                    Kind.LIVE -> R.string.setup_live
                    Kind.MOVIE -> R.string.setup_movies
                    Kind.SERIES -> R.string.setup_series
                })
                PillButton((if (kind == k) "✓ " else "") + label) {
                    if (kind != k) { kind = k; country = SetupCountry(); selected = emptySet() }
                }
            }
            PillButton((if (country.all) allCountries else setupCountryName(country.code, locale, other)) + "  ▾", Modifier.focusRequester(countryFocus)) { countryMenu = true }
            if (state.setupCountryCounts.isNotEmpty()) PillButton(stringResource(R.string.setup_back_countries)) { onCountries(draft) }
        }
        FlowRow(Modifier.padding(top = 9.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (!sortMode) {
                if (rows.any { it.country !in initialCountries }) {
                    PillButton(stringResource(if (showExcluded) R.string.setup_hide_excluded_countries else R.string.setup_show_hidden_countries)) {
                        showExcluded = !showExcluded; country = SetupCountry()
                    }
                }
                PillButton(stringResource(R.string.setup_show_all)) { draft = setupVisibility(draft, scopeIds, true) }
                PillButton(stringResource(R.string.setup_hide_all)) { draft = setupVisibility(draft, scopeIds, false) }
                if (!country.all) PillButton(stringResource(R.string.setup_country_top)) {
                    draft = moveSetupCategories(draft, kind, scopeIds, SetupMove.TOP)
                }
                PillButton(stringResource(R.string.setup_sort_mode)) { sortMode = true; selected = emptySet(); if (filtered.none { !it.hidden }) country = SetupCountry() }
            } else {
                PillButton(stringResource(R.string.setup_visibility_mode)) { sortMode = false; selected = emptySet() }
                PillButton(stringResource(R.string.setup_select_filtered)) { selected = selected + scopeIds }
                PillButton(stringResource(R.string.pl_select_none)) { selected = emptySet() }
                PillButton(stringResource(R.string.setup_move_top), Modifier.focusRequester(moveTopFocus)) { move(SetupMove.TOP) }
                PillButton(stringResource(R.string.setup_move_up)) { move(SetupMove.UP) }
                PillButton(stringResource(R.string.setup_move_down)) { move(SetupMove.DOWN) }
                PillButton(stringResource(R.string.setup_move_bottom)) { move(SetupMove.BOTTOM) }
                PillButton(stringResource(R.string.setup_az)) {
                    draft = alphabetiseSetupCategories(draft, kind, scopeIds, locale)
                    if (filtered.isNotEmpty()) scope.launch { listState.scrollToItem(0) }
                }
            }
        }
        if (sortMode && kind == Kind.LIVE && automaticSort) {
            Row(Modifier.fillMaxWidth().padding(top = 5.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.setup_auto_sort_notice), color = colors.muted, fontSize = 12.sp, modifier = Modifier.weight(1f))
                PillButton(stringResource(R.string.setup_use_manual), onClick = onUseManual)
            }
        }
        Text(if (sortMode) stringResource(R.string.setup_sort_hint, selected.size)
            else stringResource(R.string.setup_visibility_hint, filtered.count { !it.hidden }, filtered.size),
            color = colors.muted, fontSize = 13.sp, modifier = Modifier.padding(vertical = 8.dp))
        if (filtered.isEmpty()) Text(stringResource(R.string.setup_no_categories), color = colors.muted, fontSize = 15.sp)
        LazyColumn(Modifier.weight(1f).fillMaxWidth().onPreviewKeyEvent { e ->
            if (sortMode && selected.isNotEmpty() && (e.key == Key.DirectionLeft || e.key == Key.DirectionRight)) {
                if (e.type == KeyEventType.KeyDown) runCatching { moveTopFocus.requestFocus() }
                true
            } else false
        }, state = listState, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(filtered, key = { it.id }) { c ->
                val marked = c.id in selected
                FocusBox(onClick = {
                    if (sortMode) selected = if (marked) selected - c.id else selected + c.id
                    else draft = setupVisibility(draft, setOf(c.id), c.hidden)
                }, modifier = Modifier.fillMaxWidth()) { focused ->
                    val shape = RoundedCornerShape(8.dp)
                    val on = if (sortMode) marked else !c.hidden
                    val text = if (focused) Color.Black else if (c.hidden && !sortMode) colors.muted else Color.White
                    Row(Modifier.fillMaxWidth().clip(shape).background(if (focused) Color.White else colors.vodCard)
                        .border(1.5.dp, if (on) colors.accent else Color.Transparent, shape).padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(if (on) "✓" else "○", color = text, fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.width(28.dp))
                        Text(c.customName ?: c.name, color = text, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        Text(setupCountryName(c.country, locale, other), color = if (focused) Color.DarkGray else colors.muted, fontSize = 13.sp,
                            maxLines = 1, modifier = Modifier.padding(horizontal = 10.dp))
                        Text(stringResource(if (c.hidden) R.string.setup_hidden else R.string.setup_visible), color = text, fontSize = 13.sp)
                    }
                }
            }
        }
    }
    if (countryMenu) {
        val options = listOf(SetupCountry()) + countryOptions.map { SetupCountry(false, it) }
        MenuFrame(stringResource(R.string.pl_countries), onDismiss = { countryMenu = false; runCatching { countryFocus.requestFocus() } }) { first ->
            options.forEach { option ->
                val label = if (option.all) allCountries else setupCountryName(option.code, locale, other)
                MenuItem((if (country == option) "✓  " else "") + label, if (country == option) Modifier.focusRequester(first) else Modifier) {
                    country = option
                    countryMenu = false
                    runCatching { countryFocus.requestFocus() }
                }
            }
        }
    }
}
