package dev.vigil.komari.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.AltRoute
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
    modifier: Modifier = Modifier,
    style: TextStyle = VigilTextStyles.Mono,
    color: Color = VigilThemeTokens.colors.ink,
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
    modifier: Modifier = Modifier,
    filled: Boolean = true,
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
            containerColor = colors.accent,
            contentColor = colors.onAccent,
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
fun VigilSurfaceCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    backgroundColor: Color? = null,
    cornerRadius: Dp = VigilMetrics.CornerRadius,
    accentBorder: Color? = null,
    contentPadding: PaddingValues = PaddingValues(14.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = VigilThemeTokens.colors
    val shape = RoundedCornerShape(cornerRadius)
    val resolvedBorder = when {
        accentBorder != null -> BorderStroke(VigilMetrics.Hairline, accentBorder)
        colors.isOled -> BorderStroke(0.6.dp, colors.line)
        !colors.isDark -> BorderStroke(VigilMetrics.Hairline, colors.line)
        else -> BorderStroke(0.5.dp, colors.line.copy(alpha = 0.7f))
    }
    val clickMod = if (onClick != null) Modifier.clip(shape).clickable(onClick = onClick) else Modifier
    Surface(
        modifier = modifier.fillMaxWidth().then(clickMod),
        shape = shape,
        color = backgroundColor ?: colors.surface,
        border = resolvedBorder,
        tonalElevation = 0.dp,
        shadowElevation = if (!colors.isDark) 1.5.dp else 0.dp,
    ) {
        Column(modifier = Modifier.padding(contentPadding), content = content)
    }
}

