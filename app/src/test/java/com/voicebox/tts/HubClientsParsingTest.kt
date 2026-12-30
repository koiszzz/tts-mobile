package com.voicebox.tts

import com.voicebox.tts.data.hub.HuggingFaceClient
import com.voicebox.tts.data.hub.ModelScopeClient
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class HubClientsParsingTest {

    private lateinit var mockServer: MockWebServer
    private lateinit var httpClient: OkHttpClient

    @Before
    fun setUp() {
        mockServer = MockWebServer()
        mockServer.start()
        httpClient = OkHttpClient()
    }

    @After
    fun tearDown() {
        mockServer.shutdown()
    }

    @Test
    fun modelScopeParsesSearchAndFiles() = runTest {
        mockServer.enqueue(
            MockResponse().setBody(
                """
                {
                  "Code": 200,
                  "Data": {
                    "Model": {
                      "Models": [
                        {
                          "Path": "onnx-community",
                          "Name": "Kokoro-82M-ONNX",
                          "ChineseName": "Kokoro 端侧语音",
                          "Downloads": 1519,
                          "Tasks": [{"Name": "text-to-speech"}]
                        },
                        {
                          "Path": "org",
                          "Name": "llm-chat-7b",
                          "Downloads": 9999,
                          "Tasks": [{"Name": "text-generation"}]
                        }
                      ]
                    }
                  }
                }
                """.trimIndent()
            )
        )
        val msClient = ModelScopeClient(httpClient, mockServer.url("/").toString().trimEnd('/'))
        val models = msClient.searchTtsModels("Kokoro").getOrThrow()
        assertEquals(1, models.size)
        assertEquals("onnx-community/Kokoro-82M-ONNX", models[0].name)

        mockServer.enqueue(
            MockResponse().setBody(
                """
                {
                  "Code": 200,
                  "Data": {
                    "Files": [
                      {"Path": "onnx/model_quantized.onnx", "Size": 95000000, "Type": "blob", "Sha256": "abc123"}
                    ]
                  }
                }
                """.trimIndent()
            )
        )
        val files = msClient.listRepoFiles("onnx-community/Kokoro-82M-ONNX").getOrThrow()
        assertEquals(1, files.size)
        assertEquals("abc123", files[0].sha256)
    }

    @Test
    fun huggingFaceParsesSearchAndTree() = runTest {
        mockServer.enqueue(
            MockResponse().setBody(
                """
                [
                  {
                    "id": "onnx-community/Kokoro-82M-v1.1-zh-ONNX",
                    "downloads": 16542,
                    "tags": ["onnx", "text-to-speech", "zh", "en"]
                  }
                ]
                """.trimIndent()
            )
        )
        val hfClient = HuggingFaceClient(httpClient, mockServer.url("/").toString().trimEnd('/'))
        val results = hfClient.searchTtsModels("kokoro").getOrThrow()
        assertEquals(1, results.size)
        assertTrue(results[0].languagesLabel.contains("zh"))

        mockServer.enqueue(
            MockResponse().setBody(
                """
                [
                  {"path": "zh/onnx/int4.onnx", "size": 4301939, "type": "file"},
                  {"path": "zh/onnx/config.json", "size": 2940, "type": "file"}
                ]
                """.trimIndent()
            )
        )
        val tree = hfClient.listRepoFiles("uezo/maid-k2-3481-tiny-voca").getOrThrow()
        assertEquals(2, tree.size)
    }
}
