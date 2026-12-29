/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.modules.mochy

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.net.Uri
import android.os.Build
import android.os.Process
import app.vibra.modules.security.ModuleUrlGuard
import app.vibra.modules.security.ModuleVault
import com.mochyy.mochymusic.module.bridge.shared.ModuleBridge
import dalvik.system.DexClassLoader
import timber.log.Timber
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

/**
 * Extracts, inspects, verifies (SHA-256 TOFU certificate pinning), and loads `.mochyymodule` APKs
 * inside a `BridgeOnlyParent` ClassLoader with `setReadOnly()` enforced for Android 14+/16.
 */
object MochyDexLoader {

    private const val TAG = "MochyDexLoader"
    private const val MODULE_SIDE_CLASS = "com.mochyy.mochymusic.module.bridge.ModuleSide"
    private const val ENTRY_META_KEY = "com.mochyy.mochymusic.module.entry"
    private const val APK_NAME = "module.apk"
    private const val MAX_ZIP_ENTRIES = 200
    private const val MAX_APK_BYTES = 64L * 1024 * 1024
    private const val MAX_MANIFEST_BYTES = 1024 * 1024

    data class InspectedApk(
        val apkFile: File,
        val packageName: String,
        val entryClass: String,
        val certSha256: String,
    )

    data class LoadedDexModule(
        val bridge: ModuleBridge,
        val opened: MochyWire.OpenedModule,
        val folder: String,
        val certSha256: String,
        val hasSurfaceBridge: Boolean,
    )

