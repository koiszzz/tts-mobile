package com.voicebox.tts

import com.voicebox.tts.engine.SynthesizedAudio
import com.voicebox.tts.service.LanServerConfig
import com.voicebox.tts.service.LanTtsHttpServer
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class LanTtsHttpServerTest {

    private lateinit var server: LanTtsHttpServer
    private lateinit var client: OkHttpClient
    private var baseUrl: String = ""

    @Before
    fun setUp() {
        client = OkHttpClient()
        server = LanTtsHttpServer(
            port = 0,
            configProvider = {
                LanServerConfig(
                    authEnabled = true,
                    pairingCode = "4829",
                    defaultModelId = "kokoro-82m",
                    maxChars = 50,
                    availableModels = listOf("Kokoro-82M", "Kitten TTS"),
                    availableVoices = listOf("kokoro_zf_xiaojing" to "中文女声 · 晓静")
                )
            },
            synthesizeDelegate = { _ ->
                Result.success(SynthesizedAudio(FloatArray(480) { 0.1f }, 24000))
            }
        )
        server.start(5000, true)
        baseUrl = "http://127.0.0.1:${server.listeningPort}"
    }

    @After
    fun tearDown() {
        server.stop()
    }

    @Test
    fun servesWebPlaygroundAndHealthWithoutAuth() {
        client.newCall(Request.Builder().url("$baseUrl/").get().build()).execute().use { res ->
            assertEquals(200, res.code)
            assertTrue(res.body!!.string().contains("声匣 TTS"))
        }
        client.newCall(Request.Builder().url("$baseUrl/health").get().build()).execute().use { res ->
            assertEquals(200, res.code)
            assertTrue(res.body!!.string().contains("kokoro-82m"))
        }
    }

    @Test
    fun enforcesPairingCodeAndServesOpenAiAudioSpeech() {
        val payload = """{"model":"kokoro-82m","input":"你好","speed":1.0}"""
        val unauthorized = Request.Builder()
            .url("$baseUrl/v1/audio/speech")
            .post(payload.toRequestBody("application/json".toMediaType()))
            .build()
        client.newCall(unauthorized).execute().use { res ->
            assertEquals(401, res.code)
        }

        val authorized = Request.Builder()
            .url("$baseUrl/v1/audio/speech")
            .header("Authorization", "Bearer 4829")
            .post(payload.toRequestBody("application/json".toMediaType()))
            .build()
        client.newCall(authorized).execute().use { res ->
            assertEquals(200, res.code)
            assertEquals("audio/wav", res.header("Content-Type"))
            val bytes = res.body!!.bytes()
            assertEquals("RIFF", String(bytes, 0, 4, Charsets.US_ASCII))
        }
    }

    @Test
    fun supportsLegadoGetEndpointAndMaxCharGuard() {
        client.newCall(Request.Builder().url("$baseUrl/tts?text=hello&key=4829").get().build()).execute().use { res ->
            assertEquals(200, res.code)
        }
        val tooLong = "a".repeat(80)
        client.newCall(Request.Builder().url("$baseUrl/tts?text=$tooLong&key=4829").get().build()).execute().use { res ->
            assertEquals(400, res.code)
        }
        val legadoJson = LanTtsHttpServer.buildLegadoTtsConfigJson("http://192.168.1.25:8765", true, "4829")
        assertTrue(legadoJson.contains("/tts?text="))
        assertTrue(legadoJson.contains("4829"))
    }
}
