package com.aras.client.ui.main

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aras.client.AppConfig
import com.aras.client.R
import com.aras.client.extension.ltrIsolated
import com.aras.client.ui.compose.GlassMaterial
import com.aras.client.ui.compose.LocalGlassPalette
import com.aras.client.ui.compose.liquidGlass
import com.aras.client.ui.compose.matteSurface
import com.aras.client.ui.compose.pressScale
import com.aras.client.ui.compose.LocalTvMode
import com.aras.client.ui.compose.rememberIsTelevision
import com.aras.client.ui.compose.tvFocusRing
import com.aras.client.util.Utils

enum class MainDestination(@DrawableRes val iconRes: Int, @StringRes val labelRes: Int) {
    Subscriptions(R.drawable.ic_subscriptions_24dp, R.string.title_sub_setting),
    PerAppProxy(R.drawable.ic_per_apps_24dp, R.string.per_app_proxy_settings),
    Routing(R.drawable.ic_routing_24dp, R.string.routing_settings_title),
    UserAssets(R.drawable.ic_file_24dp, R.string.title_user_asset_setting),
    Export(R.drawable.ic_share_24dp, R.string.title_export),
    Settings(R.drawable.ic_settings_24dp, R.string.title_settings),
    Theme(R.drawable.ic_theme_24dp, R.string.menu_tile_theme),
    Promotion(R.drawable.ic_promotion_24dp, R.string.title_pref_promotion),
    Logcat(R.drawable.ic_logcat_24dp, R.string.title_logcat),
    CheckUpdate(R.drawable.ic_check_update_24dp, R.string.update_check_for_update),
    BackupRestore(R.drawable.ic_restore_24dp, R.string.title_configuration_backup_restore),
    About(R.drawable.ic_about_24dp, R.string.title_about)
}

private data class MenuTileStyle(
    val destination: MainDestination,
    @StringRes val subtitleRes: Int,
)

private data class MenuSection(
    @StringRes val titleRes: Int,
    val items: List<MenuTileStyle>,
    /** The MANAGE row is the primary section — slightly larger tiles. */
    val prominent: Boolean = false,
)

@Composable
private fun menuSections(): List<MenuSection> {
    fun item(destination: MainDestination, subtitleRes: Int) = MenuTileStyle(destination, subtitleRes)

    return listOf(
        MenuSection(
            R.string.menu_section_manage,
            listOf(
                item(MainDestination.Subscriptions, R.string.menu_sub_subscriptions),
                item(MainDestination.PerAppProxy, R.string.menu_sub_per_app),
                item(MainDestination.Routing, R.string.menu_sub_routing),
            ),
            prominent = true
        ),
        MenuSection(
            R.string.menu_section_files_tools,
            listOf(
                item(MainDestination.Theme, R.string.menu_sub_theme),
                item(MainDestination.Settings, R.string.menu_sub_settings),
                item(MainDestination.Export, R.string.menu_sub_export),
            )
        ),
        MenuSection(
            R.string.menu_section_system,
            listOf(
                item(MainDestination.UserAssets, R.string.menu_sub_assets),
                item(MainDestination.CheckUpdate, R.string.menu_sub_check_update),
                item(MainDestination.BackupRestore, R.string.menu_sub_backup),
            )
        ),
    )
}

