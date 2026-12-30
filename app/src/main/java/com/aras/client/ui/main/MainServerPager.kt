package com.aras.client.ui.main

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.first
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aras.client.AppConfig
import com.aras.client.R
import com.aras.client.dto.LocateTarget
import com.aras.client.dto.entities.ProfileItem
import com.aras.client.dto.entities.ServersCache
import com.aras.client.enums.AetherProtocol
import com.aras.client.enums.AetherPsiphon
import com.aras.client.enums.AetherTor
import com.aras.client.enums.EConfigType
import com.aras.client.extension.isComplexType
import com.aras.client.extension.nullIfBlank
import com.aras.client.extension.withLatinDigits
import com.aras.client.handler.AngConfigManager
import com.aras.client.handler.FreeSubManager
import com.aras.client.handler.ArasExportImportManager
import com.aras.client.handler.MmkvManager
import com.aras.client.ui.compose.CardCornerRadius
import com.aras.client.ui.compose.matteSurface
import com.aras.client.ui.compose.pressScale
import com.aras.client.ui.compose.FlagIcon
import com.aras.client.ui.compose.LocalGlassPalette
import com.aras.client.ui.compose.LocalTvMode
import com.aras.client.ui.compose.ReorderableGridItem
import com.aras.client.ui.compose.ReorderableListItem
import com.aras.client.ui.compose.glassSelectionRing
import com.aras.client.ui.compose.smartPingColor
import com.aras.client.ui.compose.pingDelayText
import com.aras.client.ui.compose.tvFocusRing
import com.aras.client.ui.compose.verticalScrollbar
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyGridState
import sh.calvin.reorderable.rememberReorderableLazyListState

private fun cardRemarks(profile: ProfileItem): String {
    // Provider flag emojis are guesses too; the card only shows a country the
    // connection test actually measured, so the title never carries one either.
    return com.aras.client.util.CountryResolver.withoutFlags(profile.remarks)
        .ifBlank {
            profile.server?.takeIf { it.isNotBlank() }
                ?: profile.description?.takeIf { it.isNotBlank() }
                ?: "Server"
        }
}

@Composable
fun GroupPagerPage(
    groupId: String,
    mainViewModel: MainViewModel,
    selectedGuid: String?,
    locateTarget: LocateTarget?,
    doubleColumnDisplay: Boolean,
    confirmRemove: Boolean,
    searchQuery: String,
    scrollToTopTick: Int,
    lazyListStates: MutableMap<String, LazyListState>,
    lazyGridStates: MutableMap<String, LazyGridState>,
    onSelectServer: (String) -> Unit,
    onEditServer: (String, ProfileItem) -> Unit,
    onShareServer: (String, ProfileItem) -> Unit,
    onMoreServer: (String, ProfileItem) -> Unit,
    onRemoveServer: (String) -> Unit,
    onTestServer: (String) -> Unit,
    onEditSubscription: (() -> Unit)? = null,
    onUpdateSubscription: (() -> Unit)? = null,
    onPingSubscription: (() -> Unit)? = null,
    onCancelPingSubscription: (() -> Unit)? = null,
    onSortSubscription: (() -> Unit)? = null,
    onRemoveSubscription: (() -> Unit)? = null,
    onCopySubscriptionUrl: (() -> Unit)? = null,
    isProtectedSubscription: Boolean = false,
    contentPadding: PaddingValues
) {
    val serverFlow = remember(groupId) {
        mainViewModel.serversForGroup(groupId)
    }
    val servers by serverFlow.collectAsStateWithLifecycle()
    val uiState by mainViewModel.uiState.collectAsStateWithLifecycle()
    // A remote cannot press-and-hold a card to drag it; reordering stays a
    // touch gesture and the TV shows the list in its saved order instead.
    val canReorder = groupId.isNotEmpty() &&
            !FreeSubManager.isFreeSubId(groupId) &&
            searchQuery.isEmpty() &&
            !LocalTvMode.current
    Column {
        SubscriptionInfoBar(
            groupId = groupId,
            mainViewModel = mainViewModel,
            onEditSubscription = onEditSubscription,
            onUpdateSubscription = onUpdateSubscription,
            onPingSubscription = onPingSubscription,
            onCancelPingSubscription = onCancelPingSubscription,
            onSortSubscription = onSortSubscription,
            onRemoveSubscription = onRemoveSubscription,
            onCopySubscriptionUrl = onCopySubscriptionUrl,
            isProtectedSubscription = isProtectedSubscription
        )
        ServerListPage(
        servers = servers,
        selectedGuid = selectedGuid,
        locateTarget = locateTarget?.takeIf { it.groupId == groupId },
        canReorder = canReorder,
        doubleColumnDisplay = doubleColumnDisplay,
        subscriptionId = groupId,
        confirmRemove = confirmRemove,
        groupId = groupId,
        scrollToTopTick = scrollToTopTick,
        lazyListStates = lazyListStates,
        lazyGridStates = lazyGridStates,
        // Both lanes spin their own pending cards; each lane still owns and
        // clears only its own set in the ViewModel.
        testingGuids = uiState.testingGuids + uiState.smartConnectGuids,
        onSelectServer = onSelectServer,
        onEditServer = onEditServer,
        onShareServer = onShareServer,
        onMoreServer = onMoreServer,
        onRemoveServer = onRemoveServer,
        onTestServer = onTestServer,
        onLocateHandled = { mainViewModel.onAction(MainAction.LocateHandled) },
        onMoveServer = { fromIndex, toIndex -> mainViewModel.moveServer(groupId, fromIndex, toIndex) },
        contentPadding = contentPadding
        )
    }
}

