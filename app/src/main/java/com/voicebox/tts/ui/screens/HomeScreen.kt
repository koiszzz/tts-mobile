package com.voicebox.tts.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RadioButtonChecked
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.WifiTethering
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.voicebox.tts.data.model.modelVariantKey
import com.voicebox.tts.ui.components.InsetContainer
import com.voicebox.tts.ui.components.StatusPill
import com.voicebox.tts.ui.components.VoiceBoxCard
import com.voicebox.tts.ui.components.WaveformPlayerBar
import com.voicebox.tts.ui.theme.CobaltOnSecondaryContainer
import com.voicebox.tts.ui.theme.CobaltSecondary
import com.voicebox.tts.ui.theme.CobaltSecondaryContainer
import com.voicebox.tts.ui.theme.EmeraldPrimary
import com.voicebox.tts.ui.theme.MonoFontFamily
import com.voicebox.tts.ui.theme.OnSuccessContainer
import com.voicebox.tts.ui.theme.OnSurfaceDark
import com.voicebox.tts.ui.theme.OnSurfaceVariantMuted
import com.voicebox.tts.ui.theme.OnWarningContainer
import com.voicebox.tts.ui.theme.OutlineHairline
import com.voicebox.tts.ui.theme.SuccessContainer
import com.voicebox.tts.ui.theme.SurfaceLow
import com.voicebox.tts.ui.theme.SurfaceLowest
import com.voicebox.tts.ui.theme.WarningContainer
import com.voicebox.tts.ui.viewmodel.MainViewModel
import java.io.File
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(
    viewModel: MainViewModel,
    onOpenModels: () -> Unit,
    onOpenShare: () -> Unit,
    onOpenSystemSetup: () -> Unit
) {
    val context = LocalContext.current
    val settings by viewModel.settings.collectAsState()
    val installedModels by viewModel.installedModels.collectAsState()
    val isSystemDefault by viewModel.isSystemDefaultTts.collectAsState()
    val lanState by viewModel.lanServerState.collectAsState()
    val synthesisText by viewModel.synthesisText.collectAsState()
    val isSynthesizing by viewModel.isSynthesizing.collectAsState()
    val playback by viewModel.playbackState.collectAsState()
    val isRecording by viewModel.isRecordingClone.collectAsState()

    val activeModel = viewModel.findModel(settings.activeModelId)
    val activeCompat = viewModel.compatibilityFor(activeModel)
    val voices = activeModel.voices
    val activeVoice = voices.firstOrNull { it.id == settings.activeVoiceId } ?: voices.firstOrNull()
    val installedVariants = installedModels.values
        .filter { it.modelId.equals(activeModel.id, ignoreCase = true) }
        .sortedBy { it.tier }
    val activeVariantKey = modelVariantKey(activeModel.id, settings.activeModelTier)
    val isInstalled = installedModels.containsKey(activeVariantKey) || installedVariants.isNotEmpty()

    var voiceMenuExpanded by remember { mutableStateOf(false) }

    val audioPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importCloneReference(uri)
    }
    val micPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) viewModel.startCloneRecording() else viewModel.emitToast("需要麦克风权限才能录制 3 秒参考音")
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        // Top Header (matches Stitch 390px single-row layout)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(EmeraldPrimary),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Filled.GraphicEq,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Text(
                    text = "声匣 TTS",
                    style = MaterialTheme.typography.titleLarge,
                    color = OnSurfaceDark,
                    maxLines = 1
                )
            }

            if (lanState.running) {
                StatusPill(
                    text = "共享中 · ${lanState.hostIp}:${lanState.port}",
                    containerColor = SuccessContainer,
                    contentColor = OnSuccessContainer,
                    icon = Icons.Filled.WifiTethering,
                    onClick = onOpenShare
                )
            } else {
                StatusPill(
                    text = "局域网共享未开",
                    containerColor = SurfaceLow,
                    contentColor = OnSurfaceVariantMuted,
                    icon = Icons.Filled.WifiTethering,
                    onClick = onOpenShare
                )
            }
        }
        HorizontalDivider(color = OutlineHairline, thickness = 1.dp)

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // System TTS Status Banner (F1.2)
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = if (isSystemDefault) SurfaceLow else WarningContainer,
                border = androidx.compose.foundation.BorderStroke(1.dp, if (isSystemDefault) OutlineHairline else WarningContainer)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = if (isSystemDefault) Icons.Filled.CheckCircle else Icons.Filled.Warning,
                            contentDescription = null,
                            tint = if (isSystemDefault) EmeraldPrimary else OnWarningContainer,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = if (isSystemDefault) "系统 TTS 已启用 · 默认引擎" else "系统 TTS 未设为默认引擎",
                            style = MaterialTheme.typography.labelLarge,
                            color = if (isSystemDefault) OnSurfaceDark else OnWarningContainer,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Surface(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onOpenSystemSetup),
                        color = SurfaceLowest,
                        border = androidx.compose.foundation.BorderStroke(1.dp, OutlineHairline),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            text = "设置引导",
                            style = MaterialTheme.typography.labelMedium,
                            color = OnSurfaceDark,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }
            }

            // Active Model & Voice Switcher Card (F4.1 + F2.3)
            VoiceBoxCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = activeModel.name,
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontFamily = MonoFontFamily,
                                    fontWeight = FontWeight.Bold
                                ),
                                color = OnSurfaceDark
                            )
                            StatusPill(
                                text = settings.activeModelTier,
                                containerColor = CobaltSecondaryContainer,
                                contentColor = CobaltOnSecondaryContainer
                            )
                            StatusPill(
                                text = "${activeModel.category.label} · ${activeCompat.label}",
                                containerColor = if (isInstalled) SuccessContainer else SurfaceLow,
                                contentColor = if (isInstalled) OnSuccessContainer else OnSurfaceVariantMuted
                            )
                        }

                        if (installedVariants.size > 1) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                installedVariants.forEach { rec ->
                                    val selectedTier = rec.tier.equals(settings.activeModelTier, ignoreCase = true)
                                    Surface(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(9999.dp))
                                            .clickable { viewModel.selectActiveModel(activeModel.id, rec.tier, settings.activeVoiceId) },
                                        shape = RoundedCornerShape(9999.dp),
                                        color = if (selectedTier) EmeraldPrimary else SurfaceLow,
                                        border = if (selectedTier) null else androidx.compose.foundation.BorderStroke(1.dp, OutlineHairline)
                                    ) {
                                        Text(
                                            text = rec.tier,
                                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                                            color = if (selectedTier) MaterialTheme.colorScheme.onPrimary else OnSurfaceDark,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                        )
                                    }
                                }
                            }
                        }

                        // Explicit voice selector dropdown
                        Box {
                            Surface(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { voiceMenuExpanded = true },
                                color = SurfaceLow,
                                border = androidx.compose.foundation.BorderStroke(1.dp, OutlineHairline),
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.RecordVoiceOver,
                                        contentDescription = null,
                                        tint = EmeraldPrimary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = activeVoice?.name ?: "默认音色",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = OnSurfaceDark
                                    )
                                    Text(
                                        text = "切换音色",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = EmeraldPrimary
                                    )
                                    Icon(
                                        imageVector = Icons.Filled.ExpandMore,
                                        contentDescription = null,
                                        tint = OnSurfaceVariantMuted,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                            DropdownMenu(
                                expanded = voiceMenuExpanded,
                                onDismissRequest = { voiceMenuExpanded = false }
                            ) {
                                voices.forEach { preset ->
                                    DropdownMenuItem(
                                        text = { Text("${preset.name} (${preset.language})") },
                                        onClick = {
                                            voiceMenuExpanded = false
                                            viewModel.selectActiveVoice(preset.id, preset.name)
                                        }
                                    )
                                }
                            }
                        }
                    }

                    Spacer(Modifier.width(8.dp))

                    Surface(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onOpenModels),
                        color = CobaltSecondaryContainer,
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            text = "切换模型",
                            style = MaterialTheme.typography.labelMedium,
                            color = CobaltOnSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                        )
                    }
                }

                // 3-Second Voice Cloning Strip
                InsetContainer {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(Icons.Filled.Mic, contentDescription = null, tint = CobaltSecondary, modifier = Modifier.size(16.dp))
                            Text("3 秒声音克隆", style = MaterialTheme.typography.titleSmall, color = OnSurfaceDark)
                        }
                        if (activeModel.supportsCloning) {
                            val hasRef = settings.referenceAudioPath.isNotBlank() && File(settings.referenceAudioPath).exists()
                            StatusPill(
                                text = if (hasRef) "已加载参考音" else "克隆已就绪",
                                containerColor = SuccessContainer,
                                contentColor = OnSuccessContainer
                            )
                        } else {
                            StatusPill(
                                text = "切换至克隆模型后激活",
                                containerColor = WarningContainer,
                                contentColor = OnWarningContainer
                            )
                        }
                    }
                    Text(
                        text = "支持 Qwen3-TTS-0.6B、CosyVoice2-0.5B、MOSS-TTS-Nano",
                        style = MaterialTheme.typography.bodySmall,
                        color = OnSurfaceVariantMuted
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                if (isRecording) {
                                    viewModel.stopCloneRecording()
                                } else {
                                    val granted = ContextCompat.checkSelfPermission(
                                        context, Manifest.permission.RECORD_AUDIO
                                    ) == PackageManager.PERMISSION_GRANTED
                                    if (granted) viewModel.startCloneRecording()
                                    else micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                }
                            },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Icon(
                                imageVector = if (isRecording) Icons.Filled.Stop else Icons.Filled.RadioButtonChecked,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(if (isRecording) "停止录音" else "录音", style = MaterialTheme.typography.labelMedium)
                        }
                        OutlinedButton(
                            onClick = { audioPicker.launch(arrayOf("audio/*")) },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Icon(Icons.Filled.UploadFile, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("上传参考音", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }

            // Speech Synthesis Studio Card (F4.2)
            VoiceBoxCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("输入朗读文本", style = MaterialTheme.typography.titleSmall, color = OnSurfaceDark)
                    Text(
                        text = if (isInstalled) "离线本地合成" else "请先下载模型",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isInstalled) EmeraldPrimary else OnWarningContainer
                    )
                }

                OutlinedTextField(
                    value = synthesisText,
                    onValueChange = viewModel::updateSynthesisText,
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 4,
                    maxLines = 6,
                    placeholder = { Text("在这里输入任何想让手机朗读的文字，支持中文、英文及中英混排...") },
                    shape = RoundedCornerShape(8.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = SurfaceLow,
                        unfocusedContainerColor = SurfaceLow,
                        focusedBorderColor = EmeraldPrimary,
                        unfocusedBorderColor = OutlineHairline
                    )
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    SamplePhraseChip("新闻播报") {
                        viewModel.updateSynthesisText("早间快讯：端侧人工智能语音合成技术持续突破，百兆级轻量模型现已可在普通智能手机上离线实时运行。")
                    }
                    SamplePhraseChip("有声书片段") {
                        viewModel.updateSynthesisText("推开木门，清晨的微风带着松针与泥土的清香扑面而来，远处的山谷还笼罩在一层薄薄的晨雾之中。")
                    }
                    SamplePhraseChip("英语对话") {
                        viewModel.updateSynthesisText("Hello! Today we are testing on-device text-to-speech synthesis running completely locally on your Android phone.")
                    }
                }

                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("语速调节", style = MaterialTheme.typography.labelMedium, color = OnSurfaceDark)
                        Text(
                            text = String.format(Locale.US, "语速 %.1fx", settings.speechRate),
                            style = MaterialTheme.typography.labelMedium.copy(fontFamily = MonoFontFamily),
                            color = EmeraldPrimary
                        )
                    }
                    Slider(
                        value = settings.speechRate,
                        onValueChange = viewModel::updateSpeechRate,
                        valueRange = 0.5f..2.0f,
                        steps = 14,
                        colors = SliderDefaults.colors(thumbColor = EmeraldPrimary, activeTrackColor = EmeraldPrimary)
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("0.5x", style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily), color = OnSurfaceVariantMuted)
                        Text("2.0x", style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily), color = OnSurfaceVariantMuted)
                    }
                }

                Button(
                    onClick = viewModel::synthesizeAndPlay,
                    enabled = !isSynthesizing,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                    shape = RoundedCornerShape(8.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = EmeraldPrimary)
                ) {
                    if (isSynthesizing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            color = MaterialTheme.colorScheme.onPrimary,
                            strokeWidth = 2.dp
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("正在合成...", style = MaterialTheme.typography.labelLarge)
                    } else {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("立即朗读", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }

            // Playback Result Bar
            WaveformPlayerBar(
                playback = playback,
                onTogglePlayPause = viewModel::togglePlayPause,
                onSaveAudio = viewModel::saveLastAudioToDevice,
                onShareAudio = {
                    val intent = viewModel.buildShareAudioIntent()
                    if (intent == null) {
                        viewModel.emitToast("暂无可分享的音频，请先点击「立即朗读」")
                    } else {
                        runCatching { context.startActivity(Intent.createChooser(intent, "分享合成音频")) }
                    }
                }
            )
        }
    }
}

@Composable
private fun SamplePhraseChip(label: String, onClick: () -> Unit) {
    Surface(
        modifier = Modifier
            .clip(RoundedCornerShape(9999.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(9999.dp),
        color = SurfaceLow,
        border = androidx.compose.foundation.BorderStroke(1.dp, OutlineHairline)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = OnSurfaceDark,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
        )
    }
}
