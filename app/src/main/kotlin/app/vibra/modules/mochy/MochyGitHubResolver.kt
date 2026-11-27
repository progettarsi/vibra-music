/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.modules.mochy

import android.content.Context
import app.vibra.modules.security.ModuleUrlGuard
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File

/** Resolves Mochy module releases from GitHub (`github.com/owner/repo` -> `*mochyymodule*.zip`). */
object MochyGitHubResolver {

    private val repoPattern = Regex("""^https?://(?:www\.)?github\.com/([A-Za-z0-9_.-]+)/([A-Za-z0-9_.-]+)(?:/.*)?$""")
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private const val MAX_ZIP_DOWNLOAD_BYTES = 68 * 1024 * 1024

    data class RepoLink(val owner: String, val repo: String)

    sealed interface DownloadOutcome {
        data class ZipFile(val file: File, val tag: String) : DownloadOutcome
        data object NoRelease : DownloadOutcome
        data object NoModuleAsset : DownloadOutcome
        data object Unreachable : DownloadOutcome
    }

    fun parseRepo(url: String): RepoLink? {
        val trimmed = url.trim().removeSuffix(".git").trimEnd('/')
        val match = repoPattern.matchEntire(trimmed) ?: return null
        return RepoLink(match.groupValues[1], match.groupValues[2])
    }

    fun downloadLatestModule(
        context: Context,
        baseClient: OkHttpClient,
        link: RepoLink,
    ): DownloadOutcome {
        val sandbox = ModuleUrlGuard.buildSandboxedClient(baseClient)
        val apiUrl = "https://api.github.com/repos/${link.owner}/${link.repo}/releases/latest"
        val releaseText = runCatching {
            ModuleUrlGuard.fetchCappedText(sandbox, "github.${link.owner}.${link.repo}", apiUrl, maxBytes = 512 * 1024)
        }.getOrElse {
            return if (it.message?.contains("HTTP 404") == true) DownloadOutcome.NoRelease else DownloadOutcome.Unreachable
        }
        val releaseObj = runCatching { json.parseToJsonElement(releaseText) as? JsonObject }.getOrNull()
            ?: return DownloadOutcome.NoRelease
        val tag = (releaseObj["tag_name"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        val assets = (releaseObj["assets"] as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty()
        val asset = assets.firstOrNull { obj ->
            val name = (obj["name"] as? JsonPrimitive)?.contentOrNull.orEmpty().lowercase()
            name.endsWith(".zip") && "mochyymodule" in name
        } ?: return DownloadOutcome.NoModuleAsset

        val downloadUrl = (asset["browser_download_url"] as? JsonPrimitive)?.contentOrNull
            ?.takeIf(ModuleUrlGuard::isSafeRemoteUrl) ?: return DownloadOutcome.Unreachable
        val fileName = (asset["name"] as? JsonPrimitive)?.contentOrNull ?: "module.mochyymodule.zip"

        val outDir = File(context.cacheDir, "github_modules").apply {
            deleteRecursively()
            mkdirs()
        }
        val target = File(outDir, fileName)
        return runCatching {
            val req = Request.Builder().url(downloadUrl).build()
            sandbox.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@runCatching DownloadOutcome.Unreachable
                val bytes = ModuleUrlGuard.readCapped(res.body.byteStream(), MAX_ZIP_DOWNLOAD_BYTES)
                target.writeBytes(bytes)
                DownloadOutcome.ZipFile(target, tag)
            }
        }.getOrDefault(DownloadOutcome.Unreachable)
    }
}
