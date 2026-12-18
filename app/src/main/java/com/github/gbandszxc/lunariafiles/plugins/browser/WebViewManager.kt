package com.github.gbandszxc.lunariafiles.plugins.browser

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.os.Build
import android.provider.Settings
import androidx.core.content.pm.PackageInfoCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.github.gbandszxc.lunariafiles.browser.BrowserContracts
import com.github.gbandszxc.lunariafiles.data.FileItem
import com.github.gbandszxc.lunariafiles.data.FileSource
import com.github.gbandszxc.lunariafiles.data.LocalFileSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/**
 * 系统 WebView 内核健康等级分类。
 */
internal enum class WebViewHealth(val label: String) {
    Modern("内核较新"),
    Aging("内核偏旧"),
    Outdated("内核过旧"),
    Missing("未检测到"),
}

/**
 * 候选 WebView 安装包校验结论。
 */
internal enum class WebViewCandidateVerdict(val label: String) {
    CanOverwrite("可直接覆盖升级"),
    CanSwitchProvider("可安装后切换"),
    SignatureMismatch("签名不一致"),
    DowngradeOrSame("版本未高于当前"),
    InvalidArchive("安装包无效"),
}

/**
 * 单个 WebViewFeature 能力检测项元数据。
 */
internal data class WebViewFeatureItem(
    val flag: String,
    val label: String,
    val description: String,
)

/**
 * 当前设备系统 WebView 内核诊断报告。
 */
internal data class WebViewDiagnostics(
    val packageName: String?,
    val versionName: String?,
    val versionCode: Long,
    val majorVersion: Int?,
    val healthLevel: WebViewHealth,
    val primaryAbi: String,
    val signatureSha256: String?,
    val upgradabilitySummary: String,
    val canDirectOverwrite: Boolean,
    val supportedFeatures: List<String>,
    val isGoogleOfficial: Boolean = false,
)

/**
 * 候选安装包（APK / APKS / APKM / XAPK）与当前系统 WebView 的兼容性检查结果。
 */
internal data class WebViewCandidateInspection(
    val fileName: String,
    val packageName: String?,
    val appLabel: String?,
    val versionName: String?,
    val versionCode: Long?,
    val majorVersion: Int?,
    val signatureSha256: String?,
    val supportedAbis: List<String>,
    val abiCompatible: Boolean,
    val verdict: WebViewCandidateVerdict,
    val title: String,
    val detail: String,
)

internal val webViewCheckedFeatures: List<WebViewFeatureItem> = listOf(
    WebViewFeatureItem(
        flag = WebViewFeature.DOCUMENT_START_SCRIPT,
        label = "文档启动脚本注入",
        description = "在页面加载早期注入电视遥控适配与去广告脚本。",
    ),
    WebViewFeatureItem(
        flag = WebViewFeature.WEB_MESSAGE_LISTENER,
        label = "双向消息通信通道",
        description = "支持网页与原生播放器、下载器之间低开销安全通信。",
    ),
    WebViewFeatureItem(
        flag = WebViewFeature.FORCE_DARK,
        label = "强制深色模式",
        description = "旧版 WebView 对浅色网页应用深色反色渲染。",
    ),
    WebViewFeatureItem(
        flag = WebViewFeature.ALGORITHMIC_DARKENING,
        label = "算法深色渲染",
        description = "现代 Chromium 内核智能深色主题适配。",
    ),
    WebViewFeatureItem(
        flag = WebViewFeature.SAFE_BROWSING_ENABLE,
        label = "安全浏览防护",
        description = "支持系统级恶意网页与钓鱼拦截能力。",
    ),
    WebViewFeatureItem(
        flag = WebViewFeature.MULTI_PROCESS,
        label = "多进程渲染查询",
        description = "支持查询沙盒渲染进程与崩溃恢复状态。",
    ),
    WebViewFeatureItem(
        flag = WebViewFeature.USER_AGENT_METADATA,
        label = "UA Client Hints 伪装同步",
        description = "支持将 Sec-CH-UA 品牌与平台字段同步为标准 Chrome 浏览器，移除 WebView 特征。",
    ),
    WebViewFeatureItem(
        flag = WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST,
        label = "隐藏应用包名请求头",
        description = "支持抑制 X-Requested-With 请求头，防止站点识别宿主应用包名。",
    ),
)

