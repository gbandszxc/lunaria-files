package com.github.gbandszxc.lunariafiles.data

import android.content.Context
import android.os.Build
import android.os.Process
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import com.github.gbandszxc.lunariafiles.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.net.URL
import javax.net.ssl.HttpsURLConnection

private const val GITHUB = "https://github.com"
private const val RELEASES = "/gbandszxc/lunaria-files/releases"
private const val VERSION = """(?:0|[1-9][0-9]{0,2})\.(?:0|[1-9][0-9]{0,2})\.(?:0|[1-9][0-9]{0,2})"""
private val releaseVersion = Regex(VERSION)
private val githubOrigin = Regex.escape(GITHUB)
private val releaseFragments = Regex("""\bsrc="(?:$githubOrigin)?$RELEASES/expanded_assets/($VERSION)"""")
private val nextPage = Regex("""<a\b(?=[^>]*\brel="next")[^>]*\bhref="(?:$githubOrigin)?($RELEASES\?page=[0-9]+)"""")

internal data class ReleaseApk(val version: String, val abi: String) {
    val fileName = "lunaria-files-release-$version-$abi.apk"
    val path = "$RELEASES/download/$version/$fileName"
}

internal val deviceReleaseAbi: String
    get() = (if (Process.is64Bit()) Build.SUPPORTED_64_BIT_ABIS else Build.SUPPORTED_32_BIT_ABIS)
        .firstOrNull().orEmpty()

internal class UpdateFileProvider : FileProvider()

internal object GitHubReleases {
    private val downloadLock = Mutex()

    suspend fun check(abi: String): ReleaseApk? = withContext(Dispatchers.IO) {
        findNewerRelease(BuildConfig.VERSION_NAME, abi) { path ->
            ensureActive()
            read(path) { input, _ -> input.bufferedReader().readText() }
        }
    }

    suspend fun download(
        context: Context,
        release: ReleaseApk,
        onProgress: suspend (Int) -> Unit,
    ): File = withContext(Dispatchers.IO) {
        downloadLock.withLock {
            val directory = File(context.cacheDir, "app-updates").apply { mkdirs() }
            val apk = File(directory, release.fileName)
            if (!isUpdate(context, release, apk)) {
                val partial = File.createTempFile("download-", ".apk", directory)
                try {
                    read(release.path) { input, contentLength ->
                        partial.outputStream().buffered().use { output ->
                            val buffer = ByteArray(64 * 1024)
                            var downloaded = 0L
                            var lastPercent = 0
                            if (contentLength != null) onProgress(lastPercent)
                            while (true) {
                                ensureActive()
                                val count = input.read(buffer)
                                if (count == -1) break
                                output.write(buffer, 0, count)
                                if (contentLength != null) {
                                    downloaded += count
                                    val percent = (100.0 * downloaded / contentLength).toInt().coerceAtMost(100)
                                    if (percent != lastPercent) {
                                        lastPercent = percent
                                        onProgress(percent)
                                    }
                                }
                            }
                        }
                    }
                    ensureActive()
                    check(isUpdate(context, release, partial)) { "安装包与发布版本不匹配" }
                    check(partial.renameTo(apk)) { "无法保存安装包" }
                } finally {
                    partial.delete()
                }
            }
            directory.listFiles().orEmpty().filter { it != apk }.forEach(File::delete)
            apk
        }
    }

    private fun isUpdate(context: Context, release: ReleaseApk, file: File): Boolean {
        if (!file.isFile) return false
        val info = context.packageManager.getPackageArchiveInfo(file.absolutePath, 0) ?: return false
        return info.packageName == context.packageName && info.versionName == release.version &&
            PackageInfoCompat.getLongVersionCode(info) > BuildConfig.VERSION_CODE
    }

    private inline fun <T> read(path: String, consume: (InputStream, Long?) -> T): T {
        val connection = URL("$GITHUB$path").openConnection() as HttpsURLConnection
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 15_000
            check(connection.responseCode == 200) { "GitHub HTTP ${connection.responseCode}" }
            val contentLength = connection.getHeaderField("Content-Length")?.toLongOrNull()?.takeIf { it > 0 }
            return connection.inputStream.use { consume(it, contentLength) }
        } finally {
            connection.disconnect()
        }
    }
}

internal fun findNewerRelease(
    currentVersion: String,
    abi: String,
    readPage: (path: String) -> String,
): ReleaseApk? {
    val current = currentVersion.substringBefore("-debug")
    check(releaseVersion.matches(current)) { "构建版本号无效" }
    val currentNumber = versionNumber(current)
    val versions = mutableSetOf<String>()
    val visited = mutableSetOf<String>()
    var path: String? = RELEASES
    while (path != null && visited.add(path)) {
        val html = readPage(path)
        val tags = releaseFragments.findAll(html).map { it.groupValues[1] }.toList()
        check(tags.isNotEmpty()) { "GitHub 发布页缺少版本信息" }
        versions.addAll(tags)
        path = nextPage.find(html)?.groupValues?.get(1)
    }
    val newerVersions = versions.filter { versionNumber(it) > currentNumber }.sortedByDescending(::versionNumber)
    for (version in newerVersions) {
        val assets = readPage("$RELEASES/expanded_assets/$version")
        for (architecture in listOf(abi, "universal").distinct()) {
            val apk = ReleaseApk(version, architecture)
            if ("""href="${apk.path}"""" in assets || """href="$GITHUB${apk.path}"""" in assets) return apk
        }
    }
    return null
}

private fun versionNumber(version: String): Int {
    val (major, minor, patch) = version.split('.').map(String::toInt)
    return (major * 1_000 + minor) * 1_000 + patch
}
