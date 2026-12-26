package me.rerere.rikkahub.utils

import android.app.DownloadManager
import android.content.Context
import android.os.Environment
import android.widget.Toast
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import me.rerere.common.http.await
import me.rerere.rikkahub.AppScope
import me.rerere.rikkahub.BuildConfig
import me.rerere.rikkahub.data.datastore.Settings
import okhttp3.OkHttpClient
import okhttp3.Request

private const val GITHUB_RELEASES_API_URL =
    "https://api.github.com/repos/aftabkhanldh/My-Ai-Agent/releases/latest"

class UpdateChecker(
    private val client: OkHttpClient,
    appScope: AppScope,
) {
    private val json = Json { ignoreUnknownKeys = true }

    val updateState: StateFlow<UiState<UpdateInfo>> = checkUpdate().stateIn(
        scope = appScope,
        started = SharingStarted.Lazily,
        initialValue = UiState.Loading,
    )

    fun visibleUpdateState(settings: Flow<Settings>): Flow<UiState<UpdateInfo>> = settings
        .map { settings ->
            !BuildConfig.IS_PLAY_STORE &&
                !settings.init &&
                settings.displaySetting.updateCheckDisabledUntilEpochMillis <= System.currentTimeMillis()
        }
        .distinctUntilChanged()
        .flatMapLatest { enabled ->
            if (enabled) updateState else flowOf(UiState.Loading)
        }

    private fun checkUpdate(): Flow<UiState<UpdateInfo>> = flow {
        emit(UiState.Loading)
        emit(
            UiState.Success(
                data = try {
                    val response = client.newCall(
                        Request.Builder()
                            .url(GITHUB_RELEASES_API_URL)
                            .get()
                            .addHeader("Accept", "application/vnd.github+json")
                            .addHeader(
                                "User-Agent",
                                "RUAK-AGENT-Android/${BuildConfig.VERSION_NAME} (#${BuildConfig.VERSION_CODE})"
                            )
                            .build()
                    ).await()
                    response.use {
                        if (it.code == 404) {
                            return@use emptyUpdateInfo()
                        }
                        if (!it.isSuccessful) {
                            throw Exception("No release available (HTTP ${it.code})")
                        }
                        val release = json.decodeFromString<GitHubLatestRelease>(it.body.string())
                        val tag = release.tagName.removePrefix("v").trim()
                        if (tag.isBlank()) {
                            return@use emptyUpdateInfo()
                        }
                        val downloads = release.assets
                            .filter { asset -> asset.name.endsWith(".apk", ignoreCase = true) }
                            .sortedBy { asset -> DeviceAbi.rankApkForDevice(asset.name) }
                            .map { asset ->
                                UpdateDownload(
                                    name = asset.name,
                                    url = asset.browserDownloadUrl,
                                    size = formatBytes(asset.size),
                                    isRecommended = false,
                                )
                            }
                        val bestIdx = DeviceAbi.pickBestApkIndex(downloads.map { it.name })
                        val annotatedDownloads = downloads.mapIndexed { idx, dl ->
                            dl.copy(
                                isRecommended = idx == bestIdx,
                                isCompatible = DeviceAbi.isApkCompatible(dl.name),
                            )
                        }
                        UpdateInfo(
                            version = tag,
                            publishedAt = release.publishedAt.orEmpty(),
                            changelog = release.body.orEmpty(),
                            downloads = annotatedDownloads,
                        )
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    throw Exception("Failed to check GitHub Releases", e)
                }
            )
        )
    }.catch {
        emit(UiState.Error(it))
    }.flowOn(Dispatchers.IO)

    private fun emptyUpdateInfo() = UpdateInfo(
        version = BuildConfig.VERSION_NAME,
        publishedAt = "",
        changelog = "",
        downloads = emptyList(),
    )

    private fun formatBytes(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return "%.1f KB".format(kb)
        val mb = kb / 1024.0
        return "%.1f MB".format(mb)
    }

    fun downloadUpdate(context: Context, download: UpdateDownload) {
        runCatching {
            val request = DownloadManager.Request(download.url.toUri()).apply {
                setTitle(download.name)
                setDescription("Downloading update...")
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, download.name)
                setMimeType("application/vnd.android.package-archive")
            }
            val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            dm.enqueue(request)
        }.onFailure {
            Toast.makeText(context, "Failed to update", Toast.LENGTH_SHORT).show()
            context.openUrl(download.url)
        }
    }
}

@Serializable
private data class GitHubLatestRelease(
    @kotlinx.serialization.SerialName("tag_name") val tagName: String,
    @kotlinx.serialization.SerialName("published_at") val publishedAt: String? = null,
    val body: String? = null,
    val assets: List<GitHubReleaseAsset> = emptyList(),
)

