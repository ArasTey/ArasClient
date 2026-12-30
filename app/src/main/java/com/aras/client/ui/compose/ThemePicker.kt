package com.aras.client.ui.compose

import android.graphics.Color as AndroidColor
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aras.client.R
import java.util.Locale

private const val PHONE_SHAPE = 1080f / 2400f

/**
 * Theme chooser. The primary choice is the rendering mode — Normal keeps the
 * stock flat surfaces, Glass switches the whole app to NullUI liquid glass.
 * Below it the four appearances plus Custom are revealed for the active mode,
 * and the hero/tile previews are rendered live so every colour, appearance and
 * custom palette is visible before anything is committed.
 */
@Composable
fun ThemePicker(
    state: ThemeState,
    twoColumn: Boolean,
    modifier: Modifier = Modifier,
    onModeSelect: (AppThemeMode) -> Unit,
    onAppearanceSelect: (ThemeAppearance) -> Unit,
    onCustomPrimaryChange: (Color) -> Unit,
    onCustomBackgroundChange: (Color) -> Unit,
    onTwoColumnChange: (Boolean) -> Unit,
) {
    val palette = LocalGlassPalette.current
    val heroShape = remember { RoundedCornerShape(28.dp) }

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            AppThemeMode.entries.forEach { mode ->
                ModeOption(
                    label = modeLabel(mode),
                    selected = state.mode == mode,
                    modifier = Modifier.weight(1f),
                    onClick = { onModeSelect(mode) }
                )
            }
        }

        Spacer(Modifier.height(14.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (palette.isLiquid) {
                        Modifier.liquidGlass(palette, GlassMaterial.Soft, heroShape, elevation = 2.dp)
                    } else {
                        Modifier
                            .clip(heroShape)
                            .background(if (palette.isDark) Color(0x0FFFFFFF) else Color(0x0A000000))
                            .border(0.7.dp, palette.hairline, heroShape)
                    }
                )
                .padding(vertical = 20.dp),
            contentAlignment = Alignment.Center
        ) {
            Crossfade(
                targetState = Triple(state.mode, state.appearance, twoColumn),
                animationSpec = tween(240),
                label = "themeHero"
            ) { (mode, appearance, two) ->
                val previewResolved = rememberResolvedTheme(
                    state.copy(mode = mode, appearance = appearance)
                )
                if (mode == AppThemeMode.NORMAL && appearance != ThemeAppearance.CUSTOM) {
                    Box(
                        modifier = Modifier
                            .height(260.dp)
                            .width(260.dp * PHONE_SHAPE)
                            .clip(RoundedCornerShape(22.dp))
                            .border(1.6.dp, palette.accent.copy(alpha = 0.5f), RoundedCornerShape(22.dp))
                            .padding(3.dp)
                    ) {
                        Image(
                            painter = painterResource(themeHeroRes(appearance, two)),
                            contentDescription = appearanceLabel(appearance),
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(RoundedCornerShape(19.dp))
                        )
                    }
                } else {
                    ThemeLivePreview(
                        resolved = previewResolved,
                        twoColumn = two,
                        compact = false,
                        tint = if (appearance == ThemeAppearance.CUSTOM) state.customBackground else Color.Unspecified,
                        modifier = Modifier
                            .height(260.dp)
                            .width(260.dp * PHONE_SHAPE)
                    )
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        Text(
            text = modeLabel(state.mode) + " · " + appearanceLabel(state.appearance),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.fillMaxWidth(),
            textAlign = TextAlign.Center
        )
        if (state.mode == AppThemeMode.NORMAL && state.appearance.isDynamic) {
            Spacer(Modifier.height(3.dp))
            Text(
                text = stringResource(R.string.theme_dynamic_hint),
                style = MaterialTheme.typography.bodySmall,
                color = palette.faint,
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Center
            )
        }
        Spacer(Modifier.height(14.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            PickerChip(
                label = stringResource(R.string.theme_layout_one_column),
                selected = !twoColumn,
                modifier = Modifier.weight(1f),
                onClick = { onTwoColumnChange(false) }
            )
            PickerChip(
                label = stringResource(R.string.theme_layout_two_column),
                selected = twoColumn,
                modifier = Modifier.weight(1f),
                onClick = { onTwoColumnChange(true) }
            )
        }

        Spacer(Modifier.height(18.dp))

        AnimatedContent(
            targetState = state.mode,
            transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(160)) },
            label = "appearanceSection"
        ) { mode ->
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = if (mode == AppThemeMode.GLASS) {
                        stringResource(R.string.theme_glass_appearance)
                    } else {
                        stringResource(R.string.theme_normal_appearance)
                    },
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.faint,
                    modifier = Modifier.padding(start = 4.dp, bottom = 10.dp)
                )
                ThemeAppearance.entries.chunked(2).forEach { rowItems ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        rowItems.forEach { appearance ->
                            ThemeTile(
                                mode = mode,
                                appearance = appearance,
                                state = state,
                                twoColumn = twoColumn,
                                selected = state.mode == mode && state.appearance == appearance,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    if (state.mode != mode) onModeSelect(mode)
                                    onAppearanceSelect(appearance)
                                }
                            )
                        }
                        if (rowItems.size == 1) Spacer(Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(12.dp))
                }
            }
        }

        AnimatedVisibility(
            visible = state.appearance == ThemeAppearance.CUSTOM,
            enter = fadeIn(tween(220)),
            exit = fadeOut(tween(150))
        ) {
            CustomColorEditor(
                primary = state.customPrimary,
                background = state.customBackground,
                onPrimaryChange = onCustomPrimaryChange,
                onBackgroundChange = onCustomBackgroundChange,
                modifier = Modifier.padding(top = 2.dp, bottom = 4.dp)
            )
        }
    }
}