@Composable
fun VigilLargeHeader(
    title: String,
    subtitle: String,
    panelLabel: String,
    onOpenPanel: () -> Unit,
    modifier: Modifier = Modifier,
    badgeText: String? = null,
    badgeColor: Color? = null,
    badgeTint: Color? = null,
    showTerminalButton: Boolean = false,
    onTerminalClick: (() -> Unit)? = null,
) {
    val colors = VigilThemeTokens.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = VigilMetrics.PagePadding)
            .padding(top = 10.dp, bottom = 8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = title,
                    style = VigilTextStyles.LargeTitle,
                    color = colors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!badgeText.isNullOrBlank()) {
                    Text(
                        text = badgeText,
                        style = VigilTextStyles.MonoSmall.copy(fontWeight = FontWeight.Medium),
                        color = badgeColor ?: colors.warn,
                        maxLines = 1,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(badgeTint ?: colors.warnTint)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
            if (subtitle.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = VigilTextStyles.Caption,
                    color = colors.inkMuted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(top = 4.dp),
        ) {
            if (showTerminalButton && onTerminalClick != null) {
                Surface(
                    modifier = Modifier
                        .size(38.dp)
                        .testTag("header-terminal-button")
                        .clip(CircleShape)
                        .clickable(onClick = onTerminalClick),
                    shape = CircleShape,
                    color = if (colors.isDark) colors.surfaceRaised else colors.surface,
                    border = BorderStroke(VigilMetrics.Hairline, colors.line),
                    shadowElevation = if (colors.isDark) 0.dp else 1.dp,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Terminal,
                            contentDescription = "Terminal",
                            tint = colors.inkMuted,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
            Surface(
                modifier = Modifier
                    .heightIn(min = 38.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onOpenPanel),
                shape = CircleShape,
                color = if (colors.isDark) colors.surfaceRaised else colors.surface,
                border = BorderStroke(VigilMetrics.Hairline, colors.line),
                shadowElevation = if (colors.isDark) 0.dp else 1.dp,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Tune,
                        contentDescription = null,
                        tint = colors.accent,
                        modifier = Modifier.size(15.dp),
                    )
                    Text(
                        text = panelLabel,
                        style = VigilTextStyles.Caption.copy(fontWeight = FontWeight.Medium),
                        color = colors.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

data class FloatingTabItem(
    val label: String,
    val icon: ImageVector,
    val badgeCount: Int = 0,
)

@Composable
fun FloatingPillTabBar(
    items: List<FloatingTabItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = VigilThemeTokens.colors
    val shape = RoundedCornerShape(VigilMetrics.FloatingBarRadius)
    Surface(
        modifier = modifier
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .widthIn(max = 420.dp)
            .fillMaxWidth(),
        shape = shape,
        color = if (colors.isDark) colors.surfaceRaised else colors.surface,
        border = BorderStroke(VigilMetrics.Hairline, colors.line),
        shadowElevation = if (colors.isOled) 0.dp else if (colors.isDark) 4.dp else 6.dp,
        tonalElevation = 0.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 60.dp)
                .padding(horizontal = 6.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items.forEachIndexed { idx, item ->
                val selected = idx == selectedIndex
                val pillColor = if (selected) colors.accentTint else Color.Transparent
                val fg = if (selected) colors.accent else colors.inkMuted
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = VigilMetrics.TouchMin)
                        .clip(RoundedCornerShape(22.dp))
                        .background(pillColor)
                        .then(
                            if (selected && !colors.isDark) {
                                Modifier.border(0.75.dp, colors.accent.copy(alpha = 0.25f), RoundedCornerShape(22.dp))
                            } else Modifier
                        )
                        .clickable(role = Role.Tab) { onSelect(idx) }
                        .padding(horizontal = 4.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(
                            imageVector = item.icon,
                            contentDescription = item.label,
                            tint = fg,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = item.label,
                            style = VigilTextStyles.Caption.copy(
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                fontSize = 13.sp,
                            ),
                            color = fg,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (item.badgeCount > 0) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(colors.crit),
                            )
                        }
                    }
                }
            }
        }
    }
}

fun defaultTabIcons(): Triple<ImageVector, ImageVector, ImageVector> =
    Triple(Icons.Rounded.GridView, Icons.AutoMirrored.Rounded.AltRoute, Icons.Rounded.SwapVert)

@Composable
fun QuietChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingDotColor: Color? = null,
) {
    val colors = VigilThemeTokens.colors
    val bg = when {
        !enabled -> Color.Transparent
        selected -> colors.accentTint
        else -> colors.surfaceTonal
    }
    val fg = when {
        !enabled -> colors.inkMuted.copy(alpha = 0.72f)
        selected -> colors.accent
        else -> if (colors.isDark) colors.inkMuted else colors.ink
    }
    val border = when {
        selected && enabled -> BorderStroke(VigilMetrics.Hairline, colors.accent.copy(alpha = if (colors.isDark) 0.45f else 0.5f))
        !colors.isDark && enabled -> BorderStroke(0.75.dp, colors.line)
        colors.isOled -> BorderStroke(0.5.dp, colors.line)
        else -> null
    }
    Surface(
        modifier = modifier
            .heightIn(min = 34.dp)
            .clip(RoundedCornerShape(VigilMetrics.ChipRadius))
            .clickable(enabled = enabled, role = Role.Tab, onClick = onClick),
        shape = RoundedCornerShape(VigilMetrics.ChipRadius),
        color = bg,
        border = border,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (leadingDotColor != null) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(leadingDotColor),
                )
            }
            Text(
                text = label,
                style = VigilTextStyles.Caption.copy(
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                ),
                color = fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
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
    val colors = VigilThemeTokens.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(VigilMetrics.CornerRadius))
            .background(tintColor)
            .then(
                if (!colors.isDark) {
                    Modifier.border(0.75.dp, accentColor.copy(alpha = 0.24f), RoundedCornerShape(VigilMetrics.CornerRadius))
                } else Modifier
            )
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

@Composable
fun quietTextFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = VigilThemeTokens.colors.ink,
    unfocusedTextColor = VigilThemeTokens.colors.ink,
    focusedBorderColor = VigilThemeTokens.colors.accent,
    unfocusedBorderColor = VigilThemeTokens.colors.line,
    focusedLabelColor = VigilThemeTokens.colors.accent,
    unfocusedLabelColor = VigilThemeTokens.colors.inkMuted,
    focusedPlaceholderColor = VigilThemeTokens.colors.inkMuted,
    unfocusedPlaceholderColor = VigilThemeTokens.colors.inkMuted,
    cursorColor = VigilThemeTokens.colors.accent,
    focusedContainerColor = VigilThemeTokens.colors.surface,
    unfocusedContainerColor = VigilThemeTokens.colors.surface,
)

@Composable
fun quietCheckboxColors() = CheckboxDefaults.colors(
    checkedColor = VigilThemeTokens.colors.accent,
    uncheckedColor = VigilThemeTokens.colors.inkMuted,
    checkmarkColor = VigilThemeTokens.colors.onAccent,
)
