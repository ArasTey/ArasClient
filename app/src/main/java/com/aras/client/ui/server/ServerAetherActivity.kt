package com.aras.client.ui.server

import android.app.Activity
import android.content.Context
import android.net.VpnService
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.aras.client.core.aether.AetherCore
import com.aras.client.core.aether.AetherCoreManager
import com.aras.client.core.aether.AetherScanner
import com.aras.client.core.aether.AetherSniMode
import com.aras.client.core.aether.AetherSniTester
import com.aras.client.core.aether.AetherIdentityManager
import com.aras.client.core.aether.MasqueSniManager
import com.aras.client.core.aether.SniFamilyResult
import com.aras.client.core.aether.SniTestResult
import com.aras.client.enums.AetherAccessMethod
import com.aras.client.enums.AetherIpVersion
import com.aras.client.enums.AetherOpener
import com.aras.client.enums.AetherProtocol
import com.aras.client.enums.AetherPsiphon
import com.aras.client.enums.AetherPsiphonCdnSet
import com.aras.client.enums.AetherTor
import com.aras.client.enums.AetherTransport
import com.aras.client.fmt.AetherFmt
import com.aras.client.util.LogUtil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import com.aras.client.AppConfig
import com.aras.client.R
import com.aras.client.dto.AetherEndpoint
import com.aras.client.dto.entities.ProfileItem
import com.aras.client.extension.nullIfBlank
import com.aras.client.extension.toast
import com.aras.client.extension.toastError
import com.aras.client.extension.toastSuccess
import com.aras.client.enums.EConfigType
import com.aras.client.handler.MmkvManager
import com.aras.client.ui.compose.CollapsiblePreferenceGroupHeader
import com.aras.client.ui.compose.FormActionButton
import com.aras.client.ui.compose.FormActionStyle
import com.aras.client.ui.compose.FormCard
import com.aras.client.ui.compose.FormCheckboxRow
import com.aras.client.ui.compose.FormDialogTextField
import com.aras.client.ui.compose.FormDivider
import com.aras.client.ui.compose.FormDropdownField
import com.aras.client.ui.compose.FormLogPanel
import com.aras.client.ui.compose.FormNoteText
import com.aras.client.ui.compose.FormNoteTone
import com.aras.client.ui.compose.FormSection
import com.aras.client.ui.compose.FormSectionHeader
import com.aras.client.ui.compose.FormTextField
import com.aras.client.ui.compose.FormToggleField
import com.aras.client.ui.compose.LocalGlassPalette
import com.aras.client.ui.compose.appDialogContainerColor
import com.aras.client.ui.compose.appDialogModifier
import com.aras.client.ui.compose.appDialogShape
import com.aras.client.ui.compose.matteSurface
import java.util.Locale

/**
 * The WARP key work of the Aether editor: what identity the protocol holds, and the
 * one-shot jobs (register, scan) that change it.
 *
 * Hoisted out of the identity card so the screen itself can start a quiet
 * registration on entry and wait for it when the user asks to create a profile
 * without a key. Every job runs on the IO dispatcher and publishes its busy state,
 * fresh identity and (for manual jobs) log lines back to the UI thread.
 */