@Composable
private fun ServerListPage(
    servers: List<ServersCache>,
    selectedGuid: String?,
    locateTarget: LocateTarget?,
    canReorder: Boolean,
    doubleColumnDisplay: Boolean,
    subscriptionId: String,
    confirmRemove: Boolean,
    groupId: String,
    scrollToTopTick: Int,
    lazyListStates: MutableMap<String, LazyListState>,
    lazyGridStates: MutableMap<String, LazyGridState>,
    testingGuids: Set<String>,
    onSelectServer: (String) -> Unit,
    onEditServer: (String, ProfileItem) -> Unit,
    onShareServer: (String, ProfileItem) -> Unit,
    onMoreServer: (String, ProfileItem) -> Unit,
    onRemoveServer: (String) -> Unit,
    onTestServer: (String) -> Unit,
    onLocateHandled: () -> Unit,
    onMoveServer: (Int, Int) -> Unit,
    contentPadding: PaddingValues
) {
    if (doubleColumnDisplay) {
        val gridState = remember(groupId) {
            lazyGridStates.getOrPut(groupId) { LazyGridState() }
        }
        val reorderableGridState = if (canReorder) {
            rememberReorderableLazyGridState(gridState) { from, to ->
                onMoveServer(from.index, to.index)
            }
        } else null

        LocateTargetEffect(locateTarget, servers, gridState, onLocateHandled)
        ScrollToTopEffect(scrollToTopTick, gridState)

        val gridGap = if (LocalGlassPalette.current.isLiquid) 10.dp else 8.dp
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            state = gridState,
            modifier = Modifier
                .fillMaxSize()
                .verticalScrollbar(gridState),
            horizontalArrangement = Arrangement.spacedBy(gridGap),
            verticalArrangement = Arrangement.spacedBy(gridGap),
            contentPadding = contentPadding
        ) {
            itemsIndexed(items = servers, key = { _, item -> item.guid }, contentType = { _, _ -> "server" }) { _, serverCache ->
                val content: @Composable () -> Unit = {
                    ServerItemColumn(
                        serverCache = serverCache,
                        selectedGuid = selectedGuid,
                        subscriptionId = subscriptionId,
                        doubleColumnDisplay = true,
                        isTesting = serverCache.guid in testingGuids,
                        onSelectServer = onSelectServer,
                        onEditServer = onEditServer,
                        onShareServer = onShareServer,
                        onMoreServer = onMoreServer,
                        onRemoveServer = onRemoveServer,
                        onTestServer = onTestServer
                    )
                }
                if (canReorder && reorderableGridState != null) {
                    ReorderableItem(
                        reorderableGridState,
                        key = serverCache.guid
                    ) { _ ->
                        ReorderableGridItem(
                            scope = this
                        ) { content() }
                    }
                } else {
                    content()
                }
            }
        }
    } else {
        val listState = remember(groupId) {
            lazyListStates.getOrPut(groupId) { LazyListState() }
        }
        val reorderableState = if (canReorder) {
            rememberReorderableLazyListState(listState) { from, to ->
                onMoveServer(from.index, to.index)
            }
        } else null

        LocateTargetEffect(locateTarget, servers, listState, onLocateHandled)
        ScrollToTopEffect(scrollToTopTick, listState)

        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .verticalScrollbar(listState),
            verticalArrangement = Arrangement.spacedBy(if (LocalGlassPalette.current.isLiquid) 8.dp else 6.dp),
            contentPadding = contentPadding
        ) {
            itemsIndexed(items = servers, key = { _, item -> item.guid }, contentType = { _, _ -> "server" }) { _, serverCache ->
                if (canReorder && reorderableState != null) {
                    ReorderableItem(
                        reorderableState,
                        key = serverCache.guid
                    ) { _ ->
                        ReorderableListItem(
                            scope = this
                        ) {
                            ServerItemRow(
                                serverCache = serverCache,
                                selectedGuid = selectedGuid,
                                subscriptionId = subscriptionId,
                                isTesting = serverCache.guid in testingGuids,
                                onSelectServer = onSelectServer,
                                onEditServer = onEditServer,
                                onShareServer = onShareServer,
                                onMoreServer = onMoreServer,
                                onRemoveServer = onRemoveServer,
                                onTestServer = onTestServer
                            )
                        }
                    }
                } else {
                    ServerItemRow(
                        serverCache = serverCache,
                        selectedGuid = selectedGuid,
                        subscriptionId = subscriptionId,
                        isTesting = serverCache.guid in testingGuids,
                        onSelectServer = onSelectServer,
                        onEditServer = onEditServer,
                        onShareServer = onShareServer,
                        onMoreServer = onMoreServer,
                        onRemoveServer = onRemoveServer,
                        onTestServer = onTestServer
                    )
                }
            }
        }
    }
}