/**
 * Fast menu: an instantly-opening bottom sheet with a colorful tile grid,
 * replacing the old slide-in navigation drawer.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainMenuSheet(
    show: Boolean,
    onDismiss: () -> Unit,
    onNavigate: (MainDestination) -> Unit,
) {
    if (!show) return
    val context = LocalContext.current
    // Dialog windows reset Density from the window configuration, so the
    // app-wide font cap in AppTheme does not reach this composition; re-apply it.
    val base = LocalDensity.current
    val density = Density(
        density = base.density,
        fontScale = base.fontScale.coerceIn(1f, 1.15f)
    )
    // A sheet lives in its own window; re-detect instead of trusting the local.
    val isTv = LocalTvMode.current || rememberIsTelevision()
    val palette = LocalGlassPalette.current
    val sheetShape = androidx.compose.material3.BottomSheetDefaults.ExpandedShape
    val firstTile = remember { FocusRequester() }
    LaunchedEffect(isTv) {
        if (!isTv) return@LaunchedEffect
        // The sheet is still sliding in when it composes; one short beat lets the
        // first tile exist before the D-pad has anywhere to point.
        kotlinx.coroutines.delay(220)
        runCatching { firstTile.requestFocus() }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        // The sheet content is taller than the screen's partial peek on some
        // devices; the default nested-scroll lets a strong upward flick
        // overshoot into the hidden state and a fast drag then yank the whole
        // sheet up-and-down before settling. Pinning the sheet to the expanded
        // anchor (skipPartiallyExpanded) plus a fixed-height inner scroll column
        // keeps it visually stable while still letting a downward drag dismiss.
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = sheetShape,
        containerColor = if (palette.isLiquid) Color.Transparent else MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        CompositionLocalProvider(LocalDensity provides density, LocalTvMode provides isTv) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (palette.isLiquid) {
                        Modifier.liquidGlass(palette, GlassMaterial.Dark, sheetShape, elevation = 12.dp)
                    } else Modifier
                )
                // Cap the content so the sheet never needs internal scroll
                // chasing; everything below scrolls inside this column. On a TV
                // the cap has to follow the window, since the density rebase
                // makes the 760.dp phone cap taller than the panel itself.
                .then(
                    if (isTv) Modifier.fillMaxHeight(0.86f)
                    else Modifier.heightIn(max = 760.dp)
                )
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, bottom = 20.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        if (palette.isLiquid) {
                            Modifier.matteSurface(palette, RoundedCornerShape(18.dp), elevation = 4.dp)
                        } else {
                            Modifier
                                .clip(RoundedCornerShape(18.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                                .border(0.7.dp, palette.hairline, RoundedCornerShape(18.dp))
                        }
                    )
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Image(
                    painter = painterResource(R.drawable.ic_aras_logo),
                    contentDescription = null,
                    modifier = Modifier.size(44.dp)
                )
                Spacer(Modifier.size(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.app_name).ltrIsolated(),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = stringResource(R.string.title_server),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Spacer(Modifier.height(14.dp))

            menuSections().forEachIndexed { sectionIndex, section ->
                SectionHeader(title = stringResource(section.titleRes).uppercase())
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    section.items.forEachIndexed { itemIndex, item ->
                        MenuTileCard(
                            iconRes = item.destination.iconRes,
                            title = stringResource(item.destination.labelRes),
                            subtitle = stringResource(item.subtitleRes),
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .then(
                                    if (sectionIndex == 0 && itemIndex == 0) {
                                        Modifier.focusRequester(firstTile)
                                    } else {
                                        Modifier
                                    }
                                ),
                            onClick = {
                                onDismiss()
                                onNavigate(item.destination)
                            }
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
            }

            // Log is a utility, not a destination tile — one full-width bar.
            WideActionRow(
                iconRes = MainDestination.Logcat.iconRes,
                label = stringResource(R.string.menu_log),
                onClick = {
                    onDismiss()
                    onNavigate(MainDestination.Logcat)
                }
            )
            Spacer(Modifier.height(10.dp))

            // Contact & support
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                ContactChip(
                    iconRes = R.drawable.ic_source_code_24dp,
                    label = "GitHub · ArasTey",
                    modifier = Modifier.weight(1f),
                    onClick = { Utils.openUri(context, AppConfig.APP_URL) }
                )
                ContactChip(
                    iconRes = R.drawable.ic_telegram_24dp,
                    label = "@imArasTey",
                    modifier = Modifier.weight(1f),
                    onClick = { Utils.openUri(context, AppConfig.TG_CHANNEL_URL) }
                )
            }
        }
        }
    }
}

@Composable
private fun SectionHeader(title: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 4.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val palette = LocalGlassPalette.current
        Text(
            text = title,
            style = MaterialTheme.typography.labelSmall,
            color = if (palette.isLiquid) palette.faint else MaterialTheme.colorScheme.onSurfaceVariant,
            letterSpacing = if (palette.isLiquid) 0.7.sp else MaterialTheme.typography.labelSmall.letterSpacing,
            fontWeight = if (palette.isLiquid) FontWeight.SemiBold else FontWeight.Medium,
        )
        Spacer(Modifier.size(10.dp))
        HorizontalDivider(
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun MenuTileCard(
    @DrawableRes iconRes: Int,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val palette = LocalGlassPalette.current
    // Every tile icon shares one accent so the hub reads as a single family.
    val accent = palette.accent
    val dark = palette.isDark
    val liquid = palette.isLiquid
    val tileFill = if (dark) Color(0x14FFFFFF) else Color(0xF2FFFFFF)
    val tileShape = RoundedCornerShape(18.dp)
    val interactionSource = remember { MutableInteractionSource() }
    Column(
        modifier = modifier
            .then(
                if (liquid) {
                    Modifier
                        .pressScale(interactionSource, 0.965f)
                        .matteSurface(palette, tileShape, elevation = 4.dp)
                } else {
                    Modifier
                        .clip(tileShape)
                        .background(tileFill)
                        .border(0.7.dp, palette.hairline, tileShape)
                }
            )
            .tvFocusRing(tileShape, width = 2.dp, focusScale = 1.03f)
            .clickable(interactionSource = interactionSource, onClick = onClick)
            .padding(vertical = 14.dp, horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .then(
                    if (liquid) {
                        if (dark) {
                            // Dark: plain tinted puck with ice-blue ink.
                            Modifier
                                .background(Color(0x16FFFFFF))
                                .border(0.8.dp, Color(0x1AFFFFFF), CircleShape)
                        } else {
                            // Light: one blue gradient puck with a white glyph.
                            Modifier
                                .background(
                                    Brush.verticalGradient(
                                        listOf(Color(0xFF3E9EFF), Color(0xFF0A6FE8))
                                    )
                                )
                                .border(0.8.dp, Color(0x52FFFFFF), CircleShape)
                        }
                    } else {
                        Modifier.background(accent.copy(alpha = 0.15f))
                    }
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = if (liquid) (if (dark) palette.sky else Color.White) else accent,
                modifier = Modifier.size(20.dp)
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            minLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = subtitle,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
    }
}

@Composable
private fun WideActionRow(
    @DrawableRes iconRes: Int,
    label: String,
    onClick: () -> Unit,
) {
    val palette = LocalGlassPalette.current
    val fill = if (palette.isDark) Color(0x14FFFFFF) else Color(0xF2FFFFFF)
    val rowShape = RoundedCornerShape(14.dp)
    val interactionSource = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (palette.isLiquid) {
                    Modifier
                        .pressScale(interactionSource, 0.985f)
                        .matteSurface(palette, rowShape, elevation = 4.dp)
                } else {
                    Modifier
                        .clip(rowShape)
                        .background(fill)
                        .border(0.7.dp, palette.hairline, rowShape)
                }
            )
            .tvFocusRing(rowShape, width = 2.dp)
            .clickable(interactionSource = interactionSource, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = palette.accent,
            modifier = Modifier.size(18.dp)
        )
        Spacer(Modifier.size(8.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ContactChip(
    @DrawableRes iconRes: Int,
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val palette = LocalGlassPalette.current
    val chipFill = if (palette.isDark) Color(0x14FFFFFF) else Color(0xF2FFFFFF)
    val chipShape = RoundedCornerShape(14.dp)
    val interactionSource = remember { MutableInteractionSource() }
    Row(
        modifier = modifier
            .then(
                if (palette.isLiquid) {
                    Modifier
                        .pressScale(interactionSource, 0.97f)
                        .matteSurface(palette, chipShape, elevation = 4.dp)
                } else {
                    Modifier
                        .clip(chipShape)
                        .background(chipFill)
                        .border(0.7.dp, palette.hairline, chipShape)
                }
            )
            .tvFocusRing(chipShape, width = 2.dp)
            .clickable(interactionSource = interactionSource, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp)
        )
        Spacer(Modifier.size(8.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
