package dev.vigil.komari.ui.screen.placeholder

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.vigil.komari.R
import dev.vigil.komari.ui.components.HairlineDivider
import dev.vigil.komari.ui.theme.VigilMetrics
import dev.vigil.komari.ui.theme.VigilTextStyles
import dev.vigil.komari.ui.theme.VigilThemeTokens

@Composable
fun RoutesPlaceholderPane(modifier: Modifier = Modifier) {
    MilestonePlaceholderPane(
        title = stringResource(R.string.placeholder_routes_title),
        description = stringResource(R.string.placeholder_routes_desc),
        modifier = modifier,
    )
}

@Composable
fun TrafficPlaceholderPane(modifier: Modifier = Modifier) {
    MilestonePlaceholderPane(
        title = stringResource(R.string.placeholder_traffic_title),
        description = stringResource(R.string.placeholder_traffic_desc),
        modifier = modifier,
    )
}

@Composable
private fun MilestonePlaceholderPane(
    title: String,
    description: String,
    modifier: Modifier = Modifier,
) {
    val colors = VigilThemeTokens.colors
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = VigilMetrics.PagePadding, vertical = 24.dp),
        verticalArrangement = Arrangement.Top,
    ) {
        Text(
            text = title,
            style = VigilTextStyles.StatusHeadline,
            color = colors.ink,
        )
        Spacer(Modifier.height(12.dp))
        HairlineDivider()
        Spacer(Modifier.height(16.dp))
        Text(
            text = description,
            style = VigilTextStyles.Body,
            color = colors.inkMuted,
        )
    }
}
