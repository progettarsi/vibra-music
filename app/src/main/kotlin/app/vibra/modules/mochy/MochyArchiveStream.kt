/*
 * Vibra (2026) — Transparent stream unwrapper for standard ZIP and Mochy `.mochypck` (MPCK) containers.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.modules.mochy

import java.io.BufferedInputStream
import java.io.IOException
import java.io.InputStream

/**
 * Unwraps Mochy `.mochypck` binary containers (`MPCK` 80-byte header + zlib metadata block +
 * embedded standard ZIP payload) into a plain ZIP [InputStream], while passing regular `.zip` /
 * `.mochyymodule` streams through unchanged.
 */
object MochyArchiveStream {
    private const val HEADER_BYTES = 80
    private const val MAX_META_BYTES = 2 * 1024 * 1024

    fun unwrap(raw: InputStream): InputStream {
        val buffered = if (raw is BufferedInputStream) raw else BufferedInputStream(raw, 16 * 1024)
        buffered.mark(HEADER_BYTES)
        val header = ByteArray(HEADER_BYTES)
        val read = readFully(buffered, header, 0, 4)
        if (read < 4) {
            buffered.reset()
            return buffered
        }
        val isMpck =
            header[0] == 'M'.code.toByte() &&
                header[1] == 'P'.code.toByte() &&
                header[2] == 'C'.code.toByte() &&
                header[3] == 'K'.code.toByte()
        if (!isMpck) {
            buffered.reset()
            return buffered
        }

        // Read the remaining 76 bytes of the 80-byte MPCK header.
        val rest = readFully(buffered, header, 4, HEADER_BYTES - 4)
        if (rest < HEADER_BYTES - 4) {
            throw IOException("Truncated MPCK header")
        }
        val metaLen =
            ((header[12].toInt() and 0xFF) shl 24) or
                ((header[13].toInt() and 0xFF) shl 16) or
                ((header[14].toInt() and 0xFF) shl 8) or
                (header[15].toInt() and 0xFF)
        if (metaLen < 0 || metaLen > MAX_META_BYTES) {
            throw IOException("Invalid MPCK metadata length: $metaLen")
        }

        // Skip the compressed metadata block so the stream sits directly at the embedded ZIP magic (PK\x03\x04).
        skipFully(buffered, metaLen.toLong())
        return buffered
    }

    private fun readFully(
        input: InputStream,
        dest: ByteArray,
        offset: Int,
        length: Int,
    ): Int {
        var total = 0
        while (total < length) {
            val n = input.read(dest, offset + total, length - total)
            if (n < 0) break
            total += n
        }
        return total
    }

    private fun skipFully(
        input: InputStream,
        count: Long,
    ) {
        var remaining = count
        val scratch = ByteArray(4096)
        while (remaining > 0L) {
            val skipped = input.skip(remaining)
            if (skipped > 0L) {
                remaining -= skipped
            } else {
                val n = input.read(scratch, 0, minOf(scratch.size.toLong(), remaining).toInt())
                if (n < 0) throw IOException("Unexpected EOF skipping MPCK metadata")
                remaining -= n
            }
        }
    }
}