private val googleWebViewPackages = setOf(
    "com.google.android.webview",
    "com.android.chrome",
    "com.chrome.beta",
    "com.chrome.dev",
    "com.chrome.canary",
)

private val packageExtensions = setOf("apk", "apks", "apkm", "xapk")
private val bundleExtensions = setOf("apks", "apkm", "xapk")
private const val INSPECT_CACHE_DIR = "webview-inspect"
private const val UPLOAD_CACHE_DIR = "webview-upload"
private const val WEBVIEW_DATA_SUFFIX_DIR = "app_webview_browser"
private const val WEBVIEW_DEFAULT_DATA_DIR = "app_webview"

internal fun parseWebViewMajorVersion(versionName: String?): Int? =
    versionName?.trim()?.substringBefore('.')?.toIntOrNull()

internal fun classifyWebViewHealth(packageName: String?, majorVersion: Int?): WebViewHealth = when {
    packageName.isNullOrBlank() -> WebViewHealth.Missing
    majorVersion == null -> WebViewHealth.Outdated
    majorVersion >= 110 -> WebViewHealth.Modern
    majorVersion in 85..109 -> WebViewHealth.Aging
    else -> WebViewHealth.Outdated
}

/**
 * 采集当前设备系统 WebView 提供方信息、签名指纹、特性支持度及可升级性诊断。
 */
internal suspend fun inspectWebView(context: Context): WebViewDiagnostics = withContext(Dispatchers.IO) {
    val appContext = context.applicationContext
    val primaryAbi = Build.SUPPORTED_ABIS.firstOrNull().orEmpty()
    val currentPkg = runCatching { WebViewCompat.getCurrentWebViewPackage(appContext) }.getOrNull()
    if (currentPkg == null) {
        return@withContext WebViewDiagnostics(
            packageName = null,
            versionName = null,
            versionCode = 0L,
            majorVersion = null,
            healthLevel = WebViewHealth.Missing,
            primaryAbi = primaryAbi,
            signatureSha256 = null,
            upgradabilitySummary = "未检测到系统 WebView 实现，可尝试安装适配本机架构（${primaryAbi.ifBlank { "未知" }}）的 WebView 安装包。",
            canDirectOverwrite = false,
            supportedFeatures = emptyList(),
            isGoogleOfficial = false,
        )
    }

    val pm = appContext.packageManager
    val packageName = currentPkg.packageName
    val versionName = currentPkg.versionName
    val versionCode = PackageInfoCompat.getLongVersionCode(currentPkg)
    val majorVersion = parseWebViewMajorVersion(versionName)
    val health = classifyWebViewHealth(packageName, majorVersion)

    val detailedInfo = runCatching { getInstalledPackageWithSigning(pm, packageName) }.getOrNull()
        ?: currentPkg.applicationInfo?.sourceDir?.let { sourceDir ->
            runCatching { getArchivePackageInfo(pm, sourceDir, includeMetaData = false) }.getOrNull()
        }
    val signatureSha256 = detailedInfo?.let(::extractSignatureSha256)

    val isGooglePackage = isGoogleWebViewPackage(packageName)
    val isAospOemLock = packageName == "com.android.webview"
    val canDirectOverwrite = isGooglePackage && !isAospOemLock

    val upgradabilitySummary = when {
        canDirectOverwrite ->
            "当前为 Google 官方组件（$packageName），同签名更高版本的官方安装包可直接覆盖升级。"
        isAospOemLock ->
            "当前为系统/厂商内置 AOSP WebView（$packageName），通常绑定系统签名。仅同签名包可直接覆盖，也可安装其他 WebView 后通过系统设置切换实现。"
        else ->
            "当前为定制 WebView 实现（$packageName），仅同签名安装包可直接覆盖；若需更换内核，可安装官方 WebView 后在系统设置中切换。"
    }

    val supportedFeatures = webViewCheckedFeatures.mapNotNull { item ->
        val supported = runCatching { WebViewFeature.isFeatureSupported(item.flag) }.getOrDefault(false)
        if (supported) item.flag else null
    }

    WebViewDiagnostics(
        packageName = packageName,
        versionName = versionName,
        versionCode = versionCode,
        majorVersion = majorVersion,
        healthLevel = health,
        primaryAbi = primaryAbi,
        signatureSha256 = signatureSha256,
        upgradabilitySummary = upgradabilitySummary,
        canDirectOverwrite = canDirectOverwrite,
        supportedFeatures = supportedFeatures,
        isGoogleOfficial = isGooglePackage,
    )
}