@Composable
private fun ScrollToTopEffect(scrollToTopTick: Int, state: LazyListState) {
    LaunchedEffect(scrollToTopTick) {
        // Wait for the user to release the list; never fight an active scroll.
        state.waitForUserScrollToEnd()
        if (scrollToTopTick > 0 && state.firstVisibleItemIndex > 0) {
            state.animateScrollToItem(0)
        }
    }
}

@Composable
private fun ScrollToTopEffect(scrollToTopTick: Int, state: LazyGridState) {
    LaunchedEffect(scrollToTopTick) {
        state.waitForUserScrollToEnd()
        if (scrollToTopTick > 0 && state.firstVisibleItemIndex > 0) {
            state.animateScrollToItem(0)
        }
    }
}

private suspend fun LazyListState.waitForUserScrollToEnd() {
    snapshotFlow { isScrollInProgress }.first { !it }
}

private suspend fun LazyGridState.waitForUserScrollToEnd() {
    snapshotFlow { isScrollInProgress }.first { !it }
}

@Composable
private fun LocateTargetEffect(
    target: LocateTarget?,
    servers: List<ServersCache>,
    state: LazyListState,
    onHandled: () -> Unit,
) {
    if (target == null) return
    LaunchedEffect(target, servers) {
        val index = servers.indexOfFirst { it.guid == target.serverGuid }
        if (index < 0) return@LaunchedEffect
        state.scrollToItem(index, -state.layoutInfo.viewportSize.height / 3)
        onHandled()
    }
}

@Composable
private fun LocateTargetEffect(
    target: LocateTarget?,
    servers: List<ServersCache>,
    state: LazyGridState,
    onHandled: () -> Unit,
) {
    if (target == null) return
    LaunchedEffect(target, servers) {
        val index = servers.indexOfFirst { it.guid == target.serverGuid }
        if (index < 0) return@LaunchedEffect
        state.scrollToItem(index, -state.layoutInfo.viewportSize.height / 3)
        onHandled()
    }
}

@Composable
private fun ServerItemRow(
    serverCache: ServersCache,
    selectedGuid: String?,
    subscriptionId: String,
    isTesting: Boolean,
    onSelectServer: (String) -> Unit,
    onEditServer: (String, ProfileItem) -> Unit,
    onShareServer: (String, ProfileItem) -> Unit,
    onMoreServer: (String, ProfileItem) -> Unit,
    onRemoveServer: (String) -> Unit,
    onTestServer: (String) -> Unit
) {
    val profile = serverCache.profile
    val subRemarks = remember(subscriptionId, profile.subscriptionId) {
        if (subscriptionId.isEmpty()) {
            MmkvManager.decodeSubscription(profile.subscriptionId)?.remarks?.firstOrNull()
                ?.toString() ?: ""
        } else ""
    }
    val isProtected = remember(serverCache.guid) {
        ArasExportImportManager.isProtected(serverCache.guid)
    }
    val protectedDescription = stringResource(R.string.protected_config_hidden)
    // The flag only appears once a real ping carried data and reported the
    // egress country; name- and GeoIP-derived guesses never reach the card.
    val country = remember(serverCache.testCountryCode) {
        com.aras.client.util.CountryResolver.isoForCountry(serverCache.testCountryCode)
    }
    val displayRemarks = remember(serverCache.guid, profile.remarks) {
        cardRemarks(profile)
    }
    CompactServerCard {
        ServerListItem(
            // Hide the previous result only while this card is being measured,
            // so starting a lane never has to erase shared persisted results.
            countryIso = if (isTesting) null else country,
            remarks = displayRemarks,
            statistics = if (isProtected)
                protectedDescription
            else
                profile.description.nullIfBlank()
                    ?: AngConfigManager.generateDescription(profile),
            typeDescription = getProtocolDescription(profile),
            configTypeName = profile.configType.name,
            testDelayMillis = if (isTesting) 0L else serverCache.testDelayMillis,
            isSelected = serverCache.guid == selectedGuid,
            subscriptionRemarks = subRemarks,
            doubleColumnDisplay = false,
            isTesting = isTesting,
            onClick = { onSelectServer(serverCache.guid) },
            onShare = { onShareServer(serverCache.guid, profile) },
            onEdit = { onEditServer(serverCache.guid, profile) },
            onRemove = { onRemoveServer(serverCache.guid) },
            onMore = { onMoreServer(serverCache.guid, profile) },
            onTest = { onTestServer(serverCache.guid) },
            isProtected = isProtected
        )
    }
}

