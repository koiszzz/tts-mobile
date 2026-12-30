# Round 1 Verification Fixes — 声匣 TTS (Batched Edit)

Please update the existing screens **in place** to fix these exact usability and functional-alignment items found during our `F1.1`–`F6.3` audit. Keep the existing visual design system (`DESIGN.md`), Simplified Chinese copy, 4-tab bottom navigation (`朗读` / `模型库` / `共享服务` / `我的`), and all 7 exact model names unchanged.

## 1. Screen 1 — 首页 · 朗读 (`screens/home/Home.html`, node `node_5324108272463573528`)
- **Top header layout on 390px**: Prevent the brand title `声匣 TTS` and the LAN pill `共享中 · 192.168.1.25:8765` from crowding on a narrow 390px row (`whitespace-nowrap shrink-0` on the brand title; keep the pill compact or shorten padding cleanly so both fit comfortably on one line without wrapping).
- **Explicit voice switcher (`F4.1`)**: Turn `当前音色：中文女声 · 晓静` into an obvious interactive selector control (pill/dropdown button with `切换音色` label and `expand_more` chevron icon) separate from `切换模型`.
- **Voice cloning discoverability (`F2.3`)**: Inside the `3 秒声音克隆` strip, add a subtle status pill `切换至克隆模型后激活` (or keep it clearly labeled as available on `Qwen3-TTS-0.6B`, `CosyVoice2-0.5B`, `MOSS-TTS-Nano`) so users are not confused while `Kokoro-82M` is active.

## 2. Screen 2 — 模型库 (`screens/models-hub/ModelsHub.html`, node `node_2987608473622829814`)
- Keep **all 7 exact recommended model names** visible (`Kokoro-82M`, `Supertonic`, `MOSS-TTS-Nano`, `Qwen3-TTS-0.6B`, `CosyVoice2-0.5B`, `Kitten TTS`, `uezo/maid-k2-3481-tiny-voca`).
- **Category tag consistency (`F2.2`)**: On the `MOSS-TTS-Nano` card, keep the `轻量克隆` badge and add a small `均衡主力` tag or note so it clearly matches the 4 category filter chips (`全部` / `极速超轻` / `均衡主力` / `旗舰克隆`).
- Make all model cards consistently link to `../model-detail/ModelDetail.html` when tapping the model title/info area (not only `Qwen3-TTS-0.6B`).

## 3. Screen 4 — 共享服务 (`screens/share-server/ShareServer.html`, node `node_9899282745641758548`)
- **390px card layout (`F5.2`)**: Restructure the 3 cards under **「别人怎么用？」** from narrow side-by-side rows into clean stacked cards (title + endpoint badge + plain 1-line description on top, action button row below) so long titles like `阅读 / 听书 App 一键导入 (Legado)` and `POST /v1/audio/speech · GET /v1/models` never crowd the buttons on 390px width.
- On Card 1 (`浏览器扫码直接用`, `GET /`), add a secondary button **`打开试用页`** next to **`复制链接`**.
- On Card 3 (`AI 工具 / OpenAI 兼容接口`), add a compact subtle hint `示例：Authorization: Bearer <API Key>` and a **`复制示例`** button alongside **`复制 Base URL`**.

## 4. Screen 5 — 系统 TTS 接入引导 (`screens/system-tts-setup/SystemTtsSetup.html`, node `node_12786722174806998800`)
- **Interactive speech preferences (`F1.3`)**: Add subtle `chevron_right` affordances or compact range sliders on `默认系统语速` (`1.0x`) and `默认音调` (`标准 1.0`), and add `chevron_right` on the 3 language routing rows (`中文 → Kokoro-82M`, `英文 → Kitten TTS`, `其他语言 → Supertonic`) so they clearly look editable.

## 5. Screen 6 — 我的 · 存储与设备设置 (`screens/settings/Settings.html`, node `node_13443729444198424298`)
- **Clear tappable affordances (`F6.2`)**: Add trailing `chevron_right` icons to `默认下载源` (`魔搭 ModelScope 优先`) and `Hugging Face 镜像与 Token` (`hf-mirror.com (已配置)`) so users immediately know both rows open editors.
- **Storage bar clarity (`F6.1`)**: Keep the `已用 280 MB / 可用 42.6 GB` label and give the storage bar a realistic minimal visible fill (`min-w-[8px]`) with a concise caption `3 个已下载模型 · 缓存 18 MB`.
