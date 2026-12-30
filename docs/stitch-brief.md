# Design Brief — 声匣 TTS (Mobile On-Device TTS App)

Design a complete, cohesive set of **6 mobile app screens** in **Simplified Chinese (简体中文)** for **「声匣 TTS」**, a beginner-friendly, modern, light-mode on-device Text-to-Speech (TTS) Android app that acts as the phone's system TTS engine, searches/downloads mobile-runnable models from ModelScope (魔搭) and Hugging Face, and shares a local HTTP/OpenAI-compatible TTS service so other people or apps can call the phone.

## Format & Shell
- Target device: Mobile portrait frames (`390×884` canvas size; let long lists like Model Hub show full content cleanly with vertical scroll rhythm rather than hiding recommended models).
- Audience: Everyday phone users (who want plain, jargon-free Chinese copy and one-tap controls) AND power users/developers (who appreciate clean technical badges, API snippets, and model verification details).
- Overall tone: Clean, airy, friendly, modern light mobile UI — clear hierarchy, generous touch targets, crisp status pills, progressive disclosure for technical settings. Leave exact color palette, typography, elevation, and iconography craft to the designer.
- Consistent 4-tab bottom navigation bar on the 4 top-level screens: **「朗读」**, **「模型库」**, **「共享服务」**, **「我的」**. The 2 secondary screens use a top back arrow header without the bottom tab bar.

## Exact 6 Screens to Create

### Screen 1: 首页 · 朗读 (Home)
Active tab: **朗读**
Must include:
1. Top status row with TWO compact status indicators:
   - System TTS status card/banner: e.g. **「系统 TTS 已启用 · 默认引擎」** (with quick tap action **「设置引导」** to open System TTS Setup)
   - Active LAN server status pill: **「共享中 · 192.168.1.25:8765」** (tappable to open Share Server)
2. Current active model & voice switcher card:
   - Shows active model **`Kokoro-82M`** (tag: `均衡主力 · 流畅运行`), active voice selector (e.g. `中文女声 · 晓静`), and a **「切换模型」** button
   - Below or integrated cleanly: a compact **「3 秒声音克隆」** entry strip (noting support on cloning models like `Qwen3-TTS-0.6B`, `CosyVoice2-0.5B`, `MOSS-TTS-Nano`) with **「录音」** and **「上传参考音」** buttons
3. Main speech synthesis studio card:
   - Large multi-line text input with friendly placeholder Chinese text
   - Quick sample phrase chips (e.g. **「新闻播报」**, **「有声书片段」**, **「英语对话」**)
   - Clean speed slider (`语速 1.0x`, range `0.5x – 2.0x`)
   - Prominent primary CTA button: **「立即朗读」**
4. Playback result bar with audio waveform visualization, play/pause, duration (`00:08`), and **「保存音频」** / **「分享」** action buttons.
5. 4-tab bottom nav (`朗读`, `模型库`, `共享服务`, `我的`).

### Screen 2: 模型库 · 推荐与双源搜索 (Models Hub)
Active tab: **模型库**
Must include:
1. Unified search bar: placeholder **「搜索魔搭 / Hugging Face 语音模型...」**
2. Source filter pills: **「全部」**, **「魔搭 ModelScope」**, **「Hugging Face」**
3. Prominent reassuring filter banner: **「已自动筛选 · 仅展示手机可运行模型」** (explaining that non-mobile server weights are hidden automatically)
4. Plain-language category filter chips: **「全部」**, **「极速超轻」**, **「均衡主力」**, **「旗舰克隆」**
5. **ALL 7 recommended model cards rendered visibly** (exact model names required on every card, no truncation):
   - **`Kokoro-82M`** — Default recommended (`默认推荐`), `均衡主力`, 1-line summary (中英等多语种 · 50+ 预设音色), size `INT8 · 95 MB`, compatibility badge `流畅运行`, button **`使用中`**
   - **`Supertonic`** — `均衡主力`, 1-line summary (31 语种 · 极速推理 · 表情标签), size `INT8 · 160 MB`, compatibility badge `流畅运行`, button **`已就绪`**
   - **`MOSS-TTS-Nano`** — `轻量克隆`, 1-line summary (100M 参数 · 48kHz · 零样本克隆), size `INT8 · 180 MB`, compatibility badge `流畅运行`, progress state **`下载中 62%`** with thin progress bar
   - **`Qwen3-TTS-0.6B`** — `旗舰克隆`, 1-line summary (10 语种 · 3 秒克隆 · 高拟真), size `INT4 · 520 MB`, compatibility badge `推荐 INT4`, button **`下载`**
   - **`CosyVoice2-0.5B`** — `旗舰克隆`, 1-line summary (中英日韩/方言 · 情感零样本克隆), size `INT4 · 580 MB`, compatibility badge `内存偏紧`, button **`下载`**
   - **`Kitten TTS`** — `极速超轻`, 1-line summary (英文极速低功耗 · 入门机友好), size `FP16 · 25 MB`, compatibility badge `流畅运行`, button **`已就绪`**
   - **`uezo/maid-k2-3481-tiny-voca`** — `极速超轻`, 1-line summary (中英双语 AI 女仆音色 · 无声码器秒开), size `INT4 · 4.2 MB`, compatibility badge `流畅运行`, button **`下载`**
6. 4-tab bottom nav (`朗读`, `模型库`, `共享服务`, `我的`).

