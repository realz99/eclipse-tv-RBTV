// Nuvio + IPTV by homelessbrian and contributors, GPL-3.0. Eclipse integration 2026-12-21. See LIVE-TV-PORT.md.
package com.nuvio.tv.livetv.ui

import androidx.activity.compose.BackHandler
import com.nuvio.tv.live.guideSlots
import com.nuvio.tv.live.guideMinHeight
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.material.icons.outlined.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.ManageSearch
import androidx.compose.material.icons.filled.FilterAlt
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.tv.LocalContentFocusRequester
import com.nuvio.tv.livetv.data.CatchupUrlBuilder
import com.nuvio.tv.livetv.model.ChannelGroup
import com.nuvio.tv.livetv.model.EpgProgram
import com.nuvio.tv.livetv.model.LiveChannel
import com.nuvio.tv.livetv.model.LiveTvSettings
import com.nuvio.tv.ui.theme.NuvioTheme
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.hazeEffect
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val SLOT_MS = 30L * 60L * 1000L
private const val WINDOW_MS = 2L * 60L * 60L * 1000L

private enum class GuideColumn { CHANNEL, PROGRAM }

/** What the cursor currently sits on in a channel row. */
private data class GuideBlock(val startMs: Long, val stopMs: Long, val program: EpgProgram?)

private data class MenuTarget(val channel: LiveChannel, val block: GuideBlock?)

private fun floorSlot(ms: Long) = ms - Math.floorMod(ms, SLOT_MS)

