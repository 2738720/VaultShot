package com.example.domain.models

import android.app.ActivityManager
import android.content.Context
import android.os.StatFs
import kotlin.math.ceil

data class DeviceCapabilityReport(
    val totalRamBytes: Long,
    val detectedRamGb: Int,
    val freeStorageBytes: Long,
    val recommendedModel: LocalModelSpec,
    val hasEnoughStorageForRecommended: Boolean
) {
    val freeStorageLabel: String
        get() = ModelCatalog.formatBytes(freeStorageBytes)

    val headlineSummary: String
        get() = "Detected ${detectedRamGb} GB RAM — Recommended: ${recommendedModel.shortName} (${recommendedModel.sizeLabel})"
}

class DeviceCapabilityDetector(private val context: Context) {

    fun detect(): DeviceCapabilityReport {
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(memInfo)

        val totalRamBytes = memInfo.totalMem
        val rawGb = totalRamBytes.toDouble() / (1024.0 * 1024.0 * 1024.0)
        // Android reports slightly less than marketed RAM (e.g. ~3.6-3.9 GB on a 4 GB phone)
        val detectedRamGb = when {
            rawGb < 2.5 -> 2
            rawGb < 3.4 -> 3
            rawGb < 5.0 -> 4
            rawGb < 7.0 -> 6
            rawGb < 9.2 -> 8
            rawGb < 11.2 -> 10
            else -> ceil(rawGb).toInt()
        }

        val freeStorageBytes = runCatching {
            val statFs = StatFs(context.filesDir.absolutePath)
            statFs.availableBytes
        }.getOrDefault(0L)

        val recommended = when {
            detectedRamGb >= 10 -> ModelCatalog.QWEN3_4B
            detectedRamGb >= 8 -> ModelCatalog.GEMMA4_E2B
            detectedRamGb >= 6 -> ModelCatalog.QWEN3_1_7B
            detectedRamGb >= 4 -> ModelCatalog.QWEN3_0_6B
            else -> ModelCatalog.LFM25_450M
        }

        val safetyBufferBytes = 150L * 1024L * 1024L
        val hasEnoughStorage = freeStorageBytes >= (recommended.expectedBytes + safetyBufferBytes)

        return DeviceCapabilityReport(
            totalRamBytes = totalRamBytes,
            detectedRamGb = detectedRamGb,
            freeStorageBytes = freeStorageBytes,
            recommendedModel = recommended,
            hasEnoughStorageForRecommended = hasEnoughStorage
        )
    }

    fun isLowRamDevice(): Boolean {
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(memInfo)
        val rawGb = memInfo.totalMem.toDouble() / (1024.0 * 1024.0 * 1024.0)
        // Android reports ~3.6–4.0 GB on 4 GB devices; anything under 5.0 GB is <= 4 GB tier.
        return rawGb < 5.0
    }

    fun exceedsDeviceRam(model: LocalModelSpec, detectedRamGb: Int): Boolean {
        return model.minRamGb > detectedRamGb
    }
}
