package com.voicebox.tts.ui.components

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.voicebox.tts.ui.theme.OutlineHairline
import com.voicebox.tts.ui.theme.SurfaceLowest

@Composable
fun QrCodeImage(
    content: String,
    size: Dp = 104.dp,
    modifier: Modifier = Modifier
) {
    val bitmap: ImageBitmap? = remember(content) {
        generateQrBitmap(content, 280)?.asImageBitmap()
    }
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(8.dp))
            .background(SurfaceLowest)
            .border(1.dp, OutlineHairline, RoundedCornerShape(8.dp))
            .padding(6.dp),
        contentAlignment = Alignment.Center
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap,
                contentDescription = "局域网访问二维码",
                modifier = Modifier.size(size - 12.dp)
            )
        }
    }
}

private fun generateQrBitmap(content: String, pixels: Int): Bitmap? {
    return runCatching {
        val hints = mapOf(EncodeHintType.MARGIN to 1)
        val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, pixels, pixels, hints)
        val bmp = Bitmap.createBitmap(pixels, pixels, Bitmap.Config.ARGB_8888)
        for (x in 0 until pixels) {
            for (y in 0 until pixels) {
                bmp.setPixel(x, y, if (matrix[x, y]) AndroidColor.rgb(24, 29, 26) else AndroidColor.WHITE)
            }
        }
        bmp
    }.getOrNull()
}