@Composable
private fun modeLabel(mode: AppThemeMode): String = when (mode) {
    AppThemeMode.NORMAL -> stringResource(R.string.theme_mode_normal)
    AppThemeMode.GLASS -> stringResource(R.string.theme_mode_glass)
}

@Composable
private fun appearanceLabel(appearance: ThemeAppearance): String = when (appearance) {
    ThemeAppearance.DARK -> stringResource(R.string.theme_appearance_dark)
    ThemeAppearance.LIGHT -> stringResource(R.string.theme_appearance_light)
    ThemeAppearance.DARK_DYNAMIC -> stringResource(R.string.theme_appearance_dark_dynamic)
    ThemeAppearance.LIGHT_DYNAMIC -> stringResource(R.string.theme_appearance_light_dynamic)
    ThemeAppearance.CUSTOM -> stringResource(R.string.theme_appearance_custom)
}

@Composable
private fun PickerSurface(
    selected: Boolean,
    shape: androidx.compose.ui.graphics.Shape,
    selection: Float,
    modifier: Modifier = Modifier,
): Modifier {
    val palette = LocalGlassPalette.current
    // Segmented pills stay flat: a tinted fill and a hairline ring, with the
    // accent reserved for the selected option. No nested elevation layers.
    return modifier
        .clip(shape)
        .background(
            when {
                selected && palette.isLiquid ->
                    palette.accent.copy(alpha = if (palette.isDark) 0.20f else 0.11f)
                selected -> palette.chipFill
                palette.isDark -> Color(0x0FFFFFFF)
                else -> Color(0x0A000000)
            },
            shape
        )
        .border(
            width = if (selected) 1.2.dp else 0.7.dp,
            color = if (selected) palette.accent.copy(alpha = 0.62f) else palette.hairline,
            shape = shape
        )
}

@Composable
private fun ModeOption(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val palette = LocalGlassPalette.current
    val shape = remember { RoundedCornerShape(18.dp) }
    val interactionSource = remember { MutableInteractionSource() }
    val selection by animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.74f, stiffness = 420f),
        label = "themeMode"
    )
    val textColor by animateColorAsState(
        targetValue = if (selected) palette.chipText else palette.faint,
        animationSpec = tween(200),
        label = "themeModeText"
    )
    Box(
        modifier = modifier
            .pressScale(interactionSource, 0.97f)
            .then(PickerSurface(selected, shape, selection))
            .clickable(interactionSource = interactionSource, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 14.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = textColor,
            maxLines = 1
        )
    }
}

