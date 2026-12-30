package com.aras.client.ui.compose

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aras.client.R

enum class FormActionStyle {
    Primary,
    Outline,
    Text,
}

enum class FormNoteTone {
    Normal,
    Error,
}

/**
 * The editor's action control. In the Glass theme it is a liquid-glass pill
 * with the palette's accent ink so it sits with the fields; every other theme
 * keeps the stock Material button it replaces.
 */
@Composable
fun FormActionButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    style: FormActionStyle = FormActionStyle.Primary,
    loading: Boolean = false,
    fillWidth: Boolean = false,
) {
    val palette = LocalGlassPalette.current
    if (!palette.isLiquid) {
        val content: @Composable RowScope.() -> Unit = {
            if (loading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = when (style) {
                        FormActionStyle.Primary -> MaterialTheme.colorScheme.onPrimary
                        else -> MaterialTheme.colorScheme.primary
                    },
                )
                Spacer(Modifier.width(8.dp))
            }
            Text(label)
        }
        when (style) {
            FormActionStyle.Primary -> Button(
                onClick = onClick,
                enabled = enabled,
                modifier = modifier,
                content = content,
            )

            FormActionStyle.Outline -> OutlinedButton(
                onClick = onClick,
                enabled = enabled,
                modifier = modifier,
                content = content,
            )

            FormActionStyle.Text -> TextButton(
                onClick = onClick,
                enabled = enabled,
                modifier = modifier,
                content = { Text(label) },
            )
        }
        return
    }

    val shape = remember { RoundedCornerShape(16.dp) }
    val interactionSource = remember { MutableInteractionSource() }
    val alpha = if (enabled) 1f else 0.42f
    val ink = when (style) {
        FormActionStyle.Primary -> Color.White
        FormActionStyle.Outline, FormActionStyle.Text -> palette.accent
    }.copy(alpha = alpha)

    val base = modifier.then(if (fillWidth) Modifier.fillMaxWidth() else Modifier)
    val surface = when (style) {
        FormActionStyle.Primary -> base
            .graphicsLayer { this.alpha = alpha }
            .pressScale(interactionSource, 0.97f)
            // One blue gradient lens for primary actions: top highlight, white
            // ring and azure shadow.
            .primaryLens(palette = palette, shape = shape, elevation = 7.dp)
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 20.dp, vertical = 13.dp)

        FormActionStyle.Outline -> base
            .pressScale(interactionSource, 0.97f)
            .then(
                Modifier.liquidGlass(
                    palette = palette,
                    material = GlassMaterial.Regular,
                    shape = shape,
                    elevation = 1.dp,
                )
            )
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 20.dp, vertical = 12.dp)

        FormActionStyle.Text -> base
            .pressScale(interactionSource, 0.97f)
            .clip(shape)
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 14.dp, vertical = 10.dp)
    }

    Row(
        modifier = surface,
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (loading) {
            CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                strokeWidth = 2.dp,
                color = ink,
            )
            Spacer(Modifier.width(8.dp))
        }
        Text(
            text = label,
            color = ink,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * A glass card in the Glass theme and the stock Material card elsewhere, so the
 * sections that were cards keep their bounds in every theme.
 */
@Composable
fun FormCard(
    modifier: Modifier = Modifier,
    shape: Shape = remember { RoundedCornerShape(22.dp) },
    material: GlassMaterial = GlassMaterial.Regular,
    elevation: Dp = 3.dp,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    val palette = LocalGlassPalette.current
    if (!palette.isLiquid) {
        Card(modifier = modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(contentPadding), content = content)
        }
        return
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .matteSurface(palette, shape, elevation = elevation)
            .padding(contentPadding),
        content = content,
    )
}

/**
 * One titled group of editor fields: a card (glass or stock Material) with a
 * section label and its fields, so a long profile editor reads as a few clear
 * sections instead of an undifferentiated run of inputs.
 */
@Composable
fun FormSection(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    FormCard(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
    ) {
        Column(modifier = Modifier.padding(bottom = 12.dp)) {
            FormSectionHeader(title = title)
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(2.dp),
                content = content,
            )
        }
    }
}

/** A quiet action note in the editor, aligned with the fields around it. */
@Composable
fun FormNoteText(
    text: String,
    modifier: Modifier = Modifier,
    tone: FormNoteTone = FormNoteTone.Normal,
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
) {
    val palette = LocalGlassPalette.current
    val color = when {
        palette.isLiquid && tone == FormNoteTone.Error -> palette.danger
        palette.isLiquid -> palette.faint
        tone == FormNoteTone.Error -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Text(
        text = text,
        modifier = modifier.padding(contentPadding),
        style = MaterialTheme.typography.bodySmall,
        color = color,
    )
}


/** A hairline divider that uses the palette's rim colour in the Glass theme. */
@Composable
fun FormDivider(
    modifier: Modifier = Modifier,
) {
    val palette = LocalGlassPalette.current
    if (!palette.isLiquid) {
        HorizontalDivider(modifier = modifier)
        return
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .height(1.dp)
            .background(palette.hairline),
    )
}

/** A group label inside an editor screen. */
@Composable
fun FormSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
) {
    val palette = LocalGlassPalette.current
    val liquid = palette.isLiquid
    Text(
        text = if (liquid) title.uppercase() else title,
        modifier = modifier
            .fillMaxWidth()
            .padding(
                start = if (liquid) 18.dp else 16.dp,
                end = 16.dp,
                top = if (liquid) 14.dp else 8.dp,
                bottom = 6.dp,
            ),
        style = if (liquid) {
            MaterialTheme.typography.labelSmall.copy(
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.7.sp,
            )
        } else {
            MaterialTheme.typography.titleSmall
        },
        color = if (liquid) palette.faint else MaterialTheme.colorScheme.secondary,
    )
}

