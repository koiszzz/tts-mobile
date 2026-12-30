package com.voicebox.tts.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.voicebox.tts.data.hub.ModelIntegrityChecker
import com.voicebox.tts.data.model.DownloadStatus
import com.voicebox.tts.data.model.DownloadTaskState
import com.voicebox.tts.data.model.HubSource
import com.voicebox.tts.data.model.InstalledModelRecord
import com.voicebox.tts.data.model.ModelCategory
import com.voicebox.tts.data.model.TtsModelItem
import com.voicebox.tts.ui.components.CompatibilityBadge
import com.voicebox.tts.ui.components.StatusPill
import com.voicebox.tts.ui.components.VoiceBoxCard
import com.voicebox.tts.ui.theme.CobaltOnSecondaryContainer
import com.voicebox.tts.ui.theme.CobaltSecondary
import com.voicebox.tts.ui.theme.CobaltSecondaryContainer
import com.voicebox.tts.ui.theme.EmeraldPrimary
import com.voicebox.tts.ui.theme.ErrorColor
import com.voicebox.tts.ui.theme.ErrorContainer
import com.voicebox.tts.ui.theme.InfoContainer
import com.voicebox.tts.ui.theme.MonoFontFamily
import com.voicebox.tts.ui.theme.OnInfoContainer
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
fun ModelsHubScreen(
    viewModel: MainViewModel,
    onOpenModelDetail: (String) -> Unit
) {
    val settings by viewModel.settings.collectAsState()
    val installedModels by viewModel.installedModels.collectAsState()
    val downloadTasks by viewModel.downloadTasks.collectAsState()
    val searchQuery by viewModel.searchQuery.collectAsState()
    val selectedSource by viewModel.selectedSource.collectAsState()
    val selectedCategory by viewModel.selectedCategory.collectAsState()
    val isSearching by viewModel.isSearching.collectAsState()
    val remoteResults by viewModel.remoteSearchResults.collectAsState()
    val searchError by viewModel.searchError.collectAsState()
    val deviceSpecs by viewModel.deviceSpecs.collectAsState()

    val baseList = if (searchQuery.isBlank()) viewModel.recommendedModels() else remoteResults
    val displayedModels = baseList.filter { model ->
        val matchesCategory = selectedCategory == ModelCategory.ALL || model.category == selectedCategory
        val matchesSource = when {
            searchQuery.isNotBlank() -> true
            selectedSource == HubSource.ALL -> true
            selectedSource == HubSource.MODELSCOPE -> !model.modelScopeRepo.isNullOrBlank()
            selectedSource == HubSource.HUGGINGFACE -> !model.huggingFaceRepo.isNullOrBlank()
            else -> true
        }
        matchesCategory && matchesSource
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        // Header + Search + Source filter pills
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("模型库", style = MaterialTheme.typography.titleLarge, color = OnSurfaceDark)
                StatusPill(
                    text = if (searchQuery.isBlank()) "${viewModel.recommendedModels().size} 款 NPU 极速模型" else "共 ${displayedModels.size} 个可运行结果",
                    containerColor = SurfaceLow,
                    contentColor = OnSurfaceVariantMuted
                )
            }

            OutlinedTextField(
                value = searchQuery,
                onValueChange = viewModel::updateSearchQuery,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                placeholder = { Text("搜索魔搭 / Hugging Face 语音模型...") },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                trailingIcon = {
                    if (isSearching) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    } else if (searchQuery.isNotBlank()) {
                        IconButton(onClick = viewModel::performSearch) {
                            Icon(Icons.Filled.Search, contentDescription = "执行搜索", tint = EmeraldPrimary)
                        }
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { viewModel.performSearch() }),
                shape = RoundedCornerShape(8.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = SurfaceLowest,
                    unfocusedContainerColor = SurfaceLowest,
                    focusedBorderColor = EmeraldPrimary,
                    unfocusedBorderColor = OutlineHairline
                )
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                HubSource.entries.forEach { source ->
                    val selected = selectedSource == source
                    Surface(
                        modifier = Modifier
                            .clip(RoundedCornerShape(9999.dp))
                            .clickable { viewModel.selectSource(source) },
                        shape = RoundedCornerShape(9999.dp),
                        color = if (selected) EmeraldPrimary else SurfaceLow,
                        border = if (selected) null else BorderStroke(1.dp, OutlineHairline)
                    ) {
                        Text(
                            text = source.label,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (selected) MaterialTheme.colorScheme.onPrimary else OnSurfaceDark,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
            }
        }
        HorizontalDivider(color = OutlineHairline, thickness = 1.dp)

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Reassuring Mobile-Runnable Auto-Filter Banner (F3.2)
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = InfoContainer
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Icon(
                            imageVector = Icons.Filled.VerifiedUser,
                            contentDescription = null,
                            tint = OnInfoContainer,
                            modifier = Modifier.size(20.dp)
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "已自动筛选 · 仅展示手机可运行模型",
                                style = MaterialTheme.typography.titleSmall,
                                color = OnInfoContainer
                            )
                            Text(
                                text = "已根据本机 ${deviceSpecs.totalRamDisplay} 内存与 ${deviceSpecs.primaryAbi} 架构，自动隐藏需云端显卡的大型服务端权重。",
                                style = MaterialTheme.typography.bodySmall,
                                color = OnInfoContainer
                            )
                        }
                    }
                }
            }

            // Category Filter Chips (F2.2)
            item {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ModelCategory.entries.forEach { category ->
                        val selected = selectedCategory == category
                        Surface(
                            modifier = Modifier
                                .clip(RoundedCornerShape(9999.dp))
                                .clickable { viewModel.selectCategory(category) },
                            shape = RoundedCornerShape(9999.dp),
                            color = if (selected) CobaltSecondaryContainer else SurfaceLowest,
                            border = if (selected) null else BorderStroke(1.dp, OutlineHairline)
                        ) {
                            Text(
                                text = category.label,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (selected) CobaltOnSecondaryContainer else OnSurfaceDark,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
            }

            if (searchError != null) {
                item {
                    VoiceBoxCard {
                        Text(
                            text = "搜索提示：$searchError",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }

            if (displayedModels.isEmpty() && !isSearching) {
                item {
                    VoiceBoxCard {
                        Text(
                            text = if (searchQuery.isBlank()) "当前筛选条件下暂无模型" else "未找到符合条件的移动端可运行模型，可尝试切换来源或搜索关键字（如 onnx、kokoro、supertonic、tiny-voca）。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = OnSurfaceVariantMuted
                        )
                    }
                }
            }

            items(displayedModels, key = { it.id }) { model ->
                val variantsInstalled = installedModels.values
                    .filter { it.modelId.equals(model.id, ignoreCase = true) }
                    .sortedBy { it.tier }
                val activeTask = downloadTasks.values.firstOrNull {
                    it.modelId.equals(model.id, ignoreCase = true) &&
                        (it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.EXTRACTING)
                }
                val isModelActive = settings.activeModelId.equals(model.id, ignoreCase = true) && variantsInstalled.isNotEmpty()
                ModelHubCard(
                    model = model,
                    isActive = isModelActive,
                    activeTier = settings.activeModelTier,
                    installedVariants = variantsInstalled,
                    task = activeTask,
                    viewModel = viewModel,
                    onClickCard = { onOpenModelDetail(model.id) },
                    onQuickAction = {
                        when {
                            variantsInstalled.isNotEmpty() && !isModelActive -> viewModel.selectActiveModel(model.id, variantsInstalled.first().tier)
                            else -> onOpenModelDetail(model.id)
                        }
                    }
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ModelHubCard(
    model: TtsModelItem,
    isActive: Boolean,
    activeTier: String,
    installedVariants: List<InstalledModelRecord>,
    task: DownloadTaskState?,
    viewModel: MainViewModel,
    onClickCard: () -> Unit,
    onQuickAction: () -> Unit
) {
    val compat = viewModel.compatibilityFor(model)
    val primary = model.primaryVariant
    val isInstalled = installedVariants.isNotEmpty()
    val isDownloading = task?.status == DownloadStatus.DOWNLOADING || task?.status == DownloadStatus.EXTRACTING
    val hasIncompleteVariant = remember(installedVariants, model.variants) {
        installedVariants.any { rec ->
            val variant = model.variants.firstOrNull { it.tier.equals(rec.tier, ignoreCase = true) }
            !ModelIntegrityChecker.checkInstalledVariant(rec, variant).isHealthy
        }
    }

    VoiceBoxCard(
        highlighted = isActive,
        onClick = onClickCard
    ) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = model.name,
                style = MaterialTheme.typography.titleSmall.copy(
                    fontFamily = MonoFontFamily,
                    fontWeight = FontWeight.Bold
                ),
                color = OnSurfaceDark
            )
            if (model.defaultRecommended) {
                StatusPill(
                    text = "默认推荐",
                    containerColor = SuccessContainer,
                    contentColor = OnSuccessContainer
                )
            }
            if (!model.secondaryTag.isNullOrBlank()) {
                StatusPill(
                    text = model.secondaryTag,
                    containerColor = SurfaceLow,
                    contentColor = OnSurfaceVariantMuted
                )
            }
            StatusPill(
                text = model.category.label,
                containerColor = if (model.category == ModelCategory.FLAGSHIP_CLONE) CobaltSecondaryContainer else SurfaceLow,
                contentColor = if (model.category == ModelCategory.FLAGSHIP_CLONE) CobaltOnSecondaryContainer else OnSurfaceVariantMuted
            )
            if (hasIncompleteVariant) {
                StatusPill(
                    text = "需补全",
                    containerColor = ErrorContainer,
                    contentColor = ErrorColor
                )
            }
        }

        Text(
            text = model.subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = OnSurfaceVariantMuted
        )

        if (isDownloading) {
            LinearProgressIndicator(
                progress = { task.progress.coerceIn(0f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(9999.dp)),
                color = CobaltSecondary,
                trackColor = SurfaceContainer
            )
        }

        HorizontalDivider(color = SurfaceContainer, thickness = 1.dp)

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (installedVariants.isNotEmpty()) {
                    Text(
                        text = "已装 ${installedVariants.joinToString(" · ") { it.tier }}",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                        color = EmeraldPrimary
                    )
                } else if (primary != null) {
                    Text(
                        text = "${primary.tier} · ${primary.sizeDisplay}",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                        color = OnSurfaceVariantMuted
                    )
                }
                CompatibilityBadge(compat)
            }

            when {
                isDownloading -> {
                    Text(
                        text = if (task.status == DownloadStatus.EXTRACTING) "解压中 ${task.tier}..." else "下载 ${task.tier} ${(task.progress * 100).toInt()}%",
                        style = MaterialTheme.typography.labelMedium,
                        color = CobaltSecondary
                    )
                }
                isActive -> {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = SuccessContainer
                    ) {
                        Text(
                            text = "使用中 · $activeTier",
                            style = MaterialTheme.typography.labelMedium,
                            color = OnSuccessContainer,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
                isInstalled && hasIncompleteVariant -> {
                    Surface(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onClickCard),
                        shape = RoundedCornerShape(8.dp),
                        color = ErrorContainer,
                        border = BorderStroke(1.dp, ErrorColor)
                    ) {
                        Text(
                            text = "需补全",
                            style = MaterialTheme.typography.labelMedium,
                            color = ErrorColor,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
                isInstalled -> {
                    Surface(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onQuickAction),
                        shape = RoundedCornerShape(8.dp),
                        color = SurfaceLow,
                        border = BorderStroke(1.dp, OutlineHairline)
                    ) {
                        Text(
                            text = "已就绪",
                            style = MaterialTheme.typography.labelMedium,
                            color = OnSurfaceDark,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
                else -> {
                    Surface(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onQuickAction),
                        shape = RoundedCornerShape(8.dp),
                        color = EmeraldPrimary
                    ) {
                        Text(
                            text = "下载",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                        )
                    }
                }
            }
        }
    }
}