@Composable
private fun PickerChip(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val palette = LocalGlassPalette.current
    val shape = remember { RoundedCornerShape(14.dp) }
    val interactionSource = remember { MutableInteractionSource() }
    val selection by animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.74f, stiffness = 420f),
        label = "layoutChipSelection"
    )
    Box(
        modifier = modifier
            .pressScale(interactionSource, 0.97f)
            .then(PickerSurface(selected, shape, selection))
            .clickable(interactionSource = interactionSource, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = if (selected) palette.chipText else palette.faint,
            maxLines = 1
        )
    }
}

@Composable
private fun ThemeTile(
    mode: AppThemeMode,
    appearance: ThemeAppearance,
    state: ThemeState,
    twoColumn: Boolean,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val palette = LocalGlassPalette.current
    val liquid = palette.isLiquid
    val shape = remember { RoundedCornerShape(20.dp) }
    val sel by animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.74f, stiffness = 420f),
        label = "themeTile"
    )
    val interactionSource = remember { MutableInteractionSource() }
    val fill = if (palette.isDark) Color(0x14FFFFFF) else Color(0xF2FFFFFF)
    val tileResolved = rememberResolvedTheme(state.copy(mode = mode, appearance = appearance))

    Column(
        modifier = modifier
            .pressScale(interactionSource, 0.97f)
            .then(
                if (liquid) {
                    Modifier.matteSurface(
                        palette = palette,
                        shape = shape,
                        selected = selected,
                        elevation = 3.dp + 4.dp * sel,
                    )
                } else {
                    Modifier
                        .clip(shape)
                        .background(fill)
                        .border(
                            width = if (selected) 1.4.dp else 0.7.dp,
                            color = if (selected) palette.accent.copy(alpha = 0.55f + 0.45f * sel) else palette.hairline,
                            shape = shape
                        )
                }
            )
            .clickable(interactionSource = interactionSource, onClick = onClick)
            .padding(vertical = 12.dp, horizontal = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(contentAlignment = Alignment.TopEnd) {
            if (mode == AppThemeMode.NORMAL && appearance != ThemeAppearance.CUSTOM) {
                Image(
                    painter = painterResource(themeThumbRes(appearance, twoColumn)),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .height(108.dp)
                        .width(108.dp * PHONE_SHAPE)
                        .clip(RoundedCornerShape(12.dp))
                        .then(
                            if (liquid) Modifier
                            else Modifier.border(0.7.dp, palette.hairline, RoundedCornerShape(12.dp))
                        )
                )
            } else {
                ThemeLivePreview(
                    resolved = tileResolved,
                    twoColumn = twoColumn,
                    compact = true,
                    tint = if (appearance == ThemeAppearance.CUSTOM) state.customBackground else Color.Unspecified,
                    modifier = Modifier
                        .height(108.dp)
                        .width(108.dp * PHONE_SHAPE)
                )
            }
            Box(
                modifier = Modifier
                    .graphicsLayer {
                        alpha = sel
                        scaleX = 0.6f + 0.4f * sel
                        scaleY = 0.6f + 0.4f * sel
                    }
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(palette.accent),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_action_done),
                    contentDescription = null,
                    tint = readableInkOn(palette.accent),
                    modifier = Modifier.size(13.dp)
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = appearanceLabel(appearance),
            style = MaterialTheme.typography.labelLarge,
            color = if (selected) MaterialTheme.colorScheme.onSurface else palette.faint,
            maxLines = 2,
            textAlign = TextAlign.Center
        )
    }
}

/**
 * A live miniature of the app rendered with the candidate palette and glass
 * material, so glass light/dynamic/custom previews are never faked with a
 * stale dark capture. It is intentionally tiny and uses the same
 * [liquidGlass] pane as the real cards.
 */
