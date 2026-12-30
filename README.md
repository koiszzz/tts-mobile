# 声匣 TTS（VoiceBox Mobile TTS）

Android 端侧离线 TTS 应用（Kotlin + Jetpack Compose + `sherpa-onnx` + `ONNX Runtime Mobile`），支持：

1. **Android 原生系统 TTS 接口（`TextToSpeechService`）**：可在手机「文字转语音输出」中设为默认引擎，供微信读书、Legado（阅读）、导航、无障碍读屏等应用直接调用，支持分句流式合成与按语种自动路由模型。
2. **魔搭（ModelScope）+ Hugging Face 双源模型搜索与下载**：内置三层「移动端可运行」校验过滤（自动隐藏纯 `.safetensors/.pt` 服务端权重）、本机 RAM/ABI 兼容性评估徽章、断点续传与 SHA256 校验、HF 镜像加速配置。
3. **首批 7 大推荐模型**：
   - `Kokoro-82M`（均衡主力 · 默认推荐 · `sherpa-onnx`）
   - `Supertonic`（均衡主力 · 31 语种 · `sherpa-onnx`）
   - `MOSS-TTS-Nano`（均衡主力 / 轻量克隆 · `ONNX Runtime Mobile`）
   - `Qwen3-TTS-0.6B`（旗舰克隆 · 10 语种 · 3 秒克隆 · 端侧适配器）
   - `CosyVoice2-0.5B`（旗舰克隆 · 方言与情感克隆 · 端侧适配器）
   - `Kitten TTS`（极速超轻 · 英文低功耗 · `sherpa-onnx`）
   - `uezo/maid-k2-3481-tiny-voca`（极速超轻 · 4.2 MB INT4 · `ONNX Runtime Mobile`）
4. **局域网开放 TTS 服务（让别人或其它软件调用手机）**：
   - `GET /`：内置网页试听台（同 Wi-Fi 扫码即用，无需装 App）
   - `GET/POST /tts`：Legado（阅读）/ 听书 App 通用接口（支持一键复制 JSON 配置）
   - `POST /v1/audio/speech` & `GET /v1/models`：OpenAI 兼容 TTS 接口（支持配对码 / Bearer API Key 保护、单机串行队列与单次字数上限）

## 设计与文档
- 功能规划：[docs/functional-design.md](docs/functional-design.md)
- Stitch 设计一致性验证报告：[docs/design-verification.md](docs/design-verification.md)
- Stitch Canvas：[声匣 TTS - Mobile TTS App](https://stitch.google.com/projects/9274090329933106613)

## 本地构建与测试

需要 Android Studio JBR（JDK 17+/21+/25）与 Android SDK 35。

```powershell
# 1. 下载 sherpa-onnx 静态链接 AAR（首次需要；若已存在可跳过）
.\gradlew.bat downloadSherpaOnnxAar

# 2. 运行单元测试与构建 Debug APK
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
.\gradlew.bat testDebugUnitTest assembleDebug

# 3. 安装到已连接手机
adb install -r app\build\outputs\apk\debug\app-debug.apk
```
