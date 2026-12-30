package com.aras.client.ui.main

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aras.client.R
import com.aras.client.ui.compose.GlassMaterial
import com.aras.client.ui.compose.LocalGlassPalette
import com.aras.client.ui.compose.LocalTvMode
import com.aras.client.ui.compose.liquidGlass
import com.aras.client.ui.compose.tvFocusRing

/**
 * Native iOS 26 top bar: the wordmark sits directly on the canvas and each
 * action is its own circular button — a clear glass disc in Glass mode, a
 * plain tinted glyph in Normal mode. An open menu turns its anchor into the
 * active blue gradient lens.
 */
@Composable
fun MainTopBar(
    isLoading: Boolean,
    showSearch: Boolean,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    onSearchClose: () -> Unit,
    onSearchToggle: (Boolean) -> Unit,
    onMenuClick: () -> Unit,
    onAction: (MainAction) -> Unit,
    onMoreMenuAction: (MainMoreMenuAction) -> Unit
) {
    var showImportMenu by remember { mutableStateOf(false) }
    var showManualProtocolMenu by remember { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }
    var importAnchor by remember { mutableStateOf<DropdownAnchor?>(null) }
    var moreAnchor by remember { mutableStateOf<DropdownAnchor?>(null) }
    val density = LocalDensity.current
    val view = LocalView.current

    fun anchorOf(coords: LayoutCoordinates): DropdownAnchor {
        val bounds = coords.boundsInWindow()
        return with(density) {
            DropdownAnchor(
                top = bounds.top.toDp(),
                width = bounds.width.toDp(),
                height = bounds.height.toDp(),
                centerFromEnd = (view.width - bounds.center.x).toDp(),
            )
        }
    }

    AnchoredDropdown(
        expanded = showImportMenu,
        anchor = importAnchor,
        onDismiss = { showImportMenu = false }
    ) {
        ImportMenuContent(
            onAction = { action ->
                showImportMenu = false
                if (action == MainAction.ImportManualMenu) {
                    showManualProtocolMenu = true
                } else {
                    onAction(action)
                }
            },
        )
    }
    if (showManualProtocolMenu) {
        ManualProtocolMenuDialog(
            onDismiss = { showManualProtocolMenu = false },
            onAction = { action ->
                showManualProtocolMenu = false
                onAction(action)
            },
        )
    }
    AnchoredDropdown(
        expanded = showMenu,
        anchor = moreAnchor,
        onDismiss = { showMenu = false }
    ) {
        MoreMenuContent { action ->
            showMenu = false
            onMoreMenuAction(action)
        }
    }

    val palette = LocalGlassPalette.current
    val ink = MaterialTheme.colorScheme.onSurface
    val isTv = LocalTvMode.current
    val liquid = palette.isLiquid

    Column(
        Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .then(
                if (liquid) Modifier.padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 6.dp)
                else Modifier
            )
    ) {
        // The chrome reads left-to-right even in an RTL UI: this is a tool
        // strip, not prose. Both modes share the same geometry (back/menu,
        // flexible middle, then the add and ⋮ management actions) so switching
        // into Search never hides the menus or replaces the whole bar.
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(if (isTv) 60.dp else if (liquid) 54.dp else 50.dp)
                    .padding(
                        start = if (liquid) 2.dp else 10.dp,
                        end = if (liquid) 2.dp else 8.dp,
                    ),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (showSearch) {
                    TopBarGlyph(
                        iconRes = R.drawable.ic_arrow_back_24dp,
                        contentDescription = stringResource(R.string.acc_back),
                        tint = ink.copy(alpha = 0.9f),
                        glyphSize = 20.dp,
                        onClick = onSearchClose
                    )
                    Spacer(Modifier.width(6.dp))
                    // The field only takes the space between the actions, so the
                    // groups and the highlighted config list stay visible below.
                    TopBarSearchField(
                        query = searchQuery,
                        onQueryChange = onSearchQueryChange,
                        placeholder = stringResource(R.string.menu_item_search),
                        clearContentDescription = stringResource(R.string.action_close),
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(if (liquid) 5.dp else 4.dp))
                } else {
                    TopBarGlyph(
                        iconRes = R.drawable.ic_menu_24dp,
                        contentDescription = stringResource(R.string.acc_open_menu),
                        tint = ink.copy(alpha = 0.9f),
                        glyphSize = 20.dp,
                        onClick = onMenuClick
                    )
                    Spacer(Modifier.width(if (liquid) 8.dp else 6.dp))
                    Wordmark(palette.accent, ink)
                    Spacer(Modifier.weight(1f))
                    TopBarGlyph(
                        iconRes = R.drawable.ic_search_24dp,
                        contentDescription = stringResource(R.string.acc_search),
                        tint = ink.copy(alpha = 0.78f),
                        glyphSize = 20.dp,
                        onClick = { onSearchToggle(true) }
                    )
                    Spacer(Modifier.width(if (liquid) 5.dp else 0.dp))
                }
                // Management tools stay reachable in both modes: add/import and
                // the ⋮ menu anchor to these same glyphs while Search is open.
                TopBarGlyph(
                    iconRes = R.drawable.ic_add_24dp,
                    contentDescription = stringResource(R.string.acc_add),
                    tint = if (showImportMenu) Color.White else ink.copy(alpha = 0.78f),
                    glyphSize = 20.dp,
                    active = showImportMenu,
                    modifier = Modifier
                        .onGloballyPositioned { importAnchor = anchorOf(it) },
                    onClick = { showImportMenu = true }
                )
                Spacer(Modifier.width(if (liquid) 5.dp else 0.dp))
                TopBarGlyph(
                    iconRes = R.drawable.ic_more_vert_24dp,
                    contentDescription = stringResource(R.string.acc_more),
                    tint = if (showMenu) Color.White else ink.copy(alpha = 0.78f),
                    glyphSize = 20.dp,
                    active = showMenu,
                    modifier = Modifier.onGloballyPositioned { moreAnchor = anchorOf(it) },
                    onClick = { showMenu = true }
                )
            }
        }
        if (isLoading) {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = if (liquid) 12.dp else 0.dp)
                    .height(2.dp),
                color = palette.accent,
                trackColor = Color.Transparent
            )
        }
    }
}

