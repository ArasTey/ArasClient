package com.aras.client.ui.main

import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.aras.client.AngApplication
import com.aras.client.AppConfig
import com.aras.client.R
import com.aras.client.core.LauncherManager
import com.aras.client.core.IkeV2Manager
import com.aras.client.dto.entities.ProfileItem
import com.aras.client.enums.EConfigType
import com.aras.client.enums.PermissionType
import com.aras.client.extension.toast
import com.aras.client.extension.toastError
import com.aras.client.extension.toastSuccess
import com.aras.client.handler.AngConfigManager
import com.aras.client.handler.ArasExportImportManager
import com.aras.client.handler.MmkvManager
import com.aras.client.handler.SettingsChangeManager
import com.aras.client.handler.SettingsManager
import com.aras.client.helper.QRCodeScanContract
import com.aras.client.ui.AboutActivity
import com.aras.client.ui.backup.BackupActivity
import com.aras.client.ui.base.HelperBaseComponentActivity
import com.aras.client.ui.checkupdate.CheckUpdateActivity
import com.aras.client.ui.compose.LocalTvMode
import com.aras.client.ui.export.ArascPasswordDialog
import com.aras.client.ui.export.ExportActivity
import com.aras.client.ui.logcat.LogcatActivity
import com.aras.client.ui.perappproxy.PerAppProxyActivity
import com.aras.client.ui.routing.RoutingSettingActivity
import com.aras.client.ui.server.ProfileEditorResult
import com.aras.client.ui.server.ServerAetherActivity
import com.aras.client.ui.server.ServerMieruActivity
import com.aras.client.ui.server.ServerAmneziawgActivity
import com.aras.client.ui.server.ServerAnytlsActivity
import com.aras.client.ui.server.ServerCustomConfigActivity
import com.aras.client.ui.server.ServerGroupActivity
import com.aras.client.ui.server.ServerHttpActivity
import com.aras.client.ui.server.ServerIkev2Activity
import com.aras.client.ui.server.ServerHysteria2Activity
import com.aras.client.ui.server.ServerProxyChainActivity
import com.aras.client.ui.server.ServerPsiphonActivity
import com.aras.client.ui.server.ServerShadowsocksActivity
import com.aras.client.ui.server.ServerSocksActivity
import com.aras.client.ui.server.ServerTorActivity
import com.aras.client.ui.server.ServerTrojanActivity
import com.aras.client.ui.server.ServerVlessActivity
import com.aras.client.ui.server.ServerVmessActivity
import com.aras.client.ui.server.ServerWireguardActivity
import com.aras.client.ui.settings.SettingsActivity
import com.aras.client.ui.settings.ThemeActivity
import com.aras.client.ui.subscription.SubSettingActivity
import com.aras.client.ui.subscription.SubscriptionEditorResult
import com.aras.client.ui.userasset.UserAssetActivity
import com.aras.client.util.BoundedInput
import com.aras.client.util.LogUtil
import com.aras.client.util.Utils
import com.aras.client.ui.compose.appDialogContainerColor
import com.aras.client.ui.compose.appDialogModifier
import com.aras.client.ui.compose.appDialogShape
import androidx.core.content.FileProvider
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : HelperBaseComponentActivity() {

    private val mainViewModel: MainViewModel by viewModels {
        MainViewModel.Factory(application, MainRepository(application as AngApplication))
    }

    private val requestVpnPermission =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            if (it.resultCode == RESULT_OK) startXray()
        }

    private val qrScanner = registerForActivityResult(QRCodeScanContract()) { text ->
        if (text != null) mainViewModel.onAction(MainAction.ImportBatchConfig(text))
    }

    private val profileEditorLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode != RESULT_OK) return@registerForActivityResult
            val data = result.data ?: return@registerForActivityResult
            val action = data.getStringExtra(ProfileEditorResult.EXTRA_ACTION)
                ?: return@registerForActivityResult
            if (action != ProfileEditorResult.ACTION_SAVED &&
                action != ProfileEditorResult.ACTION_DELETED
            ) return@registerForActivityResult
            val restartService = data.getBooleanExtra(
                ProfileEditorResult.EXTRA_RESTART_SERVICE, false
            )
            val selectedProfileSaved = action == ProfileEditorResult.ACTION_SAVED &&
                data.getStringExtra(ProfileEditorResult.EXTRA_GUID) == mainViewModel.uiState.value.selectedGuid
            mainViewModel.onAction(MainAction.RefreshGroups)
            if (restartService || selectedProfileSaved) LauncherManager.restartService(this)
        }

    private val settingsActivityLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val newSubscriptionId = result.data
                ?.getStringExtra(SubscriptionEditorResult.EXTRA_SUBSCRIPTION_ID)
                .orEmpty()
            val restartService = SettingsChangeManager.consumeRestartService()
            val refreshGroups = SettingsChangeManager.consumeSetupGroupTab()
            mainViewModel.refreshUiSettings()
            when {
                newSubscriptionId.isNotBlank() ->
                    mainViewModel.openSubscriptionAfterAdd(newSubscriptionId)

                refreshGroups -> mainViewModel.onAction(MainAction.RefreshGroups)
            }
            if (restartService) LauncherManager.restartService(this)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mainViewModel.onAction(MainAction.Initialize)

        checkAndRequestPermission(PermissionType.POST_NOTIFICATIONS) {}
        // A recreated activity carries the launch intent again; only a fresh launch
        // (or a new intent delivered to onNewIntent) may import the opened file.
        if (savedInstanceState == null) maybeImportOpenedArasc(intent)
        handleSubscriptionNavigation(intent)
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        maybeImportOpenedArasc(intent)
        handleSubscriptionNavigation(intent)
    }


    private fun handleSubscriptionNavigation(intent: Intent?) {
        if (intent?.action != SubscriptionNavigation.ACTION_OPEN_SUBSCRIPTION) return
        val subId = intent.getStringExtra(SubscriptionNavigation.EXTRA_SUBSCRIPTION_ID).orEmpty()
        val subIds = intent.getStringArrayListExtra(
            SubscriptionNavigation.EXTRA_SUBSCRIPTION_IDS
        ).orEmpty()
        intent.removeExtra(SubscriptionNavigation.EXTRA_SUBSCRIPTION_ID)
        intent.removeExtra(SubscriptionNavigation.EXTRA_SUBSCRIPTION_IDS)
        intent.action = null
        val requestedIds = if (subIds.isNotEmpty()) subIds else listOf(subId)
        val validIds = requestedIds.filter { it.isNotBlank() }
        if (validIds.isNotEmpty()) mainViewModel.openSubscriptionsAfterAdd(validIds)
    }

    /**
     * When the user opens a .arasc file from a file manager, offer to import
     * it straight into the app (password prompt appears if required).
     */
    private fun maybeImportOpenedArasc(intent: android.content.Intent?) {
        val uri = intent?.data ?: return
        if (intent.action != android.content.Intent.ACTION_VIEW) return
        val type = intent.type ?: ""
        val name = uri.lastPathSegment ?: ""
        val looksArasc = type == "application/x-arasc" || name.endsWith(".arasc", true)
        if (!looksArasc) return
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val data = contentResolver.openInputStream(uri)
                    ?.use { BoundedInput.readBytes(it, MAX_ARASC_IMPORT_BYTES) }
                withContext(Dispatchers.Main) {
                    if (data != null) {
                        handleArascAttempt(data, null)
                    } else {
                        toastError(R.string.toast_failure)
                    }
                }
            } catch (e: Exception) {
                LogUtil.e(AppConfig.TAG, "Failed to read opened .arasc file", e)
                withContext(Dispatchers.Main) { toastError(R.string.toast_failure) }
            }
        }
    }

    @Composable
    override fun ScreenContent() {
        BackHandler { moveTaskToBack(false) }
        // No first-run questions: the defaults (auto sort on, auto connect off,
        // ping chips on, traffic/expiry/announcement on, Free subs on) already
        // match them, and every toggle lives in Settings for changing later.
        // Android TV has no Quick Settings tiles, so the phone-only hint would be a
        // dead end on a remote: skip it there and never show it again on that box.
        val isTv = LocalTvMode.current
        var showQuickSettingsInfo by remember {
            mutableStateOf(
                !isTv && !MmkvManager.decodeSettingsBool(
                    AppConfig.PREF_QUICK_SETTINGS_TILES_INFO_SHOWN,
                    false,
                )
            )
        }
        val uiState by mainViewModel.uiState.collectAsStateWithLifecycle()

        if (showQuickSettingsInfo) {
            val dismissQuickSettingsInfo = {
                MmkvManager.encodeSettings(
                    AppConfig.PREF_QUICK_SETTINGS_TILES_INFO_SHOWN,
                    true,
                )
                showQuickSettingsInfo = false
            }
            AlertDialog(
                onDismissRequest = dismissQuickSettingsInfo,
                modifier = appDialogModifier(),
                shape = appDialogShape(),
                containerColor = appDialogContainerColor(),
                title = { Text(stringResource(R.string.quick_settings_tiles_title)) },
                text = { Text(stringResource(R.string.quick_settings_tiles_message)) },
                confirmButton = {
                    TextButton(onClick = dismissQuickSettingsInfo) {
                        Text(stringResource(R.string.action_got_it))
                    }
                },
            )
        }

        LaunchedEffect(uiState.requestServiceStart) {
            if (uiState.requestServiceStart) {
                mainViewModel.consumeServiceStartRequest()
                if (mainViewModel.uiState.value.isRunning) {
                    LauncherManager.restartService(this@MainActivity)
                } else {
                    requestServiceStart()
                }
            }
        }
        MainScreen(
            mainViewModel = mainViewModel,
            onAction = { action ->
                when (action) {
                    MainAction.ToggleService -> handleFabAction()
                    MainAction.TestCurrentServer -> handleLayoutTestClick()
                    MainAction.ImportQRcode -> qrScanner.launch(Unit)
                    MainAction.ImportClipboard -> importClipboard()
                    MainAction.ImportConfigLocal -> importConfigLocal()
                    MainAction.ImportArascFile -> importArascFile()
                    is MainAction.ImportManually -> importManually(action.type)
                    MainAction.RestartService -> LauncherManager.restartServiceOrStart(this, ::requestServiceStart)
                    MainAction.LocateSelectedServer -> mainViewModel.triggerLocateSelectedServer()
                    is MainAction.SelectServer -> setSelectServer(action.guid)
                    is MainAction.EditServer -> editServer(action.guid, action.profile)
                    is MainAction.ShareClipboard -> shareToClipboard(action.guid)
                    is MainAction.ShareFullContent -> shareFullContentAsync(action.guid)
                    is MainAction.ShareTxtFile -> shareAsTxtFile(action.guid)
                    is MainAction.ShareArascFile -> shareAsArascFile(action.guid)
                    MainAction.ExportGroupTxt -> shareTextFile(
                        mainViewModel.exportGroupText(), "aras_subscription.txt"
                    )
                    else -> mainViewModel.onAction(action)
                }
            },
            onNavigate = { route -> navigateTo(route) },
        )

        ArascPasswordDialog(
            show = composeDialogHolder.show,
            error = composeDialogHolder.error,
            onDismiss = {
                composeDialogHolder.show = false
                pendingArascBytes = null
            },
            onConfirm = { password ->
                importArascWithPassword(password)
            }
        )

        composeDialogHolder.note?.let { note ->
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { composeDialogHolder.note = null },
                title = { androidx.compose.material3.Text(stringResource(R.string.arasc_note_title)) },
                text = { androidx.compose.material3.Text(note) },
                confirmButton = {
                    androidx.compose.material3.TextButton(
                        onClick = { composeDialogHolder.note = null }
                    ) {
                        androidx.compose.material3.Text(stringResource(R.string.action_ok))
                    }
                },
                modifier = appDialogModifier(),
                shape = appDialogShape(),
                containerColor = appDialogContainerColor()
            )
        }
    }

    private fun shareToClipboard(guid: String): Boolean =
        AngConfigManager.share2Clipboard(this, guid) == 0

    private fun shareAsTxtFile(guid: String) {
        lifecycleScope.launch(Dispatchers.IO) {
            shareTextFile(AngConfigManager.getShareText(guid), "aras_config.txt")
        }
    }

    /** Packs a single config into an .arasc container and shares the file. */
    private fun shareAsArascFile(guid: String) {
        lifecycleScope.launch(Dispatchers.IO) {
            if (ArasExportImportManager.isProtected(guid)) {
                // Data-layer policy: protected configs never leave as raw files.
                withContext(Dispatchers.Main) { toastError(R.string.export_badge_protected) }
                return@launch
            }
            try {
                val bytes = ArasExportImportManager.buildExport(listOf(Triple("", "", listOf(guid))), null)
                val remarks = MmkvManager.decodeServerConfig(guid)?.remarks ?: "config"
                val safeName = remarks.replace(Regex("[^A-Za-z0-9._-]+"), "_")
                    .take(40)
                    .trim('.')
                    .ifBlank { "config" }
                val dir = File(cacheDir, "share").apply { mkdirs() }
                val file = File(dir, "$safeName.arasc")
                file.writeBytes(bytes)
                val uri = FileProvider.getUriForFile(this@MainActivity, "$packageName.cache", file)
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "application/x-arasc"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                withContext(Dispatchers.Main) {
                    startActivity(
                        Intent.createChooser(intent, getString(R.string.share_method_arasc))
                    )
                }
            } catch (e: Exception) {
                LogUtil.e(AppConfig.TAG, "Failed to export .arasc", e)
                withContext(Dispatchers.Main) { toastError(R.string.toast_failure) }
            }
        }
    }

    private fun shareTextFile(text: String, fileName: String) {
        lifecycleScope.launch(Dispatchers.IO) {
            if (text.isBlank()) {
                withContext(Dispatchers.Main) { toastError(R.string.toast_failure) }
                return@launch
            }
            try {
                val dir = File(cacheDir, "share").apply { mkdirs() }
                val file = File(dir, fileName)
                file.writeText(text)
                val uri = FileProvider.getUriForFile(
                    this@MainActivity, "$packageName.cache", file
                )
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                withContext(Dispatchers.Main) {
                    startActivity(
                        Intent.createChooser(intent, getString(R.string.share_method_txtfile))
                    )
                }
            } catch (e: Exception) {
                LogUtil.e(AppConfig.TAG, "Failed to export TXT", e)
                withContext(Dispatchers.Main) { toastError(R.string.toast_failure) }
            }
        }
    }

    private fun shareFullContentAsync(guid: String) {
        lifecycleScope.launch(Dispatchers.IO) {
            val result = AngConfigManager.shareFullContent2Clipboard(this@MainActivity, guid)
            withContext(Dispatchers.Main) {
                if (result == 0) toastSuccess(R.string.toast_success)
                else toastError(R.string.toast_failure)
            }
        }
    }

    private fun navigateTo(destination: MainDestination) {
        val intent = when (destination) {
            MainDestination.Subscriptions -> Intent(this, SubSettingActivity::class.java)
            MainDestination.Export -> Intent(this, ExportActivity::class.java)
            MainDestination.PerAppProxy -> Intent(this, PerAppProxyActivity::class.java)
            MainDestination.Routing -> Intent(this, RoutingSettingActivity::class.java)
            MainDestination.UserAssets -> Intent(this, UserAssetActivity::class.java)
            MainDestination.Settings -> Intent(this, SettingsActivity::class.java)
            MainDestination.Theme -> Intent(this, ThemeActivity::class.java)
            MainDestination.Logcat -> Intent(this, LogcatActivity::class.java)
            MainDestination.CheckUpdate -> Intent(this, CheckUpdateActivity::class.java)
            MainDestination.BackupRestore -> Intent(this, BackupActivity::class.java)
            MainDestination.About -> Intent(this, AboutActivity::class.java)
            MainDestination.Promotion -> {
                Utils.openUri(
                    this,
                    "${Utils.decode(AppConfig.APP_PROMOTION_URL)}?t=${System.currentTimeMillis()}"
                )
                return
            }
        }
        settingsActivityLauncher.launch(intent)
    }

    private fun handleFabAction() {
        // A start that has not landed yet stays cancellable: while the daemon is still
        // bringing the tunnel up, the button means "cancel" rather than "start again".
        if (mainViewModel.uiState.value.isRunning || mainViewModel.uiState.value.isConnecting) {
            mainViewModel.onConnectCancelled()
            LauncherManager.stopService(this)
        } else {
            requestServiceStart()
        }
    }

    private fun requestServiceStart() {
        // IKEv2 goes through the platform engine: it needs its own consent flow first.
        if (isIkeV2Selected()) {
            startIkeV2FromUi()
            return
        }
        if (!SettingsManager.isVpnMode()) {
            startXray()
            return
        }
        val intent = VpnService.prepare(this)
        if (intent == null) startXray() else requestVpnPermission.launch(intent)
    }

    private val requestIkeV2Consent =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == RESULT_OK && LauncherManager.startService(this)) {
                mainViewModel.onConnectRequested()
            }
        }

    private fun isIkeV2Selected(): Boolean {
        val guid = mainViewModel.uiState.value.selectedGuid ?: return false
        val config = MmkvManager.decodeServerConfig(guid) ?: return false
        return config.configType == EConfigType.IKEV2
    }

    private fun startIkeV2FromUi() {
        if (!IkeV2Manager.isSupported()) {
            toast(R.string.toast_ikev2_requires_android10)
            return
        }
        if (!SettingsManager.isVpnMode()) {
            toast(R.string.toast_ikev2_vpn_mode_required)
            return
        }
        val guid = mainViewModel.uiState.value.selectedGuid ?: return
        val config = MmkvManager.decodeServerConfig(guid) ?: return
        val consent = IkeV2Manager.provisionIntent(this, config)
        if (consent != null) {
            requestIkeV2Consent.launch(consent)
            return
        }
        if (LauncherManager.startService(this)) mainViewModel.onConnectRequested()
    }

    private fun handleLayoutTestClick() {
        if (mainViewModel.uiState.value.isRunning) {
            mainViewModel.testCurrentServerRealPing()
        } else {
            toast(R.string.toast_connect_first_to_test)
        }
    }

    private fun startXray() {
        if (mainViewModel.uiState.value.selectedGuid.isNullOrEmpty()) {
            toast(R.string.title_file_chooser)
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.CINNAMON_BUN &&
            MmkvManager.decodeSettingsBool(AppConfig.PREF_PROXY_SHARING)
        ) {
            checkAndRequestPermission(PermissionType.ACCESS_LOCAL_NETWORK) {}
        }
        if (LauncherManager.startService(this)) mainViewModel.onConnectRequested()
    }

    private fun importManually(createConfigType: Int) {
        val intent = when (createConfigType) {
            EConfigType.POLICYGROUP.value -> Intent(this, ServerGroupActivity::class.java)
            EConfigType.PROXYCHAIN.value -> Intent(this, ServerProxyChainActivity::class.java)
            EConfigType.VMESS.value -> Intent(this, ServerVmessActivity::class.java)
            EConfigType.VLESS.value -> Intent(this, ServerVlessActivity::class.java)
            EConfigType.SHADOWSOCKS.value -> Intent(this, ServerShadowsocksActivity::class.java)
            EConfigType.SOCKS.value -> Intent(this, ServerSocksActivity::class.java)
            EConfigType.HTTP.value -> Intent(this, ServerHttpActivity::class.java)
            EConfigType.TROJAN.value -> Intent(this, ServerTrojanActivity::class.java)
            EConfigType.WIREGUARD.value -> Intent(this, ServerWireguardActivity::class.java)
            EConfigType.HYSTERIA2.value -> Intent(this, ServerHysteria2Activity::class.java)
            EConfigType.ANYTLS.value -> Intent(this, ServerAnytlsActivity::class.java)
            EConfigType.AMNEZIAWG.value -> Intent(this, ServerAmneziawgActivity::class.java)
            EConfigType.AETHER.value -> Intent(this, ServerAetherActivity::class.java)
            EConfigType.MIERU.value -> Intent(this, ServerMieruActivity::class.java)
            EConfigType.PSIPHON.value -> Intent(this, ServerPsiphonActivity::class.java)
            EConfigType.TOR.value -> Intent(this, ServerTorActivity::class.java)
            EConfigType.IKEV2.value -> Intent(this, ServerIkev2Activity::class.java)
            else -> Intent(this, ServerHttpActivity::class.java).apply {
                putExtra("createConfigType", createConfigType)
            }
        }.apply {
            val selectedGroupId = mainViewModel.uiState.value.selectedGroupId
            putExtra(
                "subscriptionId",
                if (com.aras.client.handler.FreeSubManager.isFreeSubId(selectedGroupId)) {
                    AppConfig.DEFAULT_SUBSCRIPTION_ID
                } else {
                    selectedGroupId
                }
            )
        }
        profileEditorLauncher.launch(intent)
    }

    private fun importClipboard() {
        try {
            val text = Utils.getClipboard(this)
            mainViewModel.onAction(MainAction.ImportBatchConfig(text))
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to import config from clipboard", e)
        }
    }

    private fun importConfigLocal() {
        launchFileChooser { uri ->
            if (uri == null) return@launchFileChooser
            try {
                val text = contentResolver.openInputStream(uri)
                    ?.use { BoundedInput.readText(it, MAX_CONFIG_IMPORT_BYTES) }
                if (text != null) {
                    mainViewModel.onAction(MainAction.ImportBatchConfig(text))
                } else {
                    toastError(R.string.toast_failure)
                }
            } catch (e: Exception) {
                LogUtil.e(AppConfig.TAG, "Failed to read content from URI", e)
                toastError(R.string.toast_failure)
            }
        }
    }

    /** Pending bytes of a Protected .arasc waiting for the password dialog. */
    @Volatile private var pendingArascBytes: ByteArray? = null

    private fun importArascFile() {
        launchFileChooser { uri ->
            if (uri == null) return@launchFileChooser
            lifecycleScope.launch(Dispatchers.IO) {
                try {
                    val data = contentResolver.openInputStream(uri)
                        ?.use { BoundedInput.readBytes(it, MAX_ARASC_IMPORT_BYTES) }
                    if (data == null) {
                        withContext(Dispatchers.Main) { toastError(R.string.toast_failure) }
                        return@launch
                    }
                    withContext(Dispatchers.Main) { handleArascAttempt(data, null) }
                } catch (e: Exception) {
                    LogUtil.e(AppConfig.TAG, "Failed to read .arasc file", e)
                    withContext(Dispatchers.Main) { toastError(R.string.toast_failure) }
                }
            }
        }
    }

    /** Runs one import attempt with the given password and routes the outcome. */
    private fun handleArascAttempt(bytes: ByteArray, password: CharArray?) {
        LogUtil.i(AppConfig.TAG, "arasc: attempt start, bytes=${bytes.size}, pw=${password != null}")
        lifecycleScope.launch(Dispatchers.IO) {
            val attempt = try {
                ArasExportImportManager.tryImport(bytes, password)
            } finally {
                password?.fill('\u0000')
            }
            when (attempt) {
                is ArasExportImportManager.ImportAttempt.NeedPassword -> {
                    pendingArascBytes = bytes
                    withContext(Dispatchers.Main) {
                        composeDialogHolder.error = false
                        composeDialogHolder.show = true
                    }
                }
                is ArasExportImportManager.ImportAttempt.WrongPassword -> {
                    pendingArascBytes = bytes
                    withContext(Dispatchers.Main) {
                        // Keep the dialog open with an error hint so the user
                        // can retry without picking the file again.
                        composeDialogHolder.error = true
                        composeDialogHolder.show = true
                    }
                }
                is ArasExportImportManager.ImportAttempt.Done -> {
                    pendingArascBytes = null
                    withContext(Dispatchers.Main) {
                        composeDialogHolder.show = false
                        mainViewModel.onAction(MainAction.RefreshGroups)
                        toastSuccess(getString(R.string.arasc_import_success, attempt.imported))
                        composeDialogHolder.note = attempt.note
                    }
                }
                is ArasExportImportManager.ImportAttempt.Error -> {
                    pendingArascBytes = null
                    withContext(Dispatchers.Main) {
                        composeDialogHolder.show = false
                        toastError(
                            when (attempt.error) {
                                ArasExportImportManager.ImportError.NOT_ARASC ->
                                    R.string.arasc_err_not_arasc
                                ArasExportImportManager.ImportError.UNSUPPORTED_VERSION ->
                                    R.string.arasc_err_version
                                ArasExportImportManager.ImportError.CORRUPTED ->
                                    R.string.arasc_err_integrity
                                ArasExportImportManager.ImportError.EMPTY ->
                                    R.string.arasc_err_empty
                            }
                        )
                    }
                }
            }
        }
    }

    private fun importArascWithPassword(password: String) {
        val bytes = pendingArascBytes
        if (bytes == null) {
            LogUtil.w(AppConfig.TAG, "arasc: OK tapped with no pending file — dialog dismissed")
            composeDialogHolder.show = false
            return
        }
        // Keep the dialog open during the decryption attempt; it closes on
        // success or re-prompts with an error on wrong password.
        handleArascAttempt(bytes, password.toCharArray())
    }

    /** Compose dialog state exposed from the activity to ScreenContent. */
    private class ArascDialogState {
        var show by androidx.compose.runtime.mutableStateOf(false)
        var error by androidx.compose.runtime.mutableStateOf(false)
        var note by androidx.compose.runtime.mutableStateOf<String?>(null)
    }
    private val composeDialogHolder = ArascDialogState()

    private fun editServer(guid: String, profile: ProfileItem) {
        if (ArasExportImportManager.isProtected(guid)) {
            toastError(R.string.protected_config_hidden)
            return
        }
        if (!profile.configType.hasEditor) {
            // Import-only protocols have no editor. Falling through to
            // ServerHttpActivity would save the profile back as an HTTP proxy.
            toastError(getString(R.string.no_editor_for_protocol, profile.configType.name))
            return
        }
        val activityClass = when (profile.configType) {
            EConfigType.CUSTOM -> ServerCustomConfigActivity::class.java
            EConfigType.POLICYGROUP -> ServerGroupActivity::class.java
            EConfigType.PROXYCHAIN -> ServerProxyChainActivity::class.java
            EConfigType.VMESS -> ServerVmessActivity::class.java
            EConfigType.VLESS -> ServerVlessActivity::class.java
            EConfigType.SHADOWSOCKS -> ServerShadowsocksActivity::class.java
            EConfigType.SOCKS -> ServerSocksActivity::class.java
            EConfigType.HTTP -> ServerHttpActivity::class.java
            EConfigType.TROJAN -> ServerTrojanActivity::class.java
            EConfigType.WIREGUARD -> ServerWireguardActivity::class.java
            EConfigType.HYSTERIA2 -> ServerHysteria2Activity::class.java
            EConfigType.ANYTLS -> ServerAnytlsActivity::class.java
            EConfigType.AMNEZIAWG -> ServerAmneziawgActivity::class.java
            EConfigType.AETHER -> ServerAetherActivity::class.java
            EConfigType.MIERU -> ServerMieruActivity::class.java
            EConfigType.PSIPHON -> ServerPsiphonActivity::class.java
            EConfigType.TOR -> ServerTorActivity::class.java
            EConfigType.IKEV2 -> ServerIkev2Activity::class.java
            else -> ServerHttpActivity::class.java
        }
        val intent = Intent(this, activityClass).apply {
            putExtra("guid", guid)
            putExtra("isRunning", mainViewModel.uiState.value.isRunning)
            putExtra("createConfigType", profile.configType.value)
            putExtra("subscriptionId", mainViewModel.uiState.value.selectedGroupId)
        }
        profileEditorLauncher.launch(intent)
    }

    private fun setSelectServer(guid: String) {
        val selected = mainViewModel.uiState.value.selectedGuid
        if (guid != selected) {
            mainViewModel.updateSelectedGuid(guid)
            LauncherManager.restartService(this)
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BUTTON_B) {
            moveTaskToBack(false)
            return true
        }
        return super.onKeyDown(keyCode, event)
    }
}

/** Upper bounds for picked or opened import files so a huge file cannot exhaust the heap. */
private const val MAX_ARASC_IMPORT_BYTES = 16 * 1024 * 1024
private const val MAX_CONFIG_IMPORT_BYTES = 8 * 1024 * 1024