@Composable
private fun ServerItemColumn(
    serverCache: ServersCache,
    selectedGuid: String?,
    subscriptionId: String,
    doubleColumnDisplay: Boolean,
    isTesting: Boolean,
    onSelectServer: (String) -> Unit,
    onEditServer: (String, ProfileItem) -> Unit,
    onShareServer: (String, ProfileItem) -> Unit,
    onMoreServer: (String, ProfileItem) -> Unit,
    onRemoveServer: (String) -> Unit,
    onTestServer: (String) -> Unit
) {
    val profile = serverCache.profile
    val subRemarks = remember(subscriptionId, profile.subscriptionId) {
        if (subscriptionId.isEmpty()) {
            MmkvManager.decodeSubscription(profile.subscriptionId)?.remarks?.firstOrNull()
                ?.toString() ?: ""
        } else ""
    }
    val isProtected = remember(serverCache.guid) {
        ArasExportImportManager.isProtected(serverCache.guid)
    }
    // The flag only appears once a real ping carried data and reported the
    // egress country; name- and GeoIP-derived guesses never reach the card.
    val country = remember(serverCache.testCountryCode) {
        com.aras.client.util.CountryResolver.isoForCountry(serverCache.testCountryCode)
    }
    val displayRemarks = remember(serverCache.guid, profile.remarks) {
        cardRemarks(profile)
    }
    CompactServerCard {
        ServerListItem(
            countryIso = if (isTesting) null else country,
            remarks = displayRemarks,
            statistics = if (isProtected)
                stringResource(R.string.protected_config_hidden)
            else
                profile.description.nullIfBlank() ?: AngConfigManager.generateDescription(profile),
            typeDescription = getProtocolDescription(profile),
            configTypeName = profile.configType.name,
            testDelayMillis = if (isTesting) 0L else serverCache.testDelayMillis,
            isSelected = serverCache.guid == selectedGuid,
            subscriptionRemarks = subRemarks,
            doubleColumnDisplay = doubleColumnDisplay,
            isTesting = isTesting,
            onClick = { onSelectServer(serverCache.guid) },
            onEdit = { onEditServer(serverCache.guid, profile) },
            onShare = { onShareServer(serverCache.guid, profile) },
            onRemove = { onRemoveServer(serverCache.guid) },
            onMore = { onMoreServer(serverCache.guid, profile) },
            onTest = { onTestServer(serverCache.guid) },
            isProtected = isProtected
        )
    }
}

// Stock server card drawn at ~85% (size 2 -> 1.7) so it sits a bit lighter
// without diverging from the default layout.
@Composable
private fun CompactServerCard(content: @Composable () -> Unit) {
    val density = LocalDensity.current
    // The 0.85 squeeze buys a denser phone list; on a TV it just makes a card
    // that is already across the room smaller, so TV keeps the full size.
    val scale = if (LocalTvMode.current) 1f else 0.85f
    CompositionLocalProvider(
        LocalDensity provides Density(
            density = density.density * scale,
            fontScale = density.fontScale
        ),
        content = content
    )
}

@Composable
fun ServerListItem(
    remarks: String,
    statistics: String,
    typeDescription: String,
    configTypeName: String,
    testDelayMillis: Long,
    isSelected: Boolean,
    subscriptionRemarks: String,
    doubleColumnDisplay: Boolean,
    onClick: () -> Unit,
    onEdit: () -> Unit,
    onShare: () -> Unit,
    onRemove: () -> Unit,
    onMore: () -> Unit,
    onTest: () -> Unit,
    modifier: Modifier = Modifier,
    dragModifier: Modifier = Modifier,
    isProtected: Boolean = false,
    countryIso: String? = null,
    isTesting: Boolean = false
) {
    // On a TV the inline glyphs sit inside the card's own focus target, so
    // directional search can never reach them. The card stands alone and a
    // sibling ⋮ opens the same share/edit/delete menu.
    if (LocalTvMode.current) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ServerCardRow(
                remarks = remarks,
                statistics = statistics,
                typeDescription = typeDescription,
                configTypeName = configTypeName,
                testDelayMillis = testDelayMillis,
                isSelected = isSelected,
                subscriptionRemarks = subscriptionRemarks,
                doubleColumnDisplay = doubleColumnDisplay,
                onClick = onClick,
                onEdit = onEdit,
                onShare = onShare,
                onRemove = onRemove,
                onMore = onMore,
                onTest = onTest,
                modifier = modifier.weight(1f),
                dragModifier = dragModifier,
                isProtected = isProtected,
                countryIso = countryIso,
                isTesting = isTesting,
                showInlineActions = false
            )
            Spacer(Modifier.width(6.dp))
            TvServerActionsButton(onClick = onMore)
        }
        return
    }
    ServerCardRow(
        remarks = remarks,
        statistics = statistics,
        typeDescription = typeDescription,
        configTypeName = configTypeName,
        testDelayMillis = testDelayMillis,
        isSelected = isSelected,
        subscriptionRemarks = subscriptionRemarks,
        doubleColumnDisplay = doubleColumnDisplay,
        onClick = onClick,
        onEdit = onEdit,
        onShare = onShare,
        onRemove = onRemove,
        onMore = onMore,
        onTest = onTest,
        modifier = modifier,
        dragModifier = dragModifier,
        isProtected = isProtected,
        countryIso = countryIso,
        isTesting = isTesting,
        showInlineActions = true
    )
}

