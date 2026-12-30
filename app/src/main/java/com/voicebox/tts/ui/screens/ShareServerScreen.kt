package com.voicebox.tts.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.WifiTethering
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.voicebox.tts.ui.components.InsetContainer
import com.voicebox.tts.ui.components.QrCodeImage
import com.voicebox.tts.ui.components.StatusPill
import com.voicebox.tts.ui.components.VoiceBoxCard
import com.voicebox.tts.ui.theme.CobaltOnSecondaryContainer
import com.voicebox.tts.ui.theme.CobaltSecondaryContainer
import com.voicebox.tts.ui.theme.EmeraldPrimary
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
fun ShareServerScreen(
    viewModel: MainViewModel
) {
    val context = LocalContext.current
    val settings by viewModel.settings.collectAsState()
    val lanState by viewModel.lanServerState.collectAsState()
    val logs by viewModel.serverLogs.collectAsState()
    var showModelPicker by remember { mutableStateOf(false) }

    val baseUrl = lanState.baseUrl
    val defaultModel = viewModel.findModel(settings.serverDefaultModelId)

    fun copyText(label: String, text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        viewModel.emitToast("已复制：$label")
    }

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
            Text("共享服务", style = MaterialTheme.typography.titleLarge, color = OnSurfaceDark)
            StatusPill(
                text = "同 Wi-Fi 局域网可用",
                containerColor = SuccessContainer,
                contentColor = OnSuccessContainer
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
            // Hotspot-style Master Toggle Card (F5.1)
            VoiceBoxCard(highlighted = lanState.running) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .clip(CircleShape)
                                .background(if (lanState.running) SuccessContainer else SurfaceLow),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Filled.WifiTethering,
                                contentDescription = null,
                                tint = if (lanState.running) OnSuccessContainer else OnSurfaceVariantMuted
                            )
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = if (lanState.running) "服务运行中" else "服务已停止",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = OnSurfaceDark
                                )
                                if (lanState.running) {
                                    StatusPill(
                                        text = "后台保活",
                                        containerColor = InfoContainer,
                                        contentColor = OnInfoContainer
                                    )
                                }
                            }
                            Text(
                                text = baseUrl,
                                style = MaterialTheme.typography.labelLarge.copy(fontFamily = MonoFontFamily),
                                color = EmeraldPrimary
                            )
                        }
                    }

                    Switch(
                        checked = lanState.running,
                        onCheckedChange = viewModel::toggleLanServer,
                        colors = SwitchDefaults.colors(checkedTrackColor = EmeraldPrimary)
                    )
                }

                if (lanState.errorMessage != null) {
                    Text(
                        text = lanState.errorMessage.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }

                // QR Code Panel
                InsetContainer {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        QrCodeImage(content = baseUrl, size = 104.dp)
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "同 Wi-Fi 设备扫码即可打开网页试听或导入听书配置。",
                                style = MaterialTheme.typography.bodySmall,
                                color = OnSurfaceVariantMuted
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Button(
                                    onClick = { copyText("服务地址", baseUrl) },
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                    shape = RoundedCornerShape(8.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = EmeraldPrimary)
                                ) {
                                    Text("复制地址", style = MaterialTheme.typography.labelMedium)
                                }
                                OutlinedButton(
                                    onClick = { viewModel.refreshSystemStatus() },
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Text("刷新二维码", style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        }
                    }
                }
            }

            // Section: 别人怎么用？ (3 stacked cards per Stitch revision) (F5.2)
            Text("别人怎么用？", style = MaterialTheme.typography.titleMedium, color = OnSurfaceDark)

            // Card 1: Browser
            VoiceBoxCard {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text("浏览器扫码直接用", style = MaterialTheme.typography.titleSmall, color = OnSurfaceDark)
                    StatusPill("GET /", SurfaceLow, EmeraldPrimary)
                }
                Text("同 Wi-Fi 下无需装 App，打开即试听", style = MaterialTheme.typography.bodySmall, color = OnSurfaceVariantMuted)
                HorizontalDivider(color = SurfaceContainer, thickness = 1.dp)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { copyText("网页试听链接", baseUrl) },
                        shape = RoundedCornerShape(8.dp),
                        color = CobaltSecondaryContainer
                    ) {
                        Text(
                            text = "复制链接",
                            style = MaterialTheme.typography.labelMedium,
                            color = CobaltOnSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                        )
                    }
                    Surface(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                if (!lanState.running) {
                                    viewModel.emitToast("请先开启顶部共享服务开关")
                                } else {
                                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(baseUrl))) }
                                }
                            },
                        shape = RoundedCornerShape(8.dp),
                        color = SurfaceLow,
                        border = BorderStroke(1.dp, OutlineHairline)
                    ) {
                        Text(
                            text = "打开试用页",
                            style = MaterialTheme.typography.labelMedium,
                            color = OnSurfaceDark,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                        )
                    }
                }
            }

            // Card 2: Legado
            VoiceBoxCard {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text("阅读 / 听书 App 一键导入 (Legado)", style = MaterialTheme.typography.titleSmall, color = OnSurfaceDark)
                    StatusPill("GET/POST /tts", SurfaceLow, EmeraldPrimary)
                }
                Text("支持阅读、听书软件直接调用", style = MaterialTheme.typography.bodySmall, color = OnSurfaceVariantMuted)
                HorizontalDivider(color = SurfaceContainer, thickness = 1.dp)
                Surface(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { copyText("Legado HTTP TTS 配置", viewModel.buildLegadoConfig()) },
                    shape = RoundedCornerShape(8.dp),
                    color = CobaltSecondaryContainer
                ) {
                    Text(
                        text = "复制 Legado 配置",
                        style = MaterialTheme.typography.labelMedium,
                        color = CobaltOnSecondaryContainer,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                    )
                }
            }

            // Card 3: OpenAI Compatible
            VoiceBoxCard {
                Text("AI 工具 / OpenAI 兼容接口", style = MaterialTheme.typography.titleSmall, color = OnSurfaceDark)
                Text(
                    text = "POST /v1/audio/speech · GET /v1/models",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                    color = EmeraldPrimary
                )
                Text("适配 ChatBox / Home Assistant", style = MaterialTheme.typography.bodySmall, color = OnSurfaceVariantMuted)
                Text(
                    text = "示例：Authorization: Bearer <API Key>",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                    color = OnSurfaceVariantMuted
                )
                HorizontalDivider(color = SurfaceContainer, thickness = 1.dp)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { copyText("OpenAI Base URL", "$baseUrl/v1") },
                        shape = RoundedCornerShape(8.dp),
                        color = CobaltSecondaryContainer
                    ) {
                        Text(
                            text = "复制 Base URL",
                            style = MaterialTheme.typography.labelMedium,
                            color = CobaltOnSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                        )
                    }
                    Surface(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { copyText("OpenAI curl 调用示例", viewModel.buildOpenAiExample()) },
                        shape = RoundedCornerShape(8.dp),
                        color = SurfaceLow,
                        border = BorderStroke(1.dp, OutlineHairline)
                    ) {
                        Text(
                            text = "复制示例",
                            style = MaterialTheme.typography.labelMedium,
                            color = OnSurfaceDark,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                        )
                    }
                }
            }

            // Security & Protection Card (F5.3)
            VoiceBoxCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("开启访问密码 / API Key", style = MaterialTheme.typography.titleSmall, color = OnSurfaceDark)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "配对码：${settings.serverPairingCode}",
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily, fontWeight = FontWeight.Bold),
                                color = EmeraldPrimary
                            )
                            IconButton(
                                onClick = viewModel::regeneratePairingCode,
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(Icons.Filled.Refresh, contentDescription = "刷新配对码", modifier = Modifier.size(16.dp), tint = OnSurfaceVariantMuted)
                            }
                        }
                    }
                    Switch(
                        checked = settings.serverAuthEnabled,
                        onCheckedChange = viewModel::updateServerAuth,
                        colors = SwitchDefaults.colors(checkedTrackColor = EmeraldPrimary)
                    )
                }

                HorizontalDivider(color = SurfaceContainer, thickness = 1.dp)

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showModelPicker = true }
                        .padding(vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("对外默认模型", style = MaterialTheme.typography.bodyMedium, color = OnSurfaceVariantMuted)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "${defaultModel.name} (防内存溢出)",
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
                    Text("并发队列保护", style = MaterialTheme.typography.bodyMedium, color = OnSurfaceVariantMuted)
                    Text(
                        text = "单机串行 · 单次上限 ${settings.serverMaxChars} 字",
                        style = MaterialTheme.typography.bodySmall,
                        color = OnSurfaceDark
                    )
                }
            }

            // Live Request Log Card
            VoiceBoxCard {
                Text("实时调用日志", style = MaterialTheme.typography.titleSmall, color = OnSurfaceDark)
                if (logs.isEmpty()) {
                    Text(
                        text = if (lanState.running) "服务已就绪，等待外部设备或浏览器发起请求..." else "开启服务后，外部调用记录将实时显示在这里。",
                        style = MaterialTheme.typography.bodySmall,
                        color = OnSurfaceVariantMuted
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        logs.take(8).forEach { entry ->
                            InsetContainer {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "${entry.timestamp} · ${entry.method} ${entry.path}",
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                                        color = OnSurfaceDark
                                    )
                                    Text(
                                        text = "${entry.statusCode} · ${entry.durationMs}ms",
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                                        color = if (entry.statusCode < 400) EmeraldPrimary else MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showModelPicker) {
        AlertDialog(
            onDismissRequest = { showModelPicker = false },
            title = { Text("选择对外默认模型") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    viewModel.recommendedModels().forEach { model ->
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    viewModel.updateServerDefaultModel(model.id)
                                    showModelPicker = false
                                },
                            color = if (model.id == settings.serverDefaultModelId) SuccessContainer else SurfaceLowest
                        ) {
                            Text(
                                text = "${model.name}（${model.category.label}）",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showModelPicker = false }) { Text("关闭") }
            }
        )
    }
}
