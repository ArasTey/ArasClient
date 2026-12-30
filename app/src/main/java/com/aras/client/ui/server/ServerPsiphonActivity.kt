package com.aras.client.ui.server

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.aras.client.R
import com.aras.client.core.aether.AetherCoreManager
import com.aras.client.dto.entities.ProfileItem
import com.aras.client.enums.AetherPsiphonCdnSet
import com.aras.client.enums.EConfigType
import com.aras.client.extension.toastError
import com.aras.client.extension.toastSuccess
import com.aras.client.fmt.CarrierFmt
import com.aras.client.ui.compose.CarrierPortField
import com.aras.client.ui.compose.CollapsiblePreferenceGroupHeader
import com.aras.client.ui.compose.FlagIcon
import com.aras.client.ui.compose.FormActionButton
import com.aras.client.ui.compose.FormActionStyle
import com.aras.client.ui.compose.FormCheckboxRow
import com.aras.client.ui.compose.FormDialogTextField
import com.aras.client.ui.compose.FormDropdownField
import com.aras.client.ui.compose.FormSection
import com.aras.client.ui.compose.FormNoteText
import com.aras.client.ui.compose.FormRadioIndicator
import com.aras.client.ui.compose.FormTextField
import com.aras.client.ui.compose.FormToggleField
import com.aras.client.ui.compose.LocalGlassPalette
import com.aras.client.ui.compose.appDialogContainerColor
import com.aras.client.ui.compose.appDialogModifier
import com.aras.client.ui.compose.appDialogShape
import com.aras.client.ui.compose.matteSurface
import com.aras.client.ui.compose.pressScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Editor for a Psiphon profile that runs on its own, without an Aether tunnel.
 *
 * The app dials the core's loopback listener, so there is no server address to ask
 * for; the region is the setting that decides which country Psiphon exits from.
 */
class ServerPsiphonActivity : BaseServerActivity() {

    override val serverConfigType: EConfigType = EConfigType.PSIPHON

    // Whether this save filled the listen port itself, which is what the name says.
    private var listenPortWasAuto = false

    @Composable
    override fun ScreenContent() {
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        val uiState = rememberSaveable(saver = ServerUiState.Saver) {
            ServerUiState.from(initialConfig = initialConfig).apply {
                configType = EConfigType.PSIPHON
            }
        }

        ServerEditorScaffold(
            title = "Psiphon",
            onSaveClick = {
                listenPortWasAuto = uiState.aetherListenPort.isBlank()
                if (listenPortWasAuto) {
                    uiState.aetherListenPort = pickCarrierListenPort()
                }
                saveServer(uiState)
            }
        ) {
            FormSection(title = stringResource(R.string.server_section_connection)) {
            FormTextField(
                stringResource(R.string.server_lab_remarks),
                uiState.remarks,
                { uiState.remarks = it }
            )
            RegionPickerField(
                value = uiState.aetherPsiphonRegion,
                onPick = { uiState.aetherPsiphonRegion = it },
            )
            FormDropdownField(
                label = stringResource(R.string.server_lab_aether_psiphon_mode),
                value = uiState.aetherPsiphonMode,
                options = stringArrayResource(R.array.aether_psiphon_modes).toList(),
                onValueChange = { uiState.aetherPsiphonMode = it },
            )
            FormTextField(
                stringResource(R.string.server_lab_aether_psiphon_cdn_ips),
                uiState.aetherPsiphonCdnIps,
                { uiState.aetherPsiphonCdnIps = it },
            )
            FormTextField(
                stringResource(R.string.server_lab_aether_psiphon_cdn_sni),
                uiState.aetherPsiphonCdnSni,
                { uiState.aetherPsiphonCdnSni = it },
            )
            PsiphonCdnSetsField(uiState)
            FormToggleField(
                label = stringResource(R.string.server_lab_aether_psiphon_bundled),
                checked = uiState.aetherPsiphonBundledList,
                onCheckedChange = { uiState.aetherPsiphonBundledList = it },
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
            CarrierPortField(
                value = uiState.aetherListenPort,
                onValueChange = { uiState.aetherListenPort = it },
                pickAuto = { pickCarrierListenPort() },
            )
            FormNoteText(
                text = stringResource(R.string.server_lab_psiphon_note),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            )
            }
        }
    }

    /**
     * A Psiphon profile has no address to check and its name is optional — a blank
     * one is filled in after every check passes.
     */
    override fun validateBasicConfig(state: ServerUiState): Boolean = true

    override fun nameProfile(state: ServerUiState, config: ProfileItem) {
        if (config.remarks.isBlank()) {
            config.remarks = uniqueRemarks(CarrierFmt.defaultRemarks(config, listenPortWasAuto))
        }
    }

    override fun validateProtocolConfig(config: ProfileItem): Boolean = validateCarrierConfig(config)
}

/** The countries the bundled flag set knows, by ISO code and display name. */
private data class RegionOption(val code: String, val name: String)

/**
 * Which of the edge lists built into Psiphon the fronting scan tries. Nine of
 * them, folded behind a line that names the choice; none chosen means all.
 */
@Composable
private fun PsiphonCdnSetsField(state: ServerUiState) {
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
            FormCheckboxRow(
                label = labels.getOrElse(set.ordinal) { set.type },
                checked = selected,
                onCheckedChange = { state.setPsiphonCdnSet(set, it) },
            )
        }
    }
}

