package com.voicebox.tts.data.hub

import com.voicebox.tts.data.model.TtsModelItem
import com.voicebox.tts.data.model.VoicePreset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

class HuggingFaceClient(
    private val httpClient: OkHttpClient,
    private val defaultBaseUrl: String = "https://huggingface.co"
) {

    suspend fun searchTtsModels(
        query: String,
        limit: Int = 20,
        mirrorUrl: String = defaultBaseUrl,
        token: String = ""
    ): Result<List<TtsModelItem>> = withContext(Dispatchers.IO) {
        runCatching {
            val base = normalizeBaseUrl(mirrorUrl)
            val encodedQuery = URLEncoder.encode(query.trim(), "UTF-8")
            val url = "$base/api/models?search=$encodedQuery&pipeline_tag=text-to-speech&limit=$limit&sort=downloads&direction=-1"
            val requestBuilder = Request.Builder()
                .url(url)
                .get()
                .header("Accept", "application/json")
                .header("User-Agent", "VoiceBoxTTS-Android/1.0")
            if (token.isNotBlank()) {
                requestBuilder.header("Authorization", "Bearer $token")
            }
            httpClient.newCall(requestBuilder.build()).execute().use { response ->
                if (!response.isSuccessful) {
                    error("Hugging Face 搜索失败: HTTP ${response.code}")
                }
                parseSearchResponse(response.body?.string().orEmpty())
            }
        }
    }

    suspend fun listRepoFiles(
        repoId: String,
        revision: String = "main",
        recursive: Boolean = true,
        mirrorUrl: String = defaultBaseUrl,
        token: String = ""
    ): Result<List<HubFileEntry>> = withContext(Dispatchers.IO) {
        runCatching {
            val base = normalizeBaseUrl(mirrorUrl)
            val url = "$base/api/models/$repoId/tree/$revision?recursive=$recursive"
            val requestBuilder = Request.Builder()
                .url(url)
                .get()
                .header("Accept", "application/json")
                .header("User-Agent", "VoiceBoxTTS-Android/1.0")
            if (token.isNotBlank()) {
                requestBuilder.header("Authorization", "Bearer $token")
            }
            httpClient.newCall(requestBuilder.build()).execute().use { response ->
                if (!response.isSuccessful) {
                    error("Hugging Face 文件树获取失败: HTTP ${response.code}")
                }
                parseTreeResponse(response.body?.string().orEmpty())
            }
        }
    }

    fun buildResolveUrl(
        repoId: String,
        filePath: String,
        revision: String = "main",
        mirrorUrl: String = defaultBaseUrl
    ): String {
        val base = normalizeBaseUrl(mirrorUrl)
        val encoded = filePath.split("/").joinToString("/") {
            URLEncoder.encode(it, "UTF-8").replace("+", "%20")
        }
        return "$base/$repoId/resolve/$revision/$encoded"
    }

    internal fun parseSearchResponse(json: String): List<TtsModelItem> {
        val arr = JSONArray(json)
        val results = mutableListOf<TtsModelItem>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val repoId = obj.optString("id").trim()
            if (repoId.isEmpty()) continue
            val downloads = obj.optLong("downloads", 0L)
            val tagsArr = obj.optJSONArray("tags")
            val tags = buildList {
                if (tagsArr != null) {
                    for (j in 0 until tagsArr.length()) {
                        val t = tagsArr.optString(j)
                        if (t.isNotBlank()) add(t)
                    }
                }
            }

            if (!MobileRunnabilityFilter.isCandidateMobileRunnable(repoId, tags, listOf("text-to-speech"))) continue

            val lowerRepo = repoId.lowercase()
            val adapter = MobileRunnabilityFilter.detectAdapter(lowerRepo, emptyList())
            val supportsCloning = lowerRepo.contains("qwen3") || lowerRepo.contains("cosyvoice") || lowerRepo.contains("moss")
            val langTags = tags.filter { it in setOf("zh", "en", "ja", "ko", "fr", "de", "es", "multilingual") }
            val langLabel = if (langTags.isEmpty()) "多语种 · 待探测" else langTags.take(3).joinToString(" / ")

            results += TtsModelItem(
                id = "hf_${repoId.replace('/', '_').lowercase()}",
                name = repoId,
                subtitle = "HF 社区端侧模型 · $downloads 下载",
                description = "来自 Hugging Face 的移动端可运行候选模型（已通过格式特征预筛，进入详情页后会自动校验完整文件树）。",
                category = MobileRunnabilityFilter.inferCategory(0L, supportsCloning, lowerRepo),
                languagesLabel = langLabel,
                runtimeAdapter = adapter,
                supportsCloning = supportsCloning,
                modelScopeRepo = null,
                huggingFaceRepo = repoId,
                isRecommended = false,
                downloadsCount = downloads,
                voices = listOf(VoicePreset("default", "默认音色", "multi", 0))
            )
        }
        return results
    }

    internal fun parseTreeResponse(json: String): List<HubFileEntry> {
        val arr = JSONArray(json)
        val entries = mutableListOf<HubFileEntry>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val path = obj.optString("path").trim()
            if (path.isEmpty()) continue
            val lfs = obj.optJSONObject("lfs")
            val sha = lfs?.optString("oid")?.removePrefix("sha256:")?.takeIf { it.isNotBlank() }
            entries += HubFileEntry(
                path = path,
                sizeBytes = obj.optLong("size", lfs?.optLong("size", 0L) ?: 0L),
                sha256 = sha,
                isDirectory = obj.optString("type") == "directory"
            )
        }
        return entries
    }

    private fun normalizeBaseUrl(url: String): String {
        val clean = url.trim().trimEnd('/')
        return if (clean.isBlank()) defaultBaseUrl else if (clean.startsWith("http")) clean else "https://$clean"
    }
}
