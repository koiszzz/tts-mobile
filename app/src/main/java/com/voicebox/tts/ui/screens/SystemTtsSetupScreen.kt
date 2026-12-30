package com.voicebox.tts.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.voicebox.tts.ui.components.VoiceBoxCard
import com.voicebox.tts.ui.theme.CobaltOnSecondaryContainer
import com.voicebox.tts.ui.theme.CobaltSecondaryContainer
import com.voicebox.tts.ui.theme.EmeraldPrimary
import com.voicebox.tts.ui.theme.MonoFontFamily
import com.voicebox.tts.ui.theme.OnSuccessContainer
import com.voicebox.tts.ui.theme.OnSurfaceDark
import com.voicebox.tts.ui.theme.OnSurfaceVariantMuted
import com.voicebox.tts.ui.theme.OnWarningContainer
import com.voicebox.tts.ui.theme.OutlineHairline
import com.voicebox.tts.ui.theme.SuccessContainer
import com.voicebox.tts.ui.theme.SurfaceContainer
import com.voicebox.tts.ui.theme.SurfaceLowest
import com.voicebox.tts.ui.theme.WarningContainer
import com.voicebox.tts.ui.viewmodel.MainViewModel
import java.util.Locale

@Composable
fun SystemTtsSetupScreen(
    viewModel: MainViewModel,
    onBack: () -> Unit
) {
    val settings by viewModel.settings.collectAsState()
    val isSystemDefault by viewModel.isSystemDefaultTts.collectAsState()
    val installedModels by viewModel.installedModels.collectAsState()

    var editingRouteGroup by remember { mutableStateOf<String?>(null) }
    var editingSliderType by remember { mutableStateOf<String?>(null) }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshSystemStatus()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val activeModel = viewModel.findModel(settings.activeModelId)
    val zhModel = viewModel.findModel(settings.routeZhModelId)
    val enModel = viewModel.findModel(settings.routeEnModelId)
    val otherModel = viewModel.findModel(settings.routeOtherModelId)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = OnSurfaceDark)
            }
            Text("系统 TTS 接入引导", style = MaterialTheme.typography.titleMedium, color = OnSurfaceDark)
        }
        HorizontalDivider(color = OutlineHairline, thickness = 1.dp)

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Live Status Banner
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = if (isSystemDefault) SuccessContainer else WarningContainer
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Icon(
                        imageVector = if (isSystemDefault) Icons.Filled.CheckCircle else Icons.Filled.Warning,
                        contentDescription = null,
                        tint = if (isSystemDefault) OnSuccessContainer else OnWarningContainer,
                        modifier = Modifier.size(22.dp)
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = if (isSystemDefault) "当前状态：已设为系统默认 TTS 引擎" else "当前状态：尚未设为系统默认引擎",
                            style = MaterialTheme.typography.titleSmall,
                            color = if (isSystemDefault) OnSuccessContainer else OnWarningContainer
                        )
                        Text(
                            text = "微信读书、开源阅读、高德导航与无障碍读屏现已可直接调用声匣本地语音。",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isSystemDefault) OnSuccessContainer else OnWarningContainer
                        )
                    }
                }
            }

            // 3-Step Visual Wizard
            Text("接入步骤", style = MaterialTheme.typography.titleSmall, color = OnSurfaceDark)

            VoiceBoxCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("1. 选择本地已就绪模型", style = MaterialTheme.typography.titleSmall, color = OnSurfaceDark)
                        Text(
                            text = if (installedModels.isNotEmpty()) "已选 ${activeModel.name}" else "请先在模型库下载至少一个模型",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                            color = EmeraldPrimary
                        )
                    }
                    Icon(
                        imageVector = Icons.Filled.CheckCircle,
                        contentDescription = null,
                        tint = if (installedModels.isNotEmpty()) EmeraldPrimary else OutlineHairline
                    )
                }
            }

            VoiceBoxCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("2. 前往系统「文字转语音」勾选声匣 TTS", style = MaterialTheme.typography.titleSmall, color = OnSurfaceDark)
                        Text("在手机系统设置中选择「声匣 TTS」作为首选引擎", style = MaterialTheme.typography.bodySmall, color = OnSurfaceVariantMuted)
                    }
                    Icon(
                        imageVector = Icons.Filled.CheckCircle,
                        contentDescription = null,
                        tint = if (isSystemDefault) EmeraldPrimary else OutlineHairline
                    )
                }
            }

            VoiceBoxCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("3. 点击测试系统发声", style = MaterialTheme.typography.titleSmall, color = OnSurfaceDark)
                        Text("验证系统通道播报是否清晰流畅", style = MaterialTheme.typography.bodySmall, color = OnSurfaceVariantMuted)
                    }
                    Spacer(Modifier.width(8.dp))
                    Surface(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = viewModel::testSystemSpeech),
                        color = CobaltSecondaryContainer,
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = null, modifier = Modifier.size(16.dp), tint = CobaltOnSecondaryContainer)
                            Text("测试系统发声", style = MaterialTheme.typography.labelMedium, color = CobaltOnSecondaryContainer)
                        }
                    }
                }
            }

            Button(
                onClick = viewModel::openSystemTtsSettings,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
                shape = RoundedCornerShape(8.dp),
                colors = ButtonDefaults.buttonColors(containerColor = EmeraldPrimary),
                contentPadding = PaddingValues(horizontal = 16.dp)
            ) {
                Icon(Icons.Filled.Settings, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("前往系统 TTS 设置", style = MaterialTheme.typography.labelLarge)
            }

            // Auto-Routing Card (F1.3)
            VoiceBoxCard {
                Text("按语种自动路由模型", style = MaterialTheme.typography.titleSmall, color = OnSurfaceDark)
                EditableRouteRow("中文", zhModel.name) { editingRouteGroup = "zh" }
                HorizontalDivider(color = SurfaceContainer, thickness = 1.dp)
                EditableRouteRow("英文", enModel.name) { editingRouteGroup = "en" }
                HorizontalDivider(color = SurfaceContainer, thickness = 1.dp)
                EditableRouteRow("其他语言", otherModel.name) { editingRouteGroup = "other" }
            }

            // System Speech Preferences
            VoiceBoxCard {
                EditableValueRow(
                    label = "默认系统语速",
                    value = String.format(Locale.US, "%.1fx", settings.systemDefaultSpeed)
                ) { editingSliderType = "speed" }
                HorizontalDivider(color = SurfaceContainer, thickness = 1.dp)
                EditableValueRow(
                    label = "默认音调",
                    value = String.format(Locale.US, "标准 %.1f", settings.systemDefaultPitch)
                ) { editingSliderType = "pitch" }
                HorizontalDivider(color = SurfaceContainer, thickness = 1.dp)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "分句流式合成（降低首字延迟）",
                        style = MaterialTheme.typography.bodyMedium,
                        color = OnSurfaceDark,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(
                        checked = settings.streamingSynthesisEnabled,
                        onCheckedChange = { viewModel.updateSystemSpeechPrefs(streaming = it) },
                        colors = SwitchDefaults.colors(checkedTrackColor = EmeraldPrimary)
                    )
                }
            }
        }
    }

    editingRouteGroup?.let { group ->
        val label = when (group) {
            "zh" -> "中文"
            "en" -> "英文"
            else -> "其他语言"
        }
        AlertDialog(
            onDismissRequest = { editingRouteGroup = null },
            title = { Text("选择「$label」默认模型") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    viewModel.recommendedModels().forEach { model ->
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    viewModel.updateLanguageRoute(group, model.id)
                                    editingRouteGroup = null
                                },
                            color = SurfaceLowest
                        ) {
                            Text(
                                text = "${model.name} · ${model.languagesLabel}",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { editingRouteGroup = null }) { Text("关闭") }
            }
        )
    }

    editingSliderType?.let { type ->
        var sliderVal by remember(type) {
            mutableFloatStateOf(if (type == "speed") settings.systemDefaultSpeed else settings.systemDefaultPitch)
        }
        AlertDialog(
            onDismissRequest = { editingSliderType = null },
            title = { Text(if (type == "speed") "默认系统语速" else "默认音调") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = String.format(Locale.US, "%.1f", sliderVal),
                        style = MaterialTheme.typography.titleMedium.copy(fontFamily = MonoFontFamily),
                        color = EmeraldPrimary
                    )
                    Slider(
                        value = sliderVal,
                        onValueChange = { sliderVal = it },
                        valueRange = 0.5f..2.0f
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (type == "speed") viewModel.updateSystemSpeechPrefs(speed = sliderVal)
                    else viewModel.updateSystemSpeechPrefs(pitch = sliderVal)
                    editingSliderType = null
                }) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { editingSliderType = null }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun EditableRouteRow(lang: String, modelName: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(lang, style = MaterialTheme.typography.bodyMedium, color = OnSurfaceDark)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(modelName, style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily), color = EmeraldPrimary)
            Icon(Icons.Filled.ChevronRight, contentDescription = null, modifier = Modifier.size(18.dp), tint = OnSurfaceVariantMuted)
        }
    }
}

@Composable
private fun EditableValueRow(label: String, value: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = OnSurfaceDark)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(value, style = MaterialTheme.typography.labelLarge.copy(fontFamily = MonoFontFamily), color = EmeraldPrimary)
            Icon(Icons.Filled.ChevronRight, contentDescription = null, modifier = Modifier.size(18.dp), tint = OnSurfaceVariantMuted)
        }
    }
}
