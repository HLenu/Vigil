package dev.vigil.komari.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.vigil.komari.ui.theme.VigilMetrics
import dev.vigil.komari.ui.theme.VigilTextStyles
import dev.vigil.komari.ui.theme.VigilThemeTokens

@Composable
fun SectionHeader(
    label: String,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
) {
    val colors = VigilThemeTokens.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = label,
            style = VigilTextStyles.SectionLabel,
            color = colors.inkMuted,
            maxLines = 1,
        )
        HorizontalDivider(
            modifier = Modifier.weight(1f),
            thickness = VigilMetrics.Hairline,
            color = colors.line,
        )
        if (trailing != null) {
            trailing()
        }
    }
}

@Composable
fun HairlineDivider(modifier: Modifier = Modifier) {
    HorizontalDivider(
        modifier = modifier.fillMaxWidth(),
        thickness = VigilMetrics.Hairline,
        color = VigilThemeTokens.colors.line,
    )
}

/**
 * 120ms crossfade strictly on metric value changes. Zero persistent animations.
 */
@Composable
fun AnimatedMetricText(
    text: String,
    style: TextStyle = VigilTextStyles.Mono,
    color: Color = VigilThemeTokens.colors.ink,
    modifier: Modifier = Modifier,
) {
    AnimatedContent(
        targetState = text,
        transitionSpec = {
            fadeIn(animationSpec = tween(120)) togetherWith fadeOut(animationSpec = tween(120))
        },
        label = "metric-change",
        modifier = modifier,
    ) { value ->
        Text(
            text = value,
            style = style,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Clip,
        )
    }
}

@Composable
fun StatusDot(
    color: Color,
    filled: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val shape = CircleShape
    Box(
        modifier = modifier
            .size(8.dp)
            .clip(shape)
            .then(
                if (filled) {
                    Modifier.background(color)
                } else {
                    Modifier
                        .background(Color.Transparent)
                        .padding(1.dp)
                        .clip(shape)
                        .background(color.copy(alpha = 0.25f))
                }
            ),
    )
}

@Composable
fun QuietPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = VigilThemeTokens.colors
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = VigilMetrics.TouchMin),
        shape = RoundedCornerShape(VigilMetrics.CornerRadius),
        colors = ButtonDefaults.buttonColors(
            containerColor = colors.ink,
            contentColor = colors.bg,
            disabledContainerColor = colors.line,
            disabledContentColor = colors.inkMuted,
        ),
        elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp, 0.dp, 0.dp),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Text(
            text = text,
            style = VigilTextStyles.BodyStrong,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun QuietOutlinedButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    accentColor: Color? = null,
) {
    val colors = VigilThemeTokens.colors
    val content = if (enabled) (accentColor ?: colors.ink) else colors.inkMuted
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = VigilMetrics.TouchMin),
        shape = RoundedCornerShape(VigilMetrics.CornerRadius),
        border = BorderStroke(
            width = VigilMetrics.Hairline,
            color = if (enabled && accentColor != null) accentColor.copy(alpha = 0.45f) else colors.line,
        ),
        colors = ButtonDefaults.outlinedButtonColors(
            contentColor = content,
            disabledContentColor = colors.inkMuted,
        ),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Text(
            text = text,
            style = VigilTextStyles.Body,
            color = content,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun QuietChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = VigilThemeTokens.colors
    val bg = when {
        !enabled -> Color.Transparent
        selected -> colors.ink
        else -> Color.Transparent
    }
    val fg = when {
        !enabled -> colors.inkMuted.copy(alpha = 0.6f)
        selected -> colors.bg
        else -> colors.inkMuted
    }
    val borderColor = if (selected) colors.ink else colors.line
    Surface(
        modifier = modifier
            .heightIn(min = 36.dp)
            .clip(RoundedCornerShape(VigilMetrics.CornerRadius))
            .clickable(enabled = enabled, role = Role.Tab, onClick = onClick),
        shape = RoundedCornerShape(VigilMetrics.CornerRadius),
        color = bg,
        border = BorderStroke(VigilMetrics.Hairline, borderColor),
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                style = VigilTextStyles.Caption,
                color = fg,
                maxLines = 1,
            )
        }
    }
}

@Composable
fun QuietBanner(
    text: String,
    accentColor: Color,
    tintColor: Color,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(VigilMetrics.CornerRadius))
            .background(tintColor)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            style = VigilTextStyles.Caption,
            color = accentColor,
            modifier = Modifier.weight(1f),
        )
        if (actionLabel != null && onAction != null) {
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = actionLabel,
                style = VigilTextStyles.SectionLabel,
                color = accentColor,
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .clickable(onClick = onAction)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
    }
}
