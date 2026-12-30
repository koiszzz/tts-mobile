package com.voicebox.tts.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.WifiTethering
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.material.icons.outlined.WifiTethering
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.voicebox.tts.data.model.CompatibilityLevel
import com.voicebox.tts.ui.theme.EmeraldPrimary
import com.voicebox.tts.ui.theme.ErrorContainer
import com.voicebox.tts.ui.theme.InfoContainer
import com.voicebox.tts.ui.theme.OnErrorContainer
import com.voicebox.tts.ui.theme.OnInfoContainer
import com.voicebox.tts.ui.theme.OnSuccessContainer
import com.voicebox.tts.ui.theme.OnSurfaceVariantMuted
import com.voicebox.tts.ui.theme.OnWarningContainer
import com.voicebox.tts.ui.theme.OutlineHairline
import com.voicebox.tts.ui.theme.SuccessContainer
import com.voicebox.tts.ui.theme.SurfaceLow
import com.voicebox.tts.ui.theme.SurfaceLowest
import com.voicebox.tts.ui.theme.WarningContainer

enum class AppTab(
    val route: String,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
) {
    HOME("home", "朗读", Icons.Filled.RecordVoiceOver, Icons.Outlined.RecordVoiceOver),
    MODELS("models", "模型库", Icons.Filled.Inventory2, Icons.Outlined.Inventory2),
    SHARE("share", "共享服务", Icons.Filled.WifiTethering, Icons.Outlined.WifiTethering),
    SETTINGS("settings", "我的", Icons.Filled.Person, Icons.Outlined.Person)
}

@Composable
fun VoiceBoxCard(
    modifier: Modifier = Modifier,
    highlighted: Boolean = false,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val border = BorderStroke(
        width = if (highlighted) 1.5.dp else 1.dp,
        color = if (highlighted) EmeraldPrimary else OutlineHairline
    )
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .let { if (onClick != null) it.clickable(onClick = onClick) else it },
        shape = RoundedCornerShape(12.dp),
        color = SurfaceLowest,
        border = border,
        tonalElevation = 0.dp
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = content
        )
    }
}

@Composable
fun InsetContainer(
    modifier: Modifier = Modifier,
    backgroundColor: Color = SurfaceLow,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(backgroundColor)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = content
    )
}

@Composable
fun StatusPill(
    text: String,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    onClick: (() -> Unit)? = null
) {
    Surface(
        modifier = modifier.let { if (onClick != null) it.clickable(onClick = onClick) else it },
        shape = RoundedCornerShape(9999.dp),
        color = containerColor
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(14.dp)
                )
            }
            Text(
                text = text,
                color = contentColor,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun CompatibilityBadge(level: CompatibilityLevel) {
    val (bg, fg) = when (level) {
        CompatibilityLevel.SMOOTH -> SuccessContainer to OnSuccessContainer
        CompatibilityLevel.RECOMMEND_INT4 -> InfoContainer to OnInfoContainer
        CompatibilityLevel.TIGHT_RAM -> WarningContainer to OnWarningContainer
        CompatibilityLevel.UNSUPPORTED -> ErrorContainer to OnErrorContainer
    }
    StatusPill(text = level.label, containerColor = bg, contentColor = fg)
}

@Composable
fun VoiceBoxBottomBar(
    currentRoute: String?,
    onSelect: (AppTab) -> Unit
) {
    Surface(
        color = SurfaceLowest,
        tonalElevation = 0.dp
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            HorizontalDivider(thickness = 1.dp, color = OutlineHairline)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                AppTab.entries.forEach { tab ->
                    val selected = currentRoute == tab.route
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onSelect(tab) }
                            .padding(vertical = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(9999.dp))
                                .background(if (selected) SuccessContainer else Color.Transparent)
                                .padding(horizontal = 14.dp, vertical = 4.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                contentDescription = tab.label,
                                tint = if (selected) OnSuccessContainer else OnSurfaceVariantMuted,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        Text(
                            text = tab.label,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                            ),
                            color = if (selected) EmeraldPrimary else OnSurfaceVariantMuted,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}