    fun readManifestFromZip(context: Context, uri: Uri): Pair<String, String>? {
        return context.contentResolver.openInputStream(uri)?.use { raw ->
            ZipInputStream(MochyArchiveStream.unwrap(raw)).use { zip ->
                val entry = generateSequence { zip.nextEntry }.take(MAX_ZIP_ENTRIES).firstOrNull { item ->
                    val parts = item.name.trimStart('/').split('/')
                    !item.isDirectory && parts.last() == "manifest.json" && parts.size <= 2 && parts.first() != "__MACOSX"
                } ?: return null
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8 * 1024)
                while (true) {
                    val n = zip.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > MAX_MANIFEST_BYTES) return null
                }
                val root = entry.name.trimStart('/').removeSuffix("manifest.json")
                out.toString(Charsets.UTF_8.name()) to root
            }
        }
    }

    fun extractAndInspectApk(
        context: Context,
        uri: Uri,
        zipPath: String,
        fallbackEntryClass: String? = null,
    ): InspectedApk? {
        val cleanPath = zipPath.trimStart('/')
        if (cleanPath.isBlank() || '\\' in cleanPath || '\u0000' in cleanPath ||
            cleanPath.split('/').any { it.isEmpty() || it == "." || it == ".." }
        ) {
            return null
        }

        val stagingDir = File(context.cacheDir, "mochy_code_inspect").apply {
            deleteRecursively()
            mkdirs()
        }
        val targetApk = File(stagingDir, APK_NAME)
        val extracted = context.contentResolver.openInputStream(uri)?.use { raw ->
            ZipInputStream(MochyArchiveStream.unwrap(raw)).use { zip ->
                generateSequence { zip.nextEntry }.take(MAX_ZIP_ENTRIES).firstOrNull {
                    !it.isDirectory && it.name.trimStart('/') == cleanPath
                } ?: return null
                copyCapped(zip, targetApk)
            }
        } ?: false
        if (!extracted) return null

        val pkgInfo = getArchiveInfo(context, targetApk) ?: return null
        val entryClass = pkgInfo.applicationInfo?.metaData?.getString(ENTRY_META_KEY)
            ?.takeIf { it.isNotBlank() }
            ?: fallbackEntryClass?.takeIf { it.isNotBlank() }
            ?: return null
        val sha256 = computeSignerSha256(pkgInfo) ?: return null

        return InspectedApk(
            apkFile = targetApk,
            packageName = pkgInfo.packageName.orEmpty(),
            entryClass = entryClass,
            certSha256 = sha256,
        )
    }

    fun install(
        context: Context,
        key: String,
        inspected: InspectedApk,
        expectedId: String? = null,
    ): LoadedDexModule? {
        val stamp = System.currentTimeMillis().toString()
        val safeKey = ModuleVault.sanitizeSegment(key)
        val folder = "$safeKey/$stamp"
        val dir = File(codeRoot(context), folder).apply { mkdirs() }
        val targetApk = File(dir, APK_NAME)
        if (!inspected.apkFile.renameTo(targetApk)) {
            inspected.apkFile.copyTo(targetApk, overwrite = true)
            inspected.apkFile.delete()
        }
        val loaded = load(context, folder, pinnedSha256 = inspected.certSha256, fallbackEntryClass = inspected.entryClass)
        if (loaded == null || (expectedId != null && loaded.opened.info.id != expectedId)) {
            runCatching { loaded?.bridge?.close() }
            dir.deleteRecursively()
            return null
        }
        return loaded
    }

    fun load(
        context: Context,
        folder: String,
        pinnedSha256: String?,
        fallbackEntryClass: String? = null,
    ): LoadedDexModule? = runCatching {
        val parts = folder.split('/')
        if (parts.size != 2) return null
        val dir = safeCodeDir(context, parts[0], parts[1]) ?: return null
        val apk = File(dir, APK_NAME)
        if (!apk.isFile) return null
        apk.setReadOnly()

        val pkgInfo = getArchiveInfo(context, apk) ?: return null
        val actualSha256 = computeSignerSha256(pkgInfo) ?: return null
        if (pinnedSha256 != null && !actualSha256.equals(pinnedSha256, ignoreCase = true)) {
            Timber.tag(TAG).w("Refusing code module %s: signing certificate changed", folder)
            return null
        }
        val entry = pkgInfo.applicationInfo?.metaData?.getString(ENTRY_META_KEY)
            ?.takeIf { it.isNotBlank() }
            ?: fallbackEntryClass?.takeIf { it.isNotBlank() }
            ?: return null
        val nativeDir = unpackNativeLibs(apk, dir)
        val optimized = File(context.codeCacheDir, "vibra_mochy_dex").apply { mkdirs() }
        val loader = DexClassLoader(
            apk.path,
            optimized.path,
            nativeDir?.path,
            BridgeOnlyParent(MochyDexLoader::class.java.classLoader!!),
        )
        val bridge = loader.loadClass(MODULE_SIDE_CLASS).getDeclaredConstructor().newInstance() as ModuleBridge
        val openedJson = bridge.open(entry)
        val opened = MochyWire.openedFrom(openedJson)
        if (opened.info.id.isBlank()) {
            bridge.close()
            return null
        }
        val hasSurface = (bridge as? com.mochyy.mochymusic.module.bridge.shared.SurfaceBridge)
            ?.let { runCatching { it.hasSurface() }.getOrDefault(false) } == true
        LoadedDexModule(
            bridge = bridge,
            opened = opened,
            folder = folder,
            certSha256 = actualSha256,
            hasSurfaceBridge = hasSurface,
        )
    }.onFailure {
        Timber.tag(TAG).w(it, "Failed to load Mochy code module in %s", folder)
    }.getOrNull()

    fun delete(context: Context, folder: String) {
        val key = folder.substringBefore('/')
        val dir = File(codeRoot(context), ModuleVault.sanitizeSegment(key))
        dir.deleteRecursively()
    }

    fun tidy(context: Context, keepFolders: Set<String>) {
        codeRoot(context).listFiles()?.forEach { keyDir ->
            keyDir.listFiles()?.forEach { versionDir ->
                if ("${keyDir.name}/${versionDir.name}" !in keepFolders) {
                    versionDir.deleteRecursively()
                }
            }
            if (keyDir.list().isNullOrEmpty()) keyDir.delete()
        }
    }

    fun formatFingerprint(sha256Hex: String): String =
        sha256Hex.uppercase().chunked(2).joinToString(":")

    private fun codeRoot(context: Context): File =
        File(context.filesDir, "vibra_modules/code")

    private fun safeCodeDir(context: Context, key: String, stamp: String): File? {
        val root = codeRoot(context).canonicalFile
        val child = File(File(root, key), stamp).canonicalFile
        return child.takeIf { it.path.startsWith(root.path + File.separator) }
    }

    @Suppress("DEPRECATION")
    private fun getArchiveInfo(context: Context, apk: File): PackageInfo? {
        val flags = PackageManager.GET_META_DATA or
            PackageManager.GET_SIGNATURES or
            (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) PackageManager.GET_SIGNING_CERTIFICATES else 0)
        return context.packageManager.getPackageArchiveInfo(apk.path, flags)
    }

    @Suppress("DEPRECATION")
    private fun computeSignerSha256(info: PackageInfo): String? {
        val signatures: List<Signature> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signing = info.signingInfo
            when {
                signing == null -> info.signatures?.toList().orEmpty()
                signing.hasMultipleSigners() -> signing.apkContentsSigners?.toList().orEmpty()
                else -> signing.signingCertificateHistory?.takeLast(1).orEmpty()
            }
        } else {
            info.signatures?.toList().orEmpty()
        }
        if (signatures.isEmpty()) return null
        val digest = MessageDigest.getInstance("SHA-256")
        signatures.forEach { digest.update(it.toByteArray()) }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun unpackNativeLibs(apk: File, dir: File): File? = ZipFile(apk).use { zip ->
        val abis = if (Process.is64Bit()) Build.SUPPORTED_64_BIT_ABIS else Build.SUPPORTED_32_BIT_ABIS
        val soEntries = zip.entries().asSequence()
            .filter { !it.isDirectory && it.name.endsWith(".so") }
            .map { it.name }
            .toList()
        val abi = abis.firstOrNull { candidate -> soEntries.any { it.startsWith("lib/$candidate/") } }
            ?: return null
        val target = File(dir, "lib/$abi")
        if (target.isDirectory) {
            target.listFiles()?.forEach { it.setReadOnly() }
            return target
        }
        val staging = File(dir, "lib/.$abi").apply {
            deleteRecursively()
            mkdirs()
        }
        soEntries.filter { it.startsWith("lib/$abi/") }.forEach { name ->
            val libName = name.substringAfterLast('/')
            val libFile = File(staging, libName)
            val ok = zip.getInputStream(zip.getEntry(name)).use { input -> copyCapped(input, libFile) }
            if (!ok) return null
            libFile.setReadOnly()
        }
        target.takeIf { staging.renameTo(it) }
    }

    private fun copyCapped(input: InputStream, target: File): Boolean {
        var total = 0L
        val buffer = ByteArray(64 * 1024)
        target.outputStream().use { out ->
            while (true) {
                val read = input.read(buffer)
                if (read < 0) return true
                total += read
                if (total > MAX_APK_BYTES) break
                out.write(buffer, 0, read)
            }
        }
        target.delete()
        return false
    }

    /** Isolates module DEX bytecode from all vibra/ArchiveTune internal classes via boot ClassLoader. */
    private class BridgeOnlyParent(private val host: ClassLoader) : ClassLoader(String::class.java.classLoader) {
        override fun loadClass(name: String, resolve: Boolean): Class<*> =
            if (name.startsWith("com.mochyy.mochymusic.module.bridge.shared.")) {
                host.loadClass(name)
            } else {
                super.loadClass(name, resolve)
            }
    }
}