/**
 * 检查本地安装包文件（支持 `.apk` 与 `.apks/.apkm/.xapk` 分包压缩档）。
 */
internal suspend fun inspectWebViewArchiveFile(
    context: Context,
    file: File,
): WebViewCandidateInspection = inspectArchiveInternal(context, file, displayName = file.name)

/**
 * 检查任意文件源（本机或 SMB）中的候选 WebView 安装包，确保临时缓存文件用后清理。
 */
internal suspend fun inspectWebViewPackageItem(
    context: Context,
    source: FileSource,
    item: FileItem,
): WebViewCandidateInspection {
    if (source is LocalFileSource) {
        val localFile = withContext(Dispatchers.IO) { source.resolveExistingFile(item.handle.path) }
        return inspectArchiveInternal(context, localFile, displayName = item.name)
    }

    val ext = item.name.substringAfterLast('.', "").lowercase(Locale.ROOT)
    if (ext !in packageExtensions) {
        return invalidArchiveInspection(item.name, "不支持的安装包格式：.${ext.ifEmpty { "未知" }}")
    }

    val cacheDir = File(context.cacheDir, INSPECT_CACHE_DIR).apply { mkdirs() }
    val tempFile = File(cacheDir, "remote-${UUID.randomUUID()}.$ext")
    return try {
        source.copyTo(item.handle.path, tempFile)
        currentCoroutineContext().ensureActive()
        inspectArchiveInternal(context, tempFile, displayName = item.name)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        invalidArchiveInspection(
            item.name,
            error.message?.takeIf(String::isNotBlank) ?: "无法读取远程安装包，请检查网络连接后重试。",
        )
    } finally {
        withContext(Dispatchers.IO) { tempFile.delete() }
    }
}

/**
 * 安全打开 Android 系统 WebView 实现选择页面；部分电视 ROM 移除该界面时返回 false。
 */
