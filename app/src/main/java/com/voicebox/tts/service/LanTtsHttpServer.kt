package com.voicebox.tts.service

import com.voicebox.tts.BuildConfig
import com.voicebox.tts.engine.SynthesizedAudio
import com.voicebox.tts.engine.TtsSynthesisRequest
import com.voicebox.tts.engine.WavEncoder
import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class LanServerConfig(
    val authEnabled: Boolean = true,
    val pairingCode: String = "4829",
    val defaultModelId: String = "kokoro-82m",
    val maxChars: Int = 500,
    val availableModels: List<String> = listOf("Kokoro-82M"),
    val availableVoices: List<Pair<String, String>> = listOf("kokoro_zf_xiaojing" to "中文女声 · 晓静")
)

data class ServerRequestLog(
    val timestamp: String,
    val method: String,
    val path: String,
    val clientLabel: String,
    val statusCode: Int,
    val durationMs: Long
)

class LanTtsHttpServer(
    port: Int,
    private val configProvider: () -> LanServerConfig,
    private val synthesizeDelegate: suspend (TtsSynthesisRequest) -> Result<SynthesizedAudio>
) : NanoHTTPD(port) {

    private val queueMutex = Mutex()
    private val timeFormat = SimpleDateFormat("HH:mm", Locale.US)

    private val _logs = MutableStateFlow<List<ServerRequestLog>>(emptyList())
    val logs: StateFlow<List<ServerRequestLog>> = _logs.asStateFlow()

    override fun serve(session: IHTTPSession): Response {
        val startMs = System.currentTimeMillis()
        val uri = session.uri ?: "/"
        val method = session.method ?: Method.GET
        val cfg = configProvider()

        if (method == Method.OPTIONS) {
            return addCors(newFixedLengthResponse(Response.Status.OK, "text/plain", ""))
        }

        val response = when {
            uri == "/" && method == Method.GET -> {
                val html = buildWebPlaygroundHtml(cfg)
                recordLog(method.name, uri, "浏览器试听", 200, System.currentTimeMillis() - startMs)
                newFixedLengthResponse(Response.Status.OK, "text/html; charset=utf-8", html)
            }

            uri == "/health" && method == Method.GET -> {
                val body = JSONObject()
                    .put("status", "ok")
                    .put("service", "声匣 TTS")
                    .put("activeModel", cfg.defaultModelId)
                    .put("version", BuildConfig.VERSION_NAME)
                    .toString()
                jsonResponse(Response.Status.OK, body)
            }

            uri == "/v1/models" && method == Method.GET -> {
                if (!isAuthorized(session, cfg)) {
                    recordLog(method.name, uri, "未授权", 401, System.currentTimeMillis() - startMs)
                    return jsonError(Response.Status.UNAUTHORIZED, "无效的 API Key 或配对码")
                }
                val dataArr = JSONArray()
                for (m in cfg.availableModels.ifEmpty { listOf(cfg.defaultModelId) }) {
                    dataArr.put(
                        JSONObject()
                            .put("id", m)
                            .put("object", "model")
                            .put("owned_by", "voicebox-mobile")
                    )
                }
                val body = JSONObject().put("object", "list").put("data", dataArr).toString()
                recordLog(method.name, uri, "模型列表", 200, System.currentTimeMillis() - startMs)
                jsonResponse(Response.Status.OK, body)
            }

            uri == "/v1/voices" && method == Method.GET -> {
                if (!isAuthorized(session, cfg)) {
                    return jsonError(Response.Status.UNAUTHORIZED, "无效的 API Key 或配对码")
                }
                val voicesArr = JSONArray()
                for ((id, name) in cfg.availableVoices) {
                    voicesArr.put(JSONObject().put("id", id).put("name", name))
                }
                jsonResponse(Response.Status.OK, JSONObject().put("voices", voicesArr).toString())
            }

            uri == "/tts" && (method == Method.GET || method == Method.POST) -> {
                handleTtsRequest(session, cfg, startMs, isOpenAi = false)
            }

            uri == "/v1/audio/speech" && method == Method.POST -> {
                handleTtsRequest(session, cfg, startMs, isOpenAi = true)
            }

            else -> jsonError(Response.Status.NOT_FOUND, "未找到接口路径: $uri")
        }

        return addCors(response)
    }

    private fun handleTtsRequest(
        session: IHTTPSession,
        cfg: LanServerConfig,
        startMs: Long,
        isOpenAi: Boolean
    ): Response {
        val uri = session.uri ?: if (isOpenAi) "/v1/audio/speech" else "/tts"
        val methodName = session.method?.name ?: "POST"
        val clientLabel = if (isOpenAi) "OpenAI 客户端" else if (session.headers["user-agent"]?.contains("Legado", true) == true) "Legado" else "外部调用"

        if (!isAuthorized(session, cfg)) {
            recordLog(methodName, uri, clientLabel, 401, System.currentTimeMillis() - startMs)
            return jsonError(Response.Status.UNAUTHORIZED, "访问受保护：请在请求头提供 Authorization: Bearer <配对码> 或查询参数 ?key=<配对码>")
        }

        val parsed = parseSynthesisPayload(session, cfg, isOpenAi)
            ?: return jsonError(Response.Status.BAD_REQUEST, "请求体格式无效或缺少 text/input 参数")

        if (parsed.text.isBlank()) {
            recordLog(methodName, uri, clientLabel, 400, System.currentTimeMillis() - startMs)
            return jsonError(Response.Status.BAD_REQUEST, "朗读文本不能为空")
        }

        if (parsed.text.length > cfg.maxChars) {
            recordLog(methodName, uri, clientLabel, 400, System.currentTimeMillis() - startMs)
            return jsonError(Response.Status.BAD_REQUEST, "单次字数超过上限（最多 ${cfg.maxChars} 字）")
        }

        val result = runBlocking {
            queueMutex.withLock {
                synthesizeDelegate(parsed)
            }
        }

        val elapsed = System.currentTimeMillis() - startMs
        return result.fold(
            onSuccess = { audio ->
                val wavBytes = WavEncoder.encodeWav(audio.samples, audio.sampleRate)
                recordLog(methodName, uri, clientLabel, 200, elapsed)
                newFixedLengthResponse(
                    Response.Status.OK,
                    "audio/wav",
                    ByteArrayInputStream(wavBytes),
                    wavBytes.size.toLong()
                )
            },
            onFailure = { err ->
                recordLog(methodName, uri, clientLabel, 500, elapsed)
                jsonError(Response.Status.INTERNAL_ERROR, err.message ?: "合成失败")
            }
        )
    }

    private fun parseSynthesisPayload(
        session: IHTTPSession,
        cfg: LanServerConfig,
        isOpenAi: Boolean
    ): TtsSynthesisRequest? {
        val params = session.parameters
        if (session.method == Method.GET) {
            val text = params["text"]?.firstOrNull().orEmpty()
            val speed = params["speed"]?.firstOrNull()?.toFloatOrNull() ?: 1.0f
            val voice = params["voice"]?.firstOrNull()
            val model = params["model"]?.firstOrNull() ?: cfg.defaultModelId
            return TtsSynthesisRequest(text = text, modelId = model, voiceId = voice, speed = speed.coerceIn(0.5f, 2.0f))
        }

        val bodyMap = HashMap<String, String>()
        runCatching { session.parseBody(bodyMap) }
        val rawBody = sequenceOf(
            bodyMap["postData"],
            bodyMap["content"]?.let { path ->
                runCatching {
                    val f = java.io.File(path)
                    if (f.exists()) f.readText(Charsets.UTF_8) else ""
                }.getOrNull()
            }
        ).filterNotNull().firstOrNull { it.isNotBlank() }.orEmpty().trim()
        return if (rawBody.startsWith("{")) {
            runCatching {
                val obj = JSONObject(rawBody)
                val text = if (isOpenAi) {
                    obj.optString("input").ifBlank { obj.optString("text") }
                } else {
                    obj.optString("text").ifBlank { obj.optString("input") }
                }
                val model = obj.optString("model").ifBlank { cfg.defaultModelId }
                val voice = obj.optString("voice").takeIf { it.isNotBlank() }
                val speed = obj.optDouble("speed", 1.0).toFloat().coerceIn(0.5f, 2.0f)
                TtsSynthesisRequest(text = text, modelId = model, voiceId = voice, speed = speed)
            }.getOrNull()
        } else {
            val text = params["text"]?.firstOrNull() ?: params["input"]?.firstOrNull().orEmpty()
            val speed = params["speed"]?.firstOrNull()?.toFloatOrNull() ?: 1.0f
            val voice = params["voice"]?.firstOrNull()
            val model = params["model"]?.firstOrNull() ?: cfg.defaultModelId
            TtsSynthesisRequest(text = text, modelId = model, voiceId = voice, speed = speed.coerceIn(0.5f, 2.0f))
        }
    }

    private fun isAuthorized(session: IHTTPSession, cfg: LanServerConfig): Boolean {
        if (!cfg.authEnabled || cfg.pairingCode.isBlank()) return true
        val expected = cfg.pairingCode.trim()
        val authHeader = session.headers["authorization"]?.trim().orEmpty()
        if (authHeader.startsWith("Bearer ", ignoreCase = true) && authHeader.substring(7).trim() == expected) {
            return true
        }
        val xApiKey = session.headers["x-api-key"]?.trim().orEmpty()
        if (xApiKey == expected) return true
        val queryKey = session.parameters["key"]?.firstOrNull()?.trim().orEmpty()
        return queryKey == expected
    }

    private fun recordLog(method: String, path: String, clientLabel: String, statusCode: Int, durationMs: Long) {
        val entry = ServerRequestLog(
            timestamp = timeFormat.format(Date()),
            method = method,
            path = path,
            clientLabel = clientLabel,
            statusCode = statusCode,
            durationMs = durationMs.coerceAtLeast(1L)
        )
        _logs.update { (listOf(entry) + it).take(30) }
    }

    private fun jsonResponse(status: Response.IStatus, body: String): Response {
        return newFixedLengthResponse(status, "application/json; charset=utf-8", body)
    }

    private fun jsonError(status: Response.IStatus, message: String): Response {
        val payload = JSONObject()
            .put("error", JSONObject().put("message", message).put("code", status.requestStatus))
            .toString()
        return jsonResponse(status, payload).apply {
            setKeepAlive(false)
            closeConnection(true)
        }
    }

    private fun addCors(response: Response): Response {
        response.addHeader("Access-Control-Allow-Origin", "*")
        response.addHeader("Access-Control-Allow-Headers", "Content-Type, Authorization, X-API-Key")
        response.addHeader("Access-Control-Allow-Methods", "GET, POST, OPTIONS")
        return response
    }

    private fun buildWebPlaygroundHtml(cfg: LanServerConfig): String {
        val keyHint = if (cfg.authEnabled) "已开启访问保护，请输入 4 位配对码" else "当前免密访问"
        return """
<!DOCTYPE html>
<html lang="zh-CN">
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width, initial-scale=1" />
<title>声匣 TTS · 局域网语音试听</title>
<style>
  body { font-family: -apple-system, "PingFang SC", "Noto Sans SC", sans-serif; background: #F6FBF5; color: #181D1A; margin: 0; padding: 20px; }
  .card { max-width: 560px; margin: 0 auto; background: #fff; border: 1px solid #BDC9C1; border-radius: 12px; padding: 20px; }
  h1 { margin: 0 0 6px; font-size: 20px; color: #005D42; }
  p.sub { margin: 0 0 16px; color: #3E4943; font-size: 13px; }
  textarea, input { width: 100%; box-sizing: border-box; border: 1px solid #BDC9C1; border-radius: 8px; padding: 10px; font-size: 14px; background: #F0F5F0; }
  label { display: block; font-size: 13px; font-weight: 600; margin: 12px 0 6px; }
  button { width: 100%; margin-top: 14px; padding: 12px; border: 0; border-radius: 8px; background: #005D42; color: #fff; font-size: 15px; font-weight: 600; cursor: pointer; }
  audio { width: 100%; margin-top: 14px; }
  .msg { font-size: 13px; margin-top: 8px; color: #3E4943; }
</style>
</head>
<body>
  <div class="card">
    <h1>声匣 TTS · 网页试听台</h1>
    <p class="sub">当前模型：${cfg.defaultModelId} · $keyHint</p>
    <label for="txt">输入文字</label>
    <textarea id="txt" rows="4">你好，这段语音由局域网内的手机离线合成！</textarea>
    <label for="speed">语速（0.5 – 2.0）</label>
    <input id="speed" type="number" step="0.1" min="0.5" max="2.0" value="1.0" />
    ${if (cfg.authEnabled) "<label for=\"key\">配对码 / API Key</label><input id=\"key\" placeholder=\"输入 4 位配对码\" />" else ""}
    <button onclick="speak()">立即合成并播放</button>
    <div id="msg" class="msg"></div>
    <audio id="player" controls></audio>
  </div>
<script>
async function speak() {
  const msg = document.getElementById('msg');
  msg.textContent = '正在合成...';
  const keyEl = document.getElementById('key');
  const headers = { 'Content-Type': 'application/json' };
  if (keyEl && keyEl.value.trim()) headers['Authorization'] = 'Bearer ' + keyEl.value.trim();
  const res = await fetch('/v1/audio/speech', {
    method: 'POST',
    headers,
    body: JSON.stringify({
      model: '${cfg.defaultModelId}',
      input: document.getElementById('txt').value,
      speed: parseFloat(document.getElementById('speed').value || '1.0')
    })
  });
  if (!res.ok) {
    msg.textContent = '合成失败：HTTP ' + res.status + ' ' + (await res.text());
    return;
  }
  const blob = await res.blob();
  const url = URL.createObjectURL(blob);
  const player = document.getElementById('player');
  player.src = url;
  player.play();
  msg.textContent = '合成完成，可直接播放或右键保存 WAV。';
}
</script>
</body>
</html>
        """.trimIndent()
    }

    companion object {
        fun buildLegadoTtsConfigJson(baseUrl: String, authEnabled: Boolean, pairingCode: String): String {
            val clean = baseUrl.trimEnd('/')
            val keyParam = if (authEnabled && pairingCode.isNotBlank()) "&key=$pairingCode" else ""
            val urlExpr = "$clean/tts?text={{java.encodeURI(speakText)}}&speed={{speakSpeed / 10.0}}$keyParam"
            return JSONObject()
                .put("name", "声匣 TTS（手机局域网）")
                .put("url", urlExpr)
                .put("contentType", "audio/wav")
                .put("enabledCookieJar", false)
                .put("concurrentRate", "1000")
                .toString(2)
        }

        fun buildOpenAiCurlExample(baseUrl: String, authEnabled: Boolean, pairingCode: String): String {
            val clean = baseUrl.trimEnd('/')
            val token = if (authEnabled && pairingCode.isNotBlank()) pairingCode else "voicebox-local"
            return """
curl -X POST "$clean/v1/audio/speech" \
  -H "Authorization: Bearer $token" \
  -H "Content-Type: application/json" \
  -d '{"model":"kokoro-82m","input":"你好，这是局域网手机 TTS 服务。","speed":1.0}' \
  --output speech.wav
            """.trimIndent()
        }
    }
}