@Composable
internal fun LiveTvGuideScreen(
    onOpenFullscreen: () -> Unit,
    onOpenSettings: () -> Unit,
    viewModel: LiveTvViewModel,
    onOpenGames: () -> Unit = {}
) {
    fun goFullscreen() {
        viewModel.markFullscreenOpened()
        onOpenFullscreen()
    }
    val ui by viewModel.uiState.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val user by viewModel.userState.collectAsStateWithLifecycle()
    val programs by viewModel.programs.collectAsStateWithLifecycle()
    val status by viewModel.status.collectAsStateWithLifecycle()
    val playback by viewModel.playbackState.collectAsStateWithLifecycle()
    val now by viewModel.now.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    PauseLiveTvInBackground(viewModel.playback)

    // Keep the shared player alive while the guide is on screen.
    DisposableEffect(Unit) {
        viewModel.playback.retainGuide()
        onDispose { viewModel.playback.detach() }
    }
    LaunchedEffect(settings.showPreview) {
        if (!settings.showPreview) viewModel.playback.stop()
    }

    val gridFocus = remember { FocusRequester() }
    val filterFocus = remember { FocusRequester() }
    val settingsFocus = remember { FocusRequester() }
    var toolsFocused by remember { mutableStateOf(false) }
    val liveStore=com.nuvio.tv.live.LocalLive.current
    val hideUnlisted=liveStore.options.hideNoListings
    fun setFilter(value:Boolean) {
        liveStore.change(liveStore.options.copy(hideNoListings=value))
    }
    val groupsFocus = remember { FocusRequester() }
    val contentFocus = LocalContentFocusRequester.current

    var column by remember { mutableStateOf(GuideColumn.CHANNEL) }
    val returning=remember { viewModel.consumeReturningFromFullscreen() }
    val initialRow=remember { ui.channels.position(if(returning)playback.channelKey else viewModel.savedKey).coerceAtLeast(0) }
    var row by remember { mutableIntStateOf(initialRow) }
    var cursorMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var windowStart by remember { mutableLongStateOf(floorSlot(System.currentTimeMillis())) }
    var pendingGroupId by remember { mutableStateOf<String?>(null) }
    // The group list slides in from the left when you press Left, and slides away again when
    // you pick a group or go back to the channels, giving the guide the full width.
    var groupsOpen by remember { mutableStateOf(false) }

    // Manage visibility (TiviMate style): every channel in the group, hidden ones included.
    var visibilityMode by remember { mutableStateOf(false) }
    var visibilityChannels by remember { mutableStateOf<List<LiveChannel>>(emptyList()) }
    var pendingHidden by remember { mutableStateOf<Set<String>>(emptySet()) }
    // A channel to move the cursor to once it's in the list (after a group switch, etc).
    var highlightKey by remember { mutableStateOf<String?>(null) }
    val groupsListState = rememberLazyListState()
    var menuTarget by remember { mutableStateOf<MenuTarget?>(null) }
    var infoTarget by remember { mutableStateOf<MenuTarget?>(null) }
    var searchOpen by remember { mutableStateOf(false) }
    var textPrompt by remember { mutableStateOf<TextPrompt?>(null) }
    var groupPickerFor by remember { mutableStateOf<LiveChannel?>(null) }
    var editGroups by remember { mutableStateOf<String?>(null) }
    var groupMenu by remember { mutableStateOf<ChannelGroup?>(null) }
    var epgPickerFor by remember { mutableStateOf<LiveChannel?>(null) }


    val menuStyle by viewModel.menuStyle.collectAsStateWithLifecycle()
    val panelHaze = remember { dev.chrisbanes.haze.HazeState() }
    var gridFocused by remember { mutableStateOf(false) }
    val press=rememberPress()
    var numberBuffer by remember { mutableStateOf("") }
    val listState = rememberLazyListState((initialRow-2).coerceAtLeast(0))

    // "Unassigned channels" (from the Assign EPG panel): only channels with no guide data.
    var epgUnassignedOnly by remember { mutableStateOf(false) }
    val channels = when {
        visibilityMode -> visibilityChannels
        epgUnassignedOnly -> ui.channels.filter { programs[it.key].isNullOrEmpty() }
        else -> ui.channels
    }
    val openedAt=remember {android.os.SystemClock.elapsedRealtime()}
    var measured by remember {mutableStateOf(false)}
    LaunchedEffect(channels.isNotEmpty(),gridFocused) {
        if(!measured && channels.isNotEmpty() && gridFocused) {
            androidx.compose.runtime.withFrameNanos {}
            measured=true
            android.util.Log.i("EclipseLive","Guide focused with rows in "+(android.os.SystemClock.elapsedRealtime()-openedAt)+" ms")
        }
    }
    val selectedGroupTitle = ui.groups.firstOrNull { it.id == ui.selectedGroupId }?.title ?: "All channels"

    var previousGroup by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(ui.selectedGroupId, channels) {
        if(channels.isEmpty()){row=0;return@LaunchedEffect}
        val initial=previousGroup==null
        val restore=when {
            initial && returning -> playback.channelKey
            initial || previousGroup==ui.selectedGroupId -> viewModel.savedKey
            else -> playback.channelKey
        }
        val saved=channels.position(restore)
        row=if(saved>=0) saved else row.coerceIn(channels.indices)
        previousGroup=ui.selectedGroupId
        if(!initial || row!=initialRow) {
            val top=(row-2).coerceAtLeast(0)
            if(listState.firstVisibleItemIndex!=top) listState.scrollToItem(top)
        }
    }
    LaunchedEffect(row,channels,visibilityMode) {
        androidx.compose.runtime.withFrameNanos{}
        if(!visibilityMode && row in channels.indices) viewModel.rememberRow(channels,row)
    }
    // Keep the window anchored on "now" while the user is not browsing ahead.
    LaunchedEffect(now) {
        if (column == GuideColumn.CHANNEL) {
            windowStart = floorSlot(now)
            cursorMs = now
        }
    }
    val sidebarExpanded = com.nuvio.tv.LocalSidebarExpanded.current
    val openSidebar = com.nuvio.tv.LocalEclipseMenu.current ?: {}
    LaunchedEffect(sidebarExpanded) {
        if(!sidebarExpanded) {
            if(!runCatching{gridFocus.requestFocus()}.getOrDefault(false)){
                androidx.compose.runtime.withFrameNanos{};runCatching{gridFocus.requestFocus()}
            }
        } else press.cancel()
    }
    LaunchedEffect(numberBuffer) {
        if (numberBuffer.isEmpty()) return@LaunchedEffect
        delay(1_200)
        val n = numberBuffer.toIntOrNull()
        numberBuffer = ""
        if (n != null) {
            val idx = channels.indexOfFirst { it.number == n }
            if (idx >= 0) {
                row = idx
            } else {
                viewModel.channelByNumber(n)?.let { target ->
                    viewModel.selectGroup(ui.groupFor(target))
                    highlightKey = target.key
                }
            }
        }
    }

    fun focusGroups() {
        groupsOpen = true
        scope.launch {
            val idx = ui.groups.filterNot { it.special }
                .indexOfFirst { it.id == ui.selectedGroupId }.coerceAtLeast(0)
            val visible = groupsListState.layoutInfo.visibleItemsInfo.map { it.index }
            if (idx !in visible) groupsListState.scrollToItem(idx)
            androidx.compose.runtime.withFrameNanos { }
            runCatching { groupsFocus.requestFocus() }
        }
    }
    // Moving through the group column shows that group straight away (Search opens on OK).
    LaunchedEffect(pendingGroupId) {
        val id = pendingGroupId ?: return@LaunchedEffect
        delay(100)
        if (id != ChannelGroup.SEARCH && id != ui.selectedGroupId) {
            viewModel.selectGroup(id)
            row = 0
            column = GuideColumn.CHANNEL
            windowStart = floorSlot(now)
            cursorMs = now
        }
    }

    // Opening Live TV (or coming back from full screen):
    //  1. "Auto-play last channel" (once per app launch) goes straight to full screen.
    //  2. Otherwise, if something is already playing, highlight it.
    //  3. Otherwise "Resume last channel in preview" starts the last channel in the preview.
    LaunchedEffect(Unit) {
        if (viewModel.playbackState.value.channelKey == null) viewModel.autoPlayCandidate()?.let { ch ->
            viewModel.preview(ch)
            goFullscreen()
            return@LaunchedEffect
        }
        if(viewModel.playbackState.value.channelKey==null)
            viewModel.resumeCandidate()?.let {
                // Allow cached rows to reach the screen before allocating video resources.
                androidx.compose.runtime.withFrameNanos { }
                androidx.compose.runtime.withFrameNanos { }
                if(viewModel.playbackState.value.channelKey==null) viewModel.playback.play(it)
            }
    }
    LaunchedEffect(highlightKey, channels) {
        val key = highlightKey ?: return@LaunchedEffect
        val idx = channels.position(key)
        if (idx < 0) return@LaunchedEffect
        row = idx
        column = GuideColumn.CHANNEL
        listState.scrollToItem((idx - 2).coerceAtLeast(0))
        highlightKey = null
    }

    BackHandler(enabled = !sidebarExpanded) {
        when {
            toolsFocused -> { runCatching { gridFocus.requestFocus() } }
            groupsOpen -> { groupsOpen=false; pendingGroupId=null; runCatching { gridFocus.requestFocus() } }
            column == GuideColumn.PROGRAM -> {
                column = GuideColumn.CHANNEL
                windowStart = floorSlot(now)
                cursorMs = now
            }
            ui.selectedGroupId != ui.defaultGroupId -> {
                viewModel.selectGroup(ui.defaultGroupId)
                row = 0
                scope.launch { delay(60); runCatching { gridFocus.requestFocus() } }
            }
            else -> openSidebar()
        }
    }

    fun findInNuvio(program: EpgProgram) {
        viewModel.setSearchQuery(program.title)
        row=0
    }

    val focusedChannel = channels.getOrNull(row)


    fun blockAt(channel: LiveChannel, at: Long): GuideBlock {
        val list = programs[channel.key].orEmpty()
        list.firstOrNull { at >= it.startMs && at < it.stopMs }?.let { return GuideBlock(it.startMs, it.stopMs, it) }
        // Gap / no data: a 30 minute slot trimmed against neighbouring programs.
        var s = floorSlot(at)
        var e = s + SLOT_MS
        list.lastOrNull { it.stopMs <= at }?.let { if (it.stopMs > s) s = it.stopMs }
        list.firstOrNull { it.startMs > at }?.let { if (it.startMs < e) e = it.startMs }
        return GuideBlock(s, e, null)
    }

    val focusedBlock: GuideBlock? = focusedChannel?.let { ch ->
        if (column == GuideColumn.PROGRAM) blockAt(ch, cursorMs) else blockAt(ch, now)
    }



    if (settings.showProgramDetails && liveStore.options.preloadArt &&
        !sidebarExpanded && !toolsFocused && focusedChannel!=null) {
        val instant=if(column==GuideColumn.PROGRAM) cursorMs else now
        fun nearby(offset:Int) = channels.getOrNull(row+offset)?.let { blockAt(it,instant).program }
        PreloadLiveCovers(nearby(-1),nearby(1))
    }

    fun ensureRowVisible(target: Int) {
        scope.launch {
            val info = listState.layoutInfo
            val visible = info.visibleItemsInfo
            if (visible.isEmpty()) return@launch
            val first = visible.first().index
            val fullyVisible = visible.count { it.offset >= 0 && it.offset + it.size <= info.viewportEndOffset }
            val last = first + (fullyVisible - 1).coerceAtLeast(0)
            when {
                target < first -> listState.scrollToItem(target)
                target > last -> listState.scrollToItem((target - fullyVisible + 1).coerceAtLeast(0))
            }
        }
    }

    fun playChannel(ch: LiveChannel) {
        val alreadyPreviewing = playback.channelKey == ch.key && playback.catchupTitle == null
        viewModel.preview(ch)
        if (!settings.showPreview || settings.openFullscreenOnSelect || alreadyPreviewing) goFullscreen()
    }

    fun activate() {
        if (!ui.hasSources) { onOpenSettings(); return }
        if(focusedChannel==null && hideUnlisted && ui.selectedGroupId!=ChannelGroup.SEARCH && !epgUnassignedOnly) {
            setFilter(false)
            return
        }
        val ch = focusedChannel ?: return viewModel.refresh()
        if (column == GuideColumn.CHANNEL) { playChannel(ch); return }
        val block = focusedBlock ?: return
        when {
            now >= block.startMs && now < block.stopMs -> playChannel(ch)
            block.stopMs <= now && block.program != null &&
                CatchupUrlBuilder.isAvailable(ch.catchup, block.startMs, now) -> {
                if (viewModel.playCatchup(ch, block.program)) goFullscreen()
            }
            else -> infoTarget = MenuTarget(ch, block)
        }
    }

    fun moveRow(delta: Int) {
        if (channels.isEmpty()) return
        row = when {
            // One step past the end wraps around; paging stops at the ends.
            delta == 1 && row == channels.lastIndex -> 0
            delta == -1 && row == 0 -> channels.lastIndex
            else -> (row + delta).coerceIn(0, channels.lastIndex)
        }
        ensureRowVisible(row)
    }

    // The cursor is always on a program. "CHANNEL" now just means "resting on what's on now"
    // (the guide keeps following the clock); "PROGRAM" means browsing ahead or back in time.
    fun moveRight() {
        val ch = focusedChannel ?: return
        if (column == GuideColumn.CHANNEL) {
            column = GuideColumn.PROGRAM
            cursorMs = now
        }
        val block = blockAt(ch, cursorMs)
        val limit = now + settings.epgFutureDays * 24L * 60 * 60 * 1000
        if (block.stopMs >= limit) return
        cursorMs = block.stopMs
        while (cursorMs >= windowStart + WINDOW_MS - SLOT_MS / 2) windowStart += SLOT_MS
    }

    fun resetToNow() {
        column = GuideColumn.CHANNEL
        windowStart = floorSlot(now)
        cursorMs = now
    }

    fun moveLeft() {
        val ch = focusedChannel ?: return focusGroups()
        val from = if (column == GuideColumn.CHANNEL) now else cursorMs
        val block = blockAt(ch, from)
        val earliest = if (ch.catchup != null) {
            floorSlot(now - (ch.catchup.days.coerceAtMost(7) * 24L * 60 * 60 * 1000).coerceAtMost(settings.epgPastHours * 60L * 60 * 1000))
        } else floorSlot(now)
        // At the start (what's on now, or the oldest catch-up program): Left brings out the groups.
        if (block.startMs <= earliest || (ch.catchup == null && block.startMs <= now)) {
            resetToNow()
            focusGroups()
            return
        }
        column = GuideColumn.PROGRAM
        cursorMs = block.startMs - 1
        while (cursorMs < windowStart) windowStart -= SLOT_MS
        // Stepping back onto what's on now: rest there, so the next Left opens the groups.
        val landed = blockAt(ch, cursorMs)
        if (now >= landed.startMs && now < landed.stopMs && ch.catchup == null) resetToNow()
    }

    CompositionLocalProvider(LocalLiveSolidHighlight provides settings.solidHighlight) {
    Box(
        modifier = Modifier
            .fillMaxSize()

    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (menuStyle == LiveMenuStyle.MODERN_BLUR) Modifier.hazeSource(state = panelHaze)
                    else Modifier
                )
        ) {
            // Name the channel in the preview when the user is browsing another station.
            val tunedName = if(playback.channelKey != focusedChannel?.key) viewModel.playback.tuned?.name else null
            GuideHeader(
                channel = focusedChannel,
                block = focusedBlock,
                tunedName = tunedName,
                exhausted = playback.reconnectAttempt > 3,
                settings = settings,
                now = now,
                showPreview = settings.showPreview,
                player = viewModel.playback.player,
                playingKey = playback.channelKey,
                playbackBuffering = playback.isBuffering,
                playbackError = playback.error,
                catchupTitle = playback.catchupTitle,
                status = status.message.takeIf { status.loading },
                onOpenGames = onOpenGames,
                actions = {
                    GuideActions(hideUnlisted,settingsFocus,filterFocus,
                        { toolsFocused=it },onOpenSettings,::setFilter,
                        { runCatching {gridFocus.requestFocus()} },{openSidebar()})
                }
            )

            // ---------------------------------------------------------------- groups + guide
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(horizontal=24.dp)) {
                val showGroups=groupsOpen || settings.pinned
                val groupWidth=(maxWidth*.245f).coerceIn(210.dp,292.dp)
                val slots=guideSlots(settings.rowDensity)
                val ruler=32.dp
                val rowHeight=with(LocalDensity.current) {
                    ((constraints.maxHeight - ruler.roundToPx()) / slots).coerceAtLeast(1).toDp()
                }.coerceAtLeast(guideMinHeight(settings.rowDensity).dp)
                Row(Modifier.fillMaxSize()) {
                if (showGroups) GroupColumn(
                    width = groupWidth,
                    groups = ui.groups,
                    selectedId = ui.selectedGroupId,
                    showCounts = settings.showGroupCounts,
                    listState = groupsListState,
                    focusRequester = groupsFocus,
                    onFocusGroup = { g -> pendingGroupId = g.id },
                    onSelect = { g ->
                        if (g.id == ChannelGroup.SEARCH) {
                            run { searchOpen=true }
                        } else {
                            if (g.id != ui.selectedGroupId) {
                                viewModel.selectGroup(g.id)
                                row = 0
                            }
                            resetToNow()
                            groupsOpen = false
                            scope.launch { delay(60); runCatching { gridFocus.requestFocus() } }
                        }
                    },
                    onGroupMenu = { g -> if (!g.special) groupMenu = g },
                    onTools = {
                        pendingGroupId=null
                        groupsOpen=false
                        runCatching { filterFocus.requestFocus() }
                    },
                    onRight = {
                        column = GuideColumn.CHANNEL
                        groupsOpen = false
                        runCatching { gridFocus.requestFocus() }
                    }
                )
                Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    // ---------------------------------------------------------------- time ruler
                    val channelColWidth = channelColumnWidth(settings).coerceAtMost(this@BoxWithConstraints.maxWidth*(if(showGroups) .227f else .282f))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(ruler),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(Modifier.width(channelColWidth).padding(start=6.dp,end=10.dp),
                            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            if(!showGroups) Icon(Icons.Outlined.Menu,null,tint=slate,modifier=Modifier.size(18.dp))
                            LiveText(when {
                                epgUnassignedOnly -> "Unassigned"
                                showGroups -> "Today"
                                else -> selectedGroupTitle
                            },modifier=Modifier.weight(1f),size=15.sp,weight=FontWeight.SemiBold)
                        }
                        BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxHeight()) {
                            val w = maxWidth
                            for (i in 0 until (WINDOW_MS / SLOT_MS).toInt()) {
                                val t = windowStart + i * SLOT_MS
                                LiveText(
                                    text = formatDayClock(t, now, settings.use24HourClock),
                                    modifier = Modifier
                                        .offset(x = w * (i * SLOT_MS / WINDOW_MS.toFloat()))
                                        .align(Alignment.CenterStart)
                                        .padding(start = 6.dp),
                                    color = slate,
                                    size = 13.sp
                                )
                            }
                        }
                    }

                    // ---------------------------------------------------------------- grid
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .focusRequester(gridFocus)
                            .then(if(contentFocus!=FocusRequester.Default) Modifier.focusRequester(contentFocus) else Modifier)
                            .onFocusChanged {
                                gridFocused = it.hasFocus || it.isFocused
                                // Back on the channels: the group list slides away.
                                if (gridFocused) {groupsOpen=false;pendingGroupId=null} else press.cancel()
                            }
                            .onPreviewKeyEvent { event ->
                                val isOk = event.key == Key.DirectionCenter || event.key == Key.Enter || event.key == Key.NumPadEnter
                                if (visibilityMode) {
                                    // OK: show/hide · Left: hide all · Right: show all · Back: save and return
                                    val down = event.type == KeyEventType.KeyDown
                                    when {
                                        isOk && event.type == KeyEventType.KeyUp -> {
                                            channels.getOrNull(row)?.let { ch ->
                                                pendingHidden = if (ch.key in pendingHidden) pendingHidden - ch.key else pendingHidden + ch.key
                                            }
                                        }
                                        !down -> Unit
                                        event.key == Key.DirectionUp -> moveRow(-1)
                                        event.key == Key.DirectionDown -> moveRow(1)
                                        event.key == Key.PageUp || event.key == Key.ChannelUp -> moveRow(-8)
                                        event.key == Key.PageDown || event.key == Key.ChannelDown -> moveRow(8)
                                        event.key == Key.DirectionLeft -> pendingHidden = channels.map { it.key }.toSet()
                                        event.key == Key.DirectionRight -> pendingHidden = emptySet()
                                        event.key == Key.Back -> {
                                            val current = channels.getOrNull(row)
                                            viewModel.saveVisibility(visibilityChannels, pendingHidden)
                                            visibilityMode = false
                                            current?.takeIf { it.key !in pendingHidden }?.let { highlightKey = it.key }
                                        }
                                    }
                                    return@onPreviewKeyEvent true
                                }
                                if(isOk || event.key==Key.ButtonA) return@onPreviewKeyEvent press.accept(event,
                                    { focusedChannel?.let { menuTarget=MenuTarget(it,focusedBlock) } },
                                    { activate() })
                                press.cancel()
                                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                val code = event.nativeKeyEvent.keyCode
                                when {
                                    event.key == Key.DirectionUp -> { if(row==0 || channels.isEmpty()) { runCatching{filterFocus.requestFocus()} } else moveRow(-1); true }
                                    event.key == Key.DirectionDown -> { moveRow(1); true }
                                    event.key == Key.PageUp || event.key == Key.ChannelUp -> { moveRow(-8); true }
                                    event.key == Key.PageDown || event.key == Key.ChannelDown -> { moveRow(8); true }
                                    event.key == Key.DirectionRight -> { moveRight(); true }
                                    event.key == Key.DirectionLeft -> { moveLeft(); true }
                                    event.key == Key.MediaFastForward -> { repeat(4) { moveRight() }; true }
                                    event.key == Key.MediaRewind -> { repeat(4) { moveLeft() }; true }
                                    event.key == Key.Menu -> { runCatching { filterFocus.requestFocus() }; true }
                                    event.key == Key.Info -> {
                                        focusedChannel?.let { menuTarget = MenuTarget(it, focusedBlock) }
                                        true
                                    }
                                            event.key == Key.Search -> { run { searchOpen=true }; true }
                                    code in android.view.KeyEvent.KEYCODE_0..android.view.KeyEvent.KEYCODE_9 -> {
                                        if (numberBuffer.length < 5) numberBuffer += (code - android.view.KeyEvent.KEYCODE_0).toString()
                                        true
                                    }
                                    code == android.view.KeyEvent.KEYCODE_LAST_CHANNEL -> {
                                        viewModel.previousChannel()?.let { playChannel(it) }
                                        true
                                    }
                                    else -> false
                                }
                            }
                            .focusable()
                    ) {
                        when {
                            !ui.hasSources -> EmptyGuideMessage(
                                title = "No playlists yet",
                                body = "Add an M3U playlist, Xtream login or XMLTV guide in Settings › Live TV.",
                                action = "Press OK to open Live TV settings"
                            )
                            channels.isEmpty() && hideUnlisted && ui.selectedGroupId!=ChannelGroup.SEARCH && !epgUnassignedOnly -> EmptyGuideMessage(
                                title=if(status.loading || liveStore.guideBusy) "Checking guide listings…" else "No current listings here",
                                body="Press OK to show unlisted channels or Up to change the filter.",
                                action=null
                            )
                            channels.isEmpty() && ui.allVisibleChannels.isEmpty() && !status.loading -> EmptyGuideMessage(
                                title=status.message ?: "No channels available",body="OK to retry · Left for categories",action=null
                            )
                            channels.isEmpty() && status.loading -> EmptyGuideMessage(
                                title = status.message ?: "Loading…", body = null, action = null
                            )
                            channels.isEmpty() && ui.selectedGroupId == ChannelGroup.SEARCH -> EmptyGuideMessage(
                                title = if (ui.searchQuery.isBlank()) "Search channels" else "No channels match \"${ui.searchQuery}\"",
                                body = "Press OK on Search in the group list, or the search key on your remote.",
                                action = null
                            )
                            channels.isEmpty() -> EmptyGuideMessage(
                                title = "No channels in this group",
                                body = "Press left to pick another group.",
                                action = null
                            )
                            else -> {
                                LazyColumn(state = listState, modifier = Modifier.fillMaxSize(), userScrollEnabled = false) {
                                    itemsIndexed(channels, key = { _, c -> c.key }) { index, ch ->
                                        GuideRow(
                                            channel = ch,
                                            programs = programs[ch.key].orEmpty(),
                                            settings = settings,
                                            rowHeight = rowHeight,
                                            channelColWidth = channelColWidth,
                                            windowStart = windowStart,
                                            now = now,
                                            isFavorite = ch.key in user.favorites,
                                            isPlaying = ch.key == playback.channelKey,
                                            focusColumn = if (index == row && (gridFocused || epgPickerFor != null)) column else null,
                                            focusedBlock = if (index == row) focusedBlock else null,
                                            visible = if (visibilityMode) ch.key !in pendingHidden else null
                                        )
                                    }
                                }
                                // Keep the now tick above the text. Short segments mark
                                // the gutters, never painting across program titles.
                                if (now in windowStart until windowStart + WINDOW_MS) {
                                    BoxWithConstraints(Modifier.fillMaxSize().padding(start=channelColWidth)) {
                                        val x=maxWidth*((now-windowStart)/WINDOW_MS.toFloat())
                                        Box(Modifier.offset(x=x-3.dp,y=(-4).dp).size(7.dp).background(mint,RoundedCornerShape(50)))
                                        repeat(slots+1) { i ->
                                            Box(Modifier.offset(x=x,y=rowHeight*i.toFloat()-2.dp)
                                                .width(2.dp).height(4.dp).background(mint))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                }
            }
            Row(Modifier.fillMaxWidth().height(36.dp).padding(horizontal=28.dp),
                verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(20.dp)) {
                if(toolsFocused) {
                    KeyHint("OK","Select")
                    KeyHint("Back","Guide")
                } else if(groupsOpen) {
                    KeyHint("←","Guide tools")
                    KeyHint("OK","Open")
                    KeyHint("→","Guide")
                    KeyHint("Back","Close")
                } else {
                    KeyHint("←","Categories")
                    KeyHint("OK",when {
                        !ui.hasSources -> "Set up"
                        channels.isEmpty() && hideUnlisted -> "Show all"
                        else -> "Watch"
                    })
                    if(row==0)KeyHint("↑","Guide tools")
                    KeyHint("Hold OK","Options")
                    KeyHint("→","Schedule")
                }
                Spacer(Modifier.weight(1f))
                LiveText(java.text.SimpleDateFormat("EEE, MMM d",java.util.Locale.getDefault()).format(java.util.Date(now)),size=13.sp,color=slate)
            }
        }

        if (visibilityMode) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 36.dp, bottom = 24.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(glass.copy(alpha = 0.96f))
                    .border(1.dp, Color(0xff39494a), RoundedCornerShape(10.dp))
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                LiveText("Manage visibility", size = 15.sp, weight = FontWeight.Bold)
                Spacer(Modifier.height(4.dp))
                LiveText("OK: show or hide channel", color = slate, size = 13.sp)
                LiveText("Left: hide all", color = slate, size = 13.sp)
                LiveText("Right: show all", color = slate, size = 13.sp)
                LiveText("Back: save and return", color = slate, size = 13.sp)
            }
        }

        // ---------------------------------------------------------------- Change EPG panel
        epgPickerFor?.let { ch ->
            val closePanel = {
                epgPickerFor = null
                scope.launch { delay(60); runCatching { gridFocus.requestFocus() } }
                Unit
            }
            BackHandler { closePanel() }
            EpgSidePanel(
                channel = ch,
                sources = viewModel.epgSources.collectAsStateWithLifecycle().value,
                current = user.epgOverrides[ch.key],
                automatic = viewModel.autoMatch(ch.key),
                loading = status.loading,
                statusMessage = status.message.takeIf { status.loading },
                unassignedOnly = epgUnassignedOnly,
                onToggleUnassigned = { epgUnassignedOnly = !epgUnassignedOnly },
                onFullScan = { viewModel.fullEpgScan() },
                style = menuStyle,
                hazeState = panelHaze,
                modifier = Modifier.align(Alignment.CenterEnd),
                onPick = { src, entry -> viewModel.setChannelEpg(ch, src.sourceId, entry.id); closePanel() },
                onUnassign = { viewModel.resetChannelEpg(ch); closePanel() }
            )
        }

        // ---------------------------------------------------------------- dialogs
        menuTarget?.let { target ->
            ChannelContextMenu(
                target = target,
                isFavorite = target.channel.key in user.favorites,
                inFavoritesGroup = ui.selectedGroupId == ChannelGroup.FAVORITES,
                moveAll=if(ui.selectedGroupId==ChannelGroup.ALL) { d -> viewModel.moveChannel(target.channel,d);menuTarget=null } else null,
                now = now,
                onDismiss = { menuTarget = null },
                onWatch = { menuTarget = null; viewModel.preview(target.channel); goFullscreen() },
                onCatchup = { program ->
                    menuTarget = null
                    if (viewModel.playCatchup(target.channel, program)) goFullscreen()
                },
                onToggleFavorite = { viewModel.toggleFavorite(target.channel); menuTarget = null },
                onMoveFavorite = { d ->
                    viewModel.moveFavorite(target.channel, d)
                    row = (row + d).coerceIn(0, (channels.size - 1).coerceAtLeast(0))
                },
                customGroupId = ui.selectedGroupId.takeIf { it.startsWith(ChannelGroup.CUSTOM_PREFIX) },
                onMoveInGroup = { gid, d ->
                    viewModel.moveInGroup(gid, target.channel, d)
                    row = (row + d).coerceIn(0, (channels.size - 1).coerceAtLeast(0))
                },
                onRemoveFromGroup = { gid -> viewModel.removeFromGroup(gid, target.channel); menuTarget = null },
                onAddToGroup = { menuTarget = null; groupPickerFor = target.channel },
                onRename = {
                    menuTarget = null
                    textPrompt = TextPrompt(
                        title = "Rename channel",
                        initial = target.channel.name,
                        hint = "Leave empty to use the playlist name",
                        onConfirm = { viewModel.renameChannel(target.channel, it) }
                    )
                },
                onChangeEpg = { menuTarget = null; epgPickerFor = target.channel },
                onRenumber = {
                    menuTarget = null
                    textPrompt = TextPrompt(
                        title = "Channel number",
                        initial = target.channel.number.toString(),
                        hint = "Leave empty to use the playlist number",
                        numeric = true,
                        onConfirm = { viewModel.setChannelNumber(target.channel, it.trim().toIntOrNull()) }
                    )
                },
                onHide = {
                    viewModel.hideChannel(target.channel)
                    menuTarget = null
                },
                onManageVisibility = {
                    menuTarget = null
                    val list = viewModel.channelsWithHidden()
                    visibilityChannels = list
                    pendingHidden = user.hiddenChannels intersect list.map { it.key }.toSet()
                    visibilityMode = true
                    row = list.indexOfFirst { it.key == target.channel.key }.coerceAtLeast(0)
                    ensureRowVisible(row)
                    scope.launch { delay(60); runCatching { gridFocus.requestFocus() } }
                },
                onHideGroup = {
                    viewModel.hideGroup(target.channel.groupId)
                    menuTarget = null
                },
                onProgramInfo = { menuTarget = null; infoTarget = target },
                streamProgram = target.block?.program ?: viewModel.currentProgram(target.channel.key),
                onFindInNuvio = { p -> menuTarget = null; findInNuvio(p) },
                onSearch = { menuTarget = null; run { searchOpen=true } },
                onRefresh = { menuTarget = null; viewModel.refresh() },
                onSettings = { menuTarget = null; onOpenSettings() }
            )
        }
        infoTarget?.let { target ->
            ProgramInfoDialog(
                target = target,
                now = now,
                use24h = settings.use24HourClock,
                onDismiss = { infoTarget = null },
                onFind = { p -> infoTarget = null; findInNuvio(p) },
                onWatch = { infoTarget = null; playChannel(target.channel) },
                onCatchup = { p ->
                    infoTarget = null
                    if (viewModel.playCatchup(target.channel, p)) goFullscreen()
                }
            )
        }
        textPrompt?.let { prompt ->
            TextInputDialog(
                title = prompt.title,
                initial = prompt.initial,
                hint = prompt.hint,
                confirmLabel = "Save",
                numeric = prompt.numeric,
                onDismiss = { textPrompt = null },
                onConfirm = { value -> prompt.onConfirm(value); textPrompt = null }
            )
        }
        groupPickerFor?.let { ch ->
            GroupPickerDialog(
                channel = ch,
                groups = ui.customGroups,
                onDismiss = { groupPickerFor = null },
                onPick = { g -> viewModel.addToGroup(g.id, ch); groupPickerFor = null },
                onNewGroup = {
                    groupPickerFor = null
                    textPrompt = TextPrompt(
                        title = "New group",
                        initial = "",
                        hint = "Group name",
                        onConfirm = { name -> viewModel.createGroupWith(name, ch) }
                    )
                }
            )
        }
        editGroups?.let { id ->
            com.nuvio.tv.live.ProviderManager(com.nuvio.tv.live.LocalLive.current,id){ editGroups=null }
        }
        groupMenu?.let { g ->
            val isCustom = g.id.startsWith(ChannelGroup.CUSTOM_PREFIX)
            ActionMenuDialog(
                title = g.title,
                actions = buildList {
                    if(!isCustom) add("Manage provider groups" to { groupMenu=null;editGroups=g.id })
                    add("Rename group" to {
                        groupMenu = null
                        textPrompt = TextPrompt(
                            title = "Rename group",
                            initial = g.title,
                            hint = if (isCustom) "Group name" else "Leave empty to use the playlist name",
                            onConfirm = { viewModel.renameGroup(g.id, it) }
                        )
                    })
                    add("Move up" to { viewModel.moveGroup(g.id, -1) })
                    add("Move down" to { viewModel.moveGroup(g.id, 1) })
                    add("New group" to {
                        groupMenu = null
                        textPrompt = TextPrompt(
                            title = "New group", initial = "", hint = "Group name",
                            onConfirm = { name -> viewModel.createGroupWith(name, null) }
                        )
                    })
                    if (!isCustom) add("Hide group" to { viewModel.hideGroup(g.id); groupMenu = null })
                    if (isCustom) add("Delete group" to { viewModel.deleteGroup(g.id); groupMenu = null })
                },
                onDismiss = { groupMenu = null }
            )
        }
        if (searchOpen) {
            SearchDialog(
                initial = ui.searchQuery,
                onDismiss = { searchOpen = false },
                onSearch = { q ->
                    searchOpen = false
                    viewModel.setSearchQuery(q)
                    row = 0
                    resetToNow()
                    scope.launch { delay(80); runCatching { gridFocus.requestFocus() } }
                }
            )
        }

        if (numberBuffer.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 24.dp, end = 32.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(glass)
                    .padding(horizontal = 22.dp, vertical = 10.dp)
            ) {
                LiveText(numberBuffer, size = 34.sp, weight = FontWeight.Bold)
            }
        }
    }
    }
}