@Composable
private fun ThemeLivePreview(
    resolved: ResolvedTheme,
    twoColumn: Boolean,
    compact: Boolean,
    modifier: Modifier = Modifier,
    tint: Color = Color.Unspecified,
) {
    val scheme = resolved.colorScheme
    val palette = resolved.glassPalette
    val liquid = resolved.isLiquid
    // Normal mode takes its accents from the Material scheme; glass mode's
    // accent lives in its GlassPalette.
    val accent = if (liquid) palette.accent else scheme.primary
    val selectedFill = if (liquid) palette.selectedTop else scheme.primary.copy(alpha = 0.2f)
    val chipFill = if (liquid) palette.chipFill else scheme.primary.copy(alpha = 0.16f)
    val corner = if (compact) 12.dp else 22.dp
    val cardShape = remember(compact) { RoundedCornerShape(if (compact) 8.dp else 12.dp) }
    val pad = if (compact) 5.dp else 9.dp
    val gap = if (compact) 3.dp else 6.dp

    val previewShape = RoundedCornerShape(corner)
    // Glass previews show the same wallpaper (and custom background tint) the
    // real screen will paint, so a custom colour never previews as a flat fill.
    val backdrop = LiquidBackdropSpec(
        dark = palette.isDark,
        tint = if (liquid) tint else Color.Unspecified,
    )
    CompositionLocalProvider(LocalLiquidBackdrop provides backdrop) {
        Box(modifier = modifier.clip(previewShape)) {
            if (liquid) {
                LiquidWallpaper(Modifier.matchParentSize())
            } else {
                Box(Modifier.matchParentSize().background(scheme.background))
            }
            Box(
                Modifier
                    .matchParentSize()
                    .border(
                        width = if (liquid) 0.8.dp else 1.dp,
                        color = if (liquid) Color.Black.copy(alpha = 0.22f) else palette.hairline,
                        shape = previewShape,
                    )
            )
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(pad),
                verticalArrangement = Arrangement.spacedBy(gap)
            ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(gap)
            ) {
                Box(
                    Modifier
                        .size(if (compact) 5.dp else 9.dp)
                        .clip(CircleShape)
                        .background(scheme.onSurface.copy(alpha = 0.75f))
                )
                if (!compact) {
                    Text(
                        text = "ArasClient",
                        color = scheme.onSurface,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                } else {
                    Box(
                        Modifier
                            .height(if (compact) 3.dp else 5.dp)
                            .width(if (compact) 18.dp else 30.dp)
                            .clip(RoundedCornerShape(99.dp))
                            .background(scheme.onSurface.copy(alpha = 0.75f))
                    )
                }
                Spacer(Modifier.weight(1f))
                repeat(2) {
                    Box(
                        Modifier
                            .size(if (compact) 3.dp else 5.dp)
                            .clip(CircleShape)
                            .background(accent.copy(alpha = 0.9f))
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(gap)
            ) {
                Box(
                    Modifier
                        .weight(1f)
                        .height(if (compact) 9.dp else 16.dp)
                        .then(
                            if (liquid) Modifier.liquidGlass(palette, GlassMaterial.Clear, RoundedCornerShape(5.dp), selected = true, elevation = 1.dp)
                            else Modifier.clip(RoundedCornerShape(5.dp)).background(accent)
                        )
                )
                Box(
                    Modifier
                        .weight(1f)
                        .height(if (compact) 9.dp else 16.dp)
                        .then(
                            if (liquid) Modifier.liquidGlass(palette, GlassMaterial.Soft, RoundedCornerShape(5.dp), elevation = 1.dp)
                            else Modifier.clip(RoundedCornerShape(5.dp)).background(scheme.surfaceVariant)
                        )
                )
            }

            val cardCount = if (compact) 3 else if (twoColumn) 4 else 3
            Column(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(gap)
            ) {
                repeat(cardCount) { index ->
                    val selectedCard = index == 0
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(
                                if (liquid) {
                                    Modifier.matteSurface(
                                        palette = palette,
                                        shape = cardShape,
                                        selected = selectedCard,
                                        elevation = if (compact) 2.dp else 3.dp,
                                    )
                                } else {
                                    Modifier
                                        .clip(RoundedCornerShape(if (compact) 8.dp else 12.dp))
                                        .background(if (selectedCard) selectedFill else scheme.surface)
                                        .border(
                                            0.7.dp,
                                            if (selectedCard) accent.copy(alpha = 0.5f) else palette.hairline,
                                            RoundedCornerShape(if (compact) 8.dp else 12.dp)
                                        )
                                }
                            )
                            .padding(horizontal = if (compact) 4.dp else 7.dp, vertical = if (compact) 4.dp else 6.dp),
                        verticalArrangement = Arrangement.spacedBy(if (compact) 2.dp else 3.dp)
                    ) {
                        Box(
                            Modifier
                                .height(if (compact) 3.dp else 5.dp)
                                .fillMaxWidth(if (index % 2 == 0) 0.72f else 0.55f)
                                .clip(RoundedCornerShape(99.dp))
                                .background(scheme.onSurface.copy(alpha = 0.82f))
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(gap)
                        ) {
                            Box(
                                Modifier
                                    .height(if (compact) 2.5.dp else 4.dp)
                                    .fillMaxWidth(0.42f)
                                    .clip(RoundedCornerShape(99.dp))
                                    .background(scheme.onSurface.copy(alpha = 0.36f))
                            )
                            Box(
                                Modifier
                                    .height(if (compact) 3.5.dp else 6.dp)
                                    .width(if (compact) 12.dp else 22.dp)
                                    .clip(RoundedCornerShape(99.dp))
                                    .background(chipFill)
                            )
                        }
                    }
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(if (compact) 14.dp else 24.dp)
                    .then(
                        if (liquid) Modifier.liquidGlass(palette, GlassMaterial.Dark, RoundedCornerShape(if (compact) 7.dp else 12.dp), elevation = 2.dp)
                        else Modifier.clip(RoundedCornerShape(if (compact) 7.dp else 12.dp)).background(scheme.surface)
                    )
                    .padding(horizontal = if (compact) 4.dp else 7.dp),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        Modifier
                            .height(if (compact) 2.5.dp else 4.dp)
                            .fillMaxWidth(0.48f)
                            .clip(RoundedCornerShape(99.dp))
                            .background(scheme.onSurface.copy(alpha = 0.55f))
                    )
                    Spacer(Modifier.weight(1f))
                    Box(
                        Modifier
                            .size(if (compact) 7.dp else 12.dp)
                            .clip(CircleShape)
                            .background(accent.copy(alpha = 0.85f))
                    )
                }
            }
            }
        }
    }
}