@Composable
private fun RegionPickerField(value: String, onPick: (String) -> Unit) {
    val context = LocalContext.current
    var show by rememberSaveable { mutableStateOf(false) }
    val locale = LocalConfiguration.current.locales[0]
    val code = value.takeIf { it.isNotBlank() }
    val automatic = stringResource(R.string.server_lab_carrier_region_auto)
    val name = code?.let { region ->
        runCatching { Locale.Builder().setRegion(region).build().getDisplayCountry(locale) }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: region
    }
    // The list's own countries, so a code with no server behind it is not offered.
    val offered by produceState(initialValue = emptyList<String>()) {
        this.value = withContext(Dispatchers.IO) { AetherCoreManager.psiphonRegions(context) }
    }

    val palette = LocalGlassPalette.current
    val liquid = palette.isLiquid
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
    ) {
        Text(
            stringResource(R.string.server_lab_carrier_region),
            style = MaterialTheme.typography.bodySmall,
            color = if (liquid) palette.faint else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(4.dp))
        if (liquid) {
            val shape = remember { RoundedCornerShape(16.dp) }
            val interactionSource = remember { MutableInteractionSource() }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .pressScale(interactionSource, 0.985f)
                    .matteSurface(palette, shape, elevation = 5.dp)
                    .clip(shape)
                    .clickable(
                        interactionSource = interactionSource,
                        indication = LocalIndication.current,
                        role = Role.Button,
                    ) { show = true }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (code != null) {
                    FlagIcon(iso = code, width = 26.dp, height = 18.dp)
                    Spacer(Modifier.width(10.dp))
                }
                Text(
                    if (code != null) "$name ($code)" else automatic,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    painter = painterResource(R.drawable.ic_expand_more_24dp),
                    contentDescription = null,
                    tint = palette.faint,
                )
            }
        } else {
            OutlinedCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { show = true }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (code != null) {
                        FlagIcon(iso = code, width = 26.dp, height = 18.dp)
                        Spacer(Modifier.width(10.dp))
                    }
                    Text(
                        if (code != null) "$name ($code)" else automatic,
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(
                        painter = painterResource(R.drawable.ic_expand_more_24dp),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }

    if (show) {
        RegionPickerDialog(
            selected = value,
            offered = offered,
            onPick = onPick,
            onDismiss = { show = false },
        )
    }
}

@Composable
private fun RegionPickerDialog(
    selected: String,
    offered: List<String>,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val regions = remember(locale, offered) {
        val files = runCatching { context.assets.list("flags")?.toSet() }.getOrNull().orEmpty()
        // Until the list is read, or when it is missing, every country the flag set
        // knows stays on offer; once it is read, only Psiphon's own countries do.
        val codes = offered.ifEmpty { Locale.getISOCountries().toList() }
        codes
            .filter { "${it.lowercase(Locale.ROOT)}.svg" in files }
            .map { code ->
                RegionOption(
                    code,
                    runCatching { Locale.Builder().setRegion(code).build().getDisplayCountry(locale) }
                        .getOrNull()
                        ?.takeIf { it.isNotBlank() }
                        ?: code,
                )
            }
            .sortedBy { it.name.lowercase(locale) }
    }
    var query by rememberSaveable { mutableStateOf("") }
    val visible = remember(query, regions) {
        val text = query.trim()
        if (text.isEmpty()) {
            regions
        } else {
            regions.filter {
                it.name.contains(text, ignoreCase = true) || it.code.contains(text, ignoreCase = true)
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.server_lab_carrier_region)) },
        text = {
            Column {
                FormDialogTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = stringResource(R.string.server_lab_carrier_region_search),
                    singleLine = true,
                )
                Spacer(Modifier.height(8.dp))
                LazyColumn(modifier = Modifier.heightIn(max = 420.dp)) {
                    item {
                        RegionRow(
                            code = null,
                            name = stringResource(R.string.server_lab_carrier_region_auto),
                            selected = selected.isBlank(),
                            onClick = {
                                onPick("")
                                onDismiss()
                            },
                        )
                    }
                    items(visible, key = { it.code }) { option ->
                        RegionRow(
                            code = option.code,
                            name = option.name,
                            selected = selected == option.code,
                            onClick = {
                                onPick(option.code)
                                onDismiss()
                            },
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            FormActionButton(
                label = stringResource(R.string.action_cancel),
                onClick = onDismiss,
                style = FormActionStyle.Text,
            )
        },
        modifier = appDialogModifier(),
        shape = appDialogShape(),
        containerColor = appDialogContainerColor(),
    )
}

@Composable
private fun RegionRow(
    code: String?,
    name: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val palette = LocalGlassPalette.current
    val liquid = palette.isLiquid
    val shape = remember { RoundedCornerShape(16.dp) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (liquid) {
                    Modifier
                        .padding(horizontal = 4.dp, vertical = 2.dp)
                        .then(
                            if (selected) {
                                Modifier.matteSurface(
                                    palette = palette,
                                    shape = shape,
                                    selected = true,
                                    elevation = 3.dp,
                                )
                            } else Modifier
                        )
                        .clip(shape)
                } else Modifier
            )
            .selectable(selected = selected, onClick = onClick, role = Role.RadioButton)
            .padding(
                vertical = if (liquid) 9.dp else 10.dp,
                horizontal = if (liquid) 10.dp else 4.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FormRadioIndicator(selected = selected)
        Spacer(Modifier.width(if (liquid) 10.dp else 8.dp))
        if (code != null) {
            FlagIcon(iso = code, width = 24.dp, height = 18.dp)
            Spacer(Modifier.width(10.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.bodyMedium)
            if (code != null) {
                Text(
                    code,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (liquid) palette.faint else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
