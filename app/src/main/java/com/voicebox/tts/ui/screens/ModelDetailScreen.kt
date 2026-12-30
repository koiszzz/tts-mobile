package com.voicebox.tts.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.RadioButtonChecked
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.voicebox.tts.data.hub.ModelIntegrityChecker
import com.voicebox.tts.data.model.DownloadStatus
import com.voicebox.tts.data.model.HubSource
import com.voicebox.tts.data.model.formatBytes
import com.voicebox.tts.data.model.modelVariantKey
import com.voicebox.tts.ui.components.CompatibilityBadge
import com.voicebox.tts.ui.components.InsetContainer
import com.voicebox.tts.ui.components.StatusPill
import com.voicebox.tts.ui.components.VoiceBoxCard
import com.voicebox.tts.ui.theme.CobaltOnSecondaryContainer
import com.voicebox.tts.ui.theme.CobaltSecondary
import com.voicebox.tts.ui.theme.CobaltSecondaryContainer
import com.voicebox.tts.ui.theme.EmeraldPrimary
import com.voicebox.tts.ui.theme.ErrorColor
import com.voicebox.tts.ui.theme.MonoFontFamily
import com.voicebox.tts.ui.theme.OnSuccessContainer
import com.voicebox.tts.ui.theme.OnSurfaceDark
import com.voicebox.tts.ui.theme.OnSurfaceVariantMuted
import com.voicebox.tts.ui.theme.OutlineHairline
import com.voicebox.tts.ui.theme.SuccessContainer
import com.voicebox.tts.ui.theme.SurfaceContainer
import com.voicebox.tts.ui.theme.SurfaceLow
import com.voicebox.tts.ui.theme.SurfaceLowest
import com.voicebox.tts.ui.viewmodel.MainViewModel

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ModelDetailScreen(
    modelId: String,
    viewModel: MainViewModel,
    onBack: () -> Unit,
    onOpenSystemSetup: () -> Unit
) {
    val model = viewModel.findModel(modelId)
    val settings by viewModel.settings.collectAsState()
    val installedModels by viewModel.installedModels.collectAsState()
    val downloadTasks by viewModel.downloadTasks.collectAsState()
    val reports by viewModel.detailReport.collectAsState()
    val compat = viewModel.compatibilityFor(model)

    val report = reports[modelId]
    val variants = model.variants.ifEmpty { report?.variants.orEmpty() }
    val components = model.requiredComponents.ifEmpty { report?.components.orEmpty() }

    var selectedSource by remember(modelId) {
        mutableStateOf(
            if (!model.modelScopeRepo.isNullOrBlank()) HubSource.MODELSCOPE else HubSource.HUGGINGFACE
        )
    }
    var selectedTier by remember(modelId, variants.size) {
        mutableStateOf(
            variants.firstOrNull { it.recommended }?.tier
                ?: variants.firstOrNull()?.tier
                ?: "INT8"
        )
    }
    val activeVariant = variants.firstOrNull { it.tier.equals(selectedTier, ignoreCase = true) } ?: variants.firstOrNull()
    val selectedKey = modelVariantKey(modelId, selectedTier)
    val installedRecord = installedModels[selectedKey]
    val isSelectedInstalled = installedRecord != null
    val integrity = remember(installedRecord?.localDir, installedRecord?.installedAtEpochMs, activeVariant?.files) {
        if (installedRecord != null) {
            ModelIntegrityChecker.checkInstalledVariant(installedRecord, activeVariant)
        } else null
    }
    val missingFiles = integrity?.allIssues.orEmpty()
    val hasMissingFiles = missingFiles.isNotEmpty()
    val isSelectedActive = settings.activeModelId.equals(modelId, ignoreCase = true) &&
        settings.activeModelTier.equals(selectedTier, ignoreCase = true) &&
        isSelectedInstalled
    val task = downloadTasks[selectedKey]
    val isDownloading = task?.status == DownloadStatus.DOWNLOADING || task?.status == DownloadStatus.EXTRACTING

    LaunchedEffect(modelId, selectedSource) {
        viewModel.probeManifest(modelId, selectedSource)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        // Back Header (No bottom tab bar)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回模型库", tint = OnSurfaceDark)
            }
            Text(
                text = model.name,
                style = MaterialTheme.typography.titleMedium.copy(fontFamily = MonoFontFamily),
                color = OnSurfaceDark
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
            // Hero Model Header
            VoiceBoxCard {
                Text(
                    text = model.name,
                    style = MaterialTheme.typography.headlineMedium.copy(fontFamily = MonoFontFamily),
                    color = OnSurfaceDark
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    StatusPill(
                        text = model.category.label,
                        containerColor = CobaltSecondaryContainer,
                        contentColor = CobaltOnSecondaryContainer
                    )
                    StatusPill(text = model.languagesLabel, containerColor = SurfaceLow, contentColor = OnSurfaceVariantMuted)
                    if (model.supportsCloning) {
                        StatusPill(text = "3 秒声音克隆", containerColor = SurfaceLow, contentColor = OnSurfaceVariantMuted)
                    }
                    CompatibilityBadge(compat)
                }
                Text(
                    text = model.description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = OnSurfaceVariantMuted
                )
                InsetContainer {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Filled.Memory, contentDescription = null, tint = EmeraldPrimary, modifier = Modifier.size(18.dp))
                        Text(
                            text = model.runtimeAdapter.displayName,
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                            color = OnSurfaceDark
                        )
                    }
                }
            }

            // Download Source Selector (F3.4)
            Text("选择下载源", style = MaterialTheme.typography.titleSmall, color = OnSurfaceDark)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                SourceOptionCard(
                    modifier = Modifier.weight(1f),
                    title = "魔搭 ModelScope",
                    subtitle = if (!model.modelScopeRepo.isNullOrBlank()) "国内推荐 · 高速直连" else "该模型暂无魔搭源",
                    selected = selectedSource == HubSource.MODELSCOPE,
                    enabled = !model.modelScopeRepo.isNullOrBlank() || !activeVariant?.archiveUrl.isNullOrBlank(),
                    onClick = { selectedSource = HubSource.MODELSCOPE }
                )
                SourceOptionCard(
                    modifier = Modifier.weight(1f),
                    title = "Hugging Face",
                    subtitle = if (!model.huggingFaceRepo.isNullOrBlank()) "支持镜像加速" else "该模型暂无 HF 源",
                    selected = selectedSource == HubSource.HUGGINGFACE,
                    enabled = !model.huggingFaceRepo.isNullOrBlank() || !activeVariant?.archiveUrl.isNullOrBlank(),
                    onClick = { selectedSource = HubSource.HUGGINGFACE }
                )
            }

            // Quantization Tier Picker
            Text("量化精度与内存占用", style = MaterialTheme.typography.titleSmall, color = OnSurfaceDark)
            if (variants.isEmpty()) {
                VoiceBoxCard {
                    Text(
                        text = "正在探测仓库文件树以生成可选量化档位...",
                        style = MaterialTheme.typography.bodySmall,
                        color = OnSurfaceVariantMuted
                    )
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    variants.forEach { variant ->
                        val vKey = modelVariantKey(modelId, variant.tier)
                        val vInstalled = installedModels.containsKey(vKey)
                        val vActive = settings.activeModelId.equals(modelId, ignoreCase = true) &&
                            settings.activeModelTier.equals(variant.tier, ignoreCase = true) &&
                            vInstalled
                        val vTask = downloadTasks[vKey]
                        val vDownloading = vTask?.status == DownloadStatus.DOWNLOADING || vTask?.status == DownloadStatus.EXTRACTING
                        val selected = variant.tier.equals(selectedTier, ignoreCase = true)
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { selectedTier = variant.tier },
                            shape = RoundedCornerShape(12.dp),
                            color = if (variant.notRecommendedOnPhone) SurfaceLow else SurfaceLowest,
                            border = BorderStroke(
                                width = if (selected) 2.dp else 1.dp,
                                color = if (selected) EmeraldPrimary else OutlineHairline
                            )
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Text(
                                            text = "${variant.tier} · ~${variant.sizeDisplay}",
                                            style = MaterialTheme.typography.titleSmall.copy(fontFamily = MonoFontFamily),
                                            color = OnSurfaceDark
                                        )
                                        when {
                                            vActive -> StatusPill("使用中", SuccessContainer, OnSuccessContainer)
                                            vInstalled -> StatusPill("已下载", CobaltSecondaryContainer, CobaltOnSecondaryContainer)
                                            vDownloading -> StatusPill("下载 ${(vTask.progress * 100).toInt()}%", SurfaceLow, CobaltSecondary)
                                        }
                                    }
                                    Text(
                                        text = variant.note.ifBlank { "预估运行内存约 ${formatBytes(variant.estimatedRamMb.toLong() * 1024L * 1024L)}" },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (variant.notRecommendedOnPhone) ErrorColor else if (selected) EmeraldPrimary else OnSurfaceVariantMuted
                                    )
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (vInstalled) {
                                        IconButton(onClick = { viewModel.deleteModelVariant(vKey) }) {
                                            Icon(Icons.Filled.DeleteOutline, contentDescription = "删除 ${variant.tier}", tint = OnSurfaceVariantMuted)
                                        }
                                    }
                                    Icon(
                                        imageVector = if (selected) Icons.Filled.RadioButtonChecked else Icons.Filled.RadioButtonUnchecked,
                                        contentDescription = null,
                                        tint = if (selected) EmeraldPrimary else OnSurfaceVariantMuted
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Component Integrity Checklist
            VoiceBoxCard {
                Text("端侧组件完整性清单", style = MaterialTheme.typography.titleSmall, color = OnSurfaceDark)
                components.forEach { item ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = if (item.verified) Icons.Filled.CheckCircle else Icons.Filled.Warning,
                                contentDescription = null,
                                tint = if (item.verified) EmeraldPrimary else ErrorColor,
                                modifier = Modifier.size(18.dp)
                            )
                            Column {
                                Text(item.label, style = MaterialTheme.typography.bodyMedium, color = OnSurfaceDark)
                                if (item.detail.isNotBlank()) {
                                    Text(item.detail, style = MaterialTheme.typography.bodySmall, color = OnSurfaceVariantMuted)
                                }
                            }
                        }
                        StatusPill(
                            text = if (item.verified) "已校验" else "待检查",
                            containerColor = if (item.verified) SuccessContainer else SurfaceLow,
                            contentColor = if (item.verified) OnSuccessContainer else OnSurfaceVariantMuted
                        )
                    }
                }
                HorizontalDivider(color = SurfaceContainer, thickness = 1.dp)
                Text(
                    text = "支持断点续传与 SHA256 哈希校验，下载中断不丢失进度。",
                    style = MaterialTheme.typography.bodySmall,
                    color = OnSurfaceVariantMuted
                )
            }

            // Voice Cloning & Preview
            VoiceBoxCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (model.supportsCloning) "3 秒参考音频克隆" else "预设音色列表",
                        style = MaterialTheme.typography.titleSmall,
                        color = OnSurfaceDark
                    )
                    StatusPill(
                        text = "试听示例音色",
                        containerColor = SurfaceLow,
                        contentColor = EmeraldPrimary,
                        icon = Icons.Filled.PlayCircle,
                        onClick = {
                            if (isSelectedInstalled) {
                                viewModel.selectActiveModel(model.id, selectedTier)
                                viewModel.updateSynthesisText(model.samplePreviewText)
                                viewModel.synthesizeAndPlay()
                            } else {
                                viewModel.emitToast("请先下载 $selectedTier 版本后再试听")
                            }
                        }
                    )
                }
                Text(
                    text = if (model.supportsCloning) {
                        "下载完成后可直接录制 3 秒人声或导入本地 WAV/MP3 参考音频。"
                    } else {
                        "包含：${model.voices.joinToString("、") { it.name }}"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = OnSurfaceVariantMuted
                )
            }

            if (hasMissingFiles) {
                VoiceBoxCard {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Warning,
                            contentDescription = null,
                            tint = ErrorColor,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "检测到缺失 ${missingFiles.size} 个权重组件（如 ${missingFiles.first()}），点击下方按钮将自动跳过已下载文件，仅补全缺失部分。",
                            style = MaterialTheme.typography.bodySmall,
                            color = ErrorColor
                        )
                    }
                }
            }

            if (task?.errorMessage != null) {
                VoiceBoxCard {
                    Text(
                        text = "下载异常：${task.errorMessage}",
                        style = MaterialTheme.typography.bodySmall,
                        color = ErrorColor
                    )
                }
            }
        }

        // Bottom Sticky Action Bar
        Surface(
            color = SurfaceLowest,
            tonalElevation = 0.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                HorizontalDivider(color = OutlineHairline, thickness = 1.dp)
                if (isDownloading) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(task.statusMessage, style = MaterialTheme.typography.bodySmall, color = CobaltSecondary)
                            Text("${(task.progress * 100).toInt()}%", style = MaterialTheme.typography.labelMedium.copy(fontFamily = MonoFontFamily), color = CobaltSecondary)
                        }
                        LinearProgressIndicator(
                            progress = { task.progress.coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(9999.dp)),
                            color = CobaltSecondary
                        )
                        OutlinedButton(
                            onClick = { viewModel.cancelDownload(modelId, selectedTier) },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text("取消下载")
                        }
                    }
                } else {
                    Button(
                        onClick = {
                            if (hasMissingFiles || !isSelectedInstalled) {
                                viewModel.startDownload(modelId, selectedTier, selectedSource)
                            } else {
                                viewModel.selectActiveModel(modelId, selectedTier)
                            }
                        },
                        enabled = hasMissingFiles || !isSelectedActive,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                        shape = RoundedCornerShape(8.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = EmeraldPrimary)
                    ) {
                        Icon(
                            imageVector = if (isSelectedInstalled && !hasMissingFiles) Icons.Filled.CheckCircle else Icons.Filled.Download,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = when {
                                hasMissingFiles -> "补全缺失权重 (${missingFiles.size} 个)"
                                isSelectedActive -> "当前使用中 ($selectedTier)"
                                isSelectedInstalled -> "切换到 $selectedTier 版本"
                                else -> "下载 $selectedTier 模型 (${activeVariant?.sizeDisplay ?: "未知大小"})"
                            },
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }

                OutlinedButton(
                    onClick = {
                        viewModel.selectActiveModel(modelId, selectedTier)
                        viewModel.updateLanguageRoute("zh", modelId)
                        onOpenSystemSetup()
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, OutlineHairline)
                ) {
                    Text("设为系统默认 TTS", style = MaterialTheme.typography.labelMedium, color = OnSurfaceDark)
                }
            }
        }
    }
}

@Composable
private fun SourceOptionCard(
    modifier: Modifier = Modifier,
    title: String,
    subtitle: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = if (enabled) SurfaceLowest else SurfaceLow,
        border = BorderStroke(
            width = if (selected && enabled) 2.dp else 1.dp,
            color = if (selected && enabled) EmeraldPrimary else OutlineHairline
        )
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = if (enabled) OnSurfaceDark else OnSurfaceVariantMuted
                )
                if (selected && enabled) {
                    Icon(
                        imageVector = Icons.Filled.CheckCircle,
                        contentDescription = null,
                        tint = EmeraldPrimary,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = if (selected && enabled) EmeraldPrimary else OnSurfaceVariantMuted
            )
        }
    }
}