@Composable
private fun Wordmark(accent: Color, ink: Color) {
    val palette = LocalGlassPalette.current
    val size = when {
        !palette.isLiquid -> 19.sp
        palette.isDark -> 20.5.sp
        else -> 21.5.sp
    }
    val tracking = if (palette.isLiquid) (-0.5).sp else (-0.4).sp
    // The brand reads the same in every language, so this Row stays LTR.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Aras",
                fontSize = size,
                fontWeight = FontWeight.Bold,
                letterSpacing = tracking,
                color = ink
            )
            Text(
                "Client",
                fontSize = size,
                fontWeight = FontWeight.Bold,
                letterSpacing = tracking,
                color = accent
            )
        }
    }
}

@Composable
private fun TopBarGlyph(
    iconRes: Int,
    contentDescription: String,
    tint: Color,
    glyphSize: Dp,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    onClick: () -> Unit
) {
    val palette = LocalGlassPalette.current
    val liquid = palette.isLiquid
    val dark = palette.isDark
    val tv = LocalTvMode.current
    val shape = CircleShape
    val size = if (tv) 48.dp else if (liquid) (if (dark) 42.dp else 44.dp) else 36.dp
    val face = when {
        !liquid -> Modifier.clip(shape)
        active -> Modifier
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    if (dark) listOf(Color(0xFF52A8FF), Color(0xFF0E70EE))
                    else listOf(Color(0xFF3C9CFF), Color(0xFF0068EC))
                ),
                shape
            )
            .border(0.9.dp, Color.White.copy(alpha = 0.42f), shape)
        else -> Modifier
            .liquidGlass(palette, GlassMaterial.Clear, shape, elevation = 2.dp)
            .clip(shape)
            .background(if (dark) palette.glassTop else Color(0xADFFFFFF), shape)
            .border(0.8.dp, if (dark) palette.glassBorder else Color(0x140D1628), shape)
    }
    Box(
        modifier = modifier
            .size(size)
            .then(face)
            .tvFocusRing(shape, width = 2.5.dp, focusScale = 1.08f)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(if (tv) glyphSize + 4.dp else glyphSize)
        )
    }
}

@Composable
private fun TopBarSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    placeholder: String,
    clearContentDescription: String,
    modifier: Modifier = Modifier
) {
    val palette = LocalGlassPalette.current
    val liquid = palette.isLiquid
    val dark = palette.isDark
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { focusRequester.requestFocus() }
    val shape = RoundedCornerShape(999.dp)
    BasicTextField(
        value = query,
        onValueChange = onQueryChange,
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyMedium.copy(
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = 14.sp
        ),
        cursorBrush = SolidColor(palette.accent),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        modifier = modifier
            .height(if (liquid) 40.dp else 38.dp)
            .then(
                if (!liquid) {
                    Modifier
                        .clip(shape)
                        .background(palette.glassTop)
                        .border(0.8.dp, palette.glassBorder, shape)
                } else {
                    Modifier
                        .liquidGlass(palette, GlassMaterial.Clear, shape, elevation = 0.dp)
                        .clip(shape)
                        .background(if (dark) palette.glassTop else Color(0xADFFFFFF), shape)
                        .border(0.8.dp, if (dark) palette.glassBorder else Color(0x140D1628), shape)
                }
            )
            .focusRequester(focusRequester)
            .padding(start = 14.dp, end = if (query.isNotEmpty()) 4.dp else 14.dp),
        decorationBox = { innerTextField ->
            Row(
                Modifier.fillMaxSize(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier.weight(1f),
                    contentAlignment = Alignment.CenterStart
                ) {
                    if (query.isEmpty()) {
                        Text(
                            text = placeholder,
                            style = MaterialTheme.typography.bodyMedium,
                            fontSize = 13.sp,
                            color = palette.faint,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    innerTextField()
                }
                if (query.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .size(if (LocalTvMode.current) 40.dp else 30.dp)
                            .clip(CircleShape)
                            .clickable { onQueryChange("") },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_close_24dp),
                            contentDescription = clearContentDescription,
                            tint = palette.faint,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
    )
}