@Serializable
private data class GitHubReleaseAsset(
    val name: String,
    @kotlinx.serialization.SerialName("browser_download_url") val browserDownloadUrl: String,
    val size: Long = 0L,
)

@Serializable
data class UpdateDownload(
    val name: String,
    val url: String,
    val size: String,
    val isRecommended: Boolean = false,
    val isCompatible: Boolean = true,
)

@Serializable
data class UpdateInfo(
    val version: String,
    val publishedAt: String,
    val changelog: String,
    val downloads: List<UpdateDownload>
)

/**
 * 版本号值类，封装版本号字符串并提供比较功能
 *
 * 支持完整的 SemVer 规范：MAJOR.MINOR.PATCH[-prerelease][+build]
 * - 预发布版本优先级低于正式版：1.0.0-alpha < 1.0.0
 * - 仓库 CI 自动生成的 `-build.N` 后缀视为高于裸版本号的增量构建：0.1.0 < 0.1.0-build.1 < 0.1.0-build.2
 * - 预发布标识符按段逐个比较：数字按数值比较，字符串按字典序比较
 * - build metadata（+号后面的部分）不影响优先级比较
 */
@JvmInline
value class Version(val value: String) : Comparable<Version> {

    private fun parse(): ParsedVersion {
        // 去掉 build metadata（+号后面的部分）
        val withoutBuild = value.split("+").first()
        // 分离主版本号和预发布标识符
        val hyphenIndex = withoutBuild.indexOf('-')
        val (coreStr, prereleaseStr) = if (hyphenIndex >= 0) {
            withoutBuild.substring(0, hyphenIndex) to withoutBuild.substring(hyphenIndex + 1)
        } else {
            withoutBuild to null
        }
        val core = coreStr.split(".").map { it.toIntOrNull() ?: 0 }
        val prerelease = prereleaseStr?.split(".")
        return ParsedVersion(core, prerelease)
    }

    override fun compareTo(other: Version): Int {
        val a = this.parse()
        val b = other.parse()

        // 先比较主版本号
        val maxLen = maxOf(a.core.size, b.core.size)
        for (i in 0 until maxLen) {
            val ap = if (i < a.core.size) a.core[i] else 0
            val bp = if (i < b.core.size) b.core[i] else 0
            if (ap != bp) return ap.compareTo(bp)
        }

        // Treat CI "-build.<N>" tags as newer incremental builds over the bare core version and prereleases.
        val aIsBuild = a.prerelease?.firstOrNull().equals("build", ignoreCase = true) &&
            (a.prerelease?.getOrNull(1)?.toIntOrNull() != null)
        val bIsBuild = b.prerelease?.firstOrNull().equals("build", ignoreCase = true) &&
            (b.prerelease?.getOrNull(1)?.toIntOrNull() != null)
        if (aIsBuild && !bIsBuild) return 1
        if (bIsBuild && !aIsBuild) return -1

        // 主版本号相同时比较预发布标识符
        // 有预发布标识符的版本优先级低于没有的：1.0.0-alpha < 1.0.0
        return when {
            a.prerelease == null && b.prerelease == null -> 0
            a.prerelease != null && b.prerelease == null -> -1
            a.prerelease == null && b.prerelease != null -> 1
            else -> comparePrerelease(a.prerelease!!, b.prerelease!!)
        }
    }

    companion object {
        fun compare(version1: String, version2: String): Int {
            return Version(version1).compareTo(Version(version2))
        }

        private fun comparePrerelease(a: List<String>, b: List<String>): Int {
            val maxLen = maxOf(a.size, b.size)
            for (i in 0 until maxLen) {
                // 字段少的优先级更低：1.0.0-alpha < 1.0.0-alpha.1
                if (i >= a.size) return -1
                if (i >= b.size) return 1

                val aNum = a[i].toIntOrNull()
                val bNum = b[i].toIntOrNull()

                val cmp = when {
                    // 都是字：按数值比较
                    aNum != null && bNum != null -> aNum.compareTo(bNum)
                    // 数字优先级低于字符串
                    aNum != null -> -1
                    bNum != null -> 1
                    // 都是字符串：按字典序比较
                    else -> a[i].compareTo(b[i])
                }
                if (cmp != 0) return cmp
            }
            return 0
        }
    }
}

private data class ParsedVersion(
    val core: List<Int>,
    val prerelease: List<String>?,
)

// 扩展操作符函数，使比较更直观
operator fun String.compareTo(other: Version): Int = Version(this).compareTo(other)
operator fun Version.compareTo(other: String): Int = this.compareTo(Version(other))
