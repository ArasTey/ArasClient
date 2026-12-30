package com.aras.client.ui.compose

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aras.client.R

@Composable
fun FormTextField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    keyboardType: KeyboardType = KeyboardType.Text,
    placeholder: String? = null,
    maxLines: Int = 1,
) {
    val palette = LocalGlassPalette.current
    val liquid = palette.isLiquid
    val shape = remember { RoundedCornerShape(18.dp) }
    val interactionSource = remember { MutableInteractionSource() }
    val focused by interactionSource.collectIsFocusedAsState()
    val focusProgress by animateFloatAsState(
        targetValue = if (focused) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.74f, stiffness = 420f),
        label = "fieldFocus",
    )
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
    ) {
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            placeholder = placeholder?.let { { Text(it) } },
            singleLine = maxLines <= 1,
            maxLines = maxLines,
            shape = shape,
            enabled = enabled,
            interactionSource = interactionSource,
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = Color.Transparent,
                unfocusedContainerColor = Color.Transparent,
                disabledContainerColor = Color.Transparent,
                errorContainerColor = Color.Transparent,
                focusedBorderColor = if (liquid) Color.Transparent else palette.accent,
                unfocusedBorderColor = if (liquid) Color.Transparent else MaterialTheme.colorScheme.outline,
                disabledBorderColor = if (liquid) Color.Transparent else MaterialTheme.colorScheme.outlineVariant,
                errorBorderColor = if (liquid) palette.danger else MaterialTheme.colorScheme.error,
                cursorColor = if (liquid) palette.accent else MaterialTheme.colorScheme.secondary,
                selectionColors = TextSelectionColors(
                    handleColor = if (liquid) palette.accent else MaterialTheme.colorScheme.secondary,
                    backgroundColor = (if (liquid) palette.accent else MaterialTheme.colorScheme.secondary)
                        .copy(alpha = if (liquid) 0.32f else 0.4f)
                )
            ),
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (liquid) {
                        Modifier.matteSurface(
                            palette = palette,
                            shape = shape,
                            selected = focused,
                            elevation = 2.dp + 2.dp * focusProgress,
                        )
                    } else Modifier
                )
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FormDropdownField(
    label: String,
    value: String,
    options: List<String>,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    editable: Boolean = false,
    enabled: Boolean = true,
    placeholder: String? = null,
    supportingText: String? = null,
    defaultOption: String? = null,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val menuScrollState = rememberScrollState()
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val palette = LocalGlassPalette.current

    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { newExpanded ->
            if (!enabled) return@ExposedDropdownMenuBox
            if (!editable && newExpanded) {
                keyboardController?.hide()
            }
            expanded = newExpanded
        },
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
    ) {
        val liquid = palette.isLiquid
        val fieldShape = remember { RoundedCornerShape(18.dp) }
        val interactionSource = remember { MutableInteractionSource() }
        val focused by interactionSource.collectIsFocusedAsState()
        OutlinedTextField(
            value = value,
            onValueChange = { if (editable) onValueChange(it) },
            readOnly = !editable,
            enabled = enabled,
            label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            placeholder = { if (placeholder != null) Text(placeholder) },
            supportingText = supportingText?.let { { Text(it) } },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            shape = fieldShape,
            interactionSource = interactionSource,
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = Color.Transparent,
                unfocusedContainerColor = Color.Transparent,
                disabledContainerColor = Color.Transparent,
                errorContainerColor = Color.Transparent,
                focusedBorderColor = if (liquid) Color.Transparent else palette.accent,
                unfocusedBorderColor = if (liquid) Color.Transparent else MaterialTheme.colorScheme.outline,
                disabledBorderColor = if (liquid) Color.Transparent else MaterialTheme.colorScheme.outlineVariant,
                errorBorderColor = if (liquid) palette.danger else MaterialTheme.colorScheme.error,
                cursorColor = if (liquid) palette.accent else MaterialTheme.colorScheme.secondary,
                selectionColors = TextSelectionColors(
                    handleColor = if (liquid) palette.accent else MaterialTheme.colorScheme.secondary,
                    backgroundColor = (if (liquid) palette.accent else MaterialTheme.colorScheme.secondary)
                        .copy(alpha = if (liquid) 0.32f else 0.4f)
                )
            ),
            modifier = Modifier
                .menuAnchor(
                    type = if (editable) ExposedDropdownMenuAnchorType.PrimaryEditable
                    else ExposedDropdownMenuAnchorType.PrimaryNotEditable
                )
                .fillMaxWidth()
                .then(
                    if (liquid) {
                        Modifier.matteSurface(
                            palette = palette,
                            shape = fieldShape,
                            selected = expanded || focused,
                            elevation = 3.dp,
                        )
                    } else Modifier
                )
                .onFocusChanged { focusState ->
                    if (!editable && focusState.isFocused) {
                        keyboardController?.hide()
                    }
                }
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier
                .verticalScrollbar(menuScrollState)
                .then(
                    if (liquid) Modifier.liquidGlass(palette, GlassMaterial.Dark, RoundedCornerShape(16.dp))
                    else Modifier
                ),
            scrollState = menuScrollState,
            shape = RoundedCornerShape(16.dp),
            containerColor = if (liquid) Color.Transparent else MaterialTheme.colorScheme.surface
        ) {
            // A first entry, by its name, whose pick blanks the field, as the
            // default of a preset field does.
            defaultOption?.let { name ->
                DropdownMenuItem(
                    text = { Text(name) },
                    onClick = {
                        onValueChange("")
                        expanded = false
                        focusManager.clearFocus()
                    }
                )
                HorizontalDivider()
            }
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(option) },
                    onClick = {
                        onValueChange(option)
                        expanded = false
                        focusManager.clearFocus()
                    }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FormToggleField(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val palette = LocalGlassPalette.current
    val liquid = palette.isLiquid
    val shape = remember { RoundedCornerShape(18.dp) }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .then(if (liquid) Modifier.liquidGlass(palette, GlassMaterial.Regular, shape, elevation = 2.dp) else Modifier)
            .padding(horizontal = if (liquid) 14.dp else 0.dp, vertical = if (liquid) 8.dp else 0.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled)
    }
}

