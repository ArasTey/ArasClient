package com.aras.client.ui.main

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.aras.client.R
import com.aras.client.dto.CheckUpdateResult
import com.aras.client.ui.compose.GlassMaterial
import com.aras.client.ui.compose.LocalGlassPalette
import com.aras.client.ui.compose.LocalTvMode
import com.aras.client.ui.compose.SquircleShape
import com.aras.client.ui.compose.liquidGlass
import com.aras.client.ui.compose.tvFocusRing

@Composable
fun UpdateAnnouncementBanner(
    result: CheckUpdateResult,
    onUpdateClick: () -> Unit,
    onDismiss: () -> Unit
) {
    val isTv = LocalTvMode.current
    // A remote cannot tap the small texts, so on TV the same actions get a taller
    // target and the focus ring that tells the viewer where OK will land.
    val actionShape = RoundedCornerShape(8.dp)
    @Composable
    fun Modifier.bannerAction() = if (isTv) {
        this
            .heightIn(min = 44.dp)
            .clip(actionShape)
            .tvFocusRing(actionShape, width = 2.dp)
    } else {
        this
    }
    val palette = LocalGlassPalette.current
    val shape = if (palette.isLiquid) SquircleShape(16.dp) else MaterialTheme.shapes.medium
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .then(
                if (palette.isLiquid) {
                    Modifier.liquidGlass(palette, GlassMaterial.Regular, shape, elevation = 1.dp)
                } else {
                    Modifier
                        .clip(shape)
                        .background(
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                            shape
                        )
                }
            )
            .tvFocusRing(shape, width = 2.dp)
            .clickable { onUpdateClick() }
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                painterResource(R.drawable.ic_check_update_24dp),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(if (isTv) 22.dp else 18.dp)
            )
            Text(
                stringResource(R.string.update_banner_available),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 8.dp)
            )
            Text(
                "v${result.latestVersion.orEmpty()}",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(start = 6.dp)
            )
        }
        Text(
            stringResource(R.string.update_banner_tap_to_update),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp)
        )
        Row(
            modifier = Modifier.align(Alignment.End),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                stringResource(R.string.update_banner_dismiss),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .bannerAction()
                    .clickable { onDismiss() }
                    .padding(horizontal = if (isTv) 12.dp else 6.dp, vertical = 6.dp)
            )
            Text(
                stringResource(R.string.update_banner_update_now),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .bannerAction()
                    .clickable { onUpdateClick() }
                    .padding(horizontal = if (isTv) 12.dp else 6.dp, vertical = 6.dp)
            )
        }
    }
}