/** A checkbox row with a glass treatment in the Glass theme. */
@Composable
fun FormCheckboxRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val palette = LocalGlassPalette.current
    if (!palette.isLiquid) {
        Row(
            modifier = modifier
                .fillMaxWidth()
                .toggleable(
                    value = checked,
                    enabled = enabled,
                    role = Role.Checkbox,
                    onValueChange = onCheckedChange,
                )
                .padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked = checked, onCheckedChange = null, enabled = enabled)
            Spacer(Modifier.width(12.dp))
            Text(text = label, style = MaterialTheme.typography.bodyMedium)
        }
        return
    }

    val shape = remember { RoundedCornerShape(16.dp) }
    val interactionSource = remember { MutableInteractionSource() }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 3.dp)
            .pressScale(interactionSource, 0.99f)
            .matteSurface(palette, shape, selected = checked, elevation = 3.dp)
            .toggleable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                value = checked,
                enabled = enabled,
                role = Role.Checkbox,
                onValueChange = onCheckedChange,
            )
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FormCheckIndicator(checked = checked, enabled = enabled)
        Spacer(Modifier.width(12.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = if (enabled) MaterialTheme.colorScheme.onSurface
            else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
        )
    }
}

@Composable
private fun FormCheckIndicator(
    checked: Boolean,
    enabled: Boolean,
) {
    val palette = LocalGlassPalette.current
    val shape = remember { RoundedCornerShape(7.dp) }
    val alpha = if (enabled) 1f else 0.42f
    Box(
        modifier = Modifier
            .size(22.dp)
            .clip(shape)
            .background(if (checked) palette.accent.copy(alpha = alpha) else Color.Transparent)
            .border(
                width = 1.6.dp,
                color = if (checked) palette.accent.copy(alpha = alpha)
                else palette.faint.copy(alpha = 0.7f * alpha),
                shape = shape,
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (checked) {
            androidx.compose.material3.Icon(
                painter = painterResource(R.drawable.ic_fab_check),
                contentDescription = null,
                tint = Color.White.copy(alpha = alpha),
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

/** The radio dot a pick-list row uses: palette ring in Glass, stock elsewhere. */
@Composable
fun FormRadioIndicator(
    selected: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val palette = LocalGlassPalette.current
    if (!palette.isLiquid) {
        RadioButton(selected = selected, onClick = null, enabled = enabled, modifier = modifier)
        return
    }
    val alpha = if (enabled) 1f else 0.42f
    Box(
        modifier = modifier
            .size(22.dp)
            .border(
                width = 2.dp,
                color = if (selected) palette.accent.copy(alpha = alpha)
                else palette.faint.copy(alpha = 0.7f * alpha),
                shape = CircleShape,
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(palette.accent.copy(alpha = alpha)),
            )
        }
    }
}

/** The monospace log box the Aether actions report into. */
@Composable
fun FormLogPanel(
    text: String,
    modifier: Modifier = Modifier,
) {
    val palette = LocalGlassPalette.current
    val style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
    if (!palette.isLiquid) {
        Surface(
            modifier = modifier.fillMaxWidth(),
            color = MaterialTheme.colorScheme.surfaceVariant,
            shape = MaterialTheme.shapes.small,
        ) {
            Text(text, modifier = Modifier.padding(10.dp), style = style)
        }
        return
    }
    val shape = remember { RoundedCornerShape(14.dp) }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .matteSurface(palette, shape, elevation = 3.dp)
            .padding(12.dp),
    ) {
        Text(
            text = text,
            style = style,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

/** A text field sized for use inside a dialog. */
@Composable
fun FormDialogTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    singleLine: Boolean = false,
    textStyle: TextStyle = MaterialTheme.typography.bodyMedium,
) {
    val palette = LocalGlassPalette.current
    val liquid = palette.isLiquid
    val shape = remember { RoundedCornerShape(18.dp) }
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = label?.let { { Text(it) } },
        singleLine = singleLine,
        textStyle = textStyle,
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
                    .copy(alpha = 0.32f),
            ),
        ),
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (liquid) {
                    Modifier.matteSurface(palette, shape, elevation = 2.dp)
                } else Modifier
            ),
    )
}
