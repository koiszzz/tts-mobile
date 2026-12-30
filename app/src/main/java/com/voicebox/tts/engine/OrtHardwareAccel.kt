package com.voicebox.tts.engine

import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtHardwareDevice
import ai.onnxruntime.OrtSession
import android.content.Context
import android.system.Os
import java.io.File

/**
 * Unified ONNX Runtime session factory with real hardware acceleration fallback chain:
 *   1. Qualcomm QNN Hexagon NPU (HTP) — via `onnxruntime-android-qnn` + `qnn-runtime` (arm64 Snapdragon)
 *   2. Android NNAPI (NPU / DSP / GPU)
 *   3. XNNPACK (ARM NEON SIMD)
 *   4. Standard ORT CPU (guaranteed fallback)
 */
object OrtHardwareAccel {

    private const val QNN_EP_NAME = "QNNExecutionProvider"
    private const val QNN_EP_LIB = "libonnxruntime_providers_qnn.so"
    private const val QNN_HTP_LIB = "libQnnHtp.so"

    @Volatile
    private var nativeLibDir: String? = null

    @Volatile
    private var qnnInitAttempted = false

    @Volatile
    private var qnnAvailable = false

    fun init(context: Context) {
        runCatching {
            val dir = context.applicationInfo?.nativeLibraryDir
            if (!dir.isNullOrBlank()) {
                nativeLibDir = dir
                Os.setenv(
                    "ADSP_LIBRARY_PATH",
                    "$dir;/vendor/dsp/cdsp;/vendor/lib/rfsa/adsp;/system/lib/rfsa/adsp;/dsp",
                    true
                )
            }
        }
    }

    @Synchronized
    fun ensureQnnRegistered(env: OrtEnvironment): Boolean {
        if (qnnInitAttempted) return qnnAvailable
        qnnInitAttempted = true
        val dir = nativeLibDir
        val libFile = if (!dir.isNullOrBlank()) File(dir, QNN_EP_LIB) else null
        val libPath = if (libFile != null && libFile.exists()) libFile.absolutePath else QNN_EP_LIB
        val registered = runCatching {
            env.registerExecutionProviderLibrary(QNN_EP_NAME, libPath)
            env.epDevices.any { it.epName.equals(QNN_EP_NAME, ignoreCase = true) }
        }.getOrDefault(false)
        qnnAvailable = registered
        return registered
    }

    fun createSession(
        env: OrtEnvironment,
        modelPath: String,
        threads: Int,
        useHardwareAccel: Boolean,
        allowQnnNpu: Boolean = true,
        allowNnapi: Boolean = true,
        allowXnnpack: Boolean = true,
        allowSpinning: Boolean = true
    ): Pair<OrtSession, String> {
        val safeThreads = threads.coerceIn(1, 6)

        if (useHardwareAccel) {
            // 1. Qualcomm QNN Hexagon NPU (HTP)
            if (allowQnnNpu && runCatching { ensureQnnRegistered(env) }.getOrDefault(false)) {
                val qnnSession = runCatching {
                    val allQnn = env.epDevices.filter { it.epName.equals(QNN_EP_NAME, ignoreCase = true) }
                    val npuOnly = allQnn.filter { it.device.type == OrtHardwareDevice.OrtHardwareDeviceType.NPU }
                    val devices = if (npuOnly.isNotEmpty()) npuOnly else allQnn
                    if (devices.isNotEmpty()) {
                        val htpFile = nativeLibDir?.let { File(it, QNN_HTP_LIB) }
                        val htpPath = if (htpFile != null && htpFile.exists()) htpFile.absolutePath else QNN_HTP_LIB
                        baseOptions(safeThreads, allowSpinning).use { opts ->
                            opts.addExecutionProvider(
                                devices,
                                mapOf(
                                    "backend_type" to "htp",
                                    "backend_path" to htpPath,
                                    "htp_performance_mode" to "burst"
                                )
                            )
                            env.createSession(modelPath, opts)
                        }
                    } else null
                }.getOrNull()
                if (qnnSession != null) {
                    return qnnSession to "QNN NPU (Hexagon)"
                }
            }

            // 2. Android NNAPI (NPU / GPU / DSP)
            if (allowNnapi) {
                val nnapiSession = runCatching {
                    baseOptions(safeThreads, allowSpinning).use { opts ->
                        opts.addNnapi()
                        env.createSession(modelPath, opts)
                    }
                }.getOrNull()
                if (nnapiSession != null) {
                    return nnapiSession to "NNAPI (NPU/GPU)"
                }
            }

            // 3. XNNPACK (ARM NEON SIMD)
            if (allowXnnpack) {
                val xnnSession = runCatching {
                    baseOptions(safeThreads, allowSpinning).use { opts ->
                        opts.addXnnpack(mapOf("intra_op_num_threads" to safeThreads.coerceIn(1, 4).toString()))
                        env.createSession(modelPath, opts)
                    }
                }.getOrNull()
                if (xnnSession != null) {
                    return xnnSession to "XNNPACK (ARM NEON)"
                }
            }
        }

        // 4. Guaranteed CPU fallback
        val cpuSession = baseOptions(safeThreads, allowSpinning).use { opts ->
            env.createSession(modelPath, opts)
        }
        return cpuSession to "CPU"
    }

    private fun baseOptions(threads: Int, allowSpinning: Boolean): OrtSession.SessionOptions {
        return OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(threads)
            setInterOpNumThreads(1)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            if (!allowSpinning) {
                addConfigEntry("session.intra_op.allow_spinning", "0")
            }
        }
    }
}