@Composable
private fun CustomColorEditor(
    primary: Color,
    background: Color,
    onPrimaryChange: (Color) -> Unit,
    onBackgroundChange: (Color) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalGlassPalette.current
    val shape = remember { RoundedCornerShape(22.dp) }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (palette.isLiquid) {
                    Modifier.liquidGlass(palette, GlassMaterial.Soft, shape, elevation = 2.dp)
                } else {
                    Modifier
                        .clip(shape)
                        .background(if (palette.isDark) Color(0x0FFFFFFF) else Color(0xF2FFFFFF))
                        .border(0.7.dp, palette.hairline, shape)
                }
            )
            .padding(horizontal = 14.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        CustomColorBlock(
            title = stringResource(R.string.theme_custom_primary),
            color = primary,
            defaultColor = DefaultCustomPrimary,
            onColorChange = onPrimaryChange
        )
        CustomColorBlock(
            title = stringResource(R.string.theme_custom_background),
            color = background,
            defaultColor = DefaultCustomBackground,
            onColorChange = onBackgroundChange
        )
    }
}

@Composable
private fun CustomColorBlock(
    title: String,
    color: Color,
    defaultColor: Color,
    onColorChange: (Color) -> Unit,
) {
    val palette = LocalGlassPalette.current
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(color)
                    .border(1.dp, palette.hairline, CircleShape)
            )
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = stringResource(R.string.theme_custom_reset),
                style = MaterialTheme.typography.labelMedium,
                color = palette.chipText,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onColorChange(defaultColor) }
                    .padding(horizontal = 6.dp, vertical = 4.dp)
            )
        }
        HsvColorPicker(color = color, onColorChange = onColorChange)
        HexColorField(
            label = stringResource(R.string.theme_custom_hex),
            color = color,
            onColorChange = onColorChange
        )
    }
}

