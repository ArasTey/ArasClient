package com.aras.client.ui.main

import android.app.Application
import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.aras.client.AppConfig
import com.aras.client.R
import com.aras.client.core.CoreNativeManager
import com.aras.client.dto.ConnectionTestResult
import com.aras.client.dto.GroupMapItem
import com.aras.client.dto.LocateTarget
import com.aras.client.dto.TestServiceMessage
import com.aras.client.handler.ArasExportImportManager
import com.aras.client.handler.FreeSubManager
import com.aras.client.handler.MmkvManager
import com.aras.client.handler.SubscriptionUpdater
import com.aras.client.handler.SubscriptionWorkflowLock
import com.aras.client.dto.entities.ProfileItem
import com.aras.client.dto.entities.ServersCache
import com.aras.client.dto.entities.SubscriptionCache
import com.aras.client.extension.isComplexType
import com.aras.client.extension.matchesPattern
import com.aras.client.extension.moveItem
import com.aras.client.extension.withLatinDigits
import com.aras.client.fmt.CustomFmt
import com.aras.client.handler.FreeTrashManager
import com.aras.client.ui.base.BaseViewModel
import com.aras.client.util.LogUtil
import com.aras.client.util.Utils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import com.aras.client.extension.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import com.aras.client.dto.CheckUpdateResult
import com.aras.client.dto.QuickConnectFailure
import com.aras.client.dto.QuickConnectResult
import com.aras.client.dto.SubscriptionUpdateResult
import com.aras.client.handler.UpdateCheckerManager
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.regex.PatternSyntaxException

