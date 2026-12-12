package tv.own.owntv.features.shell

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.text.DateFormat
import java.util.Date
import tv.own.owntv.R
import tv.own.owntv.core.database.entity.SourceEntity
import tv.own.owntv.core.settings.PlaylistAutoRefresh
import tv.own.owntv.core.settings.PlaylistRefresh
import tv.own.owntv.features.settings.PickerDialog
import tv.own.owntv.ui.components.OwnTVIcon
import tv.own.owntv.ui.components.TextInputDialog
import tv.own.owntv.ui.stage.StagePill
import tv.own.owntv.ui.stage.StagePopup
import tv.own.owntv.ui.stage.StagePopupOption

@Composable
internal fun HomeStatusActions(
    vm: ShellViewModel,
    playlists: List<SourceEntity>,
    activeId: Long,
    missingWeather: Boolean,
    downTo: FocusRequester?,
) {
    val button = Modifier.focusProperties { if (downTo != null) down = downTo }
    val weatherOn by vm.weatherEnabled.collectAsStateWithLifecycle()
    var chooseCity by remember { mutableStateOf(false) }
    var lookupFailed by remember { mutableStateOf(false) }
    LaunchedEffect(missingWeather, weatherOn) {
        lookupFailed = false
        if (weatherOn && missingWeather) {
            kotlinx.coroutines.delay(8_000)
            lookupFailed = true
        }
    }
    if (lookupFailed || chooseCity) {
        StagePill(text = stringResource(R.string.stability_set_city), icon = OwnTVIcon.SUN,
            modifier = button, onClick = { chooseCity = true })
        if (chooseCity) {
            val location by vm.weatherLocation.collectAsStateWithLifecycle()
            TextInputDialog(
                title = stringResource(R.string.settings_custom_location),
                initial = location,
                label = stringResource(R.string.settings_city_latlon),
                hint = stringResource(R.string.settings_location_hint),
                onConfirm = { vm.setWeatherLocation(it); chooseCity = false },
                onDismiss = { chooseCity = false },
            )
        }
    }

    val targets = playlists.filter { it.id == activeId }.ifEmpty { playlists }
    if (targets.isEmpty()) return
    val ids = targets.map { it.id }
    val busy by remember(ids) { vm.syncing(ids) }.collectAsStateWithLifecycle(false)
    var menu by remember(ids) { mutableStateOf(false) }
    var schedule by remember(ids) { mutableStateOf(false) }
    var customDays by remember(ids) { mutableStateOf(false) }
    StagePill(
        text = stringResource(if (busy) R.string.stability_syncing else R.string.stability_sync),
        icon = OwnTVIcon.REFRESH, highlighted = busy, modifier = button, onClick = { menu = true },
    )
    if (!menu) return
    val modes by vm.refreshModes.collectAsStateWithLifecycle()
    val current = ids.map { modes[it] ?: PlaylistRefresh.OFF }.distinct().singleOrNull()
    val choices = listOf(
        PlaylistRefresh.OFF to stringResource(R.string.stability_manual),
        PlaylistRefresh(PlaylistAutoRefresh.STARTUP) to stringResource(R.string.settings_sources_refresh_startup),
        PlaylistRefresh(PlaylistAutoRefresh.HOURS_6) to stringResource(R.string.settings_epg_refresh_6h),
        PlaylistRefresh(PlaylistAutoRefresh.HOURS_12) to stringResource(R.string.settings_epg_refresh_12h),
        PlaylistRefresh(PlaylistAutoRefresh.MANUAL, 1) to stringResource(R.string.stability_daily),
        PlaylistRefresh(PlaylistAutoRefresh.MANUAL, 2) to stringResource(R.string.settings_epg_refresh_48h),
        PlaylistRefresh(PlaylistAutoRefresh.MANUAL, 7) to stringResource(R.string.stability_weekly),
    )
    val label = choices.firstOrNull { it.first == current }?.second
        ?: if (current == null) stringResource(R.string.stability_mixed)
        else tv.own.owntv.features.setup.playlistAutoRefreshLabel(current)
    val name = targets.singleOrNull()?.name ?: stringResource(R.string.content_all_playlists)
    if (customDays) {
        tv.own.owntv.features.setup.ManualDaysDialog(
            initialDays = current?.manualDays ?: PlaylistRefresh.DEFAULT_MANUAL_DAYS,
            onConfirm = { days ->
                vm.schedulePlaylists(ids, PlaylistRefresh(PlaylistAutoRefresh.MANUAL, days))
                customDays = false
                schedule = false
            },
            onDismiss = { customDays = false },
        )
        return
    }
    if (schedule) {
        val customKey = PlaylistAutoRefresh.MANUAL.name
        PickerDialog(
            title = stringResource(R.string.stability_schedule),
            subtitle = stringResource(R.string.stability_schedule_hint, name),
            options = choices.map { it.first.serialize() to it.second } +
                (customKey to stringResource(R.string.stability_custom_days)),
            selected = if (current != null && choices.none { it.first == current }) customKey else current?.serialize().orEmpty(),
            onSelect = { key ->
                if (key == customKey) customDays = true
                else {
                    vm.schedulePlaylists(ids, PlaylistRefresh.parse(key))
                    schedule = false
                }
            },
            onDismiss = { schedule = false },
        )
        return
    }
    val first = remember { FocusRequester() }
    val oldest = targets.minOf { it.lastSyncAt ?: 0L }
    val stamp = if (oldest > 0) DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(oldest))
        else stringResource(R.string.stability_never)
    StagePopup(
        title = name,
        body = stringResource(if (targets.size == 1) R.string.stability_last else R.string.stability_oldest, stamp),
        onDismiss = { menu = false },
    ) {
        StagePopupOption(
            title = stringResource(if (busy) R.string.stability_syncing else R.string.stability_now),
            subtitle = stringResource(R.string.stability_now_hint),
            modifier = Modifier.focusRequester(first),
            onClick = { vm.resync(targets); menu = false },
        )
        StagePopupOption(
            title = stringResource(R.string.stability_schedule),
            subtitle = label,
            onClick = { schedule = true },
        )
        LaunchedEffect(Unit) {
            kotlinx.coroutines.delay(80)
            runCatching { first.requestFocus() }
        }
    }
}
