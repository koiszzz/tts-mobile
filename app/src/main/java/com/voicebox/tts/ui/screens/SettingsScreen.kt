package com.voicebox.tts.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.voicebox.tts.BuildConfig
import com.voicebox.tts.data.model.HubSource
import com.voicebox.tts.data.model.formatBytes
import com.voicebox.tts.ui.components.VoiceBoxCard
import com.voicebox.tts.ui.theme.EmeraldPrimary
import com.voicebox.tts.ui.theme.MonoFontFamily
import com.voicebox.tts.ui.theme.OnSuccessContainer
import com.voicebox.tts.ui.theme.OnSurfaceDark
import com.voicebox.tts.ui.theme.OnSurfaceVariantMuted
import com.voicebox.tts.ui.theme.OutlineHairline
import com.voicebox.tts.ui.theme.SuccessContainer
import com.voicebox.tts.ui.theme.SurfaceContainer
import com.voicebox.tts.ui.theme.SurfaceLow
import com.voicebox.tts.ui.viewmodel.MainViewModel
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
    viewModel: MainViewModel,
    onOpenSystemSetup: () -> Unit
) {
    val settings by viewModel.settings.collectAsState()
    val activeProviderLabel by viewModel.activeProviderLabel.collectAsState()
    val installedModels by viewModel.installedModels.collectAsState()
    val deviceSpecs by viewModel.deviceSpecs.collectAsState()
    val cacheBytes by viewModel.cacheBytes.collectAsState()

    var showHubDialog by remember { mutableStateOf(false) }
    var showMirrorDialog by remember { mutableStateOf(false) }

    val usedBytes = installedModels.values.sumOf { it.sizeBytes }
    val availBytes = deviceSpecs.availableStorageBytes.coerceAtLeast(1L)
    val usedRatio = (usedBytes.toFloat() / (usedBytes + availBytes).toFloat()).coerceIn(0.02f, 1f)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("我的", style = MaterialTheme.typography.titleLarge, color = OnSurfaceDark)
            Text(
                text = "声匣 TTS v${BuildConfig.VERSION_NAME}",
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                color = OnSurfaceVariantMuted
            )
        }
        HorizontalDivider(color = OutlineHairline, thickness = 1.dp)

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Downloaded Models Storage Card (F6.1)
            VoiceBoxCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("本地模型存储", style = MaterialTheme.typography.titleMedium, color = OnSurfaceDark)
                    Text(
                        text = "已用 ${formatBytes(usedBytes)} / 可用 ${formatBytes(availBytes)}",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                        color = EmeraldPrimary
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(RoundedCornerShape(9999.dp))
                            .background(SurfaceContainer)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(usedRatio)
                                .height(8.dp)
                                .clip(RoundedCornerShape(9999.dp))
                                .background(EmeraldPrimary)
                        )
                    }
                    Text(
                        text = "${installedModels.size} 个已下载模型 · 缓存 ${formatBytes(cacheBytes)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = OnSurfaceVariantMuted
                    )
                }

                if (installedModels.isEmpty()) {
                    Text(
                        text = "暂未下载任何模型，前往「模型库」即可下载推荐模型。",
                        style = MaterialTheme.typography.bodySmall,
                        color = OnSurfaceVariantMuted
                    )
                } else {
                    installedModels.values.sortedWith(compareBy({ it.modelName }, { it.tier })).forEach { rec ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${rec.modelName} (${rec.tier}) · ${formatBytes(rec.sizeBytes)}",
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                                color = OnSurfaceDark
                            )
                            IconButton(onClick = { viewModel.deleteModelVariant(rec.variantKey) }) {
                                Icon(Icons.Filled.DeleteOutline, contentDescription = "删除 ${rec.modelName} ${rec.tier}", tint = OnSurfaceVariantMuted)
                            }
                        }
                        HorizontalDivider(color = SurfaceContainer, thickness = 1.dp)
                    }
                }

                OutlinedButton(
                    onClick = viewModel::clearCache,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, OutlineHairline)
                ) {
                    Icon(Icons.Filled.CleaningServices, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("一键清理缓存", style = MaterialTheme.typography.labelMedium, color = OnSurfaceDark)
                }
            }

            // Download & Hub Source Preferences (F6.2)
            VoiceBoxCard {
                Text("下载源与网络偏好", style = MaterialTheme.typography.titleMedium, color = OnSurfaceDark)

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showHubDialog = true }
                        .padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("默认下载源", style = MaterialTheme.typography.bodyMedium, color = OnSurfaceVariantMuted)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "${settings.preferredHub.label} 优先",
                            style = MaterialTheme.typography.labelMedium,
                            color = EmeraldPrimary
                        )
                        Icon(Icons.Filled.ChevronRight, contentDescription = null, modifier = Modifier.size(18.dp), tint = OnSurfaceVariantMuted)
                    }
                }

                HorizontalDivider(color = SurfaceContainer, thickness = 1.dp)

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showMirrorDialog = true }
                        .padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Hugging Face 镜像与 Token", style = MaterialTheme.typography.bodyMedium, color = OnSurfaceVariantMuted)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = settings.hfMirrorUrl.removePrefix("https://").ifBlank { "默认官方源" },
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                            color = OnSurfaceDark
                        )
                        Icon(Icons.Filled.ChevronRight, contentDescription = null, modifier = Modifier.size(18.dp), tint = OnSurfaceVariantMuted)
                    }
                }

                HorizontalDivider(color = SurfaceContainer, thickness = 1.dp)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("仅 Wi-Fi 下载模型", style = MaterialTheme.typography.bodyMedium, color = OnSurfaceDark)
                    Switch(
                        checked = settings.wifiOnlyDownload,
                        onCheckedChange = { viewModel.updateHubPrefs(wifiOnly = it) },
                        colors = SwitchDefaults.colors(checkedTrackColor = EmeraldPrimary)
                    )
                }
            }

            // Device Performance Check Card (F6.3)
            VoiceBoxCard {
                Text("本机性能体检", style = MaterialTheme.typography.titleMedium, color = OnSurfaceDark)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    StatTile(Modifier.weight(1f), "运行内存", deviceSpecs.totalRamDisplay, SurfaceLow, OnSurfaceDark)
                    StatTile(Modifier.weight(1f), "设备架构", deviceSpecs.primaryAbi, SurfaceLow, OnSurfaceDark)
                    StatTile(Modifier.weight(1f), "推荐档位", deviceSpecs.recommendedTierLabel, SuccessContainer, OnSuccessContainer)
                }

                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("CPU 推理线程", style = MaterialTheme.typography.bodyMedium, color = OnSurfaceDark)
                        Text(
                            text = "${settings.cpuThreads} 线程",
                            style = MaterialTheme.typography.labelLarge.copy(fontFamily = MonoFontFamily),
                            color = EmeraldPrimary
                        )
                    }
                    Slider(
                        value = settings.cpuThreads.toFloat(),
                        onValueChange = { viewModel.updateComputePrefs(cpuThreads = it.roundToInt()) },
                        valueRange = 1f..8f,
                        steps = 6,
                        colors = SliderDefaults.colors(thumbColor = EmeraldPrimary, activeTrackColor = EmeraldPrimary)
                    )
                }

                HorizontalDivider(color = SurfaceContainer, thickness = 1.dp)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("GPU / NPU 硬件加速", style = MaterialTheme.typography.bodyMedium, color = OnSurfaceDark)
                        Text(
                            text = "QNN Hexagon NPU → NNAPI → XNNPACK 自动回退 · 当前：$activeProviderLabel",
                            style = MaterialTheme.typography.labelSmall,
                            color = OnSurfaceVariantMuted
                        )
                    }
                    Switch(
                        checked = settings.gpuNpuAccelEnabled,
                        onCheckedChange = { viewModel.updateComputePrefs(gpuNpuAccel = it) },
                        colors = SwitchDefaults.colors(checkedTrackColor = EmeraldPrimary)
                    )
                }
            }

            // Quick Row to System TTS Setup
            VoiceBoxCard(onClick = onOpenSystemSetup) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("系统 TTS 接入引导", style = MaterialTheme.typography.titleSmall, color = OnSurfaceDark)
                        Text("基于 Android 原生 TextToSpeechService 接入", style = MaterialTheme.typography.bodySmall, color = OnSurfaceVariantMuted)
                    }
                    Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = OnSurfaceVariantMuted)
                }
            }
        }
    }

    if (showHubDialog) {
        AlertDialog(
            onDismissRequest = { showHubDialog = false },
            title = { Text("选择默认下载源") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(HubSource.MODELSCOPE, HubSource.HUGGINGFACE).forEach { src ->
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    viewModel.updateHubPrefs(preferredHub = src)
                                    showHubDialog = false
                                },
                            color = if (settings.preferredHub == src) SuccessContainer else SurfaceLow
                        ) {
                            Text(src.label, modifier = Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showHubDialog = false }) { Text("关闭") } }
        )
    }

    if (showMirrorDialog) {
        var mirrorInput by remember { mutableStateOf(settings.hfMirrorUrl) }
        var hfTokenInput by remember { mutableStateOf(settings.hfToken) }
        var msTokenInput by remember { mutableStateOf(settings.modelScopeToken) }
        AlertDialog(
            onDismissRequest = { showMirrorDialog = false },
            title = { Text("镜像与访问令牌配置") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = mirrorInput,
                        onValueChange = { mirrorInput = it },
                        label = { Text("Hugging Face 镜像地址") },
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = hfTokenInput,
                        onValueChange = { hfTokenInput = it },
                        label = { Text("HF Access Token（可选）") },
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = msTokenInput,
                        onValueChange = { msTokenInput = it },
                        label = { Text("魔搭 ModelScope Token（可选）") },
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.updateHubPrefs(
                        hfMirrorUrl = mirrorInput,
                        hfToken = hfTokenInput,
                        modelScopeToken = msTokenInput
                    )
                    showMirrorDialog = false
                    viewModel.emitToast("已保存镜像与 Token 配置")
                }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { showMirrorDialog = false }) { Text("取消") } }
        )
    }
}

@Composable
private fun StatTile(
    modifier: Modifier,
    label: String,
    value: String,
    bgColor: androidx.compose.ui.graphics.Color,
    fgColor: androidx.compose.ui.graphics.Color
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(bgColor)
            .padding(horizontal = 6.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = fgColor.copy(alpha = 0.8f), textAlign = TextAlign.Center)
        Text(value, style = MaterialTheme.typography.labelSmall, color = fgColor, textAlign = TextAlign.Center)
    }
}
