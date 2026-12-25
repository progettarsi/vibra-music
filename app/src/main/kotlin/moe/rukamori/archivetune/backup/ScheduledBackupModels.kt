/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.backup

import android.net.Uri

enum class ScheduledBackupFrequency {
    DAILY,
    WEEKLY,
    MONTHLY,
    CUSTOM,
}

enum class ScheduledBackupRunStatus {
    SUCCESS,
    PERMISSION_REVOKED,
    FAILED,
}

data class ScheduledBackupSettings(
    val enabled: Boolean = false,
    val frequency: ScheduledBackupFrequency = ScheduledBackupFrequency.WEEKLY,
    val customDateEpochDay: Long? = null,
    val directoryUri: Uri? = null,
    val directoryName: String? = null,
    val overwriteExisting: Boolean = false,
    val includeAccount: Boolean = false,
    val maxBackupsToKeep: Int = DEFAULT_MAX_BACKUPS_TO_KEEP,
    val lastRunEpochMs: Long? = null,
    val lastRunStatus: ScheduledBackupRunStatus? = null,
    val lastErrorMessage: String? = null,
) {
    companion object {
        const val UNLIMITED_BACKUPS = 0
        // Vibra: default to unlimited so retention requires explicit opt-in and never deletes pre-existing backups.
        const val DEFAULT_MAX_BACKUPS_TO_KEEP = UNLIMITED_BACKUPS
        val RETENTION_OPTIONS: List<Int> = listOf(3, 5, 10, UNLIMITED_BACKUPS)
    }
}