@Composable
private fun HsvColorPicker(
    color: Color,
    onColorChange: (Color) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalGlassPalette.current
    val initialHsv = remember { color.toHsv() }
    var hue by remember { mutableFloatStateOf(initialHsv[0]) }
    var saturation by remember { mutableFloatStateOf(initialHsv[1]) }
    var value by remember { mutableFloatStateOf(initialHsv[2]) }
    var emitted by remember { mutableIntStateOf(color.toArgb()) }

    LaunchedEffect(color) {
        val argb = color.toArgb()
        if (argb != emitted) {
            emitted = argb
            val hsv = color.toHsv()
            hue = hsv[0]
            saturation = hsv[1]
            value = hsv[2]
        }
    }

    fun emit(h: Float = hue, s: Float = saturation, v: Float = value) {
        val next = Color(AndroidColor.HSVToColor(floatArrayOf(h, s, v)))
        if (next.toArgb() != emitted) {
            emitted = next.toArgb()
            onColorChange(next)
        }
    }

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(148.dp)
                .clip(RoundedCornerShape(16.dp))
                .border(0.8.dp, palette.hairline, RoundedCornerShape(16.dp))
                .pointerInput(Unit) {
                    fun update(position: Offset) {
                        saturation = (position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                        value = 1f - (position.y / size.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                        emit()
                    }
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        update(down.position)
                        down.consume()
                        drag(down.id) { change ->
                            update(change.position)
                            change.consume()
                        }
                    }
                }
        ) {
            val w = size.width
            val h = size.height
            drawRect(Brush.horizontalGradient(listOf(Color.White, Color(AndroidColor.HSVToColor(floatArrayOf(hue, 1f, 1f))))))
            drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black)))
            val thumbX = saturation * w
            val thumbY = (1f - value) * h
            val radius = 9.dp.toPx()
            drawCircle(Color.Black.copy(alpha = 0.45f), radius + 2.dp.toPx(), Offset(thumbX, thumbY), style = Stroke(2.dp.toPx()))
            drawCircle(Color.White, radius, Offset(thumbX, thumbY), style = Stroke(2.5.dp.toPx()))
        }

        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp)
                .clip(RoundedCornerShape(99.dp))
                .pointerInput(Unit) {
                    fun update(position: Offset) {
                        hue = (position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f) * 360f
                        emit()
                    }
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        update(down.position)
                        down.consume()
                        drag(down.id) { change ->
                            update(change.position)
                            change.consume()
                        }
                    }
                }
        ) {
            val w = size.width
            val h = size.height
            val colors = (0..12).map { Color(AndroidColor.HSVToColor(floatArrayOf(it * 30f % 360f, 1f, 1f))) }
            drawRect(Brush.horizontalGradient(colors))
            val cx = (hue / 360f) * w
            drawCircle(Color.Black.copy(alpha = 0.35f), h * 0.55f, Offset(cx, h / 2f), style = Stroke(3.dp.toPx()))
            drawCircle(Color.White, h * 0.36f, Offset(cx, h / 2f), style = Stroke(3.dp.toPx()))
        }
    }
}

