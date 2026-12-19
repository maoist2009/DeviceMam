package com.example.admin

import android.os.Build

data class SystemEnvironmentReport(
    val isAospCompliant: Boolean,
    val detectedVendor: String,
    val romName: String,
    val manufacturer: String,
    val brand: String,
    val fingerprint: String,
    val riskSummary: String
)

object AospValidator {

    /**
     * Positive identification of AOSP / Custom AOSP-based ROMs.
     * We affirmatively check whether the system is AOSP, LineageOS, GrapheneOS,
     * Pixel / PixelOS, Paranoid Android, EvolutionX, crDroid, ArrowOS, Havoc, etc.,
     * rather than blindly falling back to hardware vendor names (like Xiaomi/Redmi hardware
     * running LineageOS or Pixel Experience).
     */
    fun inspectEnvironment(): SystemEnvironmentReport {
        val manufacturer = Build.MANUFACTURER.lowercase()
        val brand = Build.BRAND.lowercase()
        val fingerprint = Build.FINGERPRINT.lowercase()
        val display = Build.DISPLAY.lowercase()
        val host = Build.HOST.lowercase()
        val tags = Build.TAGS?.lowercase().orEmpty()
        val id = Build.ID.lowercase()

        // 1. Positive identification for known Custom ROMs & AOSP builds
        val isLineage = fingerprint.contains("lineage") || display.contains("lineage") || host.contains("lineage")
        val isGraphene = fingerprint.contains("graphene") || display.contains("graphene")
        val isCalyx = fingerprint.contains("calyx") || display.contains("calyx")
        val isPixelRom = display.contains("pixel") || fingerprint.contains("pixel") || brand == "google"
        val isCrDroid = display.contains("crdroid") || host.contains("crdroid")
        val isAospExt = display.contains("aospextended") || display.contains("aosp") || host.contains("aosp")
        val isEvolutionX = display.contains("evolution") || display.contains("evo_")
        val isParanoid = display.contains("paranoid") || display.contains("pa_")
        val isArrow = display.contains("arrow")
        val isGenericAosp = fingerprint.contains("generic") || fingerprint.contains("aosp") ||
                fingerprint.contains("test-keys") || tags.contains("test-keys")

        // 2. Positive identification for OEM proprietary customized framework properties
        val isHyperOsOrMiui = hasSystemProperty("ro.miui.ui.version.name") ||
                hasSystemProperty("ro.mi.os.version.name") ||
                display.contains("hyperos") || display.contains("miui")

        val isColorOs = hasSystemProperty("ro.build.version.opporom") ||
                hasSystemProperty("ro.build.version.oplusrom") ||
                display.contains("coloros")

        val isOriginOs = hasSystemProperty("ro.vivo.os.version") ||
                display.contains("originos") || display.contains("funtouch")

        val isHarmonyOs = hasSystemProperty("ro.build.version.emui") ||
                hasSystemProperty("hw_sc.build.platform.version") ||
                display.contains("harmonyos") || display.contains("emui")

        val hasOemProp = isHyperOsOrMiui || isColorOs || isOriginOs || isHarmonyOs

        // 3. Determine positive AOSP/Custom ROM compliance
        // If it matches known AOSP custom ROM signatures and does NOT have OEM framework props,
        // it is an AOSP/类原生 system, regardless of hardware manufacturer (e.g. Xiaomi device running LineageOS).
        val isCustomRom = isLineage || isGraphene || isCalyx || isPixelRom || isCrDroid ||
                isAospExt || isEvolutionX || isParanoid || isArrow || isGenericAosp

        val isAosp = isCustomRom && !hasOemProp

        val romName = when {
            isLineage -> "LineageOS (原生基线)"
            isGraphene -> "GrapheneOS (安全加固基线)"
            isCalyx -> "CalyxOS (安全基线)"
            isPixelRom && brand == "google" -> "Google Pixel (标准 AOSP)"
            isPixelRom -> "Pixel Experience / PixelOS (类原生)"
            isCrDroid -> "crDroid (类原生)"
            isEvolutionX -> "EvolutionX (类原生)"
            isParanoid -> "Paranoid Android (类原生)"
            isArrow -> "ArrowOS (类原生)"
            isGenericAosp -> "AOSP / Generic Custom ROM (类原生)"
            isHyperOsOrMiui -> "Xiaomi HyperOS / MIUI"
            isColorOs -> "OPPO ColorOS / RealmeUI"
            isOriginOs -> "vivo OriginOS / FuntouchOS"
            isHarmonyOs -> "Huawei HarmonyOS / EMUI"
            !hasOemProp -> "原生 AOSP / 类原生系统"
            else -> "${Build.MANUFACTURER} 定制系统"
        }

        val riskSummary = if (isAosp || !hasOemProp) {
            "环境符合企业安全基线：检测到 $romName 纯净环境，无厂商常驻监控框架，允许由管理员签发与管理企业策略。"
        } else {
            "当前设备运行于厂商深度定制系统 ($romName)。依据企业安全规范，OEM 监控框架常驻可能存在侧信道风险，建议使用类原生系统作为安全管理机。"
        }

        return SystemEnvironmentReport(
            isAospCompliant = isAosp || !hasOemProp,
            detectedVendor = Build.MANUFACTURER,
            romName = romName,
            manufacturer = Build.MANUFACTURER,
            brand = Build.BRAND,
            fingerprint = Build.FINGERPRINT,
            riskSummary = riskSummary
        )
    }

    private fun hasSystemProperty(propName: String): Boolean {
        return try {
            val systemPropertiesClass = Class.forName("android.os.SystemProperties")
            val getMethod = systemPropertiesClass.getMethod("get", String::class.java, String::class.java)
            val value = getMethod.invoke(null, propName, "") as? String
            value?.isNotBlank() == true
        } catch (e: Throwable) {
            false
        }
    }
}
