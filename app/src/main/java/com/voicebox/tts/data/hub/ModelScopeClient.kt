package com.voicebox.tts.data.hub

import com.voicebox.tts.data.model.HubSource
import com.voicebox.tts.data.model.TtsModelItem
import com.voicebox.tts.data.model.VoicePreset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

class ModelScopeClient(
    private val httpClient: OkHttpClient,
    private val baseUrl: String = "https://www.modelscope.cn"
) {

    suspend fun searchTtsModels(
        query: String,
        limit: Int = 20,
        token: String = ""
    ): Result<List<TtsModelItem>> = withContext(Dispatchers.IO) {
        runCatching {
            val payload = JSONObject()
                .put("PageSize", limit)
                .put("PageNumber", 1)
                .put("Name", query.trim())
                .put("SortBy", "Default")
                .toString()

            val requestBuilder = Request.Builder()
                .url("${baseUrl.trimEnd('/')}/api/v1/dolphin/models")
                .put(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .header("Accept", "application/json")
                .header("User-Agent", "VoiceBoxTTS-Android/1.0")

            if (token.isNotBlank()) {
                requestBuilder.header("Authorization", "Bearer $token")
            }

            httpClient.newCall(requestBuilder.build()).execute().use { response ->
                if (!response.isSuccessful) {
                    error("ModelScope 搜索失败: HTTP ${response.code}")
                }
                val body = response.body?.string().orEmpty()
                parseSearchResponse(body)
            }
        }
    }

    suspend fun listRepoFiles(
        repoId: String,
        revision: String = "master",
        recursive: Boolean = true,
        token: String = ""
    ): Result<List<HubFileEntry>> = withContext(Dispatchers.IO) {
        runCatching {
            val url = "${baseUrl.trimEnd('/')}/api/v1/models/$repoId/repo/files?Revision=$revision&Recursive=$recursive"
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
                    error("ModelScope 文件列表获取失败: HTTP ${response.code}")
                }
                parseRepoFilesResponse(response.body?.string().orEmpty())
            }
        }
    }

    fun buildResolveUrl(repoId: String, filePath: String, revision: String = "master"): String {
        val encoded = filePath.split("/").joinToString("/") {
            URLEncoder.encode(it, "UTF-8").replace("+", "%20")
        }
        return "${baseUrl.trimEnd('/')}/models/$repoId/resolve/$revision/$encoded"
    }

    internal fun parseSearchResponse(json: String): List<TtsModelItem> {
        val root = JSONObject(json)
        val data = root.optJSONObject("Data") ?: return emptyList()
        val modelWrap = data.optJSONObject("Model") ?: return emptyList()
        val arr = modelWrap.optJSONArray("Models") ?: return emptyList()
        val results = mutableListOf<TtsModelItem>()

        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val path = obj.optString("Path").trim()
            val name = obj.optString("Name").trim()
            if (path.isEmpty() || name.isEmpty()) continue
            val repoId = "$path/$name"
            val chineseName = obj.optString("ChineseName").trim()
            val description = obj.optString("Description").trim()
                .ifEmpty { chineseName.ifEmpty { "来自魔搭 ModelScope 社区的语音合成模型" } }
            val downloads = obj.optLong("Downloads", 0L)
            val tasks = extractNames(obj.optJSONArray("Tasks"))
            val tags = extractNames(obj.optJSONArray("Tags"))

            if (!MobileRunnabilityFilter.isCandidateMobileRunnable(repoId, tags, tasks)) continue

            val lowerRepo = repoId.lowercase()
            val adapter = MobileRunnabilityFilter.detectAdapter(lowerRepo, emptyList())
            val supportsCloning = lowerRepo.contains("qwen3") || lowerRepo.contains("cosyvoice") || lowerRepo.contains("moss")
            results += TtsModelItem(
                id = "ms_${repoId.replace('/', '_').lowercase()}",
                name = repoId,
                subtitle = chineseName.ifEmpty { "魔搭社区端侧语音模型 · $downloads 下载" },
                description = description,
                category = MobileRunnabilityFilter.inferCategory(0L, supportsCloning, lowerRepo),
                languagesLabel = "魔搭 · 待校验文件树",
                runtimeAdapter = adapter,
                supportsCloning = supportsCloning,
                modelScopeRepo = repoId,
                huggingFaceRepo = null,
                isRecommended = false,
                downloadsCount = downloads,
                voices = listOf(VoicePreset("default", "默认音色", "multi", 0))
            )
        }
        return results
    }

    internal fun parseRepoFilesResponse(json: String): List<HubFileEntry> {
        val root = JSONObject(json)
        val files = root.optJSONObject("Data")?.optJSONArray("Files") ?: return emptyList()
        val entries = mutableListOf<HubFileEntry>()
        for (i in 0 until files.length()) {
            val obj = files.optJSONObject(i) ?: continue
            val path = obj.optString("Path").trim()
            if (path.isEmpty()) continue
            entries += HubFileEntry(
                path = path,
                sizeBytes = obj.optLong("Size", 0L),
                sha256 = obj.optString("Sha256").takeIf { it.isNotBlank() },
                isDirectory = obj.optString("Type") == "tree"
            )
        }
        return entries
    }

    private fun extractNames(array: JSONArray?): List<String> {
        if (array == null) return emptyList()
        val list = mutableListOf<String>()
        for (i in 0 until array.length()) {
            val item = array.opt(i)
            when (item) {
                is JSONObject -> {
                    val name = item.optString("Name").ifEmpty { item.optString("ChineseName") }
                    if (name.isNotBlank()) list += name
                }
                is String -> if (item.isNotBlank()) list += item
            }
        }
        return list
    }

    companion object {
        const val SOURCE_LABEL = "魔搭 ModelScope"
        val SOURCE = HubSource.MODELSCOPE
    }
}