@Composable
private fun TvServerActionsButton(onClick: () -> Unit) {
    IconButton(
        onClick = onClick,
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .tvFocusRing(CircleShape, width = 2.5.dp, focusScale = 1.08f)
    ) {
        Icon(
            painterResource(R.drawable.ic_more_vert_24dp),
            contentDescription = stringResource(R.string.acc_more),
            modifier = Modifier.size(26.dp)
        )
    }
}

@Composable
private fun ServerCardRow(
    remarks: String,
    statistics: String,
    typeDescription: String,
    configTypeName: String,
    testDelayMillis: Long,
    isSelected: Boolean,
    subscriptionRemarks: String,
    doubleColumnDisplay: Boolean,
    onClick: () -> Unit,
    onEdit: () -> Unit,
    onShare: () -> Unit,
    onRemove: () -> Unit,
    onMore: () -> Unit,
    onTest: () -> Unit,
    modifier: Modifier = Modifier,
    dragModifier: Modifier = Modifier,
    isProtected: Boolean = false,
    countryIso: String? = null,
    isTesting: Boolean = false,
    showInlineActions: Boolean = true
) {
    val showDelayChips = remember {
        MmkvManager.decodeSettingsBool(AppConfig.PREF_SHOW_DELAY_CHIPS, true)
    }
    val testResult = if (testDelayMillis == 0L || !showDelayChips) {
        ""
    } else {
        pingDelayText(
            testDelayMillis,
            stringResource(R.string.server_test_delay_value, testDelayMillis).withLatinDigits()
        )
    }
    val selectedStateDescription = if (isSelected) {
        stringResource(R.string.acc_selected_server)
    } else {
        null
    }
    val palette = LocalGlassPalette.current
    val isTv = LocalTvMode.current
    val liquid = palette.isLiquid
    // Native glass content surface: a plain matte panel (fill + hairline ring
    // + soft navy shadow), never a second blur layer, with the same corners as
    // the classic card.
    val cardShape = RoundedCornerShape(CardCornerRadius)
    val chipShape = RoundedCornerShape(6.dp)
    val cardBrush = if (isSelected) {
        SolidColor(palette.selectedTop)
    } else {
        SolidColor(MaterialTheme.colorScheme.surfaceContainerLow)
    }
    // Selection glides instead of snapping: the pane clears into the lens, the
    // accent wash blooms and the card lifts on one spring, and reverses just as
    // smoothly when another card is picked.
    val selection by animateFloatAsState(
        targetValue = if (isSelected) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.74f, stiffness = 420f),
        label = "cardSelection",
    )
    val interactionSource = remember { MutableInteractionSource() }
    val pingColor = smartPingColor(testDelayMillis, palette)
    // `isTesting` is this card's pending state in either test lane; it pulses
    // for the whole probe even when the card still shows an older delay.
    val pinging = isTesting
    // An aether card names its tunnel and its exit, not just the protocol, so
    // its chip takes the warm accent that marks the tunnels apart.
    val typeTint = if (configTypeName == EConfigType.AETHER.name) palette.amber else palette.accent

    Row(
        modifier = modifier
            .fillMaxWidth()
            // The ring is chained before the clip on purpose: inside the clipped
            // layer its outer half sits on the clip boundary, and the corner arc
            // is the only place that boundary is curved, so the ring reads as
            // thinner around the four corners than along the edges.
            .then(
                if (isSelected && !liquid) {
                    Modifier.glassSelectionRing(palette)
                } else {
                    Modifier
                }
            )
            .semantics {
                if (selectedStateDescription != null) {
                    stateDescription = selectedStateDescription
                }
            }
            .then(
                if (liquid) {
                    Modifier
                        .pressScale(interactionSource, 0.975f)
                        .matteSurface(
                            palette = palette,
                            shape = cardShape,
                            selected = isSelected,
                            elevation = 6.dp + 6.dp * selection,
                        )
                } else {
                    Modifier.clip(cardShape).background(cardBrush)
                }
            )
            .tvFocusRing(cardShape, width = 2.5.dp, focusScale = 1.01f)
            .clickable(interactionSource = interactionSource, onClick = onClick)
            .then(dragModifier)
            // Both columns of the narrow card are stretched to the taller one, so the
            // chip row and the gauge share a bottom line.
            .then(if (doubleColumnDisplay) Modifier.height(IntrinsicSize.Max) else Modifier)
            .padding(
                start = if (palette.isLiquid) 14.dp else 10.dp,
                end = if (palette.isLiquid) 8.dp else 6.dp,
                top = if (palette.isLiquid) 12.dp else 10.dp,
                bottom = if (palette.isLiquid) 12.dp else 10.dp,
            ),
        // The two-column card stacks ⋮ / flag / gauge down its right edge, so its
        // columns must start at the same top line; the wide card centers instead.
        verticalAlignment = if (doubleColumnDisplay) Alignment.Top else Alignment.CenterVertically
    ) {

        // Title, address, chips
        Column(
            Modifier
                .weight(1f)
                .then(if (doubleColumnDisplay) Modifier.fillMaxHeight() else Modifier)
        ) {
            Text(
                remarks,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontWeight = if (liquid) FontWeight.Bold else FontWeight.SemiBold,
                    lineBreak = LineBreak.Paragraph
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(2.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (subscriptionRemarks.isNotBlank()) {
                    Text(
                        "[$subscriptionRemarks] ",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1
                    )
                }
                Text(
                    statistics,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.height(5.dp))
            if (!doubleColumnDisplay) {
                ProtocolChipRow(
                    typeDescription = typeDescription,
                    testResult = testResult,
                    countryIso = countryIso,
                    typeTint = typeTint,
                    pingColor = pingColor,
                    chipShape = chipShape,
                    liquid = liquid,
                    showFlag = true,
                )
            } else {
                // Narrow card: one chip row at the bottom, protocol then delay, so the
                // flag and the gauge can own the right edge above it. The slack sits in
                // the middle, keeping the chip row on the gauge's line.
                Spacer(modifier = Modifier.weight(1f))
                ProtocolChipRow(
                    typeDescription = typeDescription,
                    testResult = testResult,
                    countryIso = countryIso,
                    typeTint = typeTint,
                    pingColor = pingColor,
                    chipShape = chipShape,
                    liquid = liquid,
                    showFlag = false,
                )
            }
        }

        Spacer(Modifier.size(4.dp))

        if (showInlineActions) {
            // Actions
            Column(
                horizontalAlignment = Alignment.End,
                modifier = if (doubleColumnDisplay) Modifier.fillMaxHeight() else Modifier
            ) {
                Row {
                    if (doubleColumnDisplay) {
                        // Nudge the ⋮ a little above the title line so it clears the
                        // top edge of the narrow card; the gauge already rides lower
                        // onto the chip baseline, and this keeps the two balanced.
                        Box(modifier = Modifier.offset(y = (-4).dp)) {
                            CircularActionIcon(R.drawable.ic_more_vert_24dp, stringResource(R.string.acc_more), onMore)
                        }
                    } else {
                        val quiet = MaterialTheme.colorScheme.onSurfaceVariant
                        if (!isProtected) {
                            CircularActionIcon(R.drawable.ic_share_24dp, stringResource(R.string.title_configuration_share), onShare, tint = quiet)
                            CircularActionIcon(
                                R.drawable.ic_edit_24dp,
                                stringResource(R.string.acc_edit),
                                onEdit,
                                tint = if (liquid) palette.accent else quiet
                            )
                        }
                        CircularActionIcon(
                            R.drawable.ic_delete_24dp,
                            stringResource(R.string.acc_delete),
                            onRemove,
                            tint = if (liquid) palette.danger else quiet
                        )
                    }
                }
                if (doubleColumnDisplay) {
                    // The right edge is one column: ⋮ on the title line, gauge on the
                    // chip line, and the flag dropped into the lower-middle. The 2:1
                    // split matches the reference, where the gap above the flag is
                    // larger than the one below it, so all three share the edge with
                    // even breathing room instead of the flag crowding the gauge.
                    Spacer(Modifier.weight(2f))
                    // The flag slot is always 13.dp tall so a card's height never changes
                    // when its country resolves; that reflow is what made the two-column
                    // rows jump during a ping and the connected card read taller than its
                    // neighbours. 7.dp end padding + 17.dp width keeps the flag's centre on
                    // the ⋮/gauge vertical line, so the three read as one column.
                    Box(modifier = Modifier.height(13.dp)) {
                        if (countryIso != null) {
                            FlagIcon(iso = countryIso, modifier = Modifier.padding(end = 7.dp), width = 17.dp, height = 13.dp)
                        }
                    }
                    Spacer(Modifier.weight(1f))
                }
                // Single-server test button: it pulses only while this card's own round
                // runs, so a press clearly did something. The narrow card keeps the same
                // 32.dp box as the ⋮ so the two glyphs share one vertical line, but draws
                // a bigger gauge glyph nudged down onto the chip baseline.
                val gaugeGlyph = if (doubleColumnDisplay) 24.dp else 18.dp
                val gaugeShift = if (doubleColumnDisplay) 4.dp else 0.dp
                val actionSize = if (isTv) 48.dp else 32.dp
                IconButton(
                    onClick = onTest,
                    modifier = Modifier
                        .size(actionSize)
                        .offset(y = gaugeShift)
                        .clip(CircleShape)
                        .tvFocusRing(CircleShape, width = 2.5.dp, focusScale = 1.08f)
                ) {
                    if (pinging) {
                        PingingDots(
                            color = palette.amber,
                            contentDescription = stringResource(R.string.connection_test_testing)
                        )
                    } else {
                        Icon(
                            painterResource(R.drawable.ic_speedtest_24dp),
                            contentDescription = stringResource(R.string.title_test_single),
                            modifier = Modifier.size(if (isTv) gaugeGlyph + 4.dp else gaugeGlyph),
                            // The same warm accent the subscription bar's speed-test icon
                            // carries, so the two are recognised as one action.
                            tint = palette.amber
                        )
                    }
                }
            }
        }
    }
}

/**
 * Protocol label chip that keeps the chip row on one line. When the label does
 * not fit beside the delay chip the font, chip padding and chip size shrink
 * together; when even the smallest single-line scale would not fit, the label
 * is ellipsized instead of wrapping onto a second line, so a compact card never
 * grows taller or breaks its bottom line.
 *
 * The row measures its own laid-out width instead of using BoxWithConstraints:
 * the two-column card asks its children for intrinsic heights so the chip row
 * and the gauge can share a bottom line, and SubcomposeLayout-backed
 * constraints cannot answer that query.
 */
@Composable
private fun ProtocolChipRow(
    typeDescription: String,
    testResult: String,
    countryIso: String?,
    typeTint: Color,
    pingColor: Color,
    chipShape: Shape,
    liquid: Boolean,
    showFlag: Boolean,
    modifier: Modifier = Modifier,
) {
    val labelStyle = MaterialTheme.typography.labelSmall
    val palette = LocalGlassPalette.current
    val baseFontSize = labelStyle.fontSize.value
    val hPad = if (liquid) 8.dp else 7.dp
    val vPad = if (liquid) 2.5.dp else 2.dp
    val gap = 5.dp
    val chipAlpha = if (liquid) (if (palette.isDark) 0.16f else 0.10f) else 0.13f
    val protoInk = if (liquid && typeTint == palette.accent) palette.chipText else typeTint
    val pingInk = if (liquid) {
        when {
            pingColor == palette.pingGood -> if (palette.isDark) Color(0xFF7FE9B6) else Color(0xFF0D8A45)
            else -> pingColor
        }
    } else pingColor
    val measurer = rememberTextMeasurer()
    var rowWidthPx by remember { mutableStateOf(0) }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .onSizeChanged { size ->
                if (size.width > 0 && size.width != rowWidthPx) rowWidthPx = size.width
            }
    ) {
        val density = LocalDensity.current
        val hPadPx = with(density) { hPad.toPx() }
        val gapPx = with(density) { gap.toPx() }
        val hasFlag = showFlag && !countryIso.isNullOrBlank()
        val flagWidthPx = if (hasFlag) {
            with(density) { (20.dp + 4.dp).toPx() } + gapPx
        } else {
            0f
        }
        val delayChipWidthPx = if (testResult.isNotBlank()) {
            measurer.measure(
                text = testResult,
                style = labelStyle,
                maxLines = 1,
                softWrap = false,
            ).size.width.toFloat() + hPadPx * 2f + gapPx
        } else {
            0f
        }
        // Leave a hair of slack so rounding on the last glyph never clips it.
        val availableProtocolWidthPx =
            (rowWidthPx - delayChipWidthPx - flagWidthPx - with(density) { 1.dp.toPx() })
                .coerceAtLeast(1f)
        val naturalTextWidthPx = measurer.measure(
            text = typeDescription,
            style = labelStyle,
            maxLines = 1,
            softWrap = false,
        ).size.width.toFloat()
        val naturalChipWidthPx = naturalTextWidthPx + hPadPx * 2f
        val singleLineScale = if (rowWidthPx > 0 && naturalChipWidthPx > 0f) {
            availableProtocolWidthPx / naturalChipWidthPx
        } else {
            1f
        }
        val minSingleLineScale = 0.78f
        val scale = singleLineScale.coerceIn(minSingleLineScale, 1f)
        val scaledStyle = labelStyle.copy(
            fontSize = (baseFontSize * scale).sp,
            lineHeight = (labelStyle.lineHeight.value * scale).sp,
        )
        // Padding follows the same scale as the label so the chip keeps its proportions
        // whether it renders at full size or shrunk to fit beside the delay chip.
        val scaledHPad = hPad * (0.7f + 0.3f * scale)
        val scaledVPad = vPad * (0.75f + 0.25f * scale)

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(gap),
        ) {
            // Weighted with fill = false: the chip takes only what it needs when
            // it fits, and is capped at the remaining row width when it does not,
            // where the single-line ellipsis takes over instead of wrapping.
            Text(
                text = typeDescription,
                style = scaledStyle,
                color = protoInk,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .clip(chipShape)
                    .background(typeTint.copy(alpha = chipAlpha))
                    .padding(horizontal = scaledHPad, vertical = scaledVPad)
            )
            if (testResult.isNotBlank()) {
                Text(
                    text = testResult,
                    style = labelStyle,
                    color = pingInk,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Clip,
                    modifier = Modifier
                        .clip(chipShape)
                        .background(pingColor.copy(alpha = if (liquid) (if (palette.isDark) 0.13f else 0.10f) else chipAlpha))
                        .padding(horizontal = hPad, vertical = vPad)
                )
            }
            if (hasFlag) {
                FlagIcon(
                    iso = countryIso,
                    modifier = Modifier.padding(start = 4.dp)
                )
            }
        }
    }
}

