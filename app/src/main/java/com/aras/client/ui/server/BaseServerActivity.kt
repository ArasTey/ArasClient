package com.aras.client.ui.server

import android.os.Bundle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.aras.client.AppConfig
import com.aras.client.AppConfig.REALITY
import com.aras.client.AppConfig.TLS
import com.aras.client.R
import com.aras.client.core.EchOutbound
import com.aras.client.dto.entities.ProfileItem
import com.aras.client.enums.EConfigType
import com.aras.client.enums.NetworkType
import com.aras.client.extension.toast
import com.aras.client.extension.toastSuccess
import com.aras.client.fmt.AetherFmt
import com.aras.client.handler.AngConfigManager
import com.aras.client.handler.CertificateFingerprintManager
import com.aras.client.handler.MmkvManager
import com.aras.client.ui.base.BaseComponentActivity
import com.aras.client.ui.compose.AppTopBar
import com.aras.client.ui.compose.DeleteConfirmDialog
import com.aras.client.ui.compose.FormActionButton
import com.aras.client.ui.compose.FormDropdownField
import com.aras.client.ui.compose.FormSection
import com.aras.client.ui.compose.FormTextField
import com.aras.client.ui.compose.GlassBackground
import com.aras.client.ui.compose.LocalGlassPalette
import com.aras.client.ui.compose.NavigationBarsSpacer
import com.aras.client.ui.compose.SettingsSwitchItem
import com.aras.client.ui.compose.verticalScrollbar
import com.aras.client.util.FreePort
import com.aras.client.util.JsonUtil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

abstract class BaseServerActivity : BaseComponentActivity() {

    protected abstract val serverConfigType: EConfigType

    protected val editGuid by lazy { intent.getStringExtra("guid").orEmpty() }
    protected val isRunning by lazy {
        intent.getBooleanExtra("isRunning", false)
                && editGuid.isNotEmpty()
                && editGuid == MmkvManager.getSelectServer()
    }
    protected val subscriptionId by lazy { intent.getStringExtra("subscriptionId") }

