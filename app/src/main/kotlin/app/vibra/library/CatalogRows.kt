/* Vibra (2026) — GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori). */
package app.vibra.library

/** Room projections for operations that do not need artwork, timestamps or related rows. */
data class SongOrigin(val id: String, val isLocal: Boolean)

data class CatalogName(val id: String, val name: String)