internal fun openSystemWebViewSettings(context: Context): Boolean {
    val intent = Intent(Settings.ACTION_WEBVIEW_SETTINGS).apply {
        if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    return try {
        context.startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }
}

/**
 * 安全清理 `:browser` 独立进程的 WebView 数据目录与相关临时缓存，
 * 并向运行中的浏览器进程发出清理通知；不在主进程构造 WebView 或访问 CookieManager。
 */
internal suspend fun clearBrowserData(context: Context) {
    val appContext = context.applicationContext
    withContext(Dispatchers.IO) {
        val dataDir = appContext.dataDir
        listOf(
            File(dataDir, WEBVIEW_DATA_SUFFIX_DIR),
            File(dataDir, WEBVIEW_DEFAULT_DATA_DIR),
        ).forEach { dir ->
            if (dir.exists()) {
                runCatching { dir.deleteRecursively() }
            }
        }
        val cache = appContext.cacheDir
        cache.listFiles()?.forEach { child ->
            val name = child.name
            if (name.startsWith("browser") ||
                name == UPLOAD_CACHE_DIR ||
                name == INSPECT_CACHE_DIR ||
                name == "WebView"
            ) {
                runCatching { child.deleteRecursively() }
            }
        }
    }
    runCatching {
        appContext.sendBroadcast(
            Intent(BrowserContracts.ACTION_CLEAR_WEBVIEW_DATA).setPackage(appContext.packageName),
        )
    }
}

private suspend fun inspectArchiveInternal(
    context: Context,
    file: File,
    displayName: String,
): WebViewCandidateInspection = withContext(Dispatchers.IO) {
    val ext = displayName.substringAfterLast('.', "").lowercase(Locale.ROOT)
    if (!file.isFile || ext !in packageExtensions) {
        return@withContext invalidArchiveInspection(displayName, "文件不存在或不是有效的 APK / APKS / APKM / XAPK 安装包。")
    }

    val appContext = context.applicationContext
    val pm = appContext.packageManager
    val current = inspectWebView(appContext)

    var extractedApk: File? = null
    try {
        val bundleAbis = linkedSetOf<String>()
        val targetApk: File = if (ext in bundleExtensions) {
            ZipFile(file).use { zip ->
                val entries = zip.entries().asSequence().filterNot { it.isDirectory }.toList()
                if (entries.any { it.name.endsWith(".obb", ignoreCase = true) }) {
                    return@withContext invalidArchiveInspection(displayName, "该安装包含有 OBB 数据，无法作为系统 WebView 安装。")
                }
                val apkEntries = entries.filter { it.name.endsWith(".apk", ignoreCase = true) }
                if (apkEntries.isEmpty()) {
                    return@withContext invalidArchiveInspection(displayName, "分包压缩档内未找到任何 APK 文件。")
                }
                apkEntries.forEach { entry -> detectSplitAbi(entry.name)?.let(bundleAbis::add) }
                val baseEntry = selectBaseApkEntry(apkEntries)
                val cacheDir = File(appContext.cacheDir, INSPECT_CACHE_DIR).apply { mkdirs() }
                val temp = File(cacheDir, "base-${UUID.randomUUID()}.apk")
                extractedApk = temp
                zip.getInputStream(baseEntry).use { input ->
                    temp.outputStream().use { output -> input.copyTo(output) }
                }
                temp
            }
        } else {
            file
        }

        currentCoroutineContext().ensureActive()
        val archiveInfo = getArchivePackageInfo(pm, targetApk.absolutePath, includeMetaData = true)
            ?: return@withContext invalidArchiveInspection(displayName, "无法解析 APK 清单或文件已损坏。")
        val pkgName = archiveInfo.packageName?.takeIf(String::isNotBlank)
            ?: return@withContext invalidArchiveInspection(displayName, "安装包缺少有效包名信息。")

        archiveInfo.applicationInfo?.apply {
            sourceDir = targetApk.absolutePath
            publicSourceDir = targetApk.absolutePath
        }
        val appLabel = runCatching {
            archiveInfo.applicationInfo?.loadLabel(pm)?.toString()?.takeIf(String::isNotBlank)
        }.getOrNull()
        val versionName = archiveInfo.versionName
        val versionCode = PackageInfoCompat.getLongVersionCode(archiveInfo)
        val majorVersion = parseWebViewMajorVersion(versionName)
        val candidateSig = extractSignatureSha256(archiveInfo)

        val apkNativeAbis = readApkNativeAbis(targetApk)
        val combinedAbis = (bundleAbis + apkNativeAbis).toList()
        val deviceAbis = Build.SUPPORTED_ABIS.toSet()
        val abiCompatible = combinedAbis.isEmpty() || combinedAbis.any { it in deviceAbis }
        val looksLikeWebView = isLikelyWebViewPackage(pkgName, archiveInfo)

        val (verdict, title, detail) = evaluateCandidate(
            current = current,
            candidatePkg = pkgName,
            candidateVersionName = versionName,
            candidateVersionCode = versionCode,
            candidateSig = candidateSig,
            combinedAbis = combinedAbis,
            abiCompatible = abiCompatible,
            looksLikeWebView = looksLikeWebView,
        )

        WebViewCandidateInspection(
            fileName = displayName,
            packageName = pkgName,
            appLabel = appLabel,
            versionName = versionName,
            versionCode = versionCode,
            majorVersion = majorVersion,
            signatureSha256 = candidateSig,
            supportedAbis = combinedAbis,
            abiCompatible = abiCompatible,
            verdict = verdict,
            title = title,
            detail = detail,
        )
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        invalidArchiveInspection(displayName, "读取或解压安装包失败，文件可能已损坏。")
    } finally {
        extractedApk?.delete()
    }
}

private fun evaluateCandidate(
    current: WebViewDiagnostics,
    candidatePkg: String,
    candidateVersionName: String?,
    candidateVersionCode: Long,
    candidateSig: String?,
    combinedAbis: List<String>,
    abiCompatible: Boolean,
    looksLikeWebView: Boolean,
): Triple<WebViewCandidateVerdict, String, String> {
    val candidateVersionText = "${candidateVersionName ?: "未知版本"} ($candidateVersionCode)"
    val currentVersionText = "${current.versionName ?: "未知版本"} (${current.versionCode})"
    val abiWarning = if (!abiCompatible) {
        " 注意：安装包包含的架构（${combinedAbis.joinToString()}）与设备支持架构（${Build.SUPPORTED_ABIS.joinToString()}）不匹配，极可能无法安装。"
    } else {
        ""
    }
    val nonWebViewHint = if (!looksLikeWebView) {
        " 注意：包名 $candidatePkg 未包含标准 WebView 标识，请确认该安装包确实用于提供系统 WebView。"
    } else {
        ""
    }

    if (current.packageName == null) {
        return Triple(
            WebViewCandidateVerdict.CanSwitchProvider,
            "可尝试安装为系统 WebView",
            "当前未检测到系统 WebView，可尝试安装 $candidatePkg（$candidateVersionText）。$abiWarning$nonWebViewHint".trim(),
        )
    }

    if (candidatePkg == current.packageName) {
        if (current.signatureSha256 != null && candidateSig != null && current.signatureSha256 != candidateSig) {
            return Triple(
                WebViewCandidateVerdict.SignatureMismatch,
                "签名不一致，无法直接覆盖",
                "安装包（$candidatePkg）与当前系统 WebView 签名不一致，Android 系统会拒绝覆盖安装。请更换同签名官方包或先安装其他包名的 WebView 实现。$abiWarning",
            )
        }
        if (candidateVersionCode <= current.versionCode) {
            return Triple(
                WebViewCandidateVerdict.DowngradeOrSame,
                "版本未高于当前系统 WebView",
                "安装包版本 $candidateVersionText 不高于当前版本 $currentVersionText，Android 通常不允许降级覆盖。$abiWarning",
            )
        }
        val sigNote = if (current.signatureSha256 == null) {
            "（受系统可见性限制未能读取当前签名，如系统提示冲突请更换同签名包。）"
        } else {
            "包名与签名完全匹配。"
        }
        return Triple(
            WebViewCandidateVerdict.CanOverwrite,
            "可直接覆盖升级",
            "可从 $currentVersionText 直接升级至 $candidateVersionText。$sigNote$abiWarning",
        )
    }

    return Triple(
        WebViewCandidateVerdict.CanSwitchProvider,
        "包名不同，可安装后切换实现",
        "当前系统 WebView 为 ${current.packageName}，安装包为 $candidatePkg（$candidateVersionText）。安装后需前往「切换系统 WebView 实现」选中新内核（部分锁定内置包名的电视 ROM 可能不支持切换）。$abiWarning$nonWebViewHint".trim(),
    )
}

private fun invalidArchiveInspection(fileName: String, reason: String): WebViewCandidateInspection =
    WebViewCandidateInspection(
        fileName = fileName,
        packageName = null,
        appLabel = null,
        versionName = null,
        versionCode = null,
        majorVersion = null,
        signatureSha256 = null,
        supportedAbis = emptyList(),
        abiCompatible = false,
        verdict = WebViewCandidateVerdict.InvalidArchive,
        title = "无法识别安装包",
        detail = reason,
    )

private fun selectBaseApkEntry(apkEntries: List<ZipEntry>): ZipEntry {
    fun fileNameOf(entry: ZipEntry): String = entry.name.substringAfterLast('/')
    return apkEntries.firstOrNull { fileNameOf(it).equals("base.apk", ignoreCase = true) }
        ?: apkEntries.firstOrNull { fileNameOf(it).equals("base-master.apk", ignoreCase = true) }
        ?: apkEntries.firstOrNull {
            val name = fileNameOf(it).lowercase(Locale.ROOT)
            !name.startsWith("split_") && !name.startsWith("config.")
        }
        ?: apkEntries.first()
}

private fun readApkNativeAbis(apkFile: File): List<String> = runCatching {
    ZipFile(apkFile).use { zip ->
        val abis = linkedSetOf<String>()
        val entries = zip.entries()
        while (entries.hasMoreElements()) {
            val entry = entries.nextElement()
            if (entry.isDirectory) continue
            val name = entry.name
            if (name.startsWith("lib/") && name.count { it == '/' } >= 2) {
                val abi = name.removePrefix("lib/").substringBefore('/')
                if (abi.isNotBlank()) abis.add(abi)
            }
        }
        abis.toList()
    }
}.getOrDefault(emptyList())

private fun detectSplitAbi(entryName: String): String? {
    val lower = entryName.substringAfterLast('/').lowercase(Locale.ROOT)
    if (!lower.endsWith(".apk")) return null
    return when {
        "arm64_v8a" in lower || "arm64-v8a" in lower -> "arm64-v8a"
        "armeabi_v7a" in lower || "armeabi-v7a" in lower -> "armeabi-v7a"
        "x86_64" in lower -> "x86_64"
        "x86" in lower -> "x86"
        "armeabi" in lower -> "armeabi"
        else -> null
    }
}

private fun isGoogleWebViewPackage(packageName: String): Boolean =
    packageName in googleWebViewPackages || packageName.startsWith("com.google.android.webview.")

private fun isLikelyWebViewPackage(packageName: String, info: PackageInfo): Boolean {
    if (isGoogleWebViewPackage(packageName) || packageName == "com.android.webview") return true
    if ("webview" in packageName.lowercase(Locale.ROOT)) return true
    val metaData = info.applicationInfo?.metaData
    return metaData?.containsKey("com.android.webview.WebViewLibrary") == true ||
        metaData?.containsKey("com.android.webview.WebViewDonorPackage") == true
}

private fun getInstalledPackageWithSigning(pm: PackageManager, packageName: String): PackageInfo {
    val flags = signingPackageFlags()
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(flags.toLong()))
    } else {
        @Suppress("DEPRECATION")
        pm.getPackageInfo(packageName, flags)
    }
}

