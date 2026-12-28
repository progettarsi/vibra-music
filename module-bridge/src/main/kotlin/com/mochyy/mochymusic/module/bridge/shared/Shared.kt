/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 *
 * Binary ABI contract shared with external Mochy-compatible .mochyymodule APKs loaded at runtime.
 */

package com.mochyy.mochymusic.module.bridge.shared

/** Module-side bridge loaded from the external APK. */
interface ModuleBridge {
    fun open(entry: String): String

    fun attach(host: HostBridge)

    fun ask(method: String, args: String): String

    fun start(id: Long, method: String, args: String, data: ByteArray?, reply: BridgeReply)

    fun cancel(id: Long)

    fun close()
}

/** Host-side bridge exposed to external Mochy code modules. */
interface HostBridge {
    fun get(key: String): String?

    fun set(key: String, value: String?)

    fun http(head: String, body: ByteArray?): BridgeResponse

    fun log(message: String)

    fun folder(): String
}

/** Async callback for slow bridge calls. */
interface BridgeReply {
    fun step(json: String)

    fun done(json: String)

    fun failed(message: String)
}

/** Blocking HTTP response returned across the bridge. */
class BridgeResponse(
    val code: Int,
    val headers: String,
    val body: ByteArray,
)

/** Optional live framebuffer bridge (blocked in vibra UI policy, kept for ABI completeness). */
interface SurfaceBridge {
    fun hasSurface(): Boolean

    fun surfaceStart(assetPath: String, dataDir: String, extraPaths: Array<String>?): Int

    fun surfaceSize(): IntArray

    fun surfaceTick(): Boolean

    fun surfaceCopyFrame(pixels: IntArray, lastSeq: Long): Long

    fun surfaceSetPaused(paused: Boolean)

    fun surfaceKey(keyCode: Int, pressed: Boolean)

    fun surfaceTurn(delta: Int)

    fun surfaceLastError(): String
}

/**
 * Optional animated-artwork/Canvas bridge contract for external modules.
 * Additive interface so existing [ModuleBridge] / [HostBridge] binary ABI stays unchanged.
 */
interface AnimatedArtworkBridge {
    /**
     * Resolves an animated artwork / Canvas asset given JSON query metadata
     * (`{"title","artists","album","durationSec","isrc","mediaId"}`) and returns a JSON object
     * (`{"url","fallbackUrl","portraitUrl","portraitFallbackUrl","format","title","artist","album"}`)
     * or empty/null when no asset is found.
     */
    fun resolveAnimatedArtwork(queryJson: String): String?
}