    protected lateinit var initialConfig: ProfileItem

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val existingConfig = MmkvManager.decodeServerConfig(editGuid)
        initialConfig = existingConfig ?: ProfileItem.create(serverConfigType)
    }

    @Composable
    protected fun rememberFieldOptions(): FieldOptions =
        FieldOptions(
            networkOptions = stringArrayResource(R.array.networks).toList(),
            tcpHeaderOptions = stringArrayResource(R.array.header_type_tcp).toList(),
            kcpHeaderOptions = stringArrayResource(R.array.header_type_kcp_and_quic).toList(),
            grpcModeOptions = stringArrayResource(R.array.mode_type_grpc).toList(),
            xhttpModeOptions = stringArrayResource(R.array.xhttp_mode).toList(),
            streamSecurityOptions = stringArrayResource(R.array.streamsecurityxs).toList(),
            uTlsOptions = stringArrayResource(R.array.streamsecurity_utls).toList(),
            alpnOptions = stringArrayResource(R.array.streamsecurity_alpn).toList(),
            browserDialerOptions = stringArrayResource(R.array.browser_dialer_mode_value).toList()
        )

    data class FieldOptions(
        val networkOptions: List<String>,
        val tcpHeaderOptions: List<String>,
        val kcpHeaderOptions: List<String>,
        val grpcModeOptions: List<String>,
        val xhttpModeOptions: List<String>,
        val streamSecurityOptions: List<String>,
        val uTlsOptions: List<String>,
        val alpnOptions: List<String>,
        val browserDialerOptions: List<String>
    ) {
        fun headerOptionsFor(network: String): List<String>? = when (network) {
            NetworkType.TCP.type -> tcpHeaderOptions
            NetworkType.KCP.type -> kcpHeaderOptions
            else -> null
        }
    }

    @Composable
    protected fun CommonBasicFields(
        state: ServerUiState
    ) {
        FormSection(title = stringResource(R.string.server_section_basic)) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                FormTextField(
                    stringResource(R.string.server_lab_remarks),
                    state.remarks,
                    { state.remarks = it }
                )
                if (!state.configType.isCarrierOnly) {
                    FormTextField(
                        stringResource(R.string.server_lab_address),
                        state.address,
                        { state.address = it }
                    )
                    FormTextField(
                        stringResource(R.string.server_lab_port),
                        state.port,
                        { state.port = it },
                        keyboardType = KeyboardType.Number
                    )
                }
            }
        }
    }

    @Composable
    protected fun CommonNetworkFields(
        state: ServerUiState,
        options: FieldOptions
    ) {
        FormSection(title = stringResource(R.string.aether_group_transport)) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            FormDropdownField(
                stringResource(R.string.server_lab_network),
                state.network,
                options.networkOptions,
                { network ->
                    if (network != state.network) {
                        val headers = options.headerOptionsFor(network)
                        if (headers != null && state.headerType !in headers) state.headerType = "none"
                        state.network = network
                    }
                }
            )

            val headerOptions = when (state.network) {
                NetworkType.GRPC.type -> options.grpcModeOptions
                NetworkType.XHTTP.type -> options.xhttpModeOptions
                else -> options.headerOptionsFor(state.network).orEmpty()
            }
            if (headerOptions.size > 1) {
                FormDropdownField(
                    stringResource(
                        when (state.network) {
                            NetworkType.GRPC.type -> R.string.server_lab_mode_type
                            NetworkType.XHTTP.type -> R.string.server_lab_xhttp_mode
                            else -> R.string.server_lab_head_type
                        }
                    ),
                    when (state.network) {
                        NetworkType.GRPC.type -> state.mode
                        NetworkType.XHTTP.type -> state.xhttpMode
                        else -> state.headerType
                    },
                    headerOptions,
                    {
                        when (state.network) {
                            NetworkType.GRPC.type -> state.mode = it
                            NetworkType.XHTTP.type -> state.xhttpMode = it
                            else -> state.headerType = it
                        }
                    }
                )
            }

            FormTextField(
                stringResource(
                    when (state.network) {
                        NetworkType.TCP.type,
                        NetworkType.HTTP_UPGRADE.type,
                        NetworkType.XHTTP.type,
                        NetworkType.H2.type -> R.string.server_lab_request_host_http

                        NetworkType.WS.type -> R.string.server_lab_request_host_ws
                        NetworkType.GRPC.type -> R.string.server_lab_request_host_grpc
                        else -> R.string.server_lab_request_host6
                    }
                ),
                if (state.network == NetworkType.GRPC.type) state.authority else state.host,
                { if (state.network == NetworkType.GRPC.type) state.authority = it else state.host = it }
            )

            if (state.network != NetworkType.KCP.type) {
                FormTextField(
                    stringResource(
                        when (state.network) {
                            NetworkType.WS.type -> R.string.server_lab_path_ws
                            NetworkType.HTTP_UPGRADE.type -> R.string.server_lab_path_httpupgrade
                            NetworkType.XHTTP.type -> R.string.server_lab_path_xhttp
                            NetworkType.H2.type -> R.string.server_lab_path_h2
                            NetworkType.GRPC.type -> R.string.server_lab_path_grpc
                            else -> R.string.server_lab_path
                        }
                    ),
                    if (state.network == NetworkType.GRPC.type) state.serviceName else state.path,
                    { if (state.network == NetworkType.GRPC.type) state.serviceName = it else state.path = it }
                )
            }

            if (state.network == NetworkType.XHTTP.type) {
                FormTextField(
                    stringResource(R.string.server_lab_xhttp_extra),
                    state.xhttpExtra,
                    { state.xhttpExtra = it }
                )
            }
            if (state.network == NetworkType.XDRIVE.type) {
                FormTextField(
                    stringResource(R.string.server_lab_xdrive_service),
                    state.xdriveService,
                    { state.xdriveService = it }
                )
                FormTextField(
                    stringResource(R.string.server_lab_xdrive_folder),
                    state.xdriveRemoteFolder,
                    { state.xdriveRemoteFolder = it }
                )
                FormTextField(
                    stringResource(R.string.server_lab_xdrive_secrets),
                    state.xdriveSecrets,
                    { state.xdriveSecrets = it }
                )
                FormTextField(
                    stringResource(R.string.server_lab_xdrive_extra),
                    state.xdriveExtra,
                    { state.xdriveExtra = it }
                )
            }
            if (state.network == NetworkType.KCP.type) {
                FormTextField(
                    stringResource(R.string.server_lab_path_kcp),
                    state.seed,
                    { state.seed = it }
                )
                FormTextField(
                    stringResource(R.string.server_lab_kcp_mtu),
                    state.kcpMtu,
                    { state.kcpMtu = it },
                    keyboardType = KeyboardType.Number
                )
                FormTextField(
                    stringResource(R.string.server_lab_kcp_tti),
                    state.kcpTti,
                    { state.kcpTti = it },
                    keyboardType = KeyboardType.Number
                )
            }
            FormTextField(
                stringResource(R.string.server_lab_final_mask),
                state.finalMask,
                { state.finalMask = it }
            )
            CommonDialModeField(state)
            if (state.network == NetworkType.WS.type || state.network == NetworkType.XHTTP.type) {
                FormDropdownField(
                    stringResource(R.string.server_lab_browser_dialer),
                    state.browserDialerMode,
                    options.browserDialerOptions,
                    { state.browserDialerMode = it }
                )
            }
        }
        }
    }

    /** dialMode goes to streamSettings.sockopt, so every protocol offers it. */
    @Composable
    protected fun CommonDialModeField(state: ServerUiState) {
        FormDropdownField(
            label = stringResource(R.string.server_lab_dial_mode),
            value = state.dialMode,
            options = stringArrayResource(R.array.dial_mode_presets).toList(),
            onValueChange = { state.dialMode = it },
            editable = true,
            defaultOption = stringResource(R.string.preset_default),
        )
    }

    @Composable
    protected fun CommonStreamSecurityFields(
        state: ServerUiState,
        options: FieldOptions,
        scope: CoroutineScope,
        buildProfileItem: () -> ProfileItem
    ) {
        val context = LocalContext.current
        FormSection(title = stringResource(R.string.server_section_security)) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            FormDropdownField(
                stringResource(R.string.server_lab_stream_security),
                state.streamSecurity,
                options.streamSecurityOptions,
                { state.streamSecurity = it }
            )

            if (state.streamSecurity.isBlank()) {
                return@Column
            }

            FormTextField(
                stringResource(R.string.server_lab_sni),
                state.sni,
                { state.sni = it }
            )
            FormDropdownField(
                stringResource(R.string.server_lab_stream_fingerprint),
                state.fingerPrint,
                options.uTlsOptions,
                { state.fingerPrint = it }
            )

            if (state.streamSecurity == TLS) {
                SettingsSwitchItem(
                    title = stringResource(R.string.server_lab_allow_insecure),
                    checked = state.allowInsecure,
                    onCheckedChange = { state.allowInsecure = it }
                )
                FormDropdownField(
                    stringResource(R.string.server_lab_stream_alpn),
                    state.alpn,
                    options.alpnOptions,
                    { state.alpn = it }
                )
                FormTextField(
                    stringResource(R.string.server_lab_cipher_suites),
                    state.cipherSuites,
                    { state.cipherSuites = it }
                )
                FormTextField(
                    stringResource(R.string.server_lab_ech_config_list),
                    state.echConfigList,
                    { state.echConfigList = it }
                )
                FormTextField(
                    stringResource(R.string.server_lab_ech_outbound),
                    state.echOutbound,
                    { state.echOutbound = it }
                )
                FormTextField(
                    stringResource(R.string.server_lab_verify_peer_cert_by_name),
                    state.verifyPeerCertByName,
                    { state.verifyPeerCertByName = it }
                )
                FormTextField(
                    stringResource(R.string.server_lab_pinned_ca256),
                    state.pinnedCA256,
                    { state.pinnedCA256 = it }
                )
                FormActionButton(
                    label = stringResource(R.string.pinned_ca256_action_fetch),
                    onClick = {
                        if (state.address.isBlank()) {
                            context.toast(R.string.server_lab_address)
                            return@FormActionButton
                        }
                        if (
                            state.configType != EConfigType.HYSTERIA2 &&
                            (state.port.toIntOrNull() ?: 0) <= 0
                        ) {
                            context.toast(R.string.server_lab_port)
                            return@FormActionButton
                        }
                        val temp = buildProfileItem()
                        scope.launch {
                            state.isFetchingCert = true
                            try {
                                val sha256 = withContext(Dispatchers.IO) {
                                    CertificateFingerprintManager.fetchForManualFill(temp)
                                }
                                if (sha256.isNullOrBlank()) {
                                    context.toast(R.string.toast_fetch_cert_sha256_failed)
                                } else {
                                    state.pinnedCA256 = sha256
                                    context.toastSuccess(R.string.toast_fetch_cert_sha256_success)
                                }
                            } finally {
                                state.isFetchingCert = false
                            }
                        }
                    },
                    enabled = !state.isFetchingCert,
                    loading = state.isFetchingCert,
                    modifier = Modifier.padding(start = 16.dp)
                )
            } else if (state.streamSecurity == REALITY) {
                FormTextField(
                    stringResource(R.string.server_lab_public_key),
                    state.publicKeyReality,
                    { state.publicKeyReality = it }
                )
                FormTextField(
                    stringResource(R.string.server_lab_short_id),
                    state.shortId,
                    { state.shortId = it }
                )
                FormTextField(
                    stringResource(R.string.server_lab_spider_x),
                    state.spiderX,
                    { state.spiderX = it }
                )
                FormTextField(
                    stringResource(R.string.server_lab_mldsa65_verify),
                    state.mldsa65Verify,
                    { state.mldsa65Verify = it }
                )
            }
        }
        }
    }

    /**
     * Whether the name field has to be filled. An editor that can describe the
     * profile itself turns this off and names a blank one in [nameProfile].
     */
    protected open val remarksRequired: Boolean get() = true

    protected open fun validateBasicConfig(state: ServerUiState): Boolean {
        if (remarksRequired && state.remarks.isBlank()) {
            toast(R.string.server_lab_remarks)
            return false
        }
        // A Psiphon or Tor profile carries its endpoint in the core's own carrier:
        // there is no server address or port to ask for.
        if (state.configType.isCarrierOnly) return true
        if (state.address.isBlank()) {
            toast(R.string.server_lab_address)
            return false
        }
        if (
            state.configType != EConfigType.HYSTERIA2 &&
            (state.port.toIntOrNull() ?: 0) <= 0
        ) {
            toast(R.string.server_lab_port)
            return false
        }
        return true
    }

    protected open fun validateProtocolConfig(config: ProfileItem): Boolean = true

    /**
     * Names a profile the user left nameless. Runs only after every check passed,
     * so a save that is refused never writes a made-up name into the field.
     */
    protected open fun nameProfile(state: ServerUiState, config: ProfileItem) {}

    /**
     * Refuses a Psiphon or Tor profile the core would not take. The carrier runs
     * alone, so only its own carrier settings can be wrong.
     */
    protected fun validateCarrierConfig(config: ProfileItem): Boolean {
        when (AetherFmt.normalize(config)) {
            null -> return true
            AetherFmt.Problem.INVALID_REGION -> toast(R.string.server_lab_carrier_region_bad)
            AetherFmt.Problem.INVALID_LISTEN_PORT -> toast(R.string.server_lab_aether_listen_port_bad)
            AetherFmt.Problem.TOR_BRIDGES_MISSING -> toast(R.string.server_lab_aether_tor_bridges_missing)
            else -> toast(R.string.toast_config_file_invalid)
        }
        return false
    }

    /**
     * A listen port for a carrier that runs on its own: free right now, and away
     * from every port another profile names as well as the app's own listeners.
     * The aether core can take the ports right after a profile's listener for
     * the carriers around its tunnel, so those count as taken too.
     */
    protected fun pickCarrierListenPort(): String {
        val taken = buildSet {
            add(AppConfig.PORT_SOCKS.toInt())
            add(AppConfig.PORT_AETHER_SOCKS.toInt())
            add(AppConfig.PORT_MIERU_SOCKS.toInt())
            add(AppConfig.PORT_LOCAL_DNS.toInt())
            MmkvManager.decodeAllServerList().forEach { guid ->
                val port = MmkvManager.decodeServerConfig(guid)
                    ?.aetherListenPort?.trim()?.toIntOrNull() ?: return@forEach
                for (offset in 0..AppConfig.AETHER_EXIT_IN_PORT_OFFSET) add(port + offset)
            }
        }
        return FreePort.pick(taken).toString()
    }

    /**
     * [name] with a number on the end when this group already has a profile of that
     * name. A generated name describes the profile instead of inventing a word, so
     * two profiles saved with the same settings would otherwise carry one name.
     */
    protected fun uniqueRemarks(name: String): String {
        val taken = MmkvManager.decodeServerList(subscriptionId.orEmpty())
            .filter { it != editGuid }
            .mapNotNull { MmkvManager.decodeServerConfig(it)?.remarks }
            .toSet()
        if (name !in taken) return name
        var index = 2
        while ("$name $index" in taken) index++
        return "$name $index"
    }

    protected open fun validateCommonConfig(config: ProfileItem): Boolean {

        if (config.password.isNullOrBlank()) {
            if (config.configType == EConfigType.VMESS ||
                config.configType == EConfigType.VLESS
            ) {
                toast(R.string.server_lab_id)
                return false
            }

            if (config.configType == EConfigType.TROJAN ||
                config.configType == EConfigType.SHADOWSOCKS ||
                config.configType == EConfigType.HYSTERIA2 ||
                config.configType == EConfigType.ANYTLS
            ) {
                toast(R.string.server_lab_id3)
                return false
            }
        }

        if (
            config.configType == EConfigType.TROJAN &&
            config.security.isNullOrBlank()
        ) {
            toast(R.string.server_lab_stream_security)
            return false
        }
        if (!config.xhttpExtra.isNullOrBlank() && JsonUtil.parseString(config.xhttpExtra) == null) {
            toast(R.string.server_lab_xhttp_extra)
            return false
        }
        if (!config.finalMask.isNullOrBlank() && JsonUtil.parseString(config.finalMask) == null) {
            toast(R.string.server_lab_final_mask)
            return false
        }
        // The ECH outbound is an outbound JSON object with a tag of its own, used with echConfigList
        val echOutboundError = when (EchOutbound.validate(config)) {
            null -> null
            EchOutbound.Error.INVALID_JSON -> R.string.server_lab_ech_outbound
            EchOutbound.Error.NEEDS_ECH_CONFIG_LIST -> R.string.toast_ech_outbound_needs_ech_config_list
            EchOutbound.Error.INVALID_TAG -> R.string.toast_ech_outbound_invalid_tag
        }
        if (echOutboundError != null) {
            toast(echOutboundError)
            return false
        }
        return true
    }

    protected fun saveServer(state: ServerUiState): Boolean {
        if (!validateBasicConfig(state)) return false
        val config = state.toProfileItem(initialConfig)
        if (!validateCommonConfig(config)) return false
        if (!validateProtocolConfig(config)) return false
        nameProfile(state, config)

        config.description = AngConfigManager.generateDescription(config)
        if (config.subscriptionId.isEmpty() && !subscriptionId.isNullOrEmpty()) {
            config.subscriptionId = subscriptionId.orEmpty()
        }
        val savedGuid = MmkvManager.encodeServerConfig(editGuid, config)
        toastSuccess(R.string.toast_success)
        ProfileEditorResult.run {
            finishSaved(savedGuid, isRunning)
        }
        return true
    }

    @Composable
    protected fun ServerEditorScaffold(
        title: String,
        onSaveClick: () -> Unit,
        content: @Composable ColumnScope.() -> Unit
    ) {
        var showDeleteDialog by rememberSaveable { mutableStateOf(false) }
        val scrollState = rememberScrollState()
        Box(modifier = Modifier.fillMaxSize()) {
            // The Glass theme paints its own ambient wallpaper behind every
            // screen in AppTheme, so only the other themes draw the old backdrop.
            if (!LocalGlassPalette.current.isLiquid) {
                GlassBackground(Modifier.matchParentSize())
            }
            Scaffold(
                containerColor = Color.Transparent,
                contentWindowInsets = WindowInsets(0),
                topBar = {
                    AppTopBar(
                        title = title,
                        onBackClick = { finish() },
                        actions = {
                            if (editGuid.isNotEmpty() && !isRunning) {
                                IconButton(onClick = { showDeleteDialog = true }) {
                                    Icon(
                                        painterResource(R.drawable.ic_delete_24dp),
                                        stringResource(R.string.acc_delete)
                                    )
                                }
                            }
                            IconButton(onClick = onSaveClick) {
                                Icon(
                                    painterResource(R.drawable.ic_fab_check),
                                    stringResource(R.string.acc_save)
                                )
                            }
                        }
                    )
                }
            ) { innerPadding ->
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .consumeWindowInsets(innerPadding)
                        .imePadding()
                        .verticalScroll(scrollState)
                        .verticalScrollbar(scrollState)
                        .padding(bottom = 36.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    content()
                    NavigationBarsSpacer()
                }
            }
        }
        if (showDeleteDialog) {
            DeleteConfirmDialog(
                message = stringResource(R.string.confirm_delete_profile),
                onConfirm = {
                    showDeleteDialog = false
                    deleteServer(editGuid)
                },
                onDismiss = { showDeleteDialog = false }
            )
        }
    }

    protected fun deleteServer(guid: String) {
        if (guid.isEmpty() || guid == MmkvManager.getSelectServer()) {
            toast(R.string.toast_action_not_allowed)
            return
        }
        MmkvManager.removeServer(guid)
        ProfileEditorResult.run {
            finishDeleted(guid)
        }
    }
}
