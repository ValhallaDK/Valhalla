package org.imdtv.iptvtv.ui.vod

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import org.imdtv.iptvtv.data.addons.DanishVodMetadata
import org.imdtv.iptvtv.data.model.Episode

/** The original provider title remains the displayed title. Only the currently focused hero requests localized metadata. */
@Composable
internal fun rememberDanishVodMetadata(vm: VodViewModel, item: VodItem?, settleMs: Long = 300): DanishVodMetadata? {
    val enabled by vm.danishMetadataEnabled.collectAsState()
    val danish = LocalConfiguration.current.locales[0].language == "da"
    val result = remember(item?.detailKey, item?.name, item?.year, enabled, danish) { mutableStateOf<DanishVodMetadata?>(null) }
    LaunchedEffect(item?.detailKey, item?.name, item?.year, enabled, danish, settleMs) {
        if (item != null && enabled && danish) result.value = vm.localizedMetadata(item, settleMs)
    }
    return result.value
}

/** Composed only for the visible episode cards; requests cancel when scrolling away or switching season. */
@Composable
internal fun rememberDanishEpisodeOverview(vm: VodViewModel, metadata: DanishVodMetadata?, episode: Episode): String? {
    val enabled by vm.danishMetadataEnabled.collectAsState()
    val danish = LocalConfiguration.current.locales[0].language == "da"
    val result = remember(metadata?.tmdbId, episode.season, episode.number, enabled, danish) { mutableStateOf<String?>(null) }
    LaunchedEffect(metadata?.tmdbId, episode.season, episode.number, enabled, danish) {
        if (metadata?.tmdbId != null && enabled && danish) result.value = vm.localizedEpisode(metadata, episode)
    }
    return result.value
}
