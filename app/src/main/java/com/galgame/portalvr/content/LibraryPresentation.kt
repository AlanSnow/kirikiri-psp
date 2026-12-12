package com.galgame.portalvr.content

import com.galgame.portalvr.krkr.LibraryGame
import java.net.URI
import java.util.Locale

/** Each record belongs to exactly one visible shelf position, including broken records. */
internal data class LibraryShelf(
    val featured: LibraryGame?,
    val recent: List<LibraryGame>,
    val unplayed: List<LibraryGame>,
)

internal fun libraryShelf(games: List<LibraryGame>): LibraryShelf {
    val ordered = games.sortedWith(
        compareByDescending<LibraryGame> { it.lastPlayedAt }
            .thenByDescending { it.addedAt }
            .thenBy { it.title }
            .thenBy { it.id },
    )
    // Prefer a game that can actually be continued. If no playable history exists,
    // keep the last played record (including repair) accessible at the top.
    val featured = ordered.firstOrNull { it.available && it.lastPlayedAt > 0 }
        ?: ordered.firstOrNull { it.lastPlayedAt > 0 }
        ?: ordered.firstOrNull { it.available }
        ?: ordered.firstOrNull()
    val remaining = ordered.filterNot { it.id == featured?.id }
    return LibraryShelf(featured, remaining.filter { it.lastPlayedAt > 0 }, remaining.filter { it.lastPlayedAt <= 0 })
}

/**
 * Only identically named games need a location on the library card.
 * Use the shortest distinguishing suffix of each location, not a permanently displayed
 * absolute path. For SAF copies, prefer the original document location to the private hash.
 */
internal fun duplicateLocationLabels(games: List<LibraryGame>): Map<String, String> = buildMap {
    val groups = games.groupBy { it.title.trim().lowercase(Locale.ROOT) }
    for (group in groups.values.filter { it.size > 1 }) {
        val locations = group.associate { it.id to sourceLocation(it) }
        val segments = locations.mapValues { (_, path) -> path.split('/').filter { it.isNotBlank() } }
        for (game in group) {
            val parts = segments.getValue(game.id)
            val depth = (1..parts.size).firstOrNull { n ->
                val suffix = parts.takeLast(n)
                segments.none { (id, other) -> id != game.id && other.takeLast(n) == suffix }
            }
            val label = if (depth != null) {
                parts.takeLast(depth).joinToString("/", prefix = if (depth < parts.size) "…/" else "")
            } else {
                // Two providers can expose the same logical document name; fall back to
                // the unique physical path if even their full logical locations collide.
                game.path
            }
            put(game.id, label)
        }
    }
}

internal fun sourceLocation(game: LibraryGame): String {
    // Raw paths are easier to recognize than URIs. The source URI matters for private SAF copies.
    if (!game.path.contains("/saf_games/")) return game.path
    return game.treeUri?.let { value ->
        runCatching {
            val uri = URI(value)
            val document = uri.path.substringAfter("/tree/")
            "${uri.authority}/$document"
        }.getOrNull()
    } ?: game.path
}
