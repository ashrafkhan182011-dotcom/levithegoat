package com.levi.goat

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import java.io.File

enum class CheckStatus { PASS, WARN, FAIL }

data class ScanCheck(
    val name: String,
    val status: CheckStatus,
    val evidence: String
)

data class InstalledApp(
    val label: String,
    val packageName: String,
    val sensitive: Boolean
)

data class ScanResult(
    val checks: List<ScanCheck>,
    val apps: List<InstalledApp>
) {
    val failCount: Int
        get() = checks.count { it.status == CheckStatus.FAIL }

    val warnCount: Int
        get() = checks.count { it.status == CheckStatus.WARN }
}

object Scanner {
    private val rootPackages = setOf(
        "com.topjohnwu.magisk",
        "io.github.vvb2060.magisk",
        "me.weishu.kernelsu",
        "com.rifsxd.ksunext",
        "me.bmax.apatch",
        "eu.chainfire.supersu"
    )

    private val cheatTerms = listOf(
        "gameguardian",
        "game guardian",
        "game killer",
        "lucky patcher",
        "luckypatcher",
        "cheat",
        "aimbot",
        "injector",
        "mod menu",
        "regedit",
        "bellara"
    )

    private val sensitivePermissions = setOf(
        "android.permission.SYSTEM_ALERT_WINDOW",
        "android.permission.REQUEST_INSTALL_PACKAGES",
        "android.permission.BIND_ACCESSIBILITY_SERVICE",
        "android.permission.BIND_DEVICE_ADMIN",
        "android.permission.PACKAGE_USAGE_STATS"
    )

    fun run(context: Context): ScanResult {
        val pm = context.packageManager
        val packages = pm.getInstalledPackages(PackageManager.GET_PERMISSIONS)
            .filter { info ->
                val appInfo = info.applicationInfo
                appInfo != null &&
                    (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) == 0 &&
                    info.packageName != context.packageName
            }

        val apps = packages.map { info ->
            val label = try {
                pm.getApplicationLabel(pm.getApplicationInfo(info.packageName, 0)).toString()
            } catch (_: Exception) {
                info.packageName
            }
            val permissions = info.requestedPermissions?.toSet().orEmpty()
            InstalledApp(
                label = label,
                packageName = info.packageName,
                sensitive = permissions.any { it in sensitivePermissions }
            )
        }.sortedBy { it.label.lowercase() }

        val rootApps = apps.filter { it.packageName in rootPackages }
        val cheatMatches = apps.filter { app ->
            val text = (app.label + " " + app.packageName).lowercase()
            cheatTerms.any(text::contains)
        }

        val checks = mutableListOf<ScanCheck>()
        checks += check(
            "Root and superuser tools",
            rootApps.isEmpty(),
            if (rootApps.isEmpty()) "No known root manager packages found"
            else "Found: " + rootApps.joinToString { "${it.label} (${it.packageName})" }
        )
        checks += check(
            "Potentially suspicious apps",
            cheatMatches.isEmpty(),
            if (cheatMatches.isEmpty()) "No name-based matches found"
            else "Possible matches: " + cheatMatches.joinToString { "${it.label} (${it.packageName})" }
        )
        checks += check(
            "Apps using sensitive permissions",
            apps.count { it.sensitive } == 0,
            "${apps.count { it.sensitive }} app(s) request sensitive permissions"
        )

        val flashLocked = property("ro.boot.flash.locked")
        val verifiedBoot = property("ro.boot.verifiedbootstate")
        val unlocked = flashLocked == "0" ||
            verifiedBoot == "orange" ||
            property("ro.boot.vbmeta.device_state") == "unlocked"
        checks += ScanCheck(
            "Bootloader state",
            if (unlocked) CheckStatus.FAIL else if (
                flashLocked.isEmpty() && verifiedBoot.isEmpty()
            ) CheckStatus.WARN else CheckStatus.PASS,
            "flash.locked=${flashLocked.ifEmpty { "unknown" }}, verifiedbootstate=${
                verifiedBoot.ifEmpty { "unknown" }
            }"
        )

        val kernelVersion = File("/proc/version").takeIf { it.exists() }
            ?.readText()
            ?.lowercase()
            .orEmpty()
        val kernelMarkers = listOf("kernelsu", "ksu", "magisk").filter(kernelVersion::contains)
        checks += check(
            "Kernel modification markers",
            kernelMarkers.isEmpty(),
            if (kernelMarkers.isEmpty()) "No common markers found in /proc/version"
            else "Markers found: " + kernelMarkers.joinToString()
        )

        checks += ScanCheck(
            "Debug build",
            if (Build.TAGS.contains("test-keys")) CheckStatus.FAIL else CheckStatus.PASS,
            "Build tags: ${Build.TAGS}"
        )

        return ScanResult(checks, apps)
    }

    private fun check(name: String, ok: Boolean, evidence: String) =
        ScanCheck(
            name = name,
            status = if (ok) CheckStatus.PASS else CheckStatus.FAIL,
            evidence = evidence
        )

    private fun property(key: String): String =
        try {
            Runtime.getRuntime()
                .exec(arrayOf("getprop", key))
                .inputStream
                .bufferedReader()
                .use { it.readText().trim() }
        } catch (_: Exception) {
            ""
        }
}
