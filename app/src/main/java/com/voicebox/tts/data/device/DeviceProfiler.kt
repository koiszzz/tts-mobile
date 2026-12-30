package com.voicebox.tts.data.device

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.StatFs
import kotlin.math.roundToInt

data class DeviceSpecs(
    val totalRamMb: Int,
    val availableRamMb: Int,
    val supportedAbis: List<String>,
    val availableStorageBytes: Long,
    val cpuCoreCount: Int,
    val supportsNnapi: Boolean
) {
    val primaryAbi: String
        get() = supportedAbis.firstOrNull() ?: "arm64-v8a"

    val totalRamDisplay: String
        get() {
            val gb = (totalRamMb / 1024.0).roundToInt().coerceAtLeast(1)
            return "$gb GB"
        }

    val recommendedTierLabel: String
        get() = when {
            totalRamMb >= 7000 -> "流畅运行 INT4/INT8"
            totalRamMb >= 5000 -> "推荐 INT4 / 轻 INT8"
            totalRamMb >= 3000 -> "推荐超轻 / INT4"
            else -> "仅建议超轻模型"
        }
}

class DeviceProfiler(private val context: Context) {

    fun inspect(): DeviceSpecs {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(memInfo)

        val totalRamMb = if (memInfo.totalMem > 0L) (memInfo.totalMem / (1024L * 1024L)).toInt() else 6144
        val availRamMb = if (memInfo.availMem > 0L) (memInfo.availMem / (1024L * 1024L)).toInt() else 3072

        val storageBytes = runCatching {
            val stat = StatFs(context.filesDir.absolutePath)
            stat.availableBlocksLong * stat.blockSizeLong
        }.getOrDefault(0L)

        return DeviceSpecs(
            totalRamMb = totalRamMb,
            availableRamMb = availRamMb,
            supportedAbis = Build.SUPPORTED_ABIS?.toList() ?: listOf("arm64-v8a"),
            availableStorageBytes = storageBytes,
            cpuCoreCount = Runtime.getRuntime().availableProcessors().coerceAtLeast(2),
            supportsNnapi = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
        )
    }
}