/** Three dots pulsing in turn: the "measuring this config's delay" sign. */
@Composable
private fun PingingDots(color: Color, contentDescription: String) {
    val transition = rememberInfiniteTransition(label = "pinging")
    val dots = List(3) { index ->
        transition.animateFloat(
            initialValue = 0.2f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 380, delayMillis = index * 190, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "pingDot$index",
        )
    }
    Row(
        horizontalArrangement = Arrangement.spacedBy(2.5.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.semantics { this.contentDescription = contentDescription },
    ) {
        dots.forEach { alpha ->
            Box(
                Modifier
                    .size(4.5.dp)
                    .graphicsLayer { this.alpha = alpha.value }
                    .clip(CircleShape)
                    .background(color)
            )
        }
    }
}

@Composable
private fun CircularActionIcon(
    drawableRes: Int,
    contentDesc: String,
    onClick: () -> Unit,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    val isTv = LocalTvMode.current
    IconButton(
        onClick = onClick,
        modifier = Modifier
            .size(if (isTv) 48.dp else 32.dp)
            .clip(CircleShape)
            .tvFocusRing(CircleShape, width = 2.5.dp, focusScale = 1.08f)
    ) {
        Icon(
            painterResource(drawableRes),
            contentDescription = contentDesc,
            modifier = Modifier.size(if (isTv) 24.dp else 18.dp),
            tint = tint
        )
    }
}

@Composable
internal fun getProtocolDescription(profile: ProfileItem): String =
    protocolDescription(profile, stringResource(R.string.aether_carrier_short_only))

/** [getProtocolDescription] without the string lookup, so the labels can be checked without a composition. */
internal fun protocolDescription(profile: ProfileItem, onlyLabel: String): String {
    if (profile.configType == EConfigType.AETHER) {
        // An aether card names the whole path the traffic takes — the carrier around
        // the tunnel, the tunnel itself, the carrier inside it — since "AETHER" alone
        // names none of that, and the exit profile when one is set.
        val protocol = profile.aetherProtocol?.takeIf { it.isNotBlank() }
            ?.let { AetherProtocol.fromString(it).name }
        val tunnel = listOfNotNull(profile.configType.name, protocol).joinToString(" / ")
        val psiphon = AetherPsiphon.fromString(profile.aetherPsiphon)
        val tor = AetherTor.fromString(profile.aetherTor)
        val path = when {
            psiphon == AetherPsiphon.ONLY -> listOf("PSIPHON", onlyLabel)
            tor == AetherTor.ONLY -> listOf("TOR", onlyLabel)
            else -> buildList {
                if (tor == AetherTor.REVERSE) add("TOR")
                if (psiphon == AetherPsiphon.REVERSE) add("PSIPHON")
                add(tunnel)
                if (psiphon == AetherPsiphon.CHAIN) add("PSIPHON")
                if (tor == AetherTor.CHAIN) add("TOR")
            }
        }
        val head = path.joinToString(" > ")
        val exit = profile.aetherExitNode?.trim().orEmpty()
        return if (exit.isEmpty()) head else "$head → $exit"
    }
    if (profile.configType.isComplexType()) return profile.configType.name
    val parts = mutableListOf(profile.configType.name)
    profile.network?.let { net ->
        if (net.isNotBlank() && !net.equals("tcp", ignoreCase = true)) parts.add(net)
    }
    profile.security?.let { sec ->
        if (sec.isNotBlank()) {
            if (profile.insecure == true && sec.equals("tls", ignoreCase = true)) {
                parts.add("$sec insecure")
            } else {
                parts.add(sec)
            }
        }
    }
    return parts.joinToString(" / ")
}

internal suspend fun PagerState.navigateToPageOptimized(targetPage: Int) {
    if (pageCount <= 0) return
    val target = targetPage.coerceIn(0, pageCount - 1)
    if (target == settledPage) return

    // The rail pill carries the motion; the pager swaps instantly so content
    // never scrolls through intermediate pages.
    scrollToPage(target)
}