@Stable
private class AetherKeyController(
    private val context: Context,
    initialProtocol: AetherProtocol,
) {
    var protocol by mutableStateOf(initialProtocol)
        private set
    var identity by mutableStateOf(AetherIdentityManager.status(context, initialProtocol))
        private set
    var busy by mutableStateOf<String?>(null)
        private set
    val log = mutableStateListOf<String>()
    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    val hasKey: Boolean get() = identity.primary != null

    /** Switches which protocol's identity is reported; a running job keeps its own label. */
    fun onProtocol(next: AetherProtocol) {
        if (next == protocol) return
        protocol = next
        identity = AetherIdentityManager.status(context, next)
        if (busy == null) log.clear()
    }

    fun refresh() {
        identity = AetherIdentityManager.status(context, protocol)
    }

    /**
     * Runs a one-shot core job. Returns false when another job already holds the
     * core, in which case nothing is started and no callback fires.
     *
     * @param silent when true nothing is written to the on-screen log (the automatic
     *   key fetch fails without disturbing the screen)
     * @param block the job; returns true when it reached its goal
     */
    fun runOneShot(
        scope: CoroutineScope,
        label: String,
        silent: Boolean,
        block: ((String) -> Unit) -> Boolean,
        onDone: ((Boolean) -> Unit)? = null,
    ): Boolean {
        if (busy != null) return false
        busy = label
        if (!silent) log.clear()
        scope.launch(Dispatchers.IO) {
            var ok = false
            try {
                ok = block { line ->
                    LogUtil.d(AppConfig.TAG, "AetherCore: $label | $line")
                    if (!silent) main.post { log.add(line) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LogUtil.e(AppConfig.TAG, "AetherCore: $label failed", e)
                if (!silent) main.post { log.add(e.message ?: e.javaClass.simpleName) }
            }
            withContext(Dispatchers.Main) {
                identity = AetherIdentityManager.status(context, protocol)
                busy = null
                onDone?.invoke(ok)
            }
        }
        return true
    }

    /** Registers a new WARP key for the given profile; see [AetherIdentityManager.renew]. */
    fun renew(
        scope: CoroutineScope,
        label: String,
        silent: Boolean,
        profile: () -> ProfileItem,
        onDone: ((Boolean) -> Unit)? = null,
    ): Boolean {
        // Snapshot the profile on the caller's (main) thread before the job
        // reads editor state from the IO thread.
        val target = profile()
        return runOneShot(scope, label, silent, { onLine ->
            AetherIdentityManager.renew(context, target, onLine) != null
        }, onDone)
    }
}

/**
 * Editor for an Aether profile.
 *
 * Field names and values follow the aether core's own, so a link or a .arasc file
 * moves between ArasClient, the Aether app and PattNG unchanged.
 *
 * gool and mim are the core's two-hop tunnels and lower to a WireGuard profile here;
 * Psiphon and Tor are the daemon's runtime and are not offered, because ArasClient
 * runs the gateway in-process rather than spawning the aether binary.
 */
class ServerAetherActivity : BaseServerActivity() {

    override val serverConfigType: EConfigType = EConfigType.AETHER

    @Composable
    override fun ScreenContent() {
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        val uiState = rememberSaveable(saver = ServerUiState.Saver) {
            ServerUiState.from(initialConfig = initialConfig)
        }.apply {
            configType = EConfigType.AETHER
        }

        val protocol = AetherProtocol.fromString(uiState.aetherProtocol)
        val carrierOnly = AetherPsiphon.fromString(uiState.aetherPsiphon) == AetherPsiphon.ONLY ||
            AetherTor.fromString(uiState.aetherTor) == AetherTor.ONLY
        val hasCommand = uiState.aetherCommand.isNotBlank()
        val needsKey = !carrierOnly && !hasCommand
        val keyLabel = stringResource(R.string.server_lab_aether_new_key)

        val keys = remember { AetherKeyController(context.applicationContext, protocol) }
        var askForKey by remember { mutableStateOf(false) }
        var waitingForKey by remember { mutableStateOf(false) }
        var accessGranted by remember { mutableStateOf(false) }
        var pendingConsent by remember { mutableStateOf(false) }
        // One quiet attempt per protocol per visit, never repeated on every keystroke.
        var autoTried by rememberSaveable(protocol) { mutableStateOf(false) }

        LaunchedEffect(protocol) { keys.onProtocol(protocol) }

        val vpnAccess = rememberLauncherForActivityResult(
            ActivityResultContracts.StartActivityForResult()
        ) { result ->
            if (result.resultCode == Activity.RESULT_OK) accessGranted = true
        }

        // Entering Aether without a key: once the app holds VPN access, register one
        // in the background on its own. A refused access prompt or a failed
        // registration leaves the screen untouched (no dialog, no error toast); the
        // identity card's own control stays there for a manual retry.
        LaunchedEffect(protocol, needsKey) {
            keys.onProtocol(protocol)
            if (!needsKey || isRunning || autoTried) return@LaunchedEffect
            autoTried = true
            keys.refresh()
            if (keys.hasKey) return@LaunchedEffect
            if (VpnService.prepare(context) == null) {
                accessGranted = true
            } else {
                pendingConsent = true
            }
        }
        LaunchedEffect(pendingConsent) {
            if (!pendingConsent) return@LaunchedEffect
            pendingConsent = false
            val consent = VpnService.prepare(context)
            if (consent == null) {
                accessGranted = true
            } else {
                runCatching { vpnAccess.launch(consent) }.onFailure {
                    LogUtil.w(AppConfig.TAG, "AetherCore: VPN access prompt failed", it)
                }
            }
        }
        LaunchedEffect(accessGranted) {
            if (!accessGranted) return@LaunchedEffect
            accessGranted = false
            keys.refresh()
            if (needsKey && !keys.hasKey && keys.busy == null && !isRunning) {
                keys.renew(
                    scope = scope,
                    label = keyLabel,
                    silent = true,
                    profile = { uiState.toProfileItem(initialConfig) },
                )
            }
        }

        fun requestSave() {
            keys.refresh()
            if (needsKey && !keys.hasKey && !isRunning) {
                askForKey = true
            } else {
                saveServer(uiState)
            }
        }

        // A save approved through the key prompt waits for the key job to finish,
        // whether Approve started it or a quiet automatic fetch already held the core.
        LaunchedEffect(waitingForKey, keys.busy) {
            if (waitingForKey && keys.busy == null) {
                waitingForKey = false
                saveServer(uiState)
            }
        }

        // The quiet automatic fetch can finish while the prompt is still open: the
        // key the prompt was asking about now exists, so it closes and the profile
        // saves as if the key had been there from the start.
        LaunchedEffect(askForKey, keys.hasKey) {
            if (askForKey && keys.hasKey) {
                askForKey = false
                saveServer(uiState)
            }
        }

        ServerEditorScaffold(
            title = serverConfigType.toString(),
            onSaveClick = { requestSave() }
        ) {
            CommonBasicFields(uiState)

            val masqueCarrier = protocol.usesMasqueCarrier(uiState.aetherGoolClassic)
            val twoHops = protocol.twoHops
            val overHttp3 = masqueCarrier &&
                AetherTransport.fromString(uiState.aetherTransport) == AetherTransport.HTTP3

            FormSection(title = stringResource(R.string.aether_section_tunnel)) {
            // Exit node: the one profile the aether core dials out through,
            // or the direct exit. The list is the remarks of every profile
            // that has an outbound; a stale or ambiguous name still saves (a
            // state the list itself can drift into), and session startup
            // resolves it, refusing to dial through nothing.
            val exitNodeOptions = androidx.compose.runtime.remember {
                listOf("") + buildList {
                    (listOf("") + MmkvManager.decodeSubsList()).forEach { subId ->
                        MmkvManager.decodeServerList(subId).forEach { guid ->
                            MmkvManager.decodeServerConfig(guid)
                                ?.takeIf { it.configType != EConfigType.AETHER }
                                ?.let { add(it.remarks) }
                        }
                    }
                }.distinct()
            }
            FormDropdownField(
                label = stringResource(R.string.server_lab_aether_exit_node),
                value = uiState.aetherExitNode,
                options = exitNodeOptions,
                onValueChange = { uiState.aetherExitNode = it },
            )
            // The exit-node's dialMode, where what the core sends leaves Xray: the
            // freedom outbound it is built as, or a named profile's own outbound.
            FormDropdownField(
                label = stringResource(R.string.server_lab_aether_exit_dial_mode),
                value = uiState.dialMode,
                options = stringArrayResource(R.array.dial_mode_presets).toList(),
                onValueChange = { uiState.dialMode = it },
                editable = uiState.aetherExitNode.isBlank(),
                enabled = uiState.aetherExitNode.isBlank(),
                defaultOption = stringResource(R.string.preset_default),
            )
            FormDropdownField(
                label = stringResource(R.string.server_lab_aether_protocol),
                value = uiState.aetherProtocol,
                options = stringArrayResource(R.array.aether_protocols).toList(),
                onValueChange = { uiState.aetherProtocol = it },
            )
            FormDropdownField(
                label = stringResource(R.string.server_lab_aether_scan_mode),
                value = uiState.aetherScanMode,
                options = stringArrayResource(R.array.aether_scan_modes).toList(),
                onValueChange = { uiState.aetherScanMode = it },
            )
            FormDropdownField(
                label = stringResource(R.string.server_lab_aether_obfuscation),
                value = uiState.aetherObfuscation,
                options = stringArrayResource(R.array.aether_obfuscations).toList(),
                onValueChange = { uiState.aetherObfuscation = it },
            )
            FormDropdownField(
                label = stringResource(R.string.server_lab_aether_ip_version),
                value = uiState.aetherIpVersion,
                options = stringArrayResource(R.array.aether_ip_versions).toList(),
                onValueChange = { uiState.aetherIpVersion = it },
            )
            if (masqueCarrier) {
                FormDropdownField(
                    label = stringResource(R.string.server_lab_aether_transport),
                    value = uiState.aetherTransport,
                    options = stringArrayResource(R.array.aether_transports).toList(),
                    onValueChange = { uiState.aetherTransport = it },
                )
                // The ClientHello fingerprint of the core's TLS handshakes: the
                // TLS 1.2 suites of a captured client, in its order. The value
                // must stay the core's own name ("semi-python"), so the field
                // keeps the type and shows the entry's label from the arrays.
                val fingerprintEntries = stringArrayResource(R.array.aether_fingerprint_entries).toList()
                val fingerprintValues = stringArrayResource(R.array.aether_fingerprint_values).toList()
                FormDropdownField(
                    label = stringResource(R.string.server_lab_aether_fingerprint),
                    value = fingerprintEntries.getOrElse(
                        fingerprintValues.indexOf(uiState.aetherFingerprint)
                    ) { fingerprintEntries.first() },
                    options = fingerprintEntries,
                    onValueChange = { picked ->
                        fingerprintEntries.indexOf(picked).takeIf { it >= 0 }
                            ?.let { uiState.aetherFingerprint = fingerprintValues[it] }
                    },
                )

                // aether 2.5: what opens every HTTP/3 flow before the handshake.
                // Auto sends both, and the scan learns which opener a network takes.
                val openerEntries = stringArrayResource(R.array.aether_opener_entries).toList()
                val openerValues = stringArrayResource(R.array.aether_opener_values).toList()
                FormDropdownField(
                    label = stringResource(R.string.aether_opener_label),
                    value = openerEntries.getOrElse(
                        openerValues.indexOf(uiState.aetherOpener)
                    ) { openerEntries.first() },
                    options = openerEntries,
                    enabled = overHttp3,
                    supportingText = if (overHttp3) {
                        stringResource(R.string.aether_opener_hint)
                    } else {
                        stringResource(R.string.aether_needs_http3)
                    },
                    onValueChange = { picked ->
                        openerEntries.indexOf(picked).takeIf { it >= 0 }
                            ?.let { uiState.aetherOpener = openerValues[it] }
                    },
                )
                // The QUIC v2 packet is sent by default; it is the auto opener that
                // can leave it out, so the switch only means something there.
                if (overHttp3 && AetherOpener.fromString(uiState.aetherOpener) == AetherOpener.AUTO) {
                    FormToggleField(
                        label = stringResource(R.string.aether_quic_v2),
                        checked = uiState.aetherQuicV2,
                        onCheckedChange = { uiState.aetherQuicV2 = it },
                    )
                }

                // aether 2.5: the HTTP/3 handshake goes through a helper abroad and
                // the connection moves back to this line, so the exit stays there.
                FormTextField(
                    label = stringResource(R.string.aether_handshake_via_label),
                    value = uiState.aetherHandshakeVia,
                    onValueChange = { uiState.aetherHandshakeVia = it },
                    enabled = overHttp3,
                    placeholder = stringResource(R.string.aether_handshake_via_hint),
                )
                if (!overHttp3) {
                    Text(
                        stringResource(R.string.aether_handshake_via_needs_h3),
                        modifier = Modifier.padding(horizontal = 16.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                // The ClientHello is split on the HTTP/2 transport only.
                if (!overHttp3) {
                    FormToggleField(
                        label = stringResource(R.string.aether_fragment_toggle),
                        checked = uiState.aetherFragment,
                        onCheckedChange = { uiState.aetherFragment = it },
                    )
                    if (uiState.aetherFragment) {
                        FormTextField(
                            label = stringResource(R.string.aether_fragment_size),
                            value = uiState.aetherFragmentSize,
                            onValueChange = { uiState.aetherFragmentSize = it },
                        )
                        FormTextField(
                            label = stringResource(R.string.aether_fragment_delay),
                            value = uiState.aetherFragmentDelay,
                            onValueChange = { uiState.aetherFragmentDelay = it },
                        )
                        Text(
                            stringResource(R.string.aether_fragment_range),
                            modifier = Modifier.padding(horizontal = 16.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            if (twoHops) {
                // Two-hop tunnels name both gateways instead of one address/port pair.
                FormTextField(
                    stringResource(R.string.server_lab_aether_outer_hop),
                    uiState.aetherWiwOuter,
                    { uiState.aetherWiwOuter = it }
                )
                FormTextField(
                    stringResource(R.string.server_lab_aether_inner_hop),
                    uiState.aetherWiwInner,
                    { uiState.aetherWiwInner = it }
                )
                if (protocol == AetherProtocol.GOOL) {
                    // aether 2.5 moved gool's inner hop to a public NAT64, which is
                    // what gives the tunnel a different exit country. The older
                    // classic gool nests WireGuard in WireGuard and has no NAT64.
                    FormToggleField(
                        label = stringResource(R.string.aether_gool_classic),
                        checked = uiState.aetherGoolClassic,
                        onCheckedChange = { uiState.aetherGoolClassic = it },
                    )
                    if (!uiState.aetherGoolClassic) {
                        FormTextField(
                            label = stringResource(R.string.aether_nat64_label),
                            value = uiState.aetherNat64,
                            onValueChange = { uiState.aetherNat64 = it },
                            placeholder = stringResource(R.string.aether_nat64_hint),
                        )
                    }
                }
            }

            if (protocol == AetherProtocol.MASQUE) {
                FormTextField(
                    stringResource(R.string.server_lab_sni),
                    uiState.sni,
                    { uiState.sni = it }
                )
                FormTextField(
                    stringResource(R.string.server_lab_path),
                    uiState.path,
                    { uiState.path = it }
                )
            } else {
                FormTextField(
                    stringResource(R.string.server_lab_secret_key),
                    uiState.secretKey,
                    { uiState.secretKey = it }
                )
                FormTextField(
                    stringResource(R.string.server_lab_public_key),
                    uiState.publicKey,
                    { uiState.publicKey = it }
                )
                FormTextField(
                    stringResource(R.string.server_lab_preshared_key),
                    uiState.preSharedKey,
                    { uiState.preSharedKey = it }
                )
                FormTextField(
                    stringResource(R.string.server_lab_local_address),
                    uiState.localAddress,
                    { uiState.localAddress = it }
                )
                FormTextField(
                    stringResource(R.string.server_lab_reserved),
                    uiState.reserved,
                    { uiState.reserved = it }
                )
                FormTextField(
                    stringResource(R.string.server_lab_local_mtu),
                    uiState.mtu,
                    { uiState.mtu = it },
                    keyboardType = KeyboardType.Number
                )
            }

            FormTextField(
                stringResource(R.string.server_lab_aether_dns),
                uiState.aetherDns,
                { uiState.aetherDns = it }
            )
            FormTextField(
                stringResource(R.string.server_lab_aether_exit_loc),
                uiState.aetherExitLoc,
                { uiState.aetherExitLoc = it }
            )
            FormTextField(
                stringResource(R.string.server_lab_aether_listen_port),
                uiState.aetherListenPort,
                { uiState.aetherListenPort = it },
                keyboardType = KeyboardType.Number
            )

            FormTextField(
                stringResource(R.string.server_lab_aether_command),
                uiState.aetherCommand,
                { uiState.aetherCommand = it },
            )
            }

            AetherCarriersSection(uiState, scope)

            AetherAdvancedSection(uiState)

            AetherIdentitySection(uiState, keys, scope)
        }

        if (askForKey || waitingForKey) {
            AlertDialog(
                onDismissRequest = { if (!waitingForKey) askForKey = false },
                modifier = appDialogModifier(),
                shape = appDialogShape(),
                containerColor = appDialogContainerColor(),
                title = {
                    Text(
                        stringResource(
                            if (waitingForKey) R.string.aether_key_prompt_working_title
                            else R.string.aether_key_prompt_title
                        )
                    )
                },
                text = {
                    if (waitingForKey) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(12.dp))
                            Text(stringResource(R.string.aether_key_prompt_working_message))
                        }
                    } else {
                        Text(stringResource(R.string.aether_key_prompt_message))
                    }
                },
                confirmButton = {
                    if (!waitingForKey) {
                        TextButton(onClick = {
                            askForKey = false
                            waitingForKey = true
                            // Approve: register the key first, then create the
                            // profile; the effect above saves once the job ends. A
                            // registration that does not finish still leads to the
                            // profile being created, so the dialog never traps it.
                            keys.renew(
                                scope = scope,
                                label = keyLabel,
                                silent = true,
                                profile = { uiState.toProfileItem(initialConfig) },
                            )
                        }) {
                            Text(stringResource(R.string.aether_key_prompt_approve))
                        }
                    }
                },
                dismissButton = {
                    if (!waitingForKey) {
                        TextButton(onClick = {
                            askForKey = false
                            saveServer(uiState)
                        }) {
                            Text(stringResource(R.string.aether_key_prompt_reject))
                        }
                    }
                },
            )
        }
    }

    /** The tunnel path names an Aether profile that the user left nameless. */
    override val remarksRequired: Boolean get() = false

    /**
     * Aether may be saved before a gateway is named: with no address the core scans
     * for an exit when the profile runs. A gateway that is named, or either hop of
     * a two-hop tunnel, is checked by [validateProtocolConfig] through
     * [AetherFmt.normalize] so a value the core cannot dial is refused rather than
     * silently dropped at connect time.
     */
    override fun validateBasicConfig(state: ServerUiState): Boolean {
        if (state.address.isNotBlank() && state.port.toIntOrNull()?.let { it in 1..65535 } != true) {
            toast(R.string.server_lab_port)
            return false
        }
        return true
    }

    override fun nameProfile(state: ServerUiState, config: ProfileItem) {
        if (config.remarks.isBlank()) {
            config.remarks = uniqueRemarks(AetherFmt.defaultRemarks(config))
        }
    }

    /**
     * Refuses a profile the core would not take.
     *
     * Each of these builds a valid-looking config and then fails to connect, so they
     * are caught here rather than left to be discovered on a network.
     */
    override fun validateProtocolConfig(config: ProfileItem): Boolean {
        config.aetherCommand?.nullIfBlank()?.let { command ->
            if (AetherCore.ofCommand(command) == null) {
                toastError(R.string.server_lab_aether_command_bad)
                return false
            }
        }
        // The SNI selector is only meaningful on the MASQUE carriers, and the core
        // refuses anything that is not a domain name. Catch it here rather than at
        // connect time, where the core would stop on its own.
        if (AetherProtocol.fromString(config.aetherProtocol).usesMasqueCarrier(config.aetherGoolClassic)) {
            val sni = config.aetherMasqueSni?.nullIfBlank()
            val sniMode = MasqueSniManager.modeOf(config)
            if ((sniMode == AetherSniMode.CUSTOM || sniMode == AetherSniMode.MANUAL) && sni == null) {
                toastError(R.string.masque_sni_invalid)
                return false
            }
            if (sni != null) {
                val valid = if (sniMode == AetherSniMode.LIST) {
                    MasqueSniManager.isValidList(sni)
                } else {
                    MasqueSniManager.isValid(sni)
                }
                if (!valid) {
                    toastError(R.string.masque_sni_invalid)
                    return false
                }
            }
            if (sniMode == AetherSniMode.LIST && sni == null) {
                toastError(R.string.masque_sni_invalid)
                return false
            }
        }
        when (AetherFmt.normalize(config)) {
            null -> Unit
            AetherFmt.Problem.PSIPHON_NEEDS_MASQUE, AetherFmt.Problem.TOR_NEEDS_MASQUE -> {
                toastError(R.string.server_lab_aether_needs_masque)
                return false
            }

            AetherFmt.Problem.TOR_PSIPHON_CONFLICT -> {
                toastError(R.string.server_lab_aether_tor_psiphon_conflict)
                return false
            }

            AetherFmt.Problem.TOR_BRIDGES_MISSING -> {
                toastError(R.string.server_lab_aether_tor_bridges_missing)
                return false
            }

            AetherFmt.Problem.INVALID_EXIT_LOC -> {
                toastError(R.string.server_lab_aether_exit_loc_bad)
                return false
            }

            AetherFmt.Problem.INVALID_DNS -> {
                toastError(R.string.server_lab_aether_dns_bad)
                return false
            }

            AetherFmt.Problem.INVALID_PEER -> {
                toastError(R.string.server_lab_aether_peer_bad)
                return false
            }

            AetherFmt.Problem.INVALID_HOP, AetherFmt.Problem.SHARED_HOP -> {
                toastError(R.string.server_lab_aether_hop_bad)
                return false
            }

            AetherFmt.Problem.INVALID_LISTEN_PORT -> {
                toastError(R.string.server_lab_aether_listen_port_bad)
                return false
            }

            AetherFmt.Problem.INVALID_REGION -> {
                toastError(R.string.server_lab_carrier_region_bad)
                return false
            }

            AetherFmt.Problem.INVALID_HANDSHAKE_VIA -> {
                toastError(R.string.aether_handshake_via_bad)
                return false
            }

            AetherFmt.Problem.INVALID_NAT64 -> {
                toastError(R.string.aether_nat64_bad)
                return false
            }

            AetherFmt.Problem.INVALID_SNI -> {
                toastError(R.string.masque_sni_invalid)
                return false
            }
        }
        return true
    }

    /**
     * Psiphon and Tor, the two programs that can carry the tunnel or sit inside it.
     *
     * The pairings the core refuses are stated on the fields rather than left to be
     * discovered at connect time: either one in *reverse* needs MASQUE, and the two of
     * them go together only nested.
     */
    @Composable
    private fun AetherCarriersSection(state: ServerUiState, scope: kotlinx.coroutines.CoroutineScope) {
        val context = LocalContext.current
        val psiphon = AetherPsiphon.fromString(state.aetherPsiphon)
        val tor = AetherTor.fromString(state.aetherTor)
        val overMasque = AetherProtocol.fromString(state.aetherProtocol).overMasque
        val masqueCarrier =
            AetherProtocol.fromString(state.aetherProtocol).usesMasqueCarrier(state.aetherGoolClassic)
        val psiphonRegions by produceState(initialValue = emptyList<String>(), key1 = psiphon) {
            value = if (psiphon == AetherPsiphon.OFF) {
                emptyList()
            } else {
                withContext(Dispatchers.IO) { AetherCoreManager.psiphonRegions(context) }
            }
        }

        FormSection(title = stringResource(R.string.server_lab_aether_psiphon)) {
        FormDropdownField(
            label = stringResource(R.string.server_lab_aether_psiphon),
            value = state.aetherPsiphon,
            options = stringArrayResource(R.array.aether_psiphons).toList(),
            onValueChange = { state.aetherPsiphon = it },
            supportingText = if (psiphon == AetherPsiphon.REVERSE && !overMasque) {
                stringResource(R.string.server_lab_aether_needs_masque)
            } else {
                null
            },
        )
        if (psiphon != AetherPsiphon.OFF) {
            if (!AetherCoreManager.carriersAvailable(context)) {
                FormNoteText(
                    text = stringResource(R.string.aether_psiphon_unavailable),
                    tone = FormNoteTone.Error,
                )
            }
            FormDropdownField(
                label = stringResource(R.string.server_lab_aether_psiphon_mode),
                value = state.aetherPsiphonMode,
                options = stringArrayResource(R.array.aether_psiphon_modes).toList(),
                onValueChange = { state.aetherPsiphonMode = it },
            )
            FormTextField(
                stringResource(R.string.server_lab_aether_psiphon_cdn_ips),
                state.aetherPsiphonCdnIps,
                { state.aetherPsiphonCdnIps = it },
            )
            FormTextField(
                stringResource(R.string.server_lab_aether_psiphon_cdn_sni),
                state.aetherPsiphonCdnSni,
                { state.aetherPsiphonCdnSni = it },
            )
            AetherPsiphonCdnSetsField(state)
            AetherPsiphonRegionField(
                value = state.aetherPsiphonRegion,
                regions = psiphonRegions,
                onValueChange = { state.aetherPsiphonRegion = it },
            )
            FormToggleField(
                label = stringResource(R.string.server_lab_aether_psiphon_bundled),
                checked = state.aetherPsiphonBundledList,
                onCheckedChange = { state.aetherPsiphonBundledList = it },
            )
            FormActionButton(
                label = stringResource(R.string.aether_action_clear_psiphon),
                onClick = {
                    if (AetherCoreManager.running() != null) {
                        context.toastError(R.string.aether_psiphon_clear_blocked)
                        return@FormActionButton
                    }
                    scope.launch {
                        val cleared = withContext(Dispatchers.IO) {
                            AetherCoreManager.clearPsiphonState(context)
                        }
                        if (cleared) {
                            context.toastSuccess(R.string.aether_log_psiphon_cleared)
                        } else {
                            context.toastError(R.string.aether_log_psiphon_clear_failed)
                        }
                    }
                },
                style = FormActionStyle.Outline,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
            FormNoteText(
                text = stringResource(R.string.aether_hint_clear_psiphon),
            )
        }
        }

        // aether 2.3 on the MASQUE carrier (and aether 2.5's gool, whose outer hop is
        // one): the name the handshakes put in their ClientHello, and Encrypted Client
        // Hello with its lookup settings.
        if (masqueCarrier) {
            MasqueSniSection(state, scope)
            FormToggleField(
                label = stringResource(R.string.server_lab_aether_ech),
                checked = state.aetherEch,
                onCheckedChange = { state.aetherEch = it },
            )
            if (state.aetherEch) {
                FormTextField(
                    stringResource(R.string.server_lab_aether_ech_dns),
                    state.aetherEchDns,
                    { state.aetherEchDns = it },
                )
                FormTextField(
                    stringResource(R.string.server_lab_aether_ech_domain),
                    state.aetherEchDomain,
                    { state.aetherEchDomain = it },
                )
            }
        }

        FormSection(title = stringResource(R.string.server_lab_aether_tor)) {
        FormDropdownField(
            label = stringResource(R.string.server_lab_aether_tor),
            value = state.aetherTor,
            options = stringArrayResource(R.array.aether_tors).toList(),
            onValueChange = { state.aetherTor = it },
            supportingText = when {
                tor == AetherTor.REVERSE && !overMasque ->
                    stringResource(R.string.server_lab_aether_needs_masque)

                tor != AetherTor.OFF && psiphon != AetherPsiphon.OFF &&
                    !(tor == AetherTor.CHAIN && psiphon == AetherPsiphon.REVERSE) &&
                    !(tor == AetherTor.REVERSE && psiphon == AetherPsiphon.CHAIN) ->
                    stringResource(R.string.server_lab_aether_tor_psiphon_conflict)

                else -> null
            },
        )
        if (tor != AetherTor.OFF) {
            FormDropdownField(
                label = stringResource(R.string.server_lab_aether_tor_bridges),
                value = state.aetherTorBridges,
                options = stringArrayResource(R.array.aether_tor_bridges).toList(),
                onValueChange = { state.aetherTorBridges = it },
            )
            if (state.aetherTorBridges == "own") {
                FormTextField(
                    stringResource(R.string.server_lab_aether_tor_bridge_lines),
                    state.aetherTorBridgeLines,
                    { state.aetherTorBridgeLines = it },
                )
            } else {
                FormDropdownField(
                    label = stringResource(R.string.server_lab_aether_tor_relays),
                    value = state.aetherTorRelays,
                    options = stringArrayResource(R.array.aether_tor_relays).toList(),
                    onValueChange = { state.aetherTorRelays = it },
                )
            }
        }
        }
    }

    /**
     * Which of the edge lists built into Psiphon the fronting scan tries: nine of
     * them, folded behind a line that names the choice, and opened by themselves
     * only when a choice was made. None chosen means all of them.
     */
    @Composable
    private fun AetherPsiphonCdnSetsField(state: ServerUiState) {
        val labels = stringArrayResource(R.array.aether_psiphon_cdn_set_entries)
        val chosen = state.aetherPsiphonCdnSetChoice
        var expanded by rememberSaveable { mutableStateOf(chosen.isNotEmpty()) }
        CollapsiblePreferenceGroupHeader(
            title = stringResource(R.string.aether_psiphon_cdn_sets),
            expanded = expanded,
            onExpandedChange = { expanded = it },
            embedded = true,
        )
        FormNoteText(
            text = if (chosen.isEmpty()) {
                stringResource(R.string.aether_psiphon_cdn_sets_all)
            } else {
                AetherPsiphonCdnSet.entries
                    .filter { it in chosen }
                    .joinToString(", ") { set -> labels.getOrElse(set.ordinal) { set.type } }
            },
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 2.dp),
        )
        if (expanded) {
            FormNoteText(
                text = stringResource(R.string.aether_psiphon_cdn_sets_hint),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 2.dp),
            )
            AetherPsiphonCdnSet.entries.forEach { set ->
                val selected = set in chosen
                // One node per row: the row toggles, the box only shows.
                FormCheckboxRow(
                    label = labels.getOrElse(set.ordinal) { set.type },
                    checked = selected,
                    onCheckedChange = { state.setPsiphonCdnSet(set, it) },
                )
            }
        }
    }

    /**
     * The exit country Psiphon is asked for: any, or one of those the app's server
     * list offers, named in the app's language. A country the profile holds that
     * the list does not offer stays on offer too, so a shared profile keeps its
     * choice.
     */
    @Composable
    private fun AetherPsiphonRegionField(
        value: String,
        regions: List<String>,
        onValueChange: (String) -> Unit,
    ) {
        val locale = LocalConfiguration.current.locales[0]
        val any = stringResource(R.string.aether_psiphon_region_any)
        val current = value.trim().uppercase(Locale.ROOT)
        fun nameOf(code: String): String =
            runCatching { Locale.Builder().setRegion(code).build().getDisplayCountry(locale) }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?: code
        val codes = (regions + listOfNotNull(current.takeIf { it.isNotEmpty() }))
            .distinct()
            .sortedBy { nameOf(it) }
        val labels = codes.map { code -> "${nameOf(code)} ($code)" }
        FormDropdownField(
            label = stringResource(R.string.server_lab_aether_psiphon_region),
            value = if (current.isEmpty()) {
                any
            } else {
                labels.getOrNull(codes.indexOf(current)) ?: "$current ($current)"
            },
            options = listOf(any) + labels,
            onValueChange = { picked ->
                onValueChange(if (picked == any) "" else codes.getOrNull(labels.indexOf(picked)).orEmpty())
            },
        )
    }

    /**
     * The core settings the editor used to carry through a link but never show: the
     * routing lists, the upstream proxy and the timers, the validation switches, the
     * resource profile, SO_MARK and Zero Trust. aether 2.5 adds --insecure here.
     */
    @Composable
    private fun AetherAdvancedSection(state: ServerUiState) {
        var expanded by rememberSaveable { mutableStateOf(false) }
        val perfEntries = stringArrayResource(R.array.aether_perf_entries).toList()
        val perfValues = stringArrayResource(R.array.aether_perf_values).toList()
        val accessChoices = listOf(
            AetherAccessMethod.NONE to stringResource(R.string.aether_access_none),
            AetherAccessMethod.EMAIL to stringResource(R.string.aether_access_email),
            AetherAccessMethod.SERVICE_TOKEN to stringResource(R.string.aether_access_service),
            AetherAccessMethod.TOKEN to stringResource(R.string.aether_access_token),
        )
        val palette = LocalGlassPalette.current
        val liquid = palette.isLiquid

        FormCard(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
        ) {
            Column {
                CollapsiblePreferenceGroupHeader(
                    title = stringResource(R.string.aether_section_advanced),
                    expanded = expanded,
                    onExpandedChange = { expanded = it },
                    embedded = true,
                )
                if (expanded) {
                Column(
                    modifier = Modifier.padding(
                        start = if (liquid) 0.dp else 16.dp,
                        end = if (liquid) 0.dp else 16.dp,
                        bottom = 16.dp,
                    )
                ) {
                FormSectionHeader(title = stringResource(R.string.aether_group_routing))
                FormTextField(
                    label = stringResource(R.string.aether_route_block),
                    value = state.aetherRouteBlock,
                    onValueChange = { state.aetherRouteBlock = it },
                    placeholder = stringResource(R.string.aether_route_hint),
                )
                FormTextField(
                    label = stringResource(R.string.aether_route_direct),
                    value = state.aetherRouteDirect,
                    onValueChange = { state.aetherRouteDirect = it },
                    placeholder = stringResource(R.string.aether_route_hint),
                )
                FormTextField(
                    label = stringResource(R.string.aether_upstream_label),
                    value = state.aetherUpstream,
                    onValueChange = { state.aetherUpstream = it },
                    placeholder = stringResource(R.string.aether_upstream_hint),
                )
                FormTextField(
                    label = stringResource(R.string.aether_mark_label),
                    value = state.aetherMark,
                    onValueChange = { state.aetherMark = it },
                    placeholder = stringResource(R.string.aether_mark_hint),
                    keyboardType = KeyboardType.Number,
                )

                Spacer(Modifier.height(4.dp))
                FormSectionHeader(title = stringResource(R.string.aether_group_core))
                FormTextField(
                    label = stringResource(R.string.aether_keepalive_label),
                    value = state.aetherKeepalive,
                    onValueChange = { state.aetherKeepalive = it },
                    keyboardType = KeyboardType.Number,
                )
                FormTextField(
                    label = stringResource(R.string.aether_startup_label),
                    value = state.aetherStartupSecs,
                    onValueChange = { state.aetherStartupSecs = it },
                    keyboardType = KeyboardType.Number,
                )
                FormTextField(
                    label = stringResource(R.string.aether_validate_label),
                    value = state.aetherValidateSecs,
                    onValueChange = { state.aetherValidateSecs = it },
                    keyboardType = KeyboardType.Number,
                )
                FormTextField(
                    label = stringResource(R.string.aether_reconnect_label),
                    value = state.aetherReconnectSecs,
                    onValueChange = { state.aetherReconnectSecs = it },
                    keyboardType = KeyboardType.Number,
                )

                FormDropdownField(
                    label = stringResource(R.string.aether_perf_label),
                    value = perfEntries.getOrElse(
                        perfValues.indexOf(state.aetherPerf)
                    ) { perfEntries.first() },
                    options = perfEntries,
                    onValueChange = { picked ->
                        perfEntries.indexOf(picked).takeIf { it >= 0 }
                            ?.let { state.aetherPerf = perfValues[it] }
                    },
                )

                FormToggleField(
                    label = stringResource(R.string.aether_no_data_check),
                    checked = state.aetherNoDataCheck,
                    onCheckedChange = { state.aetherNoDataCheck = it },
                )
                FormToggleField(
                    label = stringResource(R.string.aether_no_profile_retry),
                    checked = state.aetherNoProfileRetry,
                    onCheckedChange = { state.aetherNoProfileRetry = it },
                )
                FormToggleField(
                    label = stringResource(R.string.aether_tls_verify),
                    checked = state.aetherTlsVerify,
                    onCheckedChange = { state.aetherTlsVerify = it },
                )
                FormToggleField(
                    label = stringResource(R.string.aether_insecure_label),
                    checked = state.aetherInsecure,
                    onCheckedChange = { state.aetherInsecure = it },
                )
                FormNoteText(
                    text = stringResource(R.string.aether_insecure_hint),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 2.dp),
                )

                Spacer(Modifier.height(8.dp))
                FormDivider()
                Spacer(Modifier.height(4.dp))

                FormSectionHeader(title = stringResource(R.string.aether_zero_trust))
                FormTextField(
                    label = stringResource(R.string.aether_team_label),
                    value = state.aetherTeam,
                    onValueChange = { state.aetherTeam = it },
                    placeholder = stringResource(R.string.aether_team_hint),
                )
                if (state.aetherTeam.isNotBlank()) {
                    val accessLabel = accessChoices.firstOrNull {
                        it.first.type == state.aetherAccessMethod
                    }?.second ?: accessChoices.first().second
                    FormDropdownField(
                        label = stringResource(R.string.aether_access_method),
                        value = accessLabel,
                        options = accessChoices.map { it.second },
                        onValueChange = { picked ->
                            accessChoices.firstOrNull { it.second == picked }
                                ?.let { state.aetherAccessMethod = it.first.type }
                        },
                    )
                    when (AetherAccessMethod.fromString(state.aetherAccessMethod)) {
                        AetherAccessMethod.NONE -> Unit

                        AetherAccessMethod.EMAIL -> FormTextField(
                            label = stringResource(R.string.aether_access_email_label),
                            value = state.aetherAccessEmail,
                            onValueChange = { state.aetherAccessEmail = it },
                        )

                        AetherAccessMethod.SERVICE_TOKEN -> {
                            FormTextField(
                                label = stringResource(R.string.aether_access_id_label),
                                value = state.aetherAccessId,
                                onValueChange = { state.aetherAccessId = it },
                            )
                            FormTextField(
                                label = stringResource(R.string.aether_access_secret_label),
                                value = state.aetherAccessSecret,
                                onValueChange = { state.aetherAccessSecret = it },
                            )
                        }

                        AetherAccessMethod.TOKEN -> FormTextField(
                            label = stringResource(R.string.aether_access_token_label),
                            value = state.aetherAccessToken,
                            onValueChange = { state.aetherAccessToken = it },
                        )
                    }
                    FormToggleField(
                        label = stringResource(R.string.aether_gateway_toggle),
                        checked = state.aetherGateway,
                        onCheckedChange = { state.aetherGateway = it },
                    )
                }
                }
                }
            }
        }
    }

    /**
     * The MASQUE SNI manager: the mode, the name, and a test that proves the name over
     * real tunnel traffic rather than a DNS answer or a bare TLS handshake.
     *
     * Only the MASQUE carriers show this section. The chosen name reaches the core as
     * --masque-sni, which aether puts in the ClientHello of both HTTP/3 and HTTP/2.
     */
    @Composable
    private fun MasqueSniSection(state: ServerUiState, scope: kotlinx.coroutines.CoroutineScope) {
        val context = LocalContext.current
        val palette = LocalGlassPalette.current
        val liquid = palette.isLiquid
        var pool by remember { mutableStateOf(MasqueSniManager.loadList()) }
        var handshake by remember {
            mutableStateOf(MmkvManager.decodeSettingsString(AppConfig.PREF_MASQUE_SNI_HANDSHAKE).orEmpty())
        }
        var editingList by remember { mutableStateOf(false) }
        var draft by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf<String?>(null) }
        var status by remember { mutableStateOf<String?>(null) }
        var ipv4 by remember { mutableStateOf<SniFamilyResult?>(null) }
        var ipv6 by remember { mutableStateOf<SniFamilyResult?>(null) }
        var elapsed by remember { mutableStateOf<Long?>(null) }
        var scanIndex by remember { mutableStateOf(0) }
        var scanTotal by remember { mutableStateOf(0) }
        // Set the moment the user presses stop, so the completion handler reports a stop
        // instead of a result the run happened to produce on its way out.
        var stopping by remember { mutableStateOf(false) }
        val log = remember { mutableStateListOf<String>() }

        val mode = AetherSniMode.fromString(state.aetherMasqueSniMode)
        // The SNI tests handshake to the gateway the profile dials, or to the host:port
        // typed above when the endpoint scan has not put one there yet. The typed pair
        // is only a test target: it does not change what the profile connects to.
        val handshakeEndpoint = AetherEndpoint.parse(handshake)
        val handshakeInvalid = handshake.isNotBlank() && handshakeEndpoint == null
        val profileNow = state.toProfileItem(initialConfig).let { profile ->
            handshakeEndpoint?.let {
                profile.copy(server = it.host, serverPort = it.port.toString())
            } ?: profile
        }
        val hasGateway = AetherSniTester.hasGateway(profileNow)
        val families = AetherSniTester.familiesFor(profileNow)
        val modeChoices = listOf(
            AetherSniMode.DEFAULT to stringResource(R.string.masque_sni_mode_default),
            AetherSniMode.AUTO to stringResource(R.string.masque_sni_mode_auto),
            AetherSniMode.MANUAL to stringResource(R.string.masque_sni_mode_manual),
            AetherSniMode.CUSTOM to stringResource(R.string.masque_sni_mode_custom),
            AetherSniMode.LIST to stringResource(R.string.masque_sni_mode_list),
        )
        val modeLabel = modeChoices.firstOrNull { it.first == mode }?.second ?: modeChoices.first().second

        fun persistSelection() {
            if (editGuid.isEmpty()) return
            val saved = MmkvManager.decodeServerConfig(editGuid) ?: return
            saved.aetherMasqueSni = state.aetherMasqueSni.nullIfBlank()
            saved.aetherMasqueSniMode = state.aetherMasqueSniMode
            MmkvManager.encodeServerConfig(editGuid, saved)
        }

        fun summary(result: SniTestResult): String = result.families.joinToString(" · ") { family ->
            val label = context.getString(
                if (family.family == AetherIpVersion.V4) R.string.masque_sni_ipv4
                else R.string.masque_sni_ipv6
            )
            val value = if (family.success) "OK ${family.elapsedMs} ms" else family.message
            "$label: $value"
        }

        fun applyResult(result: SniTestResult) {
            status = context.getString(
                if (result.success) R.string.masque_sni_connected else R.string.masque_sni_failed
            )
            ipv4 = result.families.firstOrNull { it.family == AetherIpVersion.V4 }
            ipv6 = result.families.firstOrNull { it.family == AetherIpVersion.V6 }
            elapsed = result.elapsedMs
        }

        fun runTest(label: String, sni: String) {
            if (busy != null) return
            val profile = profileNow
            if (!AetherProtocol.fromString(profile.aetherProtocol)
                    .usesMasqueCarrier(profile.aetherGoolClassic)
            ) {
                status = context.getString(R.string.masque_sni_need_masque)
                return
            }
            if (AetherCoreManager.running() != null) {
                status = context.getString(R.string.masque_sni_need_off)
                return
            }
            if (!hasGateway) {
                status = context.getString(R.string.masque_sni_needs_gateway)
                return
            }
            val name = MasqueSniManager.normalize(sni)
            if (name == null) {
                status = context.getString(R.string.masque_sni_invalid)
                return
            }
            busy = label
            stopping = false
            scanTotal = 0
            status = null
            ipv4 = null
            ipv6 = null
            elapsed = null
            log.clear()
            scope.launch(Dispatchers.IO) {
                val result = AetherSniTester.test(
                    context = context,
                    profile = profile,
                    sni = name,
                    onOutput = { line -> LogUtil.d(AppConfig.TAG, "aether sni | $line") },
                    families = families,
                )
                withContext(Dispatchers.Main) {
                    busy = null
                    if (stopping) {
                        stopping = false
                        // A stopped run has no result of its own; leaving the last good
                        // one on screen would read as this run's outcome.
                        ipv4 = null
                        ipv6 = null
                        elapsed = null
                        status = context.getString(R.string.masque_sni_stopped)
                    } else {
                        applyResult(result)
                        // A list keeps its names: a single passing name does not
                        // narrow what the profile sends.
                        if (result.success && mode != AetherSniMode.DEFAULT && mode != AetherSniMode.LIST) {
                            state.aetherMasqueSni = name
                            persistSelection()
                        }
                    }
                }
            }
        }

        fun runScan() {
            if (busy != null) return
            val profile = profileNow
            if (!AetherProtocol.fromString(profile.aetherProtocol)
                    .usesMasqueCarrier(profile.aetherGoolClassic)
            ) {
                status = context.getString(R.string.masque_sni_need_masque)
                return
            }
            if (AetherCoreManager.running() != null) {
                status = context.getString(R.string.masque_sni_need_off)
                return
            }
            if (!hasGateway) {
                status = context.getString(R.string.masque_sni_needs_gateway)
                return
            }
            val candidates = pool
            if (candidates.isEmpty()) {
                status = context.getString(R.string.masque_sni_list_empty)
                return
            }
            busy = context.getString(R.string.masque_sni_scan)
            stopping = false
            status = null
            ipv4 = null
            ipv6 = null
            elapsed = null
            log.clear()
            scanIndex = 0
            scanTotal = candidates.size
            scope.launch(Dispatchers.IO) {
                val winner = AetherSniTester.scan(
                    context = context,
                    profile = profile,
                    snis = candidates,
                    onOutput = { line -> LogUtil.d(AppConfig.TAG, "aether sni scan | $line") },
                    families = families,
                    // The button says Scan all: the user gets every name's result,
                    // and the first name that passes is the one kept.
                    stopOnSuccess = false,
                ) { completed, index, total, sni, result ->
                    runOnUiThread {
                        scanIndex = completed
                        scanTotal = total
                        log.add("${index + 1}/$total $sni — ${summary(result)}")
                        if (result.success) applyResult(result)
                    }
                }
                withContext(Dispatchers.Main) {
                    busy = null
                    scanTotal = 0
                    if (stopping) {
                        // The user stopped the sweep: nothing is written to the profile,
                        // and whatever was found so far is not applied behind their back.
                        stopping = false
                        ipv4 = null
                        ipv6 = null
                        elapsed = null
                        status = context.getString(R.string.masque_sni_stopped)
                    } else if (winner != null) {
                        // A scan in Default or Auto is the automatic selection; in Manual
                        // and Custom it is the user testing and picking a name, so their
                        // mode stays as they set it. A list is left whole.
                        if (mode != AetherSniMode.LIST) {
                            state.aetherMasqueSni = winner.sni
                            if (mode == AetherSniMode.AUTO || mode == AetherSniMode.DEFAULT) {
                                state.aetherMasqueSniMode = AetherSniMode.AUTO.type
                            }
                            persistSelection()
                        }
                        applyResult(winner)
                        status = context.getString(R.string.masque_sni_scan_found, winner.sni)
                    } else {
                        status = context.getString(R.string.masque_sni_scan_none)
                    }
                }
            }
        }

        FormCard(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
        ) {
            Column(modifier = Modifier.padding(if (liquid) 0.dp else 16.dp)) {
                Text(
                    stringResource(R.string.masque_sni_manager),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = if (liquid) {
                        Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp)
                    } else Modifier,
                )
                Spacer(Modifier.height(4.dp))
                FormNoteText(
                    text = stringResource(R.string.masque_sni_manual_hint),
                    contentPadding = if (liquid) {
                        PaddingValues(horizontal = 16.dp, vertical = 2.dp)
                    } else {
                        PaddingValues(vertical = 2.dp)
                    },
                )
                Spacer(Modifier.height(4.dp))

                FormTextField(
                    label = stringResource(R.string.masque_sni_handshake_label),
                    value = handshake,
                    onValueChange = {
                        handshake = it
                        MmkvManager.encodeSettings(
                            AppConfig.PREF_MASQUE_SNI_HANDSHAKE,
                            it.nullIfBlank(),
                        )
                    },
                    placeholder = stringResource(R.string.masque_sni_handshake_hint),
                )
                if (handshakeInvalid) {
                    FormNoteText(
                        text = stringResource(R.string.masque_sni_handshake_invalid),
                        tone = FormNoteTone.Error,
                        contentPadding = PaddingValues(
                            horizontal = if (liquid) 16.dp else 0.dp,
                            vertical = 2.dp,
                        ),
                    )
                }

                FormDropdownField(
                    label = stringResource(R.string.masque_sni_mode),
                    value = modeLabel,
                    options = modeChoices.map { it.second },
                    onValueChange = { picked ->
                        modeChoices.firstOrNull { it.second == picked }?.let { (next, _) ->
                            state.aetherMasqueSniMode = next.type
                            if (next == AetherSniMode.MANUAL) {
                                val current = MasqueSniManager.normalize(state.aetherMasqueSni)
                                if (current == null || current !in pool) {
                                    state.aetherMasqueSni = pool.firstOrNull().orEmpty()
                                }
                            }
                        }
                    },
                )

                when (mode) {
                    AetherSniMode.DEFAULT -> FormNoteText(
                        text = stringResource(R.string.masque_sni_default_note),
                        contentPadding = PaddingValues(
                            horizontal = if (liquid) 16.dp else 0.dp,
                            vertical = 4.dp,
                        ),
                    )

                    AetherSniMode.AUTO -> FormNoteText(
                        text = stringResource(R.string.masque_sni_auto_note),
                        contentPadding = PaddingValues(
                            horizontal = if (liquid) 16.dp else 0.dp,
                            vertical = 4.dp,
                        ),
                    )

                    AetherSniMode.MANUAL -> FormDropdownField(
                        label = stringResource(R.string.masque_sni_manual_label),
                        value = state.aetherMasqueSni,
                        options = (listOf(state.aetherMasqueSni) + pool)
                            .mapNotNull(MasqueSniManager::normalize)
                            .distinct(),
                        onValueChange = { state.aetherMasqueSni = it },
                    )

                    AetherSniMode.CUSTOM -> {
                        FormTextField(
                            label = stringResource(R.string.masque_sni_custom_label),
                            value = state.aetherMasqueSni,
                            onValueChange = { state.aetherMasqueSni = it },
                            placeholder = stringResource(R.string.masque_sni_custom_hint),
                        )
                        if (state.aetherMasqueSni.isNotBlank() &&
                            !MasqueSniManager.isValid(state.aetherMasqueSni)
                        ) {
                            FormNoteText(
                                text = stringResource(R.string.masque_sni_invalid),
                                tone = FormNoteTone.Error,
                                contentPadding = PaddingValues(
                                    horizontal = if (liquid) 16.dp else 0.dp,
                                    vertical = 2.dp,
                                ),
                            )
                        }
                    }

                    AetherSniMode.LIST -> {
                        // aether 2.5 lets the core choose among a comma list during
                        // its scan; the profile sends the whole list.
                        FormTextField(
                            label = stringResource(R.string.masque_sni_list_label),
                            value = state.aetherMasqueSni,
                            onValueChange = { state.aetherMasqueSni = it },
                            placeholder = stringResource(R.string.masque_sni_names_hint),
                        )
                        if (state.aetherMasqueSni.isNotBlank() &&
                            !MasqueSniManager.isValidList(state.aetherMasqueSni)
                        ) {
                            FormNoteText(
                                text = stringResource(R.string.masque_sni_invalid),
                                tone = FormNoteTone.Error,
                                contentPadding = PaddingValues(
                                    horizontal = if (liquid) 16.dp else 0.dp,
                                    vertical = 2.dp,
                                ),
                            )
                        }
                    }
                }

                val testName = when (mode) {
                    AetherSniMode.DEFAULT -> MasqueSniManager.DEFAULT_SNI
                    AetherSniMode.LIST -> MasqueSniManager.normalizeList(state.aetherMasqueSni)
                        ?.split(',')?.firstOrNull().orEmpty()

                    else -> state.aetherMasqueSni
                }
                val active = if (mode == AetherSniMode.LIST) {
                    state.aetherMasqueSni.ifBlank { "—" }
                } else {
                    testName.ifBlank { "—" }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    stringResource(R.string.masque_sni_active, active),
                    modifier = Modifier.padding(horizontal = 16.dp),
                    style = MaterialTheme.typography.bodyMedium,
                )

                Spacer(Modifier.height(8.dp))
                if (!hasGateway) {
                    FormNoteText(
                        text = stringResource(R.string.masque_sni_needs_gateway),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 2.dp),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FormActionButton(
                        label = stringResource(R.string.masque_sni_test),
                        modifier = Modifier.weight(1f),
                        enabled = busy == null && hasGateway && !handshakeInvalid && testName.isNotBlank(),
                        onClick = {
                            runTest(
                                context.getString(R.string.masque_sni_testing, testName),
                                testName,
                            )
                        },
                    )
                    Spacer(Modifier.width(8.dp))
                    FormActionButton(
                        label = stringResource(R.string.masque_sni_scan),
                        modifier = Modifier.weight(1f),
                        enabled = busy == null && hasGateway && !handshakeInvalid,
                        onClick = { runScan() },
                    )
                }

                if (busy != null) {
                    FormActionButton(
                        label = stringResource(R.string.masque_sni_cancel),
                        onClick = {
                            stopping = true
                            AetherSniTester.cancel()
                        },
                        style = FormActionStyle.Text,
                    )
                }

                busy?.let { working ->
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(working, style = MaterialTheme.typography.bodySmall)
                    }
                }

                status?.let { message ->
                    val good = ipv4?.success == true || ipv6?.success == true
                    Text(
                        message,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (good) {
                            if (liquid) palette.lit else MaterialTheme.colorScheme.primary
                        } else {
                            if (liquid) palette.danger else MaterialTheme.colorScheme.error
                        },
                    )
                }
                elapsed?.let {
                    FormNoteText(
                        text = stringResource(R.string.masque_sni_elapsed, it),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 2.dp),
                    )
                }
                ipv4?.let { SniFamilyRow(it) }
                ipv6?.let { SniFamilyRow(it) }

                if (scanTotal > 0 && busy != null) {
                    FormNoteText(
                        text = stringResource(R.string.masque_sni_scanning, scanIndex, scanTotal),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 2.dp),
                    )
                }

                if (log.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    FormLogPanel(
                        text = log.takeLast(6).joinToString("\n"),
                        modifier = if (liquid) Modifier.padding(horizontal = 16.dp) else Modifier,
                    )
                }

                Spacer(Modifier.height(4.dp))
                FormActionButton(
                    label = stringResource(R.string.masque_sni_edit_list),
                    onClick = {
                        draft = pool.joinToString("\n")
                        editingList = true
                    },
                    style = FormActionStyle.Text,
                )
            }
        }

        if (editingList) {
            AlertDialog(
                onDismissRequest = { editingList = false },
                modifier = appDialogModifier(),
                shape = appDialogShape(),
                containerColor = appDialogContainerColor(),
                title = { Text(stringResource(R.string.masque_sni_list_title)) },
                text = {
                    Column {
                        FormDialogTextField(
                            value = draft,
                            onValueChange = { draft = it },
                            modifier = Modifier.fillMaxWidth().height(220.dp),
                            textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        )
                        Spacer(Modifier.height(8.dp))
                        FormNoteText(
                            text = stringResource(R.string.masque_sni_list_hint),
                            contentPadding = PaddingValues(vertical = 2.dp),
                        )
                    }
                },
                confirmButton = {
                    FormActionButton(
                        label = stringResource(R.string.acc_save),
                        onClick = {
                            val clean = MasqueSniManager.saveList(draft.lines())
                            pool = clean
                            if (MasqueSniManager.normalize(state.aetherMasqueSni) !in clean) {
                                state.aetherMasqueSni = clean.firstOrNull().orEmpty()
                            }
                            editingList = false
                        },
                        style = FormActionStyle.Text,
                    )
                },
                dismissButton = {
                    FormActionButton(
                        label = stringResource(R.string.action_cancel),
                        onClick = { editingList = false },
                        style = FormActionStyle.Text,
                    )
                },
            )
        }
    }

    @Composable
    private fun SniFamilyRow(result: SniFamilyResult) {
        val label = stringResource(
            if (result.family == AetherIpVersion.V4) R.string.masque_sni_ipv4
            else R.string.masque_sni_ipv6
        )
        val palette = LocalGlassPalette.current
        val color = if (result.success) {
            if (palette.isLiquid) palette.lit else MaterialTheme.colorScheme.primary
        } else {
            if (palette.isLiquid) palette.danger else MaterialTheme.colorScheme.error
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Text(
                label,
                modifier = Modifier.width(48.dp),
                style = MaterialTheme.typography.labelMedium,
                color = color,
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    (if (result.success) "✓ " else "✗ ") + result.message +
                        if (result.success) " · ${result.elapsedMs} ms" else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = color,
                )
                result.detail?.takeIf { it.isNotBlank() }?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 2,
                    )
                }
            }
        }
    }

    /**
     * The WARP identity the core is holding, with the two actions that change it.
     *
     * The core registers a device by itself on first run, so this reports what it
     * wrote rather than creating anything. Renewing moves the old files aside and
     * lets the core register again; a renewal that fails leaves the working one in
     * place.
     */
    @Composable
    private fun AetherIdentitySection(
        state: ServerUiState,
        keys: AetherKeyController,
        scope: CoroutineScope,
    ) {
        val context = LocalContext.current
        val protocol = AetherProtocol.fromString(state.aetherProtocol)
        val identity = keys.identity
        val busy = keys.busy
        val log = keys.log

        val keyLabel = stringResource(R.string.server_lab_aether_new_key)
        val scanLabel = stringResource(R.string.server_lab_aether_scan)
        val workingLabel = stringResource(R.string.server_lab_aether_working)
        val scanNeedsKeyLabel = stringResource(R.string.server_lab_aether_scan_needs_key)
        val resetLabel = stringResource(R.string.server_lab_aether_reset_key)
        val noteLabel = stringResource(R.string.server_lab_aether_note)
        val onKeyLabel = stringResource(R.string.server_lab_aether_vpn_on)
        val offKeyLabel = stringResource(R.string.server_lab_aether_vpn_off)

        // The two steps are in order on purpose: the core cannot sweep for a gateway
        // without an identity to sweep with, so the scan stays unavailable until a key
        // is on disk, and a key that is already there is never asked for twice.
        val key = identity.primary
        val hasKey = key != null
        // Open while there is no key, so a profile waiting on registration shows
        // its status and the manual controls without an extra tap.
        var expanded by rememberSaveable { mutableStateOf(!hasKey) }
        val palette = LocalGlassPalette.current
        val liquid = palette.isLiquid
        val contentStart = if (liquid) 0.dp else 16.dp
        val labelPadding = PaddingValues(
            horizontal = if (liquid) 16.dp else 0.dp,
            vertical = 0.dp,
        )

        fun runOneShot(label: String, block: ((String) -> Unit) -> Boolean) {
            keys.runOneShot(scope, label, silent = false, block = block)
        }

        FormCard(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
        ) {
            Column {
                // The API addresses and the key's first step fold away; the endpoint
                // scan below stays out, because it is the action most profiles need.
                CollapsiblePreferenceGroupHeader(
                    title = stringResource(R.string.server_lab_aether_identity),
                    expanded = expanded,
                    onExpandedChange = { expanded = it },
                    embedded = true,
                )
                if (expanded) {
                Column(modifier = Modifier.padding(start = contentStart, end = contentStart)) {

                // Where the calls that register and renew the key go, the server
                // name of their ClientHello and their HTTP host: each left blank
                // follows the next, as the core has them, the address the server
                // name and the server name the host. Each is written, or picked
                // from the two names of the API.
                val apiNames = stringArrayResource(R.array.aether_api_name_options).toList()
                val defaultName = stringResource(R.string.preset_default)
                FormDropdownField(
                    label = stringResource(R.string.server_lab_aether_api_address),
                    value = state.aetherApiAddress,
                    options = apiNames,
                    onValueChange = { state.aetherApiAddress = it },
                    editable = true,
                    placeholder = stringResource(R.string.server_lab_aether_api_address_hint),
                    defaultOption = defaultName
                )
                FormDropdownField(
                    label = stringResource(R.string.server_lab_aether_api_sni),
                    value = state.aetherApiSni,
                    options = apiNames,
                    onValueChange = { state.aetherApiSni = it },
                    editable = true,
                    placeholder = stringResource(R.string.server_lab_aether_api_sni_hint),
                    defaultOption = defaultName
                )
                FormDropdownField(
                    label = stringResource(R.string.server_lab_aether_api_host),
                    value = state.aetherApiHost,
                    options = apiNames,
                    onValueChange = { state.aetherApiHost = it },
                    editable = true,
                    supportingText = listOfNotNull(
                        defaultName.takeIf { state.aetherApiHost.isBlank() },
                        stringResource(R.string.server_lab_aether_api_host_hint)
                    ).joinToString("\n"),
                    defaultOption = defaultName
                )
                Spacer(Modifier.height(8.dp))

                if (key != null) {
                    Row(
                        modifier = Modifier.padding(horizontal = if (liquid) 16.dp else 0.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "\u2713",
                            style = MaterialTheme.typography.titleMedium,
                            color = if (liquid) palette.lit else MaterialTheme.colorScheme.primary,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            stringResource(R.string.server_lab_aether_key_ready),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    val metaModifier = Modifier.padding(horizontal = if (liquid) 16.dp else 0.dp)
                    val metaColor = if (liquid) palette.faint else MaterialTheme.colorScheme.onSurfaceVariant
                    Text(
                        key.deviceId,
                        modifier = metaModifier,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = metaColor,
                    )
                    if (key.ipv4.isNotBlank()) {
                        Text(
                            key.ipv4,
                            modifier = metaModifier,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = metaColor,
                        )
                    }
                    if (key.ipv6.isNotBlank()) {
                        Text(
                            key.ipv6,
                            modifier = metaModifier,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = metaColor,
                        )
                    }
                } else {
                    Row(
                        modifier = Modifier.padding(horizontal = if (liquid) 16.dp else 0.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "\u2022",
                            style = MaterialTheme.typography.titleLarge,
                            color = if (liquid) palette.accent else MaterialTheme.colorScheme.secondary,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            stringResource(R.string.server_lab_aether_no_identity),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }

                Spacer(Modifier.height(16.dp))
                FormDivider()
                Spacer(Modifier.height(16.dp))

                // Step 1 — the key. Registered with the tunnel up, because the
                // registration has to reach Cloudflare's API.
                StepHeader(1, keyLabel, busy == keyLabel)
                FormNoteText(
                    text = onKeyLabel,
                    contentPadding = labelPadding,
                )
                Spacer(Modifier.height(8.dp))
                FormActionButton(
                    label = if (busy == keyLabel) workingLabel else keyLabel,
                    onClick = {
                        keys.renew(
                            scope = scope,
                            label = keyLabel,
                            silent = false,
                            profile = { state.toProfileItem(initialConfig) },
                        )
                    },
                    enabled = busy == null,
                    loading = busy == keyLabel,
                    fillWidth = liquid,
                    modifier = if (liquid) Modifier.padding(horizontal = 16.dp) else Modifier,
                )
                }
                }

                Column(
                    modifier = Modifier.padding(start = contentStart, end = contentStart, bottom = 16.dp)
                ) {
                Spacer(Modifier.height(20.dp))

                // Step 2 — the endpoint. Swept with the tunnel off, so the scan sees
                // the network the tunnel will actually be used from.
                StepHeader(2, scanLabel, busy == scanLabel)
                FormNoteText(
                    text = offKeyLabel,
                    contentPadding = labelPadding,
                )
                Spacer(Modifier.height(8.dp))
                FormActionButton(
                    label = when {
                        busy == scanLabel -> workingLabel
                        !hasKey -> scanNeedsKeyLabel
                        else -> scanLabel
                    },
                    onClick = {
                        runOneShot(scanLabel) { onLine ->
                            // The scan is only worth running because it changes the
                            // profile: the core names the gateway it kept.
                            val profile = state.toProfileItem(initialConfig)
                            val found = AetherScanner.scan(context, profile) { line ->
                                onLine(line)
                            }
                            if (found != null) {
                                AetherScanner.apply(profile, found)
                                runOnUiThread {
                                    state.address = profile.server.orEmpty()
                                    state.port = profile.serverPort.orEmpty()
                                    state.aetherWiwOuter = profile.aetherWiwOuter.orEmpty()
                                    state.aetherWiwInner = profile.aetherWiwInner.orEmpty()
                                    // A scan names a nameless profile the way a save
                                    // would, so the card and the editor agree even
                                    // before the profile is saved.
                                    if (state.remarks.isBlank()) {
                                        state.remarks = uniqueRemarks(AetherFmt.defaultRemarks(profile))
                                    }
                                }
                            }
                            found != null
                        }
                    },
                    enabled = busy == null && hasKey,
                    loading = busy == scanLabel,
                    fillWidth = liquid,
                    modifier = if (liquid) Modifier.padding(horizontal = 16.dp) else Modifier,
                )

                Spacer(Modifier.height(12.dp))
                FormActionButton(
                    label = resetLabel,
                    onClick = {
                        if (busy != null) return@FormActionButton
                        keys.runOneShot(scope, resetLabel, silent = false, block = {
                            AetherIdentityManager.reset(context)
                            true
                        })
                    },
                    enabled = busy == null && hasKey,
                    style = FormActionStyle.Text,
                )

                Spacer(Modifier.height(8.dp))
                FormNoteText(
                    text = noteLabel,
                    contentPadding = labelPadding,
                )

                if (log.isNotEmpty()) {
                    Spacer(Modifier.height(16.dp))
                    FormLogPanel(
                        text = log.takeLast(10).joinToString("\n"),
                        modifier = if (liquid) Modifier.padding(horizontal = 16.dp) else Modifier,
                    )
                }
                }
            }
        }
    }

    @Composable
    private fun StepHeader(number: Int, label: String, working: Boolean) {
        val palette = LocalGlassPalette.current
        val liquid = palette.isLiquid
        Row(
            modifier = if (liquid) {
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp)
            } else Modifier,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (liquid) {
                Box(
                    modifier = Modifier
                        .matteSurface(
                            palette = palette,
                            shape = RoundedCornerShape(9.dp),
                            selected = working,
                            elevation = 3.dp,
                        )
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        number.toString(),
                        style = MaterialTheme.typography.labelLarge,
                        color = when {
                            working && palette.isDark -> Color.White
                            working -> Color(0xFF063A5E)
                            else -> palette.accent
                        },
                    )
                }
            } else {
                Surface(
                    shape = MaterialTheme.shapes.extraSmall,
                    color = if (working) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.secondaryContainer,
                ) {
                    Text(
                        number.toString(),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Text(label, style = MaterialTheme.typography.titleSmall)
        }
    }
}