@Composable
private fun HexColorField(
    label: String,
    color: Color,
    onColorChange: (Color) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalGlassPalette.current
    var text by remember { mutableStateOf(formatHex(color)) }
    var invalid by remember { mutableStateOf(false) }
    // True while the user is part-way through typing a hex value (fewer than six
    // digits). Rewriting the field mid-edit would turn the rest of the keystrokes
    // into a different colour, because a three-digit prefix is already valid shorthand.
    var editing by remember { mutableStateOf(false) }

    LaunchedEffect(color, editing) {
        if (editing) return@LaunchedEffect
        val parsed = parseHexColor(text)
        if (parsed == null || parsed.toArgb() != color.toArgb()) {
            text = formatHex(color)
            invalid = false
        }
    }

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(
                    if (palette.isDark) Color(0x14FFFFFF)
                    else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
                )
                .border(
                    width = 1.dp,
                    color = if (invalid) palette.danger else palette.hairline,
                    shape = RoundedCornerShape(14.dp)
                )
                .padding(horizontal = 14.dp, vertical = 12.dp)
        ) {
            BasicTextField(
                value = text,
                onValueChange = { next ->
                    text = next
                    editing = next.trim().removePrefix("#").length < 6
                    val parsed = parseHexColor(next)
                    if (parsed != null) {
                        invalid = false
                        onColorChange(parsed)
                    } else {
                        invalid = true
                    }
                },
                singleLine = true,
                textStyle = TextStyle(
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 15.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Medium
                ),
                cursorBrush = SolidColor(palette.accent),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged {
                        if (!it.isFocused && editing) {
                            editing = false
                            invalid = false
                            text = formatHex(color)
                        }
                    }
            )
            if (text.isEmpty()) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.faint
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (invalid) stringResource(R.string.theme_custom_invalid)
                else stringResource(R.string.theme_custom_hex_hint),
                style = MaterialTheme.typography.labelSmall,
                color = if (invalid) palette.danger else palette.faint,
                modifier = Modifier.weight(1f)
            )
            if (!invalid) {
                Box(
                    modifier = Modifier
                        .size(width = 44.dp, height = 24.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(color)
                        .border(1.dp, palette.hairline, RoundedCornerShape(8.dp))
                )
            }
        }
    }
}

private fun Color.toHsv(): FloatArray {
    val hsv = FloatArray(3)
    AndroidColor.colorToHSV(toArgb(), hsv)
    return hsv
}

private fun formatHex(color: Color): String =
    String.format(Locale.US, "#%06X", color.toArgb() and 0xFFFFFF)

/** Accepts #RGB, #RRGGBB, RGB and RRGGBB (case-insensitive). */
private fun parseHexColor(input: String): Color? {
    val raw = input.trim().removePrefix("#")
    val expanded = when (raw.length) {
        3 -> buildString { raw.forEach { append(it).append(it) } }
        6 -> raw
        else -> return null
    }
    if (!expanded.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
    val rgb = expanded.toLongOrNull(16) ?: return null
    return Color(0xFF000000 or rgb)
}

/** Hero capture for a fixed Normal theme, in the layout the app currently uses. */
private fun themeHeroRes(appearance: ThemeAppearance, twoColumn: Boolean): Int = when (appearance) {
    ThemeAppearance.DARK_DYNAMIC -> if (twoColumn) R.drawable.theme_prev_dark_dynamic_2 else R.drawable.theme_prev_dark_dynamic_1
    ThemeAppearance.DARK -> if (twoColumn) R.drawable.theme_prev_dark_normal_2 else R.drawable.theme_prev_dark_normal_1
    ThemeAppearance.LIGHT_DYNAMIC -> if (twoColumn) R.drawable.theme_prev_light_dynamic_2 else R.drawable.theme_prev_light_dynamic_1
    ThemeAppearance.LIGHT -> if (twoColumn) R.drawable.theme_prev_light_normal_2 else R.drawable.theme_prev_light_normal_1
    ThemeAppearance.CUSTOM -> R.drawable.theme_prev_dark_normal_1
}

private fun themeThumbRes(appearance: ThemeAppearance, twoColumn: Boolean): Int = when (appearance) {
    ThemeAppearance.DARK_DYNAMIC -> if (twoColumn) R.drawable.theme_thumb_dark_dynamic_2 else R.drawable.theme_thumb_dark_dynamic_1
    ThemeAppearance.DARK -> if (twoColumn) R.drawable.theme_thumb_dark_normal_2 else R.drawable.theme_thumb_dark_normal_1
    ThemeAppearance.LIGHT_DYNAMIC -> if (twoColumn) R.drawable.theme_thumb_light_dynamic_2 else R.drawable.theme_thumb_light_dynamic_1
    ThemeAppearance.LIGHT -> if (twoColumn) R.drawable.theme_thumb_light_normal_2 else R.drawable.theme_thumb_light_normal_1
    ThemeAppearance.CUSTOM -> R.drawable.theme_thumb_dark_normal_1
}
