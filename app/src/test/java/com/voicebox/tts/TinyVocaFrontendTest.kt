package com.voicebox.tts

import com.voicebox.tts.engine.TinyVocaFrontend
import com.voicebox.tts.engine.TinyVocaOnnxBackend
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TinyVocaFrontendTest {

    @Test
    fun convertsToneMarkedPinyinToTone3() {
        assertEquals("ling2", TinyVocaFrontend.toneMarkedToTone3("líng,yuán,xīng"))
        assertEquals("ni3", TinyVocaFrontend.toneMarkedToTone3("nǐ"))
        assertEquals("hao3", TinyVocaFrontend.toneMarkedToTone3("hǎo"))
        assertEquals("nv3", TinyVocaFrontend.toneMarkedToTone3("nǚ"))
        assertEquals("de5", TinyVocaFrontend.toneMarkedToTone3("de"))
    }

    @Test
    fun normalizesChineseNumbersAndPunctuation() {
        val norm = TinyVocaFrontend.normalizeZhText("2026年增长15%，你好！")
        assertTrue(norm.contains("二零二六年"))
        assertTrue(norm.contains("百分之十五"))
        assertTrue(norm.endsWith("!"))
    }

    @Test
    fun appliesSplitPinyinAndMandarinToneSandhi() {
        val bu = TinyVocaFrontend.splitPinyin("bu4")
        val shi = TinyVocaFrontend.splitPinyin("shi4")
        assertNotNull(bu)
        assertNotNull(shi)
        assertEquals(Triple("b", "u", 4), bu)

        val sandhied = TinyVocaFrontend.applySandhi(
            listOf(
                TinyVocaFrontend.ZhSyllable(bu!!.first, bu.second, bu.third, '不'),
                TinyVocaFrontend.ZhSyllable(shi!!.first, shi.second, shi.third, '是')
            )
        )
        assertEquals(2, sandhied[0]!!.tone)
        assertEquals(4, sandhied[1]!!.tone)

        // 3 + 3 -> 2 + 3
        val thirdPair = TinyVocaFrontend.applySandhi(
            listOf(
                TinyVocaFrontend.ZhSyllable("n", "i", 3, '你'),
                TinyVocaFrontend.ZhSyllable("h", "ao", 3, '好')
            )
        )
        assertEquals(2, thirdPair[0]!!.tone)
        assertEquals(3, thirdPair[1]!!.tone)
    }

    @Test
    fun phonemizesZhIntoValidSymbolIds() {
        val symbols = mapOf(
            "<pad>" to 0L, "<bos>" to 1L, "<eos>" to 2L, "<sp>" to 3L, "<unk>" to 4L,
            "!" to 8L, "n" to 23L, "i2" to 104L, "h" to 27L, "ao3" to 65L
        )
        val pinyinDict = mapOf(
            '你'.code to "nǐ",
            '好'.code to "hǎo"
        )
        val res = TinyVocaFrontend.phonemizeZh("你好！", pinyinDict, symbols)
        assertEquals(1L, res.tokenIds.first()) // <bos>
        assertEquals(2L, res.tokenIds.last())  // <eos>
        assertTrue(res.tokenIds.contains(23L)) // n
        assertTrue(res.tokenIds.contains(104L)) // i2 (sandhied from i3)
        assertTrue(res.tokenIds.contains(8L))  // !
        assertEquals(res.tokenIds.size, res.stress.size)
    }

    @Test
    fun generatesSeededGaussianNoiseOfExactLength() {
        val len = 3000 * 256
        val n1 = TinyVocaOnnxBackend.generateGaussianNoise(len, 42L)
        val n2 = TinyVocaOnnxBackend.generateGaussianNoise(len, 42L)
        assertEquals(len, n1.size)
        assertEquals(n1[0], n2[0], 0f)
        assertEquals(n1[12345], n2[12345], 0f)
        assertTrue(n1.all { it.isFinite() })
    }
}