private fun channelColumnWidth(s: LiveTvSettings): Dp {
    var w = 16.dp
    if (s.showChannelNumbers) w += 52.dp
    if (s.showChannelLogos) w += 72.dp
    if (s.showChannelNames) w += 150.dp
    return w.coerceAtLeast(80.dp)
}

// ==================================================================== header

@Composable
private fun GuideActions(hidden:Boolean,settings:FocusRequester,filter:FocusRequester,
                         focused:(Boolean)->Unit,open:()->Unit,toggle:(Boolean)->Unit,
                         guide:()->Unit,nav:()->Unit) {
    var top by remember { mutableStateOf(false) }
    var bottom by remember { mutableStateOf(false) }
    val shape=RoundedCornerShape(10.dp)
    val base=Modifier.fillMaxWidth().height(37.dp).clip(shape)
    fun tile(active:Boolean)=base.background(if(active) mint else Color.White.copy(.08f))
        .border(1.dp,if(active)mint else Color.White.copy(.10f),shape)
    Column(Modifier.width(169.dp).onFocusChanged { focused(it.hasFocus) }.focusGroup()
        .onPreviewKeyEvent { e ->
            if(e.type!=KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when(e.key){
                Key.DirectionDown -> { if(top)filter.requestFocus() else guide();true }
                Key.DirectionUp -> { if(bottom)settings.requestFocus() else nav();true }
                Key.DirectionRight,Key.DirectionLeft -> { guide();true }
                else -> false
            }
        },verticalArrangement=Arrangement.spacedBy(7.dp)){
        Row(tile(top).focusRequester(settings).onFocusChanged {top=it.isFocused}
            .clickable(onClick=open).padding(horizontal=10.dp),
            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            val fg=if(top)Color(0xff08131c) else paper
            Icon(Icons.Outlined.Settings,null,Modifier.size(17.dp),tint=fg)
            LiveText("Live TV settings",color=fg,size=14.sp,weight=FontWeight.SemiBold)
        }
        Row(tile(bottom).focusRequester(filter).onFocusChanged {bottom=it.isFocused}
            .toggleable(value=hidden,role=Role.Switch,onValueChange=toggle).padding(horizontal=10.dp),
            verticalAlignment=Alignment.CenterVertically) {
            val fg=if(bottom)Color(0xff08131c) else paper
            LiveText("Hide unlisted",Modifier.weight(1f),color=fg,size=14.sp,weight=FontWeight.SemiBold)
            val track=if(hidden){if(bottom)fg else mint} else fg.copy(.30f)
            Box(Modifier.width(34.dp).height(19.dp).background(track,RoundedCornerShape(50)).padding(3.dp),
                contentAlignment=if(hidden)Alignment.CenterEnd else Alignment.CenterStart){
                Box(Modifier.size(13.dp).background(if(hidden && !bottom)Color(0xff08131c) else Color.White,RoundedCornerShape(50)))
            }
        }
    }
}

@Composable
private fun GuideHeader(
    channel: LiveChannel?,
    block: GuideBlock?,
    tunedName: String?,
    exhausted: Boolean,
    settings: LiveTvSettings,
    now: Long,
    showPreview: Boolean,
    player: androidx.media3.common.Player?,
    playingKey: String?,
    playbackBuffering: Boolean,
    playbackError: String?,
    catchupTitle: String?,
    status: String?,
    onOpenGames: () -> Unit,
    actions:@Composable ()->Unit
) {
    if (!settings.showProgramDetails && !showPreview) {
        Row(
            // Info panel and preview both off: just a slim bar with the clock.
            modifier = Modifier.fillMaxWidth().padding(start = 64.dp, end = 32.dp, top = 8.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            LiveText("Live TV", size = 16.sp, weight = FontWeight.Bold, modifier = Modifier.weight(1f))
            status?.let { LiveText(it, color = slate, size = 13.sp) }
            Spacer(Modifier.width(16.dp))
            LiveFocusRow(onClick = onOpenGames) { f ->
                androidx.compose.foundation.Image(
                    painter = androidx.compose.ui.res.painterResource(com.nuvio.tv.R.drawable.rbtv_logo),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                LiveText("Live games", color = focusedTextColor(f), size = 14.sp, weight = FontWeight.SemiBold)
            }
            Spacer(Modifier.width(16.dp))
            LiveText(formatClock(now, settings.use24HourClock), size = 16.sp, weight = FontWeight.SemiBold)
            Spacer(Modifier.width(16.dp))
            actions()
        }
        return
    }
    Row(Modifier.fillMaxWidth().height(132.dp).padding(horizontal=28.dp,vertical=6.dp),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(16.dp)) {
        if (settings.showProgramDetails && channel != null) {
            val program=block?.program
            if(program!=null) ProgramCover(program,channel)
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
                val station=(if(settings.showChannelNumbers) "${channel.number}   " else "")+channel.name
                LiveText(listOfNotNull(station,program?.category?.take(36)).joinToString("   •   "),
                    color=mint,size=14.sp,weight=FontWeight.SemiBold)
                LiveText(program?.title ?: if(hideListingLabel) "Watch live" else "No listings available",size=24.sp,weight=FontWeight.Bold,
                    modifier=Modifier.fillMaxWidth(),marquee=true)
                if(program!=null) {
                    val live=program.isLive(now)
                    LiveText(listOfNotNull(formatDayClock(program.startMs,now,settings.use24HourClock)+" – "+
                        formatClock(program.stopMs,settings.use24HourClock),
                        if(live)minutesLeftLabel(program.stopMs,now) else null,program.episode).joinToString("   •   "),
                        size=14.sp,color=slate)
                    if(live)ProgressBar(program.progress(now),Modifier.padding(vertical=3.dp).fillMaxWidth(.75f))
                    program.description?.let { LiveText(it,size=13.sp,color=slate,maxLines=2) }
                } else {
                    LiveText("OK to watch   ·   Hold OK to assign a guide",size=13.sp,color=slate)
                }
            }
        } else Spacer(Modifier.weight(1f))
        LiveFocusRow(onClick = onOpenGames) { f ->
            androidx.compose.foundation.Image(
                painter = androidx.compose.ui.res.painterResource(com.nuvio.tv.R.drawable.rbtv_logo),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(6.dp))
            LiveText("Live games", color = focusedTextColor(f), size = 14.sp, weight = FontWeight.SemiBold)
        }
        actions()
        if (showPreview && playingKey != null) {
            Box(Modifier.fillMaxHeight().aspectRatio(16f/9f).clip(RoundedCornerShape(10.dp)).background(Color.Black)) {
                LivePlayerSurface(player=player,useSurfaceView=false,modifier=Modifier.fillMaxSize())
                val message=when {
                    playbackError!=null -> if(exhausted)"Stream unavailable" else "Reconnecting…"
                    playbackBuffering -> "Buffering…"
                    else -> null
                }
                if(message!=null) {
                    LiveText(message,Modifier.align(Alignment.Center),size=13.sp)
                } else {
                    Row(Modifier.align(Alignment.TopEnd).padding(7.dp)
                        .background(Color.Black.copy(alpha=.68f),RoundedCornerShape(5.dp)).padding(horizontal=6.dp,vertical=2.dp),
                        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                        Box(Modifier.size(6.dp).background(if(catchupTitle==null) Color(0xffff6968) else mint,RoundedCornerShape(50)))
                        LiveText(if(catchupTitle!=null)"REPLAY" else tunedName ?: "LIVE",size=11.sp,weight=FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
internal fun ProgressBar(fraction: Float, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .height(4.dp)
            .clip(RoundedCornerShape(2.dp))
            .background(Color(0xff39494a))
    ) {
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .fillMaxWidth(fraction)
                .background(mint)
        )
    }
}

// ==================================================================== rows

@Composable
private fun GuideRow(
    channel: LiveChannel,
    programs: List<EpgProgram>,
    settings: LiveTvSettings,
    rowHeight: Dp,
    channelColWidth: Dp,
    windowStart: Long,
    now: Long,
    isFavorite: Boolean,
    isPlaying: Boolean,
    focusColumn: GuideColumn?,
    focusedBlock: GuideBlock?,
    /** In Manage visibility: true = shown, false = hidden. Null otherwise. */
    visible: Boolean? = null
) {
    val windowEnd = windowStart + WINDOW_MS
    val cellShape = RoundedCornerShape(6.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(rowHeight)
            .padding(vertical = 2.dp)
            .graphicsLayer { alpha = if (visible == false) 0.45f else 1f }
    ) {
        // Channel cell
        // The channel cell is never highlighted; the program under the cursor is.
        val channelFocused = focusColumn != null
        val cell = liveCellColors(false, if(channelFocused || isPlaying) tint(.18f) else guideSurface())
        Row(
            modifier = Modifier
                .width(channelColWidth)
                .fillMaxHeight()
                .padding(end = 3.dp)
                .clip(cellShape)
                .background(cell.background)
                .border(2.dp, cell.border, cellShape)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (settings.showChannelNumbers) {
                LiveText(
                    channel.number.toString(),
                    modifier = Modifier.width(46.dp),
                    color = if (channelFocused || isPlaying) mint else slate,
                    size = 14.sp,
                    weight = FontWeight.Medium
                )
            }
            if (settings.showChannelLogos) {
                ChannelLogo(channel, (rowHeight - 6.dp).coerceIn(18.dp,(22+settings.logoSize*5).dp))
                Spacer(Modifier.width(8.dp))
            }
            if (settings.showChannelNames) {
                LiveText(
                    channel.name,
                    modifier = Modifier.weight(1f),
                    color = cell.text,
                    size = (14+settings.guideText).sp,
                    weight = if (isPlaying || channelFocused) FontWeight.Bold else FontWeight.Medium,
                    marquee = focusColumn != null
                )
            } else {
                Spacer(Modifier.weight(1f))
            }
            if (isFavorite) {
                Icon(
                    imageVector = Icons.Default.Star,
                    contentDescription = null,
                    tint = if (channelFocused && LocalLiveSolidHighlight.current) cell.text else NuvioTheme.colors.Rating,
                    modifier = Modifier.size(14.dp)
                )
            }
            if (isPlaying) {
                Spacer(Modifier.width(4.dp))
                PlayingBars()
            }
            // Manage visibility: an eye for shown channels, a crossed-out eye for hidden ones.
            if (visible != null) {
                Spacer(Modifier.width(6.dp))
                Icon(
                    imageVector = if (visible) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                    contentDescription = if (visible) "Shown" else "Hidden",
                    tint = if (visible) mint else slate,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        // Program blocks
        BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxHeight()) {
            val totalW = maxWidth
            fun xOf(t: Long): Dp = totalW * ((t.coerceIn(windowStart, windowEnd) - windowStart) / WINDOW_MS.toFloat())

            val visible = programs.filter { it.stopMs > windowStart && it.startMs < windowEnd }
            if (visible.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 1.dp)
                        .clip(cellShape)
                        .background(guideSurface().copy(alpha = 0.55f))
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    if(focusColumn==null && !hideListingLabel) LiveText("No listings", color = slate, size = 13.sp)
                }
            }
            visible.forEach { p ->
                val x = xOf(p.startMs)
                val w = (xOf(p.stopMs) - x).coerceAtLeast(2.dp)
                val live = now >= p.startMs && now < p.stopMs
                val past = p.stopMs <= now
                val isFocused = focusColumn != null && focusedBlock?.program == p
                val colors = liveCellColors(
                    focused = isFocused,
                    idle = when {
                        live -> guideSurfaceVariant()
                        past -> guideSurface().copy(alpha = 0.5f)
                        else -> guideSurface()
                    },
                    idleText = if (past) slate else paper
                )
                ProgramBlock(
                    title = p.title,
                    typeSize = 14+settings.guideText, subtitle = null,
                    x = x, width = w,
                    colors = colors,
                    focused = isFocused,
                    progress = if (live) p.progress(now) else null,
                    continuesLeft = p.startMs < windowStart
                )
            }
            // Highlight for an empty slot under the cursor.
            if (focusColumn != null && focusedBlock != null && focusedBlock.program == null) {
                val x = xOf(focusedBlock.startMs)
                val w = (xOf(focusedBlock.stopMs) - x).coerceAtLeast(2.dp)
                ProgramBlock(
                    title = if(hideListingLabel) "" else "No listings", subtitle = null, x = x, width = w,
                    colors = liveCellColors(focused = true, idle = guideSurface()),
                    focused = true, progress = null, continuesLeft = false
                )
            }
        }
    }
}

@Composable
private fun ProgramBlock(
    title: String,
    subtitle: String?,
    x: Dp,
    width: Dp,
    colors: LiveCellColors,
    focused: Boolean,
    progress: Float?,
    continuesLeft: Boolean,
    typeSize:Int=14
) {
    val shape = RoundedCornerShape(6.dp)
    Box(
        modifier = Modifier
            .offset(x = x)
            .width(width)
            .fillMaxHeight()
            .padding(horizontal = 1.5.dp)
            .clip(shape)
            .background(colors.background)
            .border(2.dp, colors.border, shape)
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 10.dp),
            verticalArrangement = Arrangement.Center
        ) {
            // The focused program scrolls when its title doesn't fit, like TiviMate.
            LiveText(
                (if (continuesLeft) "‹ " else "") + title,
                modifier = Modifier.fillMaxWidth(),
                color = colors.text,
                size = typeSize.sp,weight=if(focused)FontWeight.SemiBold else FontWeight.Normal,
                marquee = focused
            )
            subtitle?.let {
                LiveText(
                    it,
                    modifier = Modifier.fillMaxWidth(),
                    color = colors.text.copy(alpha = 0.7f),
                    size = 12.sp,
                    marquee = focused
                )
            }
        }
        progress?.let {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth(it)
                    .height(2.dp)
                    .background(mint.copy(alpha = 0.8f))
            )
        }
    }
}

@Composable
private fun EmptyGuideMessage(title: String, body: String?, action: String?) {
    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        LiveText(title, size = 22.sp, weight = FontWeight.SemiBold)
        body?.let {
            Spacer(Modifier.height(8.dp))
            LiveText(it, color = slate, maxLines = 3)
        }
        if (action != null) {
            Spacer(Modifier.height(18.dp))
            LiveText(action, color = mint, weight = FontWeight.SemiBold)
        }
    }
}

// ==================================================================== group panel

@Composable
private fun GroupColumn(
    width: Dp,
    groups: List<ChannelGroup>,
    selectedId: String,
    showCounts: Boolean,
    listState: androidx.compose.foundation.lazy.LazyListState,
    focusRequester: FocusRequester,
    onFocusGroup: (ChannelGroup) -> Unit,
    onSelect: (ChannelGroup) -> Unit,
    onGroupMenu: (ChannelGroup) -> Unit,
    onTools: () -> Unit,
    onRight: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxHeight()
            .width(width)
            .padding(end = 8.dp, bottom = 12.dp)
            .onPreviewKeyEvent { e ->
                if (e.type == KeyEventType.KeyDown && e.key == Key.DirectionRight) {
                    onRight(); true
                } else if(e.type==KeyEventType.KeyDown && (e.key==Key.DirectionLeft || e.key==Key.Menu)) {
                    onTools();true
                } else false
            }
    ) {
        // Search sits above the groups (it opens Nuvio's search), in the row beside the timeline.
        groups.firstOrNull { it.id == ChannelGroup.SEARCH }?.let { searchGroup ->
            GroupSearchButton(
                modifier = Modifier.padding(bottom = 4.dp),
                onClick = { onSelect(searchGroup) }
            )
        }
        groups.filter { it.special && it.id != ChannelGroup.SEARCH }.forEach { g ->
            androidx.compose.runtime.key(g.id) {
                val active=g.id==selectedId
                GroupItem(g,active,showCounts,if(active) Modifier.focusRequester(focusRequester) else Modifier,
                    { onFocusGroup(g) },{ onSelect(g) },null)
            }
        }
        Box(Modifier.fillMaxWidth().padding(vertical=4.dp).height(1.dp).background(Color.White.copy(alpha=.14f)))

        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            itemsIndexed(groups.filterNot { it.special }, key = { _, g -> g.id }) { _, g ->
                
                val selected = g.id == selectedId
                GroupItem(
                    group = g,
                    selected = selected,
                    showCount = showCounts,
                    modifier = if (selected) Modifier.focusRequester(focusRequester) else Modifier,
                    onFocused = { onFocusGroup(g) },
                    onClick = { onSelect(g) },
                    onLongClick = if (g.special) null else ({ onGroupMenu(g) })
                )
            }
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun GroupSearchButton(modifier: Modifier, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(8.dp)
    val colors = liveCellColors(focused = focused, idle = Color.Transparent, idleText = slate)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(30.dp)
            .clip(shape)
            .background(colors.background)
            .border(2.dp, colors.border, shape)
            .onFocusChanged { focused = it.isFocused }
            .combinedClickable(
                interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Default.Search, contentDescription = null, tint = colors.text, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(8.dp))
        LiveText("Search", color = colors.text, size = 13.sp, weight = FontWeight.Medium)
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun GroupItem(
    group: ChannelGroup,
    selected: Boolean,
    showCount: Boolean,
    modifier: Modifier,
    onFocused: () -> Unit,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(8.dp)
    val colors = liveCellColors(
        focused = focused,
        idle = if (selected) guideSurfaceVariant() else Color.Transparent,
        idleText = if (selected) paper else slate
    )
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(if (group.special) 31.dp else 35.dp)
            .clip(shape)
            .background(colors.background)
            .border(2.dp, colors.border, shape)
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) onFocused()
            }
            .combinedClickable(
                interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                indication = null,
                onClick = onClick,
                onLongClick = onLongClick
            )
            .padding(end = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Accent bar marks the group being shown, even when focus is elsewhere.
        Box(
            Modifier
                .width(3.dp)
                .fillMaxHeight()
                .padding(vertical = 8.dp)
                .background(if (selected) mint else Color.Transparent)
        )
        Spacer(Modifier.width(9.dp))
        val glyph=when {
            group.id==ChannelGroup.FAVORITES -> Icons.Outlined.FavoriteBorder
            group.id==ChannelGroup.RECENT -> Icons.Outlined.History
            group.id==ChannelGroup.ALL -> Icons.Outlined.Tv
            group.id=="sports" -> Icons.Outlined.Event
            group.title.contains("sport",true) -> Icons.Outlined.SportsSoccer
            group.title.contains("news",true) -> Icons.Outlined.Newspaper
            group.title.contains("movie",true) -> Icons.Outlined.Movie
            group.title.contains("local",true) -> Icons.Outlined.LocationOn
            else -> Icons.Outlined.Folder
        }
        Icon(glyph,null,tint=if(focused || selected)mint else slate,modifier=Modifier.size(17.dp))
        Spacer(Modifier.width(8.dp))
        LiveText(
            group.title,
            modifier = Modifier.weight(1f),
            color = colors.text,
            size = 14.sp,
            weight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            marquee = focused
        )
        if (showCount && group.id != ChannelGroup.SEARCH) {
            LiveText(java.text.NumberFormat.getIntegerInstance().format(group.count), color = if(focused) mint else slate, size = 12.sp)
        }
    }
}

// ==================================================================== dialogs

@Composable
private fun ChannelContextMenu(
    target: MenuTarget,
    isFavorite: Boolean,
    inFavoritesGroup: Boolean,
    moveAll: ((Int)->Unit)?,
    now: Long,
    onDismiss: () -> Unit,
    onWatch: () -> Unit,
    onCatchup: (EpgProgram) -> Unit,
    onToggleFavorite: () -> Unit,
    onMoveFavorite: (Int) -> Unit,
    customGroupId: String?,
    onMoveInGroup: (String, Int) -> Unit,
    onRemoveFromGroup: (String) -> Unit,
    onAddToGroup: () -> Unit,
    onRename: () -> Unit,
    onChangeEpg: () -> Unit,
    onRenumber: () -> Unit,
    onHide: () -> Unit,
    onManageVisibility: () -> Unit,
    onHideGroup: () -> Unit,
    onProgramInfo: () -> Unit,
    streamProgram: EpgProgram?,
    onFindInNuvio: (EpgProgram) -> Unit,
    onSearch: () -> Unit,
    onRefresh: () -> Unit,
    onSettings: () -> Unit
) {
    val first = remember { FocusRequester() }
    val ch = target.channel
    val program = target.block?.program
    val canCatchup = program != null && program.stopMs <= now && CatchupUrlBuilder.isAvailable(ch.catchup, program.startMs, now)
    LiveDialog(onDismiss = onDismiss, width = 460.dp) {
        LiveText("${ch.number}  ${ch.name}", size = 20.sp, weight = FontWeight.Bold)
        LiveText(ch.group, color = slate, size = 13.sp)
        Spacer(Modifier.height(14.dp))
        LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            item { MenuItem("Watch full screen", Modifier.focusRequester(first), onWatch) }
            if (canCatchup) item { MenuItem("Play from archive: ${program!!.title}", onClick = { onCatchup(program!!) }) }
            if (streamProgram != null) {
                item { MenuItem("Find \"${streamProgram.title}\" in Live TV", onClick = { onFindInNuvio(streamProgram) }) }
            }
            if (program != null) item { MenuItem("Program info", onClick = onProgramInfo) }
            item { MenuItem(if (isFavorite) "Remove from favorites" else "Add to favorites", onClick = onToggleFavorite) }
            if (isFavorite && inFavoritesGroup) {
                item { MenuItem("Move up in favorites", onClick = { onMoveFavorite(-1) }) }
                item { MenuItem("Move down in favorites", onClick = { onMoveFavorite(1) }) }
            }
            if(moveAll!=null) {
                item { MenuItem("Move up",onClick={moveAll(-1)}) }
                item { MenuItem("Move down",onClick={moveAll(1)}) }
            }
            item { MenuItem("Add to group…", onClick = onAddToGroup) }
            if (customGroupId != null) {
                item { MenuItem("Move up in this group", onClick = { onMoveInGroup(customGroupId, -1) }) }
                item { MenuItem("Move down in this group", onClick = { onMoveInGroup(customGroupId, 1) }) }
                item { MenuItem("Remove from this group", onClick = { onRemoveFromGroup(customGroupId) }) }
            }
            item { MenuItem("Rename channel", onClick = onRename) }
            item { MenuItem("Change channel number", onClick = onRenumber) }
            item { MenuItem("Assign EPG", onClick = onChangeEpg) }
            item { MenuItem("Hide channel", onClick = onHide) }
            item { MenuItem("Manage visibility", onClick = onManageVisibility) }
            item { MenuItem("Hide group \"${ch.group}\"", onClick = onHideGroup) }
            item { MenuItem("Search", onClick = onSearch) }
            item { MenuItem("Update playlists & EPG", onClick = onRefresh) }
            item { MenuItem("Live TV settings", onClick = onSettings) }
        }
    }
    LaunchedEffect(Unit) { delay(60); runCatching { first.requestFocus() } }
}

private data class EpgRow(
    val source: com.nuvio.tv.livetv.model.EpgSourceChannels,
    val entry: com.nuvio.tv.livetv.model.EpgChannelEntry
)

/**
 * "Assign EPG" panel. Styled like Nuvio's own side menu (floating rounded panel, pill-shaped
 * items, accent for the current choice) and laid out like TiviMate's: every loaded guide's
 * channels in one alphabetical list with the source underneath, opened at the current pick or
 * where this channel's name would be. Buttons: Search, Filter by guide, Find, Automatic.
 */
@Composable
private fun EpgSidePanel(
    channel: LiveChannel,
    sources: List<com.nuvio.tv.livetv.model.EpgSourceChannels>,
    current: com.nuvio.tv.livetv.model.EpgAssignment?,
    automatic: com.nuvio.tv.livetv.model.EpgAssignment?,
    loading: Boolean,
    statusMessage: String?,
    unassignedOnly: Boolean,
    onToggleUnassigned: () -> Unit,
    onFullScan: () -> Unit,
    style: LiveMenuStyle,
    hazeState: dev.chrisbanes.haze.HazeState,
    modifier: Modifier,
    onPick: (com.nuvio.tv.livetv.model.EpgSourceChannels, com.nuvio.tv.livetv.model.EpgChannelEntry) -> Unit,
    onUnassign: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    var sourceFilter by remember { mutableStateOf<String?>(null) }
    var searchOpen by remember { mutableStateOf(false) }
    var filterOpen by remember { mutableStateOf(false) }
    val seed = remember(channel.key) { epgSearchSeed(channel.name) }

    val rows = remember(sources, query, sourceFilter, unassignedOnly, current) {
        val words = query.lowercase().split(Regex("""\s+""")).filter { it.isNotBlank() }
        sources.asSequence()
            .filter { sourceFilter == null || it.sourceId == sourceFilter }
            .flatMap { src ->
                src.channels.asSequence()
                    .filter { e ->
                        // Unassigned: guide channels not feeding any playlist channel yet
                        // (this channel's own pick stays visible).
                        !unassignedOnly || e.id !in src.usedIds ||
                            (current != null && current.sourceId == src.sourceId && current.xmltvId == e.id)
                    }
                    .map { EpgRow(src, it) }
            }
            .filter { r ->
                words.isEmpty() || (r.entry.names + r.entry.id).joinToString(" ").lowercase().let { h -> words.all { it in h } }
            }
            .sortedWith(compareBy<EpgRow>({ it.entry.displayName.lowercase() }, { it.source.label }))
            .toList()
    }

    fun anchorIndex(): Int {
        if (rows.isEmpty()) return 0
        (current ?: automatic)?.let { a ->
            val i = rows.indexOfFirst { it.source.sourceId == a.sourceId && it.entry.id == a.xmltvId }
            if (i >= 0) return i
        }
        val key = seed.lowercase()
        val i = rows.indexOfFirst { it.entry.displayName.lowercase() >= key }
        return if (i >= 0) i else rows.lastIndex
    }

    val listState = rememberLazyListState()
    var focusIndex by remember { mutableIntStateOf(-1) }
    val itemFocus = remember { FocusRequester() }
    val buttonsFocus = remember { FocusRequester() }
    var jumpToken by remember { mutableIntStateOf(0) }

    LaunchedEffect(rows, jumpToken) {
        val idx = anchorIndex()
        focusIndex = idx
        if (rows.isNotEmpty()) {
            listState.scrollToItem((idx - 4).coerceAtLeast(0))
            repeat(2) { androidx.compose.runtime.withFrameNanos { } }
            runCatching { itemFocus.requestFocus() }
        } else {
            runCatching { buttonsFocus.requestFocus() }
        }
    }

    // Opens like Nuvio's menu: a quick fade and scale from its corner.
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val progress by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (shown) 1f else 0f,
        animationSpec = androidx.compose.animation.core.tween(260),
        label = "epgPanel"
    )

    // Panel surface, matching Nuvio's side menu for the chosen menu appearance.
    val amoled = glass == Color.Black
    val classic = style == LiveMenuStyle.CLASSIC
    val panelShape = if (classic) androidx.compose.ui.graphics.RectangleShape
    else RoundedCornerShape(com.nuvio.tv.ui.theme.NuvioComponents.tokens.sidebar.panelRadius)
    val panelBackground = when {
        classic -> NuvioTheme.colors.Background
        amoled -> Color.Black
        style == LiveMenuStyle.MODERN_BLUR -> Color(0xFF161618).copy(alpha = 0.65f)
        else -> Color(0xFF161618).copy(alpha = 0.97f)
    }
    val panelBlur = NuvioTheme.effects.blurPanel

    Column(
        modifier = modifier
            .fillMaxHeight()
            .width(if (classic) 440.dp else 480.dp)
            .then(if (classic) Modifier else Modifier.padding(top = 24.dp, bottom = 16.dp, end = 20.dp))
            .graphicsLayer {
                alpha = progress
                val sc = 0.92f + 0.08f * progress
                scaleX = sc
                scaleY = sc
                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(1f, 0f)
            }
            .clip(panelShape)
            .then(
                if (style == LiveMenuStyle.MODERN_BLUR) {
                    Modifier.hazeEffect(state = hazeState) {
                        blurRadius = panelBlur
                        noiseFactor = 0.04f
                        inputScale = dev.chrisbanes.haze.HazeInputScale.Fixed(0.66f)
                    }
                } else Modifier
            )
            .background(panelBackground, panelShape)
            .then(
                if (!classic && amoled && style != LiveMenuStyle.MODERN_BLUR) {
                    Modifier.border(1.dp, Color(0xff39494a).copy(alpha = 0.9f), panelShape)
                } else Modifier
            )
            .padding(
                horizontal = if (classic) NuvioTheme.spacing.card.outer else 16.dp,
                vertical = 20.dp
            )
    ) {
        // Header
        LiveText("Assign EPG", modifier = Modifier.padding(start = 12.dp), size = 22.sp, weight = FontWeight.Bold)
        val filterName = sources.firstOrNull { it.sourceId == sourceFilter }?.name
        // What the channel uses now: your pick, or the automatic match (handy when a channel shows
        // the wrong listings, e.g. a guide's "Programming" placeholder).
        val using = (current ?: automatic)?.let { a ->
            val src = sources.firstOrNull { it.sourceId == a.sourceId }
            val name = src?.channels?.firstOrNull { it.id == a.xmltvId }?.displayName ?: a.xmltvId
            (if (current != null) "Assigned: " else "Automatic: ") + name + (src?.let { " · ${it.label}" } ?: "")
        } ?: "Automatic: no guide found"
        val sub = statusMessage ?: listOfNotNull(
            channel.name,
            using,
            if (unassignedOnly) "Unassigned channels" else null,
            filterName,
            query.takeIf { it.isNotBlank() }?.let { "\"$it\"" }
        ).joinToString("  ·  ")
        LiveText(sub, modifier = Modifier.padding(start = 12.dp, top = 2.dp), color = slate, size = 13.sp, marquee = true)
        Spacer(Modifier.height(14.dp))

        // Buttons, as pills like Nuvio's menu items
        val buttons = listOf<Triple<androidx.compose.ui.graphics.vector.ImageVector, String, () -> Unit>>(
            Triple(Icons.Default.Search, "Search") { searchOpen = true },
            // Toggles the guide's channel list and this list between everything and unassigned only.
            Triple(Icons.Default.FilterAlt, if (unassignedOnly) "All channels" else "Unassigned") { onToggleUnassigned() },
            Triple(Icons.Default.Refresh, "Full scan") { onFullScan() },
            Triple(Icons.Default.LinkOff, "Unassign") { onUnassign() }
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            buttons.forEachIndexed { i, (icon, label, action) ->
                EpgPanelButton(
                    icon = icon,
                    label = label,
                    style = style,
                    modifier = Modifier
                        .weight(1f)
                        .then(if (i == 0) Modifier.focusRequester(buttonsFocus) else Modifier)
                        .onPreviewKeyEvent { e ->
                            // Keep focus inside the panel.
                            // Keep focus inside the panel; Down moves into the list normally.
                            e.type == KeyEventType.KeyDown && (
                                (e.key == Key.DirectionLeft && i == 0) ||
                                    (e.key == Key.DirectionRight && i == buttons.lastIndex)
                                )
                        },
                    onClick = action
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(Color(0xff39494a).copy(alpha = 0.5f))
        )
        Spacer(Modifier.height(8.dp))

        if (rows.isEmpty()) {
            LiveText(
                when {
                    loading && sources.isEmpty() -> "Guides are still loading…"
                    sources.isEmpty() -> "No guides loaded. Add an EPG source in Live TV settings."
                    else -> "No guide channels match."
                },
                modifier = Modifier.padding(12.dp),
                color = slate,
                maxLines = 3
            )
        }
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .onPreviewKeyEvent { e ->
                    e.type == KeyEventType.KeyDown && (e.key == Key.DirectionLeft || e.key == Key.DirectionRight)
                },
            verticalArrangement = Arrangement.spacedBy(4.dp),
            contentPadding = PaddingValues(vertical = 4.dp)
        ) {
            itemsIndexed(rows, key = { _, r -> r.source.sourceId + "|" + r.entry.id }) { index, r ->
                val selected = current != null && current.sourceId == r.source.sourceId && current.xmltvId == r.entry.id
                EpgPanelRow(
                    row = r,
                    selected = selected,
                    style = style,
                    modifier = if (index == focusIndex) Modifier.focusRequester(itemFocus) else Modifier,
                    onClick = { onPick(r.source, r.entry) }
                )
            }
        }
    }

    if (searchOpen) {
        TextInputDialog(
            title = "Search guide channels",
            initial = query.ifBlank { seed },
            hint = "Channel name or ID",
            confirmLabel = "Search",
            onDismiss = { searchOpen = false },
            onConfirm = { q -> query = q.trim(); searchOpen = false }
        )
    }
    if (filterOpen) {
        ActionMenuDialog(
            title = "Show channels from",
            actions = buildList<Pair<String, () -> Unit>> {
                add(("All guides" + if (sourceFilter == null) "  ✓" else "") to { sourceFilter = null; filterOpen = false })
                sources.forEach { src ->
                    add(("${src.name} · ${src.label} (${src.channels.size})" + if (sourceFilter == src.sourceId) "  ✓" else "") to {
                        sourceFilter = src.sourceId
                        filterOpen = false
                    })
                }
            },
            onDismiss = { filterOpen = false }
        )
    }
}

/** Item colors copied from Nuvio's side menu, for whichever menu appearance is selected. */
private data class MenuItemColors(val background: Color, val content: Color, val secondary: Color)

@Composable
private fun menuItemColors(style: LiveMenuStyle, focused: Boolean, selected: Boolean): MenuItemColors {
    val colors = NuvioTheme.colors
    val target = if (style == LiveMenuStyle.CLASSIC) {
        // Classic drawer: theme focus fill; the current choice filled with the accent.
        when {
            focused -> MenuItemColors(colors.FocusBackground, colors.TextPrimary, colors.TextSecondary)
            selected -> MenuItemColors(colors.Secondary, colors.OnSecondary, colors.OnSecondary.copy(alpha = 0.8f))
            else -> MenuItemColors(Color.Transparent, colors.TextSecondary, colors.TextTertiary)
        }
    } else {
        // Modern panel: soft white when focused, accent tint and accent text for the current choice.
        val accent = NuvioTheme.palette.secondary
        MenuItemColors(
            background = when {
                focused && selected -> accent.copy(alpha = 0.28f)
                focused -> Color.White.copy(alpha = 0.12f)
                selected -> accent.copy(alpha = 0.15f)
                else -> Color.Transparent
            },
            content = when {
                selected -> accent
                focused -> colors.TextPrimary
                else -> colors.text.onOverlay
            },
            secondary = colors.TextSecondary
        )
    }
    val bg by androidx.compose.animation.animateColorAsState(target.background, androidx.compose.animation.core.tween(150), label = "menuItemBg")
    val fg by androidx.compose.animation.animateColorAsState(target.content, androidx.compose.animation.core.tween(150), label = "menuItemFg")
    return MenuItemColors(bg, fg, target.secondary)
}

@Composable
private fun menuItemShape(style: LiveMenuStyle): androidx.compose.ui.graphics.Shape =
    if (style == LiveMenuStyle.CLASSIC) NuvioTheme.shapes.navItem
    else RoundedCornerShape(com.nuvio.tv.ui.theme.NuvioRadii.tokens.full)

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun EpgPanelRow(row: EpgRow, selected: Boolean, style: LiveMenuStyle, modifier: Modifier, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val colors = menuItemColors(style, focused, selected)
    val scale by androidx.compose.animation.core.animateFloatAsState(if (focused) 1.04f else 1f, label = "epgRowScale")
    Row(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(menuItemShape(style))
            .background(colors.background)
            .onFocusChanged { focused = it.isFocused }
            .combinedClickable(
                interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 18.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Radio: filled for the guide channel currently in use.
        Box(
            modifier = Modifier
                .size(20.dp)
                .border(2.dp, colors.content, RoundedCornerShape(50)),
            contentAlignment = Alignment.Center
        ) {
            if (selected) Box(Modifier.size(10.dp).clip(RoundedCornerShape(50)).background(colors.content))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            LiveText(
                row.entry.displayName,
                color = colors.content,
                size = 15.sp,
                weight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                marquee = focused
            )
            LiveText(row.source.label, color = colors.secondary, size = 12.sp)
        }
        if (!row.entry.icon.isNullOrBlank()) {
            Spacer(Modifier.width(8.dp))
            StationLogo(row.entry.icon,22.dp,row.entry.displayName,listOf(row.entry.id),row.entry.names)
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun EpgPanelButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    style: LiveMenuStyle,
    modifier: Modifier,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val colors = menuItemColors(style, focused, selected = false)
    val scale by androidx.compose.animation.core.animateFloatAsState(if (focused) 1.06f else 1f, label = "epgButtonScale")
    Column(
        modifier = modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(if (style == LiveMenuStyle.CLASSIC) NuvioTheme.shapes.navItem else RoundedCornerShape(18.dp))
            .background(colors.background)
            .onFocusChanged { focused = it.isFocused }
            .combinedClickable(
                interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(icon, contentDescription = label, tint = colors.content, modifier = Modifier.size(22.dp))
        Spacer(Modifier.height(4.dp))
        LiveText(label, color = colors.content, size = 12.sp)
    }
}

private const val EPG_PICKER_LIMIT = 300

private fun epgSearchSeed(name: String): String =
    name.replace(Regex("""^[A-Za-z]{2,3}\s*[:|]\s*"""), "")
        .replace(Regex("""\b(FHD|UHD|HD|SD|4K|HEVC|H265|RAW|BACKUP)\b""", RegexOption.IGNORE_CASE), "")
        .replace(Regex("""[\[(].*?[\])]"""), "")
        .replace(Regex("""\s+"""), " ")
        .trim()

/** Every word of the query must appear in one of the channel's names or its id. */
private fun filterEpgChannels(
    channels: List<com.nuvio.tv.livetv.model.EpgChannelEntry>,
    query: String
): List<com.nuvio.tv.livetv.model.EpgChannelEntry> {
    val words = query.lowercase().split(Regex("""\s+""")).filter { it.isNotBlank() }
    if (words.isEmpty()) return channels.take(EPG_PICKER_LIMIT)
    val scored = channels.mapNotNull { c ->
        val haystack = (c.names + c.id).joinToString(" ").lowercase()
        if (words.all { it in haystack }) {
            val exact = c.names.any { it.equals(query.trim(), ignoreCase = true) }
            c to if (exact) 0 else 1
        } else null
    }
    return scored.sortedBy { it.second }.map { it.first }.take(EPG_PICKER_LIMIT)
}

private data class TextPrompt(
    val title: String,
    val initial: String,
    val hint: String,
    val numeric: Boolean = false,
    val onConfirm: (String) -> Unit
)

@Composable
private fun GroupPickerDialog(
    channel: LiveChannel,
    groups: List<ChannelGroup>,
    onDismiss: () -> Unit,
    onPick: (ChannelGroup) -> Unit,
    onNewGroup: () -> Unit
) {
    val first = remember { FocusRequester() }
    LiveDialog(onDismiss = onDismiss, width = 460.dp) {
        LiveText("Add \"${channel.name}\" to…", size = 20.sp, weight = FontWeight.Bold)
        Spacer(Modifier.height(14.dp))
        LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            item { MenuItem("+ New group", Modifier.focusRequester(first), onNewGroup) }
            items(groups, key = { it.id }) { g -> MenuItem(g.title, onClick = { onPick(g) }) }
        }
    }
    LaunchedEffect(Unit) { delay(60); runCatching { first.requestFocus() } }
}

@Composable
private fun ActionMenuDialog(title: String, actions: List<Pair<String, () -> Unit>>, onDismiss: () -> Unit) {
    val first = remember { FocusRequester() }
    LiveDialog(onDismiss = onDismiss, width = 420.dp) {
        LiveText(title, size = 20.sp, weight = FontWeight.Bold)
        Spacer(Modifier.height(14.dp))
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            actions.forEachIndexed { i, (label, action) ->
                MenuItem(label, if (i == 0) Modifier.focusRequester(first) else Modifier, action)
            }
        }
    }
    LaunchedEffect(Unit) { delay(60); runCatching { first.requestFocus() } }
}

@Composable
internal fun MenuItem(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    LiveFocusRow(modifier = modifier.fillMaxWidth(), onClick = onClick) { f ->
        LiveText(label, color = focusedTextColor(f), size = 16.sp)
    }
}

@Composable
private fun ProgramInfoDialog(
    target: MenuTarget,
    now: Long,
    use24h: Boolean,
    onDismiss: () -> Unit,
    onFind: (EpgProgram) -> Unit,
    onWatch: () -> Unit,
    onCatchup: (EpgProgram) -> Unit
) {
    val first = remember { FocusRequester() }
    val block = target.block
    val p = block?.program
    LiveDialog(onDismiss = onDismiss, width = 640.dp) {
        LiveText(p?.title ?: target.channel.name, size = 24.sp, weight = FontWeight.Bold, maxLines = 2)
        Spacer(Modifier.height(6.dp))
        if (block != null) {
            val meta = listOfNotNull(
                "${target.channel.number}  ${target.channel.name}",
                formatDayClock(block.startMs, now, use24h) + " – " + formatClock(block.stopMs, use24h),
                p?.episode, p?.category
            ).joinToString("  ·  ")
            LiveText(meta, color = slate, size = 14.sp, maxLines = 2)
        }
        Spacer(Modifier.height(12.dp))
        LiveText(p?.description ?: "No description available.", color = slate, size = 16.sp, maxLines = 10)
        Spacer(Modifier.height(18.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val live = block != null && now >= block.startMs && now < block.stopMs
            val archive = p != null && p.stopMs <= now && CatchupUrlBuilder.isAvailable(target.channel.catchup, p.startMs, now)
            val upcoming = p != null && block != null && block.startMs > now
            // For a show that hasn't started, streaming it through Nuvio is the main action.
            if (upcoming) {
                LiveFocusRow(modifier = Modifier.focusRequester(first), onClick = { onFind(p!!) }) { f ->
                    LiveText("Find in Live TV", color = focusedTextColor(f))
                }
            }
            when {
                live -> LiveFocusRow(modifier = Modifier.focusRequester(first), onClick = onWatch) { f -> LiveText("Watch", color = focusedTextColor(f)) }
                archive -> LiveFocusRow(modifier = Modifier.focusRequester(first), onClick = { onCatchup(p!!) }) { f -> LiveText("Play from archive", color = focusedTextColor(f)) }
                upcoming -> LiveFocusRow(onClick = onWatch) { f -> LiveText("Watch channel now", color = focusedTextColor(f)) }
                else -> LiveFocusRow(modifier = Modifier.focusRequester(first), onClick = onWatch) { f -> LiveText("Watch channel now", color = focusedTextColor(f)) }
            }
            if (p != null && !upcoming) {
                LiveFocusRow(onClick = { onFind(p) }) { f -> LiveText("Find in Live TV", color = focusedTextColor(f)) }
            }
            LiveFocusRow(onClick = onDismiss) { f -> LiveText("Close", color = focusedTextColor(f)) }
        }
    }
    LaunchedEffect(Unit) { delay(60); runCatching { first.requestFocus() } }
}

@Composable
internal fun SearchDialog(initial: String, onDismiss: () -> Unit, onSearch: (String) -> Unit) {
    TextInputDialog(
        title = "Search channels",
        initial = initial,
        hint = "Channel name or number",
        confirmLabel = "Search",
        onDismiss = onDismiss,
        onConfirm = onSearch
    )
}

@Composable
internal fun TextInputDialog(
    title: String,
    initial: String,
    hint: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
    numeric: Boolean = false
) {
    var text by remember { mutableStateOf(initial) }
    val fieldFocus = remember { FocusRequester() }
    LiveDialog(onDismiss = onDismiss) {
        LiveText(title, size = 20.sp, weight = FontWeight.Bold)
        Spacer(Modifier.height(12.dp))
        LiveTextField(value = text, onValueChange = { text = it }, hint = hint, focusRequester = fieldFocus, numeric = numeric, onDone = { onConfirm(text) })
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            LiveFocusRow(onClick = { onConfirm(text) }) { f -> LiveText(confirmLabel, color = focusedTextColor(f)) }
            LiveFocusRow(onClick = onDismiss) { f -> LiveText("Cancel", color = focusedTextColor(f)) }
        }
    }
    LaunchedEffect(Unit) { delay(80); runCatching { fieldFocus.requestFocus() } }
}

@Composable
internal fun LiveTextField(
    value: String,
    onValueChange: (String) -> Unit,
    hint: String,
    focusRequester: FocusRequester? = null,
    password: Boolean = false,
    numeric: Boolean = false,
    onDone: () -> Unit = {}
) {
    var focused by remember { mutableStateOf(false) }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(NuvioTheme.colors.Field)
            .border(2.dp, if (focused) NuvioTheme.colors.FocusRing else Color.Transparent, RoundedCornerShape(8.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        if (value.isEmpty()) LiveText(hint, color = slate)
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = TextStyle(color = paper, fontSize = 16.sp),
            cursorBrush = SolidColor(NuvioTheme.colors.FocusRing),
            visualTransformation = if (password) androidx.compose.ui.text.input.PasswordVisualTransformation()
            else androidx.compose.ui.text.input.VisualTransformation.None,
            keyboardOptions = KeyboardOptions(
                imeAction = ImeAction.Done,
                keyboardType = if (numeric) androidx.compose.ui.text.input.KeyboardType.Number
                else androidx.compose.ui.text.input.KeyboardType.Text
            ),
            keyboardActions = KeyboardActions(onDone = { onDone() }),
            modifier = Modifier
                .fillMaxWidth()
                .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
                .onFocusChanged { focused = it.isFocused }
        )
    }
}
