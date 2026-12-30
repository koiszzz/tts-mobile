# 声匣 TTS — 功能规划 ↔ Stitch 页面设计一致性验证报告

> **项目名称**：`声匣 TTS - Mobile TTS App`
> **Stitch Project ID**：`9274090329933106613`
> **Stitch 画布链接**：[Open in Stitch Canvas](https://stitch.google.com/projects/9274090329933106613)
> **设计系统**：`DESIGN.md`（Broadcast Emerald & Mist 浅色薄荷纸感风格 · 节点 `node_2462777936584603043`）
> **验证日期**：2026-12-30
> **验证方式**：拉取全部 6 个页面的 Stitch 源码（HTML + `tailwind.config.js` + `DESIGN.md`）逐项对照 [functional-design.md](file:///e:/project/tts-mobile/docs/functional-design.md) 中的 `F1.1`–`F6.3` 进行结构、文案与交互可发现性双轮审核（初审 → 批量修订 → 终审）。

---

## 一、 已交付页面清单（6 张移动端画板）

| 序号 | 页面名称 | 节点 ID | 源码路径 | 画板尺寸 | 导航形态 |
| :--- | :--- | :--- | :--- | :--- | :--- |
| 1 | 首页 · 朗读 | `node_5324108272463573528` | `screens/home/Home.html` | `390×948` | 一级页面 · 底部 4 Tab |
| 2 | 模型库 · 推荐与双源搜索 | `node_2987608473622829814` | `screens/models-hub/ModelsHub.html` | `390×1340` | 一级页面 · 底部 4 Tab |
| 3 | 模型详情 · `Qwen3-TTS-0.6B` | `node_6452145336054077703` | `screens/model-detail/ModelDetail.html` | `390×884` | 二级页面 · 顶部返回 |
| 4 | 共享服务 · 局域网开放调用 | `node_9899282745641758548` | `screens/share-server/ShareServer.html` | `390×1235` | 一级页面 · 底部 4 Tab |
| 5 | 系统 TTS 接入引导 | `node_12786722174806998800` | `screens/system-tts-setup/SystemTtsSetup.html` | `390×884` | 二级页面 · 顶部返回 |
| 6 | 我的 · 存储与设备设置 | `node_13443729444198424298` | `screens/settings/Settings.html` | `390×986` | 一级页面 · 底部 4 Tab |

---

## 二、 功能规划 ↔ 页面设计双向核验矩阵（`F1.1` – `F6.3`）

| 编号 | 功能需求 | 对应页面与核心元素 | 初审结果 | 修订记录（Round 1 批量修订） | 终审状态 |
| :--- | :--- | :--- | :--- | :--- | :--- |
| `F1.1` | Android 原生 `TextToSpeechService` 注册与流式合成 | 引导页说明支持微信读书/开源阅读/高德导航/无障碍读屏 + `分句流式合成（降低首字延迟）` 开关；设置页标注 `Android 原生 TextToSpeechService` | ✅ 通过 | 无需改动 | ✅ 通过 |
| `F1.2` | 首页系统 TTS 状态检测卡 | `Home.html` 顶部状态条：`系统 TTS 已启用 · 默认引擎` + `设置引导` 跳转按钮 | ✅ 通过 | 无需改动 | ✅ 通过 |
| `F1.3` | 系统 TTS 接入引导与语种自动路由 | `SystemTtsSetup.html`：状态横幅 + 3 步向导（选模型 → 勾选系统引擎 → `测试系统发声`）+ `前往系统 TTS 设置` 主按钮 + 语种路由（中文/英文/其他）+ 默认语速/音调/流式开关 | ⚠️ 细节待优化 | 为 3 条语种路由行及 `默认系统语速` / `默认音调` 补充 `chevron_right` 可编辑引导箭头 | ✅ 通过 |
| `F2.1` | 首批 7 大推荐模型精确接入 | `ModelsHub.html` 完整渲染全部 7 个精确名称：`Kokoro-82M`、`Supertonic`、`MOSS-TTS-Nano`、`Qwen3-TTS-0.6B`、`CosyVoice2-0.5B`、`Kitten TTS`、`uezo/maid-k2-3481-tiny-voca` | ✅ 通过 | 全部 7 张卡片均统一支持点击跳转 `ModelDetail.html` | ✅ 通过 |
| `F2.2` | 白话定位分类筛选 | `ModelsHub.html` 分类胶囊：`全部` / `极速超轻` / `均衡主力` / `旗舰克隆` | ⚠️ 细节待优化 | 在 `MOSS-TTS-Nano` 卡片同时保留 `轻量克隆` 并补充 `均衡主力` 标签，与 4 个筛选胶囊严格对齐 | ✅ 通过 |
| `F2.3` | 零样本声音克隆按需显露 | `Home.html`：`3 秒声音克隆`（`录音` / `上传参考音`）；`ModelDetail.html`：`3 秒参考音频克隆` + `试听示例音色` | ⚠️ 细节待优化 | 在首页 `Kokoro-82M` 当前态下补充 `切换至克隆模型后激活` 提示徽章，避免误解 | ✅ 通过 |
| `F3.1` | 魔搭 + Hugging Face 双源检索与来源切换 | `ModelsHub.html`：搜索框 `搜索魔搭 / Hugging Face 语音模型...` + `全部` / `魔搭 ModelScope` / `Hugging Face` 胶囊 | ✅ 通过 | 无需改动 | ✅ 通过 |
| `F3.2` | 移动端可运行自动过滤层 | `ModelsHub.html`：信息提示条 `已自动筛选 · 仅展示手机可运行模型` + 本机内存/架构过滤说明 | ✅ 通过 | 无需改动 | ✅ 通过 |
| `F3.3` | 本机兼容性徽章与下载状态 | `ModelsHub.html`：`流畅运行` / `推荐 INT4` / `内存偏紧` 徽章；`使用中` / `已就绪` / `下载中 62%` 进度条 / `下载` | ✅ 通过 | 无需改动 | ✅ 通过 |
| `F3.4` | 模型详情与下载配置页 | `ModelDetail.html`：魔搭测速推荐 vs HF 源切换、`INT4`/`INT8`/`FP16` 量化档位、3 项组件完整性校验清单（权重/分词器/音色配置 + SHA256 与断点续传说明）、克隆试听、底部 `下载 INT4 模型 (520 MB)` + `设为系统默认 TTS` | ✅ 通过 | 无需改动 | ✅ 通过 |
| `F4.1` | 首页模型与音色快捷切换卡 | `Home.html`：`Kokoro-82M` + `切换模型` + 音色选择 | ⚠️ 细节待优化 | 将静态文本 `当前音色：中文女声 · 晓静` 改为独立的显式下拉按钮（含 `切换音色` 与 `expand_more` 图标） | ✅ 通过 |
| `F4.2` | 文本试听、波形与音频导出 | `Home.html`：文本框 + 3 个示例短句胶囊 + `0.5x–2.0x` 语速滑块 + `立即朗读` 主按钮 + 波形播放器 + `保存音频` / `分享` | ✅ 通过 | 无需改动 | ✅ 通过 |
| `F4.3` | 首页局域网共享常驻胶囊 | `Home.html` 顶部：`共享中 · 192.168.1.25:8765` | ⚠️ 细节待优化 | 为品牌名与局域网胶囊补充 `whitespace-nowrap shrink-0` 与紧凑内边距，防止 `390px` 窄屏挤压换行 | ✅ 通过 |
| `F5.1` | 热点式一键总开关与二维码 | `ShareServer.html`：`服务运行中` + `后台保活` + 总开关 ON + `http://192.168.1.25:8765` + 二维码卡片 + `复制地址` / `刷新二维码` | ✅ 通过 | 无需改动 | ✅ 通过 |
| `F5.2` | 3 种零门槛外部调用卡片 | `ShareServer.html`：「别人怎么用？」包含 ① 浏览器扫码直接用 (`GET /`) ② 阅读/听书 App 一键导入 (Legado) (`GET/POST /tts`) ③ AI 工具 / OpenAI 兼容接口 (`POST /v1/audio/speech` · `GET /v1/models`) | ⚠️ 排版待优化 | 由窄屏左右分栏重排为纵向卡片布局；Card 1 新增 `打开试用页`；Card 3 新增 `Authorization: Bearer <API Key>` 示例与 `复制示例` 按钮 | ✅ 通过 |
| `F5.3` | 安全防护与实时调用日志 | `ShareServer.html`：`开启访问密码 / API Key`（配对码 `4829`）、`对外默认模型`（`Kokoro-82M (防内存溢出)`）、`并发队列保护`（单机串行 · 上限 500 字）、3 条实时调用日志 | ✅ 通过 | 无需改动 | ✅ 通过 |
| `F6.1` | 已下载模型与存储清理 | `Settings.html`：`已用 280 MB / 可用 42.6 GB`、3 个已下载模型列表及删除按钮、`一键清理缓存` | ⚠️ 细节待优化 | 调整存储进度条可见比例并补充 `3 个已下载模型 · 缓存 18 MB` 说明文案 | ✅ 通过 |
| `F6.2` | 双源下载偏好与镜像配置 | `Settings.html`：`默认下载源`（魔搭优先）、`Hugging Face 镜像与 Token`（`hf-mirror.com`）、`仅 Wi-Fi 下载模型` 开关 | ⚠️ 细节待优化 | 为两个可编辑偏好行补充 `chevron_right` 点击引导箭头 | ✅ 通过 |
| `F6.3` | 本机性能体检与加速设置 | `Settings.html`：`8 GB` / `arm64-v8a` / `流畅运行 INT4/INT8`、`CPU 推理线程` 滑块、`GPU / NPU 硬件加速` 开关、`系统 TTS 接入引导` 入口 | ✅ 通过 | 无需改动 | ✅ 通过 |

**终审结论**：19 项需求追踪点（`F1.1` – `F6.3`）**19 / 19 全部通过（100%）**；7 个推荐模型名称**精确一致、无截断**；4 个一级页面的底部导航（`朗读` / `模型库` / `共享服务` / `我的`）与 2 个二级页面的顶部返回栏结构一致。

---

## 三、 检查说明与研发前待确认项

1. **视觉检查方式说明**：本次尝试了一次本地 Chrome Headless 截图渲染（按规范仅尝试 1 次），但未生成 PNG 文件，因此视觉与布局核验是基于 Stitch 返回的完整 HTML/Tailwind 类名、`DESIGN.md` tokens 与画布自适应高度（`390×884`–`390×1340`）完成的；你可以在下方 `.stitch` 预览卡片或 [Stitch Canvas](https://stitch.google.com/projects/9274090329933106613) 中直接查看实时高保真渲染效果。
2. **进入编码（Phase 2）前建议确认**：
   - **技术栈**：确认采用 **Android 原生（Kotlin + Jetpack Compose + `TextToSpeechService` + `sherpa-onnx` / `onnxruntime-android`）** 作为 MVP 首期实现，还是同步预留 Flutter 跨平台工程结构。
   - **首批模型实现优先级**：建议先打通 **默认推荐 + 极速验证** 闭环（`Kokoro-82M` + `Kitten TTS` + `uezo/maid-k2-3481-tiny-voca` + `Supertonic`），再依次接入 `MOSS-TTS-Nano` 与 `Qwen3-TTS-0.6B` / `CosyVoice2-0.5B` 端侧适配层。
   - **首页克隆条交互**：生产代码中建议保持 `Home.html` 中的逻辑——当切换至非克隆模型（如 `Kokoro-82M`）时保持轻提示，切换至克隆模型时展开完整录音/上传控件。
