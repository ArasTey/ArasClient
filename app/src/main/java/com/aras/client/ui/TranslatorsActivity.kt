package com.aras.client.ui

import android.os.Bundle
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.aras.client.R
import com.aras.client.dto.TranslatorsCredit
import com.aras.client.dto.TranslatorsParser
import com.aras.client.ui.base.BaseComponentActivity
import com.aras.client.ui.compose.AppTopBar
import com.aras.client.ui.compose.GlassMaterial
import com.aras.client.ui.compose.LocalGlassPalette
import com.aras.client.ui.compose.SquircleShape
import com.aras.client.ui.compose.liquidGlass
import com.aras.client.ui.compose.NavigationBarsSpacer
import com.aras.client.ui.compose.tvFocusRing
import com.aras.client.util.Utils

class TranslatorsActivity : BaseComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
    }

    @Composable
    override fun ScreenContent() {
        TranslatorsScreen(onBackClick = { finish() })
    }
}

@Composable
fun TranslatorsScreen(onBackClick: () -> Unit) {
    val context = LocalContext.current
    val credits = remember {
        TranslatorsParser.parse(Utils.readTextFromAssets(context, "translators.json"))
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = {
            AppTopBar(
                title = stringResource(R.string.title_translators),
                onBackClick = onBackClick
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(credits, key = { it.language }) { credit ->
                TranslationCreditCard(credit)
            }
            item {
                NavigationBarsSpacer()
            }
        }
    }
}

@Composable
private fun TranslationCreditCard(credit: TranslatorsCredit) {
    val palette = LocalGlassPalette.current
    val liquid = palette.isLiquid
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (liquid) Modifier.liquidGlass(palette, GlassMaterial.Regular, SquircleShape(16.dp), elevation = 2.dp)
                else Modifier
            ),
        shape = if (liquid) SquircleShape(16.dp) else CardDefaults.shape,
        colors = CardDefaults.cardColors(
            containerColor = if (liquid) Color.Transparent else MaterialTheme.colorScheme.surfaceContainerLow
        )
    ) {
        Column {
            Text(
                text = credit.language,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
            )
            credit.contributors.forEachIndexed { index, contributor ->
                if (index > 0) {
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        color = MaterialTheme.colorScheme.outlineVariant,
                        thickness = 0.5.dp
                    )
                }
                ContributorRow(
                    displayName = contributor.displayName ?: contributor.name,
                    linkUrl = contributor.url
                )
            }
        }
    }
}

@Composable
private fun ContributorRow(displayName: String, linkUrl: String?) {
    val context = LocalContext.current
    val isLink = linkUrl != null

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .tvFocusRing(RoundedCornerShape(8.dp), width = 2.dp)
            .then(
                if (isLink) {
                    Modifier.clickable(role = Role.Button) {
                        Utils.openUri(context, linkUrl)
                    }
                } else {
                    Modifier
                }
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (isLink) {
            Icon(
                painter = painterResource(R.drawable.ic_github_24dp),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp)
            )
        }
        Text(
            text = displayName,
            style = MaterialTheme.typography.bodyLarge,
            color = if (isLink) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurface
            },
            modifier = Modifier.padding(start = if (isLink) 12.dp else 0.dp)
        )
    }
}