/**
 * The listen port of a carrier that runs on its own, as a choice rather than a
 * bare number: Auto lets the app pick a free port when the profile is saved,
 * Custom names one. The saved profile always keeps a concrete port, so the
 * choice is only over who picks it.
 */
@Composable
fun CarrierPortField(
    value: String,
    onValueChange: (String) -> Unit,
    pickAuto: () -> String,
    modifier: Modifier = Modifier,
) {
    val palette = LocalGlassPalette.current
    val auto = value.isBlank()
    Column(modifier = modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(horizontal = 16.dp)) {
            Text(
                stringResource(R.string.server_lab_aether_listen_port),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PortModeChip(
                    label = stringResource(R.string.aether_opt_auto),
                    selected = auto,
                    onClick = { if (!auto) onValueChange("") },
                    modifier = Modifier.weight(1f),
                )
                PortModeChip(
                    label = stringResource(R.string.server_lab_carrier_port_custom),
                    selected = !auto,
                    onClick = { if (auto) onValueChange(pickAuto()) },
                    modifier = Modifier.weight(1f),
                )
            }
            if (auto) {
                // The port a save without a number picks up, shown so it never
                // appears out of nowhere.
                val preview = remember { pickAuto() }
                Text(
                    stringResource(R.string.server_lab_carrier_port_auto_hint, preview),
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.faint,
                    modifier = Modifier.padding(start = 3.dp, top = 6.dp),
                )
            }
        }
        if (!auto) {
            FormTextField(
                stringResource(R.string.server_lab_carrier_port_custom),
                value,
                onValueChange,
                keyboardType = KeyboardType.Number,
            )
        }
    }
}

@Composable
private fun PortModeChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalGlassPalette.current
    val liquid = palette.isLiquid
    val shape = RoundedCornerShape(12.dp)
    val interactionSource = remember { MutableInteractionSource() }
    val selection by animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.74f, stiffness = 420f),
        label = "portModeSelection",
    )
    Box(
        modifier = modifier
            .then(
                if (liquid) {
                    Modifier
                        .pressScale(interactionSource, 0.97f)
                        .then(
                            if (selected) {
                                Modifier
                                    .clip(shape)
                                    .background(
                                        palette.accent.copy(alpha = if (palette.isDark) 0.20f else 0.11f),
                                        shape,
                                    )
                                    .border(0.9.dp, palette.accent.copy(alpha = 0.62f), shape)
                            } else {
                                Modifier.matteSurface(palette, shape, elevation = 3.dp)
                            }
                        )
                } else {
                    Modifier
                        .clip(shape)
                        .background(
                            if (selected) palette.accent.copy(alpha = if (palette.isDark) 0.20f else 0.14f)
                            else palette.glassTop.copy(alpha = if (palette.isDark) 0.10f else 0.38f),
                            shape,
                        )
                        .border(
                            width = 0.8.dp,
                            color = if (selected) palette.accent.copy(alpha = 0.65f) else palette.hairline,
                            shape = shape,
                        )
                }
            )
            .clickable(interactionSource = interactionSource, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) palette.accent else MaterialTheme.colorScheme.onSurface,
        )
    }
}