### Screen 3: 模型详情与下载配置 (Model Detail)
Secondary screen with top back button, title **`Qwen3-TTS-0.6B`** (no bottom tab bar).
Must include:
1. Hero model header: **`Qwen3-TTS-0.6B`**, tags (`旗舰克隆` · `10 语种` · `3 秒声音克隆` · `推荐 INT4`), short plain-language description, runtime engine note (`LiteRT-LM / ONNX / MNN 端侧适配器`).
2. Download source selector (2 selectable cards/options):
   - **「魔搭 ModelScope」** (`国内推荐 · 测速 28 MB/s`) — selected
   - **「Hugging Face」** (`支持镜像加速`)
3. Quantization tier picker (3 options showing size and estimated RAM):
   - **`INT4 · ~520 MB`** (`推荐 · 约需 2.4 GB RAM`) — selected
   - **`INT8 · ~890 MB`** (`更高音质 · 约需 3.8 GB RAM`)
   - **`FP16 · ~1.4 GB`** (`不推荐手机端`)
4. Mobile-runnable component integrity checklist (with checkmarks):
   - **「端侧模型权重」** (`已校验`)
   - **「分词器与词表」** (`已校验`)
   - **「音色配置与元数据」** (`已校验`)
   - Brief note supporting resumable download & SHA256 verification.
5. Voice cloning & preview section: **「3 秒参考音频克隆」** (record/upload prompt + preview play button for sample voices).
6. Bottom sticky action bar with download button/progress bar (**「下载 INT4 模型 (520 MB)」**) and secondary/post-ready button (**「设为系统默认 TTS」**).

### Screen 4: 共享服务 · 局域网开放调用 (Share Server)
Active tab: **共享服务**
Must include:
1. Hotspot-style large master toggle card:
   - Status **`服务运行中`** (with large toggle switch ON and small badge `后台保活`)
   - Prominent LAN address: **`http://192.168.1.25:8765`**
   - Clean scannable **QR code placeholder block** (stylized crisp QR card)
   - Action button **「复制地址」** and **「刷新二维码」**
2. Section titled **「别人怎么用？」** with 3 easy zero-barrier integration cards:
   - **「浏览器扫码直接用」** (`GET /` · 同 Wi-Fi 下无需装 App，打开即试听) + **`复制链接`** button
   - **「阅读 / 听书 App 一键导入 (Legado)」** (`GET/POST /tts` · 支持阅读、听书软件) + **`复制 Legado 配置`** button
   - **「AI 工具 / OpenAI 兼容接口」** (`POST /v1/audio/speech` · `GET /v1/models` · 适配 ChatBox / Home Assistant) + **`复制 Base URL`** button
3. Security & protection card:
   - Toggle **「开启访问密码 / API Key」** (with 4-digit pairing code preview `4829`)
   - Row **「对外默认模型」** → `Kokoro-82M (防内存溢出)`
   - Row **「并发队列保护」** → `单机串行 · 单次上限 500 字`
4. Live request log card (**「实时调用日志」**): 2–3 compact timestamped rows (e.g. `10:42 · POST /v1/audio/speech · 200 OK · 0.9s`, `10:40 · GET /tts · Legado · 200 OK · 0.4s`).
5. 4-tab bottom nav (`朗读`, `模型库`, `共享服务`, `我的`).

### Screen 5: 系统 TTS 接入引导 (System TTS Setup)
Secondary screen with top back button, title **「系统 TTS 接入引导」** (no bottom tab bar).
Must include:
1. Live status banner: **「当前状态：已设为系统默认 TTS 引擎」** (or clear ready indicator explaining that WeChat Read, Legado, Navigation, and Accessibility apps can call it directly).
2. Clean 3-step visual wizard (numbered cards with checkmarks/active state):
   - **「1. 选择本地已就绪模型」** — e.g. `已选 Kokoro-82M (INT8)` with checkmark
   - **「2. 前往系统「文字转语音」勾选声匣 TTS」** — concise plain instruction
   - **「3. 点击测试系统发声」** — inline **`测试系统发声`** button
3. Prominent primary CTA button: **「前往系统 TTS 设置」**
4. Auto-routing card titled **「按语种自动路由模型」**:
   - **「中文」** → `Kokoro-82M`
   - **「英文」** → `Kitten TTS`
   - **「其他语言」** → `Supertonic`
5. Compact system speech preference rows: default speed, pitch, and **「分句流式合成（降低首字延迟）」** toggle ON.

### Screen 6: 我的 · 存储与设备设置 (Settings)
Active tab: **我的**
Must include:
1. Downloaded models storage card:
   - Storage progress bar (e.g. **`已用 280 MB / 可用 42.6 GB`**)
   - Compact list of downloaded models (`Kokoro-82M · 95 MB`, `Supertonic · 160 MB`, `Kitten TTS · 25 MB`) with delete/manage action and **「一键清理缓存」** button
2. Download & Hub source preferences card:
   - **「默认下载源」** → `魔搭 ModelScope 优先`
   - **「Hugging Face 镜像与 Token」** → `hf-mirror.com (已配置)`
   - Toggle **「仅 Wi-Fi 下载模型」** (ON)
3. Device performance check card (**「本机性能体检」**):
   - Clean 3-stat row: RAM **`8 GB`** · 架构 **`arm64-v8a`** · 推荐档位 **`流畅运行 INT4/INT8`**
   - CPU inference threads slider (`4 线程`)
   - Toggle **「GPU / NPU 硬件加速」** (ON)
4. Quick row to open **「系统 TTS 接入引导」** (plus short note about Android native `TextToSpeechService`).
5. 4-tab bottom nav (`朗读`, `模型库`, `共享服务`, `我的`).

## Design Freedom
Leave exact color choices, font pairing, card corner radii, illustration details for the QR card, and micro-spacing to the Stitch design agent. Ensure strong visual contrast, clear Chinese typography, zero overlapping text, and realistic, consistent sample data across all 6 screens.