private fun getArchivePackageInfo(pm: PackageManager, archivePath: String, includeMetaData: Boolean): PackageInfo? {
    val flags = signingPackageFlags() or if (includeMetaData) PackageManager.GET_META_DATA else 0
    val primary = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        pm.getPackageArchiveInfo(archivePath, PackageManager.PackageInfoFlags.of(flags.toLong()))
    } else {
        @Suppress("DEPRECATION")
        pm.getPackageArchiveInfo(archivePath, flags)
    }
    if (primary != null && hasAnySignature(primary)) return primary
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        @Suppress("DEPRECATION")
        val legacyFlags = PackageManager.GET_SIGNATURES or if (includeMetaData) PackageManager.GET_META_DATA else 0
        @Suppress("DEPRECATION")
        val fallback = pm.getPackageArchiveInfo(archivePath, legacyFlags)
        if (fallback != null) return fallback
    }
    return primary
}

private fun signingPackageFlags(): Int =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        PackageManager.GET_SIGNING_CERTIFICATES
    } else {
        @Suppress("DEPRECATION")
        PackageManager.GET_SIGNATURES
    }

private fun hasAnySignature(info: PackageInfo): Boolean {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        val signingInfo = info.signingInfo
        if (signingInfo != null) {
            val certs = if (signingInfo.hasMultipleSigners()) signingInfo.apkContentsSigners else signingInfo.signingCertificateHistory
            if (!certs.isNullOrEmpty()) return true
        }
    }
    @Suppress("DEPRECATION")
    return !info.signatures.isNullOrEmpty()
}

private fun extractSignatureSha256(info: PackageInfo): String? {
    val certs: Array<Signature>? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        val signingInfo = info.signingInfo
        when {
            signingInfo == null -> @Suppress("DEPRECATION") info.signatures
            signingInfo.hasMultipleSigners() -> signingInfo.apkContentsSigners
            else -> signingInfo.apkContentsSigners?.takeIf { it.isNotEmpty() }
                ?: signingInfo.signingCertificateHistory?.takeIf { it.isNotEmpty() }
        }
    } else {
        @Suppress("DEPRECATION")
        info.signatures
    }
    val digests = certs.orEmpty()
        .map { sha256Hex(it.toByteArray()) }
        .distinct()
        .sorted()
    return digests.takeIf { it.isNotEmpty() }?.joinToString(",")
}

private fun sha256Hex(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256")
        .digest(bytes)
        .joinToString(":") { "%02X".format(Locale.ROOT, it) }