class MainViewModel(
    application: Application,
    private val dataSource: MainDataSource
) : BaseViewModel(application) {

    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    private val defaultDispatcher: CoroutineDispatcher = Dispatchers.Default
    private val preloadDispatcher: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1)

    // ---------- UI state ----------
    private val updateAnnouncement = MutableStateFlow<CheckUpdateResult?>(null)
    val updateAnnouncementFlow: StateFlow<CheckUpdateResult?> = updateAnnouncement.asStateFlow()

    private val _uiState = MutableStateFlow(
        MainUiState(
            selectedGroupId = dataSource.getSelectedSubscriptionId(),
            selectedGuid = dataSource.getSelectServer(),
            confirmRemove = dataSource.getConfirmRemove(),
            doubleColumnDisplay = dataSource.getDoubleColumnDisplay(),
            showSmartConnect = dataSource.getShowSmartConnect()
        )
    )
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    // Main-thread-only presentation lifetime. Service/test data continues updating while hidden.
    private var statusMessageJob: Job? = null
    private var mainScreenActive = false
    private var acceptCurrentPingMessages = false

    fun setMainScreenActive(active: Boolean) {
        mainScreenActive = active
        if (!active) {
            clearStatusMessage()
            _uiState.update {
                if (it.status == MainStatus.Testing && !it.isTesting) {
                    it.copy(status = if (it.isRunning) MainStatus.Connected else MainStatus.Disconnected)
                } else it
            }
        }
    }

    private fun clearStatusMessage() {
        statusMessageJob?.cancel()
        statusMessageJob = null
        acceptCurrentPingMessages = false
        _uiState.update { it.copy(statusMessageVisible = false) }
    }

    private fun showStatusMessage() {
        statusMessageJob?.cancel()
        if (!mainScreenActive) return
        _uiState.update { it.copy(statusMessageVisible = true) }
        statusMessageJob = viewModelScope.launch {
            delay(5_000)
            clearStatusMessage()
        }
    }

    internal fun connectedServerTitle(): String =
        uiState.value.selectedGuid?.let { dataSource.decodeServerConfig(it)?.remarks }
            ?.takeIf { it.isNotBlank() } ?: dataSource.getString(R.string.app_name)

    // ---------- Connecting state ----------
    private var connectTimeoutJob: Job? = null

    /** When the current start was requested, for the daemon-stall watchdog. */
    private var connectRequestedAt = 0L

    /**
     * A stop was asked for while the start was still in flight but the daemon had not
     * created its service yet, so the broadcast went nowhere. If the session comes up
     * anyway, it is taken down at that point instead of connecting against the user.
     */
    private var cancelRequested = false

    /** The UI asked for a start; stay "connecting" until the daemon reports how it went. */
    fun onConnectRequested() {
        connectTimeoutJob?.cancel()
        cancelRequested = false
        connectRequestedAt = SystemClock.elapsedRealtime()
        _uiState.update { it.copy(isConnecting = true) }
        // Safety net only: success, failure and an explicit stop all clear the flag long
        // before this fires. It covers a broadcast that never arrives at all.
        connectTimeoutJob = viewModelScope.launch {
            delay(CONNECT_INDICATOR_TIMEOUT_MS)
            _uiState.update { it.copy(isConnecting = false) }
        }
    }

    /** The user cancelled the start before the daemon finished bringing it up. */
    fun onConnectCancelled() {
        connectTimeoutJob?.cancel()
        cancelRequested = true
        _uiState.update { it.copy(isConnecting = false) }
    }

    /**
     * True when the session that just came up was cancelled before it got there. The
     * stop is re-sent now that a service exists to hear it, and the UI never enters the
     * connected state.
     */
    private fun retryCancelledStart(): Boolean {
        if (!cancelRequested) return false
        cancelRequested = false
        dataSource.sendMsg2Service(AppConfig.MSG_STATE_STOP, "")
        return true
    }

    // ---------- Keyword filtering ----------
    @Volatile
    private var keywordFilter: String = ""
    private var filterJob: Job? = null

    // ---------- Groups & cache ----------
    private val cacheMutex = Mutex()
    private val groupDataCache = mutableMapOf<String, List<ServersCache>>()
    private val groupPageFlows = ConcurrentHashMap<String, MutableStateFlow<List<ServersCache>>>()
    private val groupLoadMutexes = ConcurrentHashMap<String, Mutex>()
    private val serverOrderPersistenceJobs = mutableMapOf<String, Job>()

    private var setupGroupJob: Job? = null
    private var preloadJob: Job? = null
    private var selectedGroupLoadJob: Job? = null
    private var reloadJob: Job? = null

    // Round state and job ownership are confined to the main dispatcher.
    private val testRounds = SmartConnectRoundTracker()
    private var cancelledTestFinishPending = false
    private var testPreparationJob: Job? = null
    private var testFinishJob: Job? = null

    // Single-card pings run beside any round: each is its own worker in the test
    // service, so tapping ten cards starts ten probes instead of queueing them.
    private val soloTestGuids = mutableSetOf<String>()
    private val soloTestGroupIds = mutableSetOf<String>()

    private val initialPageReady = CompletableDeferred<Unit>()
    private var initializeStarted = false

    // ---------- Service events ----------
    init {
        collectServiceEvents()
        setupGroupTab()
        startDaemonWatchdog()
    }

    private fun collectServiceEvents() {
        viewModelScope.launch {
            dataSource.mainServiceEvent.collect { event ->
                handleServiceEvent(event)
            }
        }
    }

    /**
     * The daemon runs in its own process. If it dies while the UI is connecting (or
     * connected), no success/failure broadcast can ever arrive, so the optimistic
     * "connecting" state would spin until the long backstop timeout. This watchdog
     * probes the daemon and ends the state as soon as it stops answering.
     */
    private fun startDaemonWatchdog() {
        viewModelScope.launch {
            var consecutiveMisses = 0
            while (isActive) {
                delay(DAEMON_WATCHDOG_INTERVAL_MS)
                val state = _uiState.value
                if (!state.isConnecting && !state.isRunning) {
                    consecutiveMisses = 0
                    continue
                }

                if (!dataSource.isDaemonReachable()) {
                    // One miss can be a busy main thread on a slow device; two in a row
                    // mean the daemon process is gone and no broadcast can arrive.
                    consecutiveMisses++
                    if (consecutiveMisses < DAEMON_MISS_THRESHOLD) continue
                    val current = _uiState.value
                    if (!current.isConnecting && !current.isRunning) continue
                    LogUtil.w(AppConfig.TAG, "Daemon is unreachable; clearing the connection state")
                    if (current.isConnecting) {
                        dataSource.sendMsg2Service(AppConfig.MSG_STATE_STOP, "")
                    }
                    toastError(R.string.toast_service_unreachable)
                    updateRunningState(false)
                    consecutiveMisses = 0
                    continue
                }
                consecutiveMisses = 0

                // Alive but still reporting nothing: stop waiting, and ask it to end
                // the half-open session rather than leaving the VPN interface up.
                if (state.isConnecting &&
                    SystemClock.elapsedRealtime() - connectRequestedAt > CONNECT_STALL_TIMEOUT_MS
                ) {
                    LogUtil.w(AppConfig.TAG, "Daemon never reported the start result; giving up")
                    dataSource.sendMsg2Service(AppConfig.MSG_STATE_STOP, "")
                    toastError(R.string.toast_service_unreachable)
                    updateRunningState(false)
                }
            }
        }
    }

    private fun handleServiceEvent(event: MainServiceEvent) {
        when (event) {
            MainServiceEvent.StateRunning -> {
                if (!retryCancelledStart()) updateRunningState(true, clearTestingText = false)
            }
            MainServiceEvent.StateNotRunning -> updateRunningState(false, clearTestingText = false)
            MainServiceEvent.StateStartSuccess -> {
                if (retryCancelledStart()) return
                toastSuccess(R.string.toast_services_success)
                updateRunningState(true)
            }

            is MainServiceEvent.StateStartFailure -> {
                cancelRequested = false
                // The core rejects an invalid config with a specific reason; showing it
                // beats a generic "failed to start". Kept short for a toast — the full
                // text and the generated config are written to the log on failure.
                val detail = event.message?.trim()?.takeIf { it.isNotEmpty() }
                if (detail != null) {
                    toastError(getString(R.string.toast_services_failure) + ": " + detail.take(160))
                } else {
                    toastError(R.string.toast_services_failure)
                }
                updateRunningState(false)
            }

            MainServiceEvent.StateStopSuccess -> {
                cancelRequested = false
                // A stop during a ping round must also end the round, or its finish
                // would re-post a "Testing" result over a stopped session.
                if (uiState.value.isTesting) cancelAllPing()
                updateRunningState(false)
            }
            is MainServiceEvent.MeasureDelayResult -> {
                // The daemon may send a second, delayed GeoIP enrichment. Neither it nor
                // a result from a previous screen visit may resurrect a dismissed message.
                if (mainScreenActive && acceptCurrentPingMessages && uiState.value.isRunning) {
                    val firstResult = uiState.value.status !is MainStatus.ConnectionTest
                    _uiState.update {
                        it.copy(
                            status = MainStatus.ConnectionTest(event.result),
                            // The delayed GeoIP enrichment may carry only the country;
                            // never let a hollow update erase the address already shown.
                            egressCountry = event.result.country?.takeIf { value -> value.isNotBlank() }
                                ?: it.egressCountry,
                            egressIp = event.result.ipAddress?.takeIf { value -> value.isNotBlank() }
                                ?: it.egressIp,
                        )
                    }
                    if (firstResult) showStatusMessage()
                    if (firstResult || !event.result.country.isNullOrBlank()) {
                        val groupId = _uiState.value.selectedGroupId
                        viewModelScope.launch {
                            val loaded = withContext(ioDispatcher) {
                                loadGroup(groupId, forceRefresh = true)
                            }
                            updateGroupUi(groupId, loaded)
                        }
                    }
                }
            }

            is MainServiceEvent.MeasureConfigSuccess -> {
                if (event.guid.isBlank()) return
                val round = testRounds.current
                val inRound = round != null && round.dispatched && !round.finishing &&
                    event.guid in round.candidates
                val inSolo = event.guid in soloTestGuids
                if (!inRound && !inSolo) return
                // Incremental update: patch the single tested server into the live
                // list instead of rebuilding the whole group cache. A full
                // loadGroup(forceRefresh) per result re-decoded every profile once
                // per ping — with a hundred configs that recomposed the list a
                // hundred times mid-batch and showed up as dropped frames.
                val aff = dataSource.decodeAffiliationInfo(event.guid)
                // A result belongs to the profile's own tab and the All tab alike;
                // patch every live list holding it so a finished probe shows up
                // the moment it ends, not when the whole round is over.
                groupPageFlows.values.forEach { flow ->
                    flow.update { current ->
                        current.map { cache ->
                            if (cache.guid == event.guid) cache.copy(
                                testDelayMillis = aff?.testDelayMillis ?: cache.testDelayMillis,
                                testCountryCode = aff?.countryCode ?: cache.testCountryCode,
                            ) else cache
                        }
                    }
                }
                if (inSolo) soloTestGuids.remove(event.guid)
                // This card's probe is done: stop its own spinner even when the
                // measured delay is 0 ms or the round still has other probes.
                _uiState.update { it.copy(testingGuids = it.testingGuids - event.guid) }
            }

            is MainServiceEvent.MeasureConfigNotify -> {
                val round = testRounds.current
                if (round != null && round.dispatched && !round.finishing) {
                    _uiState.update { it.copy(status = MainStatus.TestProgress(event.progress)) }
                }
            }

            is MainServiceEvent.MeasureConfigFinish -> {
                val cancelled = cancelledTestFinishPending
                cancelledTestFinishPending = false
                onTestsFinished(cancelled = cancelled)
            }

            MainServiceEvent.QuickConnectStarted -> cancelAllPing()
            is MainServiceEvent.QuickConnectFinished -> handleQuickConnectFinished(event.result)
        }
    }

    private fun handleQuickConnectFinished(result: QuickConnectResult) {
        if (!result.success && result.reason !in setOf(
                QuickConnectFailure.STOP_FAILED,
                QuickConnectFailure.NO_SUBSCRIPTION,
                QuickConnectFailure.ALREADY_RUNNING,
            )
        ) {
            updateRunningState(false)
        }
        viewModelScope.launch {
            setupGroupTab(
                forceRefresh = true,
                preferredSelectedGroupId = result.subscriptionId.takeIf { it.isNotBlank() },
            ).join()
            refreshSelectedGuid()
            refreshGeoIPIfDue(force = true)
            if (result.success) {
                toastSuccess(R.string.quick_connect_success)
            } else if (result.reason == QuickConnectFailure.NO_SERVERS ||
                result.reason == QuickConnectFailure.NO_SUBSCRIPTION
            ) {
                toastError(R.string.quick_connect_no_server)
            } else if (result.reason == QuickConnectFailure.VPN_PERMISSION_REQUIRED) {
                toastError(R.string.quick_connect_vpn_permission)
            } else {
                toastError(R.string.quick_connect_failure)
            }
        }
    }

    internal fun formatStatus(status: MainStatus): String = when (status) {
        MainStatus.Disconnected -> dataSource.getString(R.string.connection_not_connected)
        MainStatus.Connected -> dataSource.getString(R.string.connection_connected)
        MainStatus.Testing -> dataSource.getString(R.string.connection_test_testing)
        is MainStatus.TestProgress -> dataSource.getString(
            R.string.connection_running_task_left,
            status.progress
        )

        is MainStatus.ConnectionTest -> formatConnectionTestResult(status.result)
    }

    private fun formatConnectionTestResult(result: ConnectionTestResult): String =
        if (result.delayMillis >= 0) {
            val delay = dataSource.getString(R.string.server_test_delay_value, result.delayMillis)
            dataSource.getString(R.string.connection_test_available, delay)
        } else {
            com.aras.client.ui.compose.PING_TIMEOUT_TEXT
        }.withLatinDigits()

    // ---------- Public state accessors ----------
    fun serversForGroup(groupId: String): StateFlow<List<ServersCache>> =
        groupPageFlows.computeIfAbsent(groupId) { MutableStateFlow(emptyList()) }
            .asStateFlow()

    private fun mutableServersForGroup(groupId: String): MutableStateFlow<List<ServersCache>> =
        groupPageFlows.computeIfAbsent(groupId) { MutableStateFlow(emptyList()) }

    private fun currentServers(): List<ServersCache> =
        mutableServersForGroup(uiState.value.selectedGroupId).value

    // ---------- Action handler ----------
    fun onAction(action: MainAction) {
        when (action) {
            MainAction.Initialize -> initialize()
            MainAction.RefreshGroups -> setupGroupTab(forceRefresh = true)
            MainAction.TestAllServers -> testAllRealPing(true)
            MainAction.PingSelectedSubscription -> pingSelectedSubscription()
            MainAction.CancelTesting -> cancelAllPing()
            MainAction.RemoveAllServers -> removeAllServerAsync()
            MainAction.RemoveDuplicateServers -> removeDuplicateServerAsync()
            MainAction.RemoveInvalidServers -> removeInvalidServerAsync()
            MainAction.SortByTestResults -> sortByTestResultsAsync()
            is MainAction.SortSubscriptionByTestResults -> sortByTestResultsAsync(action.groupId)
            MainAction.SmartConnect -> startSmartConnect()
            is MainAction.SingleTestServer -> testSingleServer(action.guid)
            is MainAction.ShareTxtFile -> Unit // handled by the Activity
            is MainAction.ShareArascFile -> Unit // handled by the Activity
            is MainAction.ExportGroupTxt -> Unit // handled by the Activity
            MainAction.ExportAll -> exportAllAsync()
            is MainAction.SelectGroup -> subscriptionIdChanged(action.groupId)
            is MainAction.SelectServer -> updateSelectedGuid(action.guid)
            is MainAction.RemoveServer -> removeServerAndRefresh(action.guid)
            is MainAction.Search -> filterConfig(action.query)
            is MainAction.ImportBatchConfig -> importBatchConfig(action.configText)
            MainAction.LocateHandled -> consumeLocateTarget()
            is MainAction.ShareQRCode -> {
                val bitmap = dataSource.share2QRCode(action.guid)
                _uiState.update { it.copy(shareQRCodeBitmap = bitmap) }
            }

            MainAction.DismissQRCodeDialog -> {
                _uiState.update { it.copy(shareQRCodeBitmap = null) }
            }

            MainAction.ToggleService,
            MainAction.TestCurrentServer,
            MainAction.ImportQRcode,
            MainAction.ImportClipboard,
            MainAction.ImportConfigLocal,
            MainAction.ImportArascFile,
            MainAction.ImportManualMenu,
            is MainAction.ImportManually,
            MainAction.RestartService,
            MainAction.LocateSelectedServer,
            is MainAction.EditServer,
            is MainAction.ShareClipboard,
            is MainAction.ShareFullContent -> {
                // Handled by Activity via its onAction lambda
            }
        }
    }

    // ---------- Update announcement ----------
    private fun maybeAnnounceUpdate() {
        viewModelScope.launch(ioDispatcher) {
            try {
                val includePreRelease = MmkvManager.decodeSettingsBool(
                    AppConfig.PREF_CHECK_UPDATE_PRE_RELEASE,
                    false
                )
                val result = UpdateCheckerManager.checkForUpdate(includePreRelease)
                if (result.hasUpdate) {
                    updateAnnouncement.value = result
                }
            } catch (e: Exception) {
                LogUtil.i(AppConfig.TAG, "Update announcement check skipped: ${e.message}")
            }
        }
    }

    fun dismissUpdateAnnouncement() {
        updateAnnouncement.value = null
    }

    // ---------- Initialization ----------
    fun initialize() {
        if (initializeStarted) return
        initializeStarted = true
        maybeAnnounceUpdate()

        viewModelScope.launch(preloadDispatcher) {
            try {
                initialPageReady.await()
                delay(32)
                dataSource.initAssets()
                FreeSubManager.sync(getApplication())  // suspend, syncMutex-serialized
                // The Free group is created by the sync above — refresh tabs
                setupGroupTab(forceRefresh = true).join()
                dataSource.syncSubscriptions()
                FreeSubManager.protectAll()  // covers sub-fetch imports
                refreshGeoIPIfDue()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                LogUtil.e(AppConfig.TAG, "Main background initialization failed", error)
            }
            if (MmkvManager.decodeSettingsBool(AppConfig.PREF_AUTO_CONNECT_FASTEST, false)
                && !_uiState.value.isRunning
            ) {
                startSmartConnect()
            }
        }
    }

    fun refreshUiSettings() {
        _uiState.update {
            it.copy(
                confirmRemove = dataSource.getConfirmRemove(),
                doubleColumnDisplay = dataSource.getDoubleColumnDisplay(),
                showSmartConnect = dataSource.getShowSmartConnect()
            )
        }
    }

    // ---------- Group & server loading ----------
    private suspend fun buildServersCache(guids: List<String>): List<ServersCache> =
        guids.mapNotNull { guid ->
            currentCoroutineContext().ensureActive()
            val profile = dataSource.decodeServerConfig(guid) ?: return@mapNotNull null
            val affiliation = dataSource.decodeAffiliationInfo(guid)
            ServersCache(
                guid = guid,
                profile = profile.copy(),
                testDelayMillis = affiliation?.testDelayMillis ?: 0L,
                testCountryCode = affiliation?.countryCode,
            )
        }

    private suspend fun loadGroup(
        groupId: String,
        forceRefresh: Boolean = false
    ): List<ServersCache> {
        val loadMutex = groupLoadMutexes.computeIfAbsent(groupId) { Mutex() }
        return loadMutex.withLock {
            if (!forceRefresh) {
                val cached = cacheMutex.withLock { groupDataCache[groupId] }
                if (cached != null) return@withLock cached
            }
            val servers = buildServersCache(dataSource.getServerGuidList(groupId))
            currentCoroutineContext().ensureActive()
            // Global sort for the "All" tab: with auto-sort enabled, rank every
            // config across ALL subscriptions by measured delay (stable sort
            // keeps per-sub order for untested servers). Without this the All
            // tab stays grouped subscription-by-subscription.
            val ordered = if (groupId.isEmpty() &&
                MmkvManager.decodeSettingsBool(AppConfig.PREF_AUTO_SORT_AFTER_TEST, true)
            ) {
                servers.sortedBy { cache ->
                    val d = cache.testDelayMillis
                    if (d > 0L) d else Long.MAX_VALUE
                }
            } else {
                servers
            }
            cacheMutex.withLock { groupDataCache[groupId] = ordered }
            ordered
        }
    }

    private fun applyKeywordFilter(servers: List<ServersCache>): List<ServersCache> {
        val keyword = keywordFilter.trim()
        if (keyword.isEmpty()) return servers
        val regex = try {
            Regex(keyword, RegexOption.IGNORE_CASE)
        } catch (_: PatternSyntaxException) {
            return servers
        }
        return servers.filter { cache ->
            val profile = cache.profile
            profile.remarks.matchesPattern(regex, keyword) ||
                    profile.description.orEmpty().matchesPattern(regex, keyword) ||
                    profile.server.orEmpty().matchesPattern(regex, keyword) ||
                    profile.configType.name.matchesPattern(regex, keyword)
        }
    }

    private fun updateGroupUi(groupId: String, servers: List<ServersCache>) {
        mutableServersForGroup(groupId).value = applyKeywordFilter(servers)
    }

    fun getSubscriptions(): List<SubscriptionCache> = dataSource.getSubscriptions()

    private fun resolveSelectedGroup(
        groups: List<GroupMapItem>,
        preferredSelectedGroupId: String? = null,
    ): String {
        val current = preferredSelectedGroupId ?: uiState.value.selectedGroupId
        val resolved = when {
            groups.isEmpty() -> ""
            groups.any { it.id == current } -> current
            else -> groups.first().id
        }
        if (resolved != current) {
            dataSource.setSelectedSubscriptionId(resolved)
        }
        return resolved
    }

    private fun radialPreloadOrder(groups: List<GroupMapItem>, selectedIndex: Int): List<String> {
        if (groups.isEmpty()) return emptyList()
        val result = ArrayList<String>((groups.size - 1).coerceAtLeast(0))
        for (distance in 1 until groups.size) {
            val right = selectedIndex + distance
            val left = selectedIndex - distance
            if (right in groups.indices) result += groups[right].id
            if (left in groups.indices) result += groups[left].id
        }
        return result
    }

    fun setupGroupTab(
        forceRefresh: Boolean = false,
        preferredSelectedGroupId: String? = null,
    ): Job {
        setupGroupJob?.cancel()
        preloadJob?.cancel()
        selectedGroupLoadJob?.cancel()

        return viewModelScope.launch(ioDispatcher) {
            try {
                if (forceRefresh) {
                    cacheMutex.withLock { groupDataCache.clear() }
                }
                val groups = dataSource.getSubscriptions().map {
                    GroupMapItem(id = it.guid, remarks = it.subscription.remarks)
                }
                val selectedGroup = resolveSelectedGroup(groups, preferredSelectedGroupId)
                val validIds = groups.mapTo(HashSet()) { it.id }
                groupPageFlows.keys.removeAll { it !in validIds }
                groupLoadMutexes.keys.removeAll { it !in validIds }

                _uiState.update {
                    it.copy(
                        groups = groups,
                        selectedGroupId = selectedGroup,
                        selectedGuid = dataSource.getSelectServer()
                    )
                }
                groups.forEach { mutableServersForGroup(it.id) }

                if (groups.isEmpty()) {
                    cacheMutex.withLock { groupDataCache.clear() }
                    return@launch
                }

                val selectedServers = loadGroup(selectedGroup, forceRefresh)
                updateGroupUi(selectedGroup, selectedServers)

                if (!initialPageReady.isCompleted) {
                    initialPageReady.complete(Unit)
                }

                val selectedIndex =
                    groups.indexOfFirst { it.id == selectedGroup }.coerceAtLeast(0)
                val preloadOrder = radialPreloadOrder(groups, selectedIndex)
                preloadJob = viewModelScope.launch(preloadDispatcher) {
                    preloadOrder.forEach { groupId ->
                        ensureActive()
                        delay(32)
                        val servers = loadGroup(groupId, forceRefresh)
                        updateGroupUi(groupId, servers)
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                LogUtil.e(AppConfig.TAG, "Failed to set up group tabs", error)
            } finally {
                if (!initialPageReady.isCompleted) {
                    initialPageReady.complete(Unit)
                }
            }
        }.also { setupGroupJob = it }
    }

    // ---------- Business actions (coroutine-based) ----------
    private fun importBatchConfig(configText: String) {
        launchLoading {
            withContext(ioDispatcher) {
                try {
                    val selectedGroupId = uiState.value.selectedGroupId
                    val targetGroupId = if (FreeSubManager.isFreeSubId(selectedGroupId)) {
                        AppConfig.DEFAULT_SUBSCRIPTION_ID
                    } else {
                        selectedGroupId
                    }
                    val imported = dataSource.importBatchConfig(configText, targetGroupId, true)
                    val firstNewSubscriptionId = imported.newSubscriptionIds.firstOrNull()
                    if (firstNewSubscriptionId != null) {
                        setupGroupTab(
                            forceRefresh = true,
                            preferredSelectedGroupId = firstNewSubscriptionId,
                        ).join()
                    } else {
                        setupGroupTab(forceRefresh = true)
                    }

                    if (imported.configCount > 0) {
                        toast(dataSource.getString(R.string.title_import_config_count, imported.configCount))
                        warnIfCoreTooOld(imported.minCoreVersion)
                    }
                    if (imported.newSubscriptionIds.isNotEmpty()) {
                        val updateResult = imported.newSubscriptionIds.fold(
                            SubscriptionUpdateResult()
                        ) { accumulated, subId ->
                            accumulated + updateSubscriptionInternal(subId)
                        }
                        showSubscriptionUpdateResult(updateResult)
                    } else if (imported.totalCount == 0) {
                        toastError(R.string.toast_failure)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    LogUtil.e(AppConfig.TAG, "Failed to import batch config", e)
                    toastError(R.string.toast_failure)
                }
            }
        }
    }

    fun openSubscriptionAfterAdd(subId: String) {
        openSubscriptionsAfterAdd(listOf(subId))
    }

    fun openSubscriptionsAfterAdd(subIds: List<String>) {
        val validIds = subIds.filter { it.isNotBlank() }.distinct()
        val firstId = validIds.firstOrNull() ?: return
        viewModelScope.launch {
            if (_uiState.value.isTesting) cancelAllPing()
            val selected = setupGroupTab(
                forceRefresh = true,
                preferredSelectedGroupId = firstId,
            ).join().let { uiState.value.selectedGroupId == firstId }
            if (!selected) return@launch
            launchLoading {
                withContext(ioDispatcher) {
                    val result = validIds.fold(SubscriptionUpdateResult()) { accumulated, subId ->
                        accumulated + updateSubscriptionInternal(subId)
                    }
                    showSubscriptionUpdateResult(result)
                }
            }
        }
    }

    fun removeSubscription(subId: String) {
        if (subId.isEmpty() || FreeSubManager.isFreeSubId(subId)) return
        if (uiState.value.isRunning &&
                uiState.value.selectedGuid in MmkvManager.decodeServerList(subId)) {
            toast(R.string.toast_action_not_allowed)
            return
        }
        viewModelScope.launch(ioDispatcher) {
            SubscriptionWorkflowLock.withLock(getApplication(), subId) {
                MmkvManager.removeSubscription(subId)
            }
            withContext(Dispatchers.Main) {
                refreshSelectedGuid()
                setupGroupTab(forceRefresh = true)
                toast(dataSource.getString(R.string.toast_success))
            }
        }
    }

    fun copySubscriptionUrl(subId: String) {
        val url = dataSource.getSubscriptionItem(subId)?.url
        if (url.isNullOrBlank()) {
            toastError(R.string.toast_failure)
            return
        }
        Utils.setClipboard(getApplication(), url)
        toast(dataSource.getString(R.string.toast_success))
    }

    fun importConfigViaSub(subId: String = uiState.value.selectedGroupId) {
        launchLoading {
            withContext(ioDispatcher) {
                try {
                    showSubscriptionUpdateResult(updateSubscriptionInternal(subId))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    LogUtil.e(AppConfig.TAG, "Subscription update failed", e)
                    toastError(R.string.toast_failure)
                }
            }
        }
    }

    private suspend fun updateSubscriptionInternal(subId: String): SubscriptionUpdateResult {
        if (FreeSubManager.isFreeSubId(subId)) {
            FreeSubManager.applyUrl(getApplication())
        }
        val result = if (subId.isEmpty()) {
            dataSource.updateConfigViaSubAll()
        } else {
            val item = dataSource.getSubscriptionItem(subId)
                ?: return SubscriptionUpdateResult(skipCount = 1)
            dataSource.updateConfigViaSub(SubscriptionCache(subId, item))
        }
        if (FreeSubManager.isFreeSubId(subId)) {
            FreeSubManager.protectAll()
        }
        if (result.successCount > 0 && subId.isNotEmpty()) {
            SubscriptionUpdater.syncOne(getApplication(), subId)
        }
        return result
    }

    private fun showSubscriptionUpdateResult(result: SubscriptionUpdateResult) {
        when {
            result.successCount + result.failureCount + result.skipCount == 0 ->
                toast(R.string.title_update_subscription_no_subscription)

            result.successCount > 0 && result.failureCount + result.skipCount == 0 ->
                toast(dataSource.getString(R.string.title_update_config_count, result.configCount))

            else ->
                toast(
                    dataSource.getString(
                        R.string.title_update_subscription_result,
                        result.configCount,
                        result.successCount,
                        result.failureCount,
                        result.skipCount,
                    )
                )
        }
        warnIfCoreTooOld(result.minCoreVersion)
        if (result.configCount > 0) {
            setupGroupTab(forceRefresh = true)
            refreshSelectedGuid()
            refreshGeoIPIfDue(force = true)
        }
    }

    /**
     * A freshly imported config can demand a newer core than this build carries
     * (custom xray documents mark it with `"version": { "min": ... }`); without
     * this the profile just sits there and the core's parse error is the only clue.
     */
    private fun warnIfCoreTooOld(minCoreVersion: String?) {
        val minimum = minCoreVersion ?: return
        val bundled = CoreNativeManager.getLibVersion()
        if (CustomFmt.isCoreOlderThan(bundled, minimum)) {
            toast(dataSource.getString(R.string.toast_core_too_old, minimum, bundled))
        }
    }


    private fun exportAllAsync() {
        launchLoading {
            withContext(ioDispatcher) {
                try {
                    val groupId = uiState.value.selectedGroupId
                    val list = if (groupId.isEmpty() && keywordFilter.isEmpty()) {
                        dataSource.getServerGuidList("")
                    } else {
                        currentServers().map { it.guid }
                    }
                    val ret = dataSource.shareNonCustomConfigsToClipboard(list)
                    if (ret > 0) {
                        toast(dataSource.getString(R.string.title_export_config_count, ret))
                    } else {
                        toastError(R.string.toast_failure)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    LogUtil.e(AppConfig.TAG, "Export failed", e)
                    toastError(R.string.toast_failure)
                }
            }
        }
    }

    private fun removeAllServerAsync() {
        launchLoading {
            withContext(ioDispatcher) {
                try {
                    val count =
                        if (uiState.value.selectedGroupId.isEmpty() && keywordFilter.isEmpty()) {
                            dataSource.removeAllServer()
                        } else {
                            val guids = currentServers().map { it.guid }
                            guids.forEach { dataSource.removeServer(it) }
                            guids.size
                        }
                    viewModelScope.launch(ioDispatcher) {
                        cacheMutex.withLock { groupDataCache.clear() }
                    }
                    setupGroupTab(forceRefresh = true)
                    toast(dataSource.getString(R.string.title_del_config_count, count))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    LogUtil.e(AppConfig.TAG, "Delete all failed", e)
                    toastError(R.string.toast_failure)
                }
            }
        }
    }

    private fun removeDuplicateServerAsync() {
        launchLoading {
            withContext(ioDispatcher) {
                try {
                    val seen = HashSet<ProfileItem>()
                    val duplicates = ArrayList<String>()
                    currentServers().forEach { server ->
                        val profile = server.profile
                        if (!profile.configType.isComplexType()) {
                            val identity = profile.duplicateIdentity()
                            if (!seen.add(identity)) duplicates += server.guid
                        }
                    }
                    duplicates.forEach { dataSource.removeServer(it) }
                    setupGroupTab(forceRefresh = true)
                    toast(dataSource.getString(R.string.title_del_duplicate_config_count, duplicates.size))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    LogUtil.e(AppConfig.TAG, "Delete duplicate failed", e)
                    toastError(R.string.toast_failure)
                }
            }
        }
    }

    private fun removeInvalidServerAsync() {
        launchLoading {
            withContext(ioDispatcher) {
                try {
                    val count = removeInvalidServerInternal()
                    viewModelScope.launch(ioDispatcher) {
                        cacheMutex.withLock { groupDataCache.clear() }
                        setupGroupTab(forceRefresh = true)
                    }
                    toast(dataSource.getString(R.string.title_del_config_count, count))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    LogUtil.e(AppConfig.TAG, "Delete invalid failed", e)
                    toastError(R.string.toast_failure)
                }
            }
        }
    }

    private fun removeInvalidServerInternal(): Int {
        val visibleServersOnly =
            uiState.value.selectedGroupId.isNotEmpty() || keywordFilter.isNotBlank()
        return if (visibleServersOnly) {
            currentServers().sumOf { server ->
                dataSource.removeInvalidServerByGuid(server.guid)
            }
        } else {
            dataSource.removeInvalidServersInGroup("")
        }
    }

    private fun sortByTestResultsAsync(groupId: String? = null) {
        launchLoading {
            withContext(ioDispatcher) {
                try {
                    sortByTestResultsInternal(groupId)
                    cacheMutex.withLock { groupDataCache.clear() }
                    setupGroupTab(forceRefresh = true)
                    reloadAllGroups(_uiState.value.groups.map { it.id })
                    reloadJob?.join()
                    if (MmkvManager.decodeSettingsBool(AppConfig.PREF_AUTO_SCROLL_TO_TOP, true)) {
                        _uiState.update { it.copy(scrollToTopTick = it.scrollToTopTick + 1) }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    LogUtil.e(AppConfig.TAG, "Sort by test results failed", e)
                    toastError(R.string.toast_failure)
                }
            }
        }
    }

    private fun sortByTestResultsInternal(groupId: String? = null) {
        val target = groupId ?: uiState.value.selectedGroupId
        val subs = if (target.isEmpty()) {
            dataSource.getSubsList()
        } else {
            listOf(target)
        }
        subs.forEach { dataSource.sortByTestResultsForSub(it) }
    }

    fun subscriptionIdChanged(id: String) {
        if (_uiState.value.groups.none { it.id == id }) return
        mutableServersForGroup(id)
        if (uiState.value.selectedGroupId != id) {
            dataSource.setSelectedSubscriptionId(id)
            _uiState.update { it.copy(selectedGroupId = id) }
        }
        selectedGroupLoadJob?.cancel()
        selectedGroupLoadJob = viewModelScope.launch(ioDispatcher) {
            try {
                updateGroupUi(id, loadGroup(id))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                LogUtil.e(AppConfig.TAG, "Failed to load selected group: $id", error)
            }
        }
    }

    fun reloadServerList() {
        val groupId = uiState.value.selectedGroupId
        selectedGroupLoadJob?.cancel()
        selectedGroupLoadJob = viewModelScope.launch(ioDispatcher) {
            updateGroupUi(groupId, loadGroup(groupId, forceRefresh = true))
        }
    }

    fun reloadAllGroups(groupIds: List<String>) {
        reloadJob?.cancel()
        reloadJob = viewModelScope.launch(preloadDispatcher) {
            val selected = uiState.value.selectedGroupId
            val order = buildList {
                if (selected in groupIds) add(selected)
                addAll(groupIds.filter { it != selected })
            }
            order.forEachIndexed { index, groupId ->
                ensureActive()
                if (index > 0) delay(32)
                updateGroupUi(groupId, loadGroup(groupId, forceRefresh = true))
            }
        }
    }

    fun filterConfig(keyword: String) {
        if (keyword == keywordFilter) return
        keywordFilter = keyword
        filterJob?.cancel()
        filterJob = viewModelScope.launch(defaultDispatcher) {
            delay(300)
            val snapshot = cacheMutex.withLock { groupDataCache.toMap() }
            ensureActive()
            snapshot.forEach { (groupId, servers) ->
                ensureActive()
                updateGroupUi(groupId, servers)
            }
        }
    }

    fun updateSelectedGuid(guid: String) {
        if (guid != _uiState.value.selectedGuid) {
            clearStatusMessage()
            // The egress line belongs to the profile that was connected, not the one
            // the user just tapped.
            _uiState.update {
                it.withoutServerStatusMessage().copy(egressCountry = null, egressIp = null)
            }
        }
        dataSource.setSelectServer(guid)
        _uiState.update { it.copy(selectedGuid = guid) }
    }

    fun refreshSelectedGuid() {
        _uiState.update { it.copy(selectedGuid = dataSource.getSelectServer()) }
    }

    fun removeServerAndRefresh(guid: String) {
        if (guid == uiState.value.selectedGuid) {
            toast(R.string.toast_action_not_allowed)
            return
        }
        viewModelScope.launch(ioDispatcher) {
            val wasFree = FreeTrashManager.trashFreeConfig(guid)
            dataSource.removeServer(guid)
            cacheMutex.withLock { groupDataCache.clear() }
            setupGroupTab(forceRefresh = true).join()
            if (wasFree) {
                _lastRemovedFree.tryEmit(Unit)
            }
        }
    }

    /** Emitted after a Free config was trashed; consumed for the Undo snackbar. */
    private val _lastRemovedFree = MutableSharedFlow<Unit>(replay = 0, extraBufferCapacity = 8)
    val lastRemovedFree = _lastRemovedFree.asSharedFlow()

    suspend fun undoRemoveFree() {
        val restored = FreeTrashManager.undoTrash()
        if (restored) {
            cacheMutex.withLock { groupDataCache.clear() }
            setupGroupTab(forceRefresh = true).join()
            toastSuccess(R.string.toast_free_restored)
        } else {
            toast(R.string.toast_failure)
        }
    }

    suspend fun restoreAllFreeConfigs() {
        val restored = FreeTrashManager.restoreAll()
        if (restored > 0) {
            cacheMutex.withLock { groupDataCache.clear() }
            setupGroupTab(forceRefresh = true).join()
            toastSuccess(R.string.toast_free_restore_count)
        } else {
            toast(R.string.toast_free_nothing_to_restore)
        }
    }

    fun moveServer(groupId: String, fromPosition: Int, toPosition: Int) {
        val servers = mutableServersForGroup(groupId).value.toMutableList()
        if (!servers.moveItem(fromPosition, toPosition)) return
        val guids = servers.map { it.guid }
        mutableServersForGroup(groupId).value = servers
        // A drag emits several moves; serialize writes so an older order cannot overwrite a newer one.
        val previousPersistenceJob = serverOrderPersistenceJobs[groupId]
        serverOrderPersistenceJobs[groupId] = viewModelScope.launch(ioDispatcher) {
            previousPersistenceJob?.join()
            dataSource.encodeServerList(guids, groupId)
            cacheMutex.withLock { groupDataCache[groupId] = servers }
            // Let an in-flight All preload finish before invalidating its old order.
            groupLoadMutexes[""]?.withLock {
                cacheMutex.withLock { groupDataCache.remove("") }
            }
        }
    }

    // ---------- Testing ----------
    fun cancelAllPing() {
        if (uiState.value.isTesting || testRounds.current != null || soloTestGuids.isNotEmpty()) {
            cancelledTestFinishPending = true
        }
        testRounds.invalidate()
        soloTestGuids.clear()
        soloTestGroupIds.clear()
        testPreparationJob?.cancel()
        testFinishJob?.cancel()
        testPreparationJob = null
        testFinishJob = null
        clearStatusMessage()
        dataSource.cancelAllPing()
        _uiState.update {
            it.copy(
                isTesting = false,
                testingGuids = emptySet(),
                pingTargetGroupId = "",
                requestServiceStart = false,
                status = if (it.isRunning) MainStatus.Connected else MainStatus.Disconnected
            )
        }
    }

    fun testAllRealPing(onlyTcp: Boolean = false) {
        startTestRound(uiState.value.selectedGroupId, currentServers(), onlyTcp, smartConnect = false)
    }

    fun pingSelectedSubscription() {
        viewModelScope.launch {
            val groupId = _uiState.value.selectedGroupId
            if (groupId.isBlank()) {
                toast(R.string.toast_select_subscription_for_ping)
                return@launch
            }
            val servers = withContext(ioDispatcher) {
                buildServersCache(dataSource.getGroupServerGuids(groupId))
            }
            if (servers.isEmpty()) {
                toast(R.string.toast_none_data)
                return@launch
            }
            startTestRound(groupId, servers, onlyTcp = false, smartConnect = false)
        }
    }

    private fun startTestRound(
        groupId: String,
        servers: List<ServersCache>,
        onlyTcp: Boolean,
        smartConnect: Boolean
    ) {
        cancelAllPing()
        val round = testRounds.begin(groupId, servers.map { it.guid }, smartConnect) ?: return
        // The stored country is cleared below; the cards must lose it too, or every
        // tab keeps the previous round's flag until this one's final reload.
        val candidates = round.candidates.toSet()
        groupPageFlows.values.forEach { flow ->
            flow.update { current ->
                current.map { server ->
                    if (server.guid in candidates) server.copy(
                        testDelayMillis = 0L,
                        testCountryCode = null,
                    ) else server
                }
            }
        }
        _uiState.update {
            it.copy(
                isTesting = true,
                testingGuids = round.candidates.toSet(),
                pingTargetGroupId = groupId,
                status = MainStatus.Testing,
            )
        }
        testPreparationJob = viewModelScope.launch {
            try {
                withContext(ioDispatcher) {
                    dataSource.clearAllTestDelayResults(round.candidates)
                    cacheMutex.withLock { groupDataCache.remove(groupId) }
                }
                ensureActive()
                if (!testRounds.isCurrent(round)) return@launch
                // Always send the captured list. An empty list tells the service to
                // expand to the subscription (or ALL subscriptions), not to test nothing.
                testRounds.dispatched(round)
                dataSource.sendMsg2TestService(
                    TestServiceMessage(
                        key = AppConfig.MSG_MEASURE_CONFIG_START,
                        subscriptionId = groupId,
                        serverGuids = round.candidates,
                        onlyTcp = onlyTcp
                    )
                )
                // GeoIP pre-warm used to run BEFORE the dispatch and blocked the
                // start of every ping round behind DNS + a HTTP batch lookup
                // (up to seconds on large groups). It only pre-fills the flag
                // cache, so it belongs after the tests are already running.
                withContext(ioDispatcher) {
                    try {
                        com.aras.client.util.GeoIPResolver.refresh(
                            servers.mapNotNull { it.profile.server?.takeIf { h -> h.isNotBlank() } }
                        )
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (e: Exception) {
                        LogUtil.w(AppConfig.TAG, "GeoIP pre-warm failed: ${e.message}")
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                if (testRounds.isCurrent(round)) cancelAllPing()
                LogUtil.e(AppConfig.TAG, "Failed to prepare tests", e)
            }
        }
    }

    fun testCurrentServerRealPing() {
        clearStatusMessage()
        _uiState.value.selectedGuid?.let(MmkvManager::clearServerTestCountry)
        acceptCurrentPingMessages = mainScreenActive
        _uiState.update { it.copy(status = MainStatus.Testing) }
        dataSource.testCurrentServerRealPing()
    }

    /**
     * Tests a single server as its own worker, beside any round already running.
     * Tapping another card starts another probe; nothing queues behind the first.
     */
    fun testSingleServer(guid: String) {
        if (guid.isEmpty() || guid in _uiState.value.testingGuids) return
        val profile = dataSource.decodeServerConfig(guid) ?: return
        soloTestGuids.add(guid)
        soloTestGroupIds.add(profile.subscriptionId)
        MmkvManager.clearServerTestCountry(guid)
        groupPageFlows.values.forEach { flow ->
            flow.update { current ->
                current.map {
                    if (it.guid == guid) it.copy(testDelayMillis = 0L, testCountryCode = null) else it
                }
            }
        }
        _uiState.update {
            it.copy(
                isTesting = true,
                testingGuids = it.testingGuids + guid,
                status = if (it.isTesting) it.status else MainStatus.Testing,
            )
        }
        viewModelScope.launch {
            withContext(ioDispatcher) { dataSource.clearAllTestDelayResults(listOf(guid)) }
            if (guid !in soloTestGuids) return@launch
            // An empty subscriptionId keeps the service's per-subscription finish
            // work out of this: the round finalization owns sorting and reloads.
            dataSource.sendMsg2TestService(
                TestServiceMessage(
                    key = AppConfig.MSG_MEASURE_CONFIG_START,
                    subscriptionId = "",
                    serverGuids = listOf(guid),
                    onlyTcp = false
                )
            )
        }
    }

    /** Tests the captured visible candidates in the selected subscription only. */
    fun startSmartConnect() {
        // initialize() also calls this from IO; all round transitions belong on Main.
        viewModelScope.launch {
            if (_uiState.value.isTesting) return@launch
            val groupId = uiState.value.selectedGroupId
            if (groupId.isEmpty()) {
                // The All tab is not a selected subscription. Never choose globally.
                cancelAllPing()
                toast(R.string.smart_connect_none)
                return@launch
            }
            val members = dataSource.getServerGuidList(groupId).toSet()
            val servers = currentServers().filter {
                it.guid in members && dataSource.decodeServerConfig(it.guid)?.subscriptionId == groupId
            }
            startTestRound(groupId, servers, onlyTcp = false, smartConnect = true)
            if (servers.isEmpty()) toast(R.string.smart_connect_none)
        }
    }

    private fun bestTestedServerInRound(round: SmartConnectRoundTracker.Round): String? =
        bestSmartConnectCandidate(
            round,
            uiState.value.selectedGroupId,
            dataSource.getServerGuidList(round.groupId).toSet(),
            { dataSource.decodeServerConfig(it)?.subscriptionId },
            { dataSource.decodeAffiliationInfo(it)?.testDelayMillis }
        )

    private fun onTestsFinished(cancelled: Boolean = false) {
        // This only deduplicates local completion work. Broadcasts have no request ID,
        // so a late old finish AFTER a new dispatch is inherently indistinguishable.
        // The service only broadcasts a finish once every worker is done, so solo
        // pings finalize here too — with or without a round.
        val round = testRounds.claimFinish()
        if (round == null && soloTestGroupIds.isEmpty()) {
            // The service may have saved results that the UI hasn't flushed yet.
            if (cancelled) {
                viewModelScope.launch {
                    cacheMutex.withLock { groupDataCache.clear() }
                    reloadAllGroups(_uiState.value.groups.map { it.id })
                }
            }
            return
        }
        val soloGroups = soloTestGroupIds.toSet()
        soloTestGuids.clear()
        soloTestGroupIds.clear()
        testFinishJob = viewModelScope.launch {
            try {
                withContext(ioDispatcher) {
                    if (MmkvManager.decodeSettingsBool(AppConfig.PREF_AUTO_SORT_AFTER_TEST, true)) {
                        try {
                            val subs = when {
                                round == null -> soloGroups.toList()
                                round.groupId.isEmpty() -> dataSource.getSubsList()
                                else -> (listOf(round.groupId) + soloGroups).distinct()
                            }
                            subs.forEach {
                                ensureActive()
                                dataSource.sortByTestResultsForSub(it)
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (e: Exception) {
                            LogUtil.e(AppConfig.TAG, "Auto sort after test failed", e)
                        }
                    }
                    cacheMutex.withLock { groupDataCache.clear() }
                }
                if (round != null && !testRounds.isCurrent(round)) return@launch
                // Keep testing true until finalization: a new round may still explicitly
                // replace this one, but a duplicate finish must not start another job.
                reloadAllGroups(_uiState.value.groups.map { it.id })
                reloadJob?.join()
                ensureActive()
                if (round != null && !testRounds.isCurrent(round)) return@launch
                val smartTarget = if (round?.smartConnect == true) bestTestedServerInRound(round) else null
                if (round != null) testRounds.invalidate()
                if (smartTarget != null) updateSelectedGuid(smartTarget)
                else if (round?.smartConnect == true && uiState.value.selectedGroupId == round.groupId) {
                    toast(R.string.smart_connect_none)
                }
                // A round started while this finish was reloading keeps its state.
                val ongoing = testRounds.current
                val stillTesting = ongoing != null || soloTestGuids.isNotEmpty()
                _uiState.update {
                    it.copy(
                        isTesting = stillTesting,
                        testingGuids = (ongoing?.candidates?.toSet() ?: emptySet()) + soloTestGuids,
                        pingTargetGroupId = when {
                            ongoing != null -> ongoing.groupId
                            stillTesting && round == null -> it.pingTargetGroupId
                            stillTesting -> ""
                            else -> ""
                        },
                        status = when {
                            stillTesting -> MainStatus.Testing
                            it.isRunning -> MainStatus.Connected
                            else -> MainStatus.Disconnected
                        },
                        requestServiceStart = smartTarget != null,
                        scrollToTopTick = it.scrollToTopTick +
                            if (MmkvManager.decodeSettingsBool(AppConfig.PREF_AUTO_SCROLL_TO_TOP, true)) 1 else 0
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                if (round == null || testRounds.isCurrent(round)) cancelAllPing()
                LogUtil.e(AppConfig.TAG, "Failed to finish tests", e)
            }
        }
    }

    /**
     * Builds the TXT share block for every config in the selected group.
     */
    fun exportGroupText(): String {
        val groupId = _uiState.value.selectedGroupId
        val guids = dataSource.getGroupServerGuids(groupId)
        return dataSource.getShareTextForGuids(guids)
    }

    fun consumeServiceStartRequest() {
        _uiState.update { it.copy(requestServiceStart = false) }
    }

    fun triggerLocateSelectedServer() {
        val selected = dataSource.getSelectServer() ?: return
        val profile = dataSource.decodeServerConfig(selected) ?: return
        val groupId = profile.subscriptionId
        if (_uiState.value.groups.none { it.id == groupId }) return
        viewModelScope.launch(ioDispatcher) {
            updateGroupUi(groupId, loadGroup(groupId))
            if (_uiState.value.selectedGroupId != groupId) {
                dataSource.setSelectedSubscriptionId(groupId)
            }
            val target = LocateTarget(groupId, selected)
            _uiState.update {
                it.copy(selectedGroupId = groupId, locateTarget = target)
            }
        }
    }

    private fun consumeLocateTarget() {
        _uiState.update { it.copy(locateTarget = null) }
    }

    // ---------- GeoIP auto refresh ----------

    /** Refreshes country lookups for every config, throttled to once/30min. */
    private fun refreshGeoIPIfDue(force: Boolean = false) {
        viewModelScope.launch(ioDispatcher) {
            try {
                if (!force) {
                    val last = MmkvManager.decodeSettingsLong(
                        AppConfig.PREF_GEOIP_LAST_REFRESH, 0
                    )
                    if (System.currentTimeMillis() - last < 30 * 60 * 1000L) return@launch
                    MmkvManager.encodeSettings(
                        AppConfig.PREF_GEOIP_LAST_REFRESH, System.currentTimeMillis()
                    )
                }
                val hosts = MmkvManager.decodeAllServerList().mapNotNull { guid ->
                    MmkvManager.decodeServerConfig(guid)?.server
                        ?.takeIf { it.isNotBlank() }
                }
                com.aras.client.util.GeoIPResolver.refresh(hosts.distinct())
                reloadAllGroups(_uiState.value.groups.map { it.id })
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                LogUtil.w(AppConfig.TAG, "GeoIP auto refresh failed: ${e.message}")
            }
        }
    }

    // ---------- Running state ----------
    private fun updateRunningState(running: Boolean, clearTestingText: Boolean = true) {
        // Connection stats follow the UI state — this is the one trigger that
        // always fires, whatever path the service took to start or stop.
        if (running) {
            com.aras.client.util.ConnectionStatsManager.onSessionStarted()
        } else {
            com.aras.client.util.ConnectionStatsManager.onSessionStopped()
        }
        val connectionChanged = uiState.value.isRunning != running
        // A "not running" word must also clear a start that is still shown as pending,
        // even when isRunning was already false and nothing else changed.
        val connectingChanged = uiState.value.isConnecting
        // Registration/state snapshots must not replay guidance or replace a ping result.
        if (!connectionChanged && !connectingChanged && !clearTestingText) return
        // Any definitive word from the daemon ends the connecting indicator, including a
        // start failure where isRunning was already false.
        connectTimeoutJob?.cancel()
        clearStatusMessage()
        // A session that came up from the tile or a quick action never ran a test in
        // this screen; the daemon keeps the last measured egress, so the bar starts
        // with it instead of staying blank until the next tap.
        val cachedEgress = if (running) cachedEgress(uiState.value.selectedGuid) else null
        _uiState.update { state ->
            state.copy(
                isRunning = running,
                isConnecting = false,
                status = if (!clearTestingText && state.isTesting) state.status
                else if (running) MainStatus.Connected else MainStatus.Disconnected,
                egressCountry = if (running) state.egressCountry ?: cachedEgress?.first else null,
                egressIp = if (running) state.egressIp ?: cachedEgress?.second else null,
            )
        }
        if (running && uiState.value.status == MainStatus.Connected) showStatusMessage()
    }

    private fun cachedEgress(guid: String?): Pair<String?, String?>? {
        val affiliation = guid?.let { dataSource.decodeAffiliationInfo(it) } ?: return null
        val country = affiliation.countryCode?.takeIf { it.isNotBlank() }
        val ip = affiliation.ipAddress?.takeIf { it.isNotBlank() }
        return if (country == null && ip == null) null else country to ip
    }

    override fun onCleared() {
        statusMessageJob?.cancel()
        connectTimeoutJob?.cancel()
        setupGroupJob?.cancel()
        preloadJob?.cancel()
        selectedGroupLoadJob?.cancel()
        reloadJob?.cancel()
        filterJob?.cancel()
        cancelAllPing()
        dataSource.close()
        super.onCleared()
    }

    // ---------- Factory ----------
    class Factory(private val application: Application, private val dataSource: MainDataSource) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(MainViewModel::class.java)) {
                return MainViewModel(application, dataSource) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class")
        }
    }
}

/**
 * Upper bound for showing "connecting" when no service event ever arrives. Real outcomes
 * (success, failure, stop) clear the indicator long before this.
 */
private const val CONNECT_INDICATOR_TIMEOUT_MS = 180_000L

/** How often the UI checks that the daemon process still answers. */
private const val DAEMON_WATCHDOG_INTERVAL_MS = 15_000L

/** Consecutive unanswered probes before the UI treats the daemon as gone. */
private const val DAEMON_MISS_THRESHOLD = 2

/** A live daemon that never reports the start result by this point is stuck. */
private const val CONNECT_STALL_TIMEOUT_MS = 120_000L
