package com.galgame.portalvr

import com.galgame.portalvr.content.duplicateLocationLabels
import com.galgame.portalvr.content.libraryShelf
import com.galgame.portalvr.krkr.LibraryGame
import org.junit.Assert.*
import org.junit.Test

class LibraryPresentationTest {
    private fun game(id: String, title: String, path: String, uri: String? = null) =
        LibraryGame(id, title, path, addedAt = 1, treeUri = uri)

    @Test fun pathsAreOmittedUnlessTitleActuallyCollides() {
        val unique = game("1", "Novel A", "/storage/emulated/0/Galgame/A")
        val a = game("2", "Novel", "/storage/emulated/0/Galgame/Novel")
        val b = game("3", " novel ", "/storage/emulated/0/Download/Novel")
        val labels = duplicateLocationLabels(listOf(unique, a, b))
        assertEquals(setOf("2", "3"), labels.keys)
        assertEquals("…/Galgame/Novel", labels["2"])
        assertEquals("…/Download/Novel", labels["3"])
    }

    @Test fun sameTitleWithDistinctFolderNamesNeedsNoAncestors() {
        val labels = duplicateLocationLabels(listOf(
            game("1", "Same", "/storage/emulated/0/Galgame/Original"),
            game("2", "Same", "/storage/emulated/0/Galgame/Translated")
        ))
        assertEquals(mapOf("1" to "…/Original", "2" to "…/Translated"), labels)
    }

    @Test fun safCopiesPreferOriginalSourceNotPrivateHash() {
        val a = game("1", "Novel", "/data/user/0/app/files/saf_games/abc",
            "content://com.android.externalstorage.documents/tree/primary%3AGalgame%2FA%2FNovel")
        val b = game("2", "Novel", "/data/user/0/app/files/saf_games/xyz",
            "content://com.android.externalstorage.documents/tree/primary%3AGalgame%2FB%2FNovel")
        assertEquals(mapOf("1" to "…/A/Novel", "2" to "…/B/Novel"), duplicateLocationLabels(listOf(a, b)))
    }

    @Test fun identicalLogicalSourcesStillHaveDistinctPhysicalLocations() {
        val uri = "content://provider/tree/Novel"
        val a = game("1", "Novel", "/data/user/0/app/files/saf_games/abc", uri)
        val b = game("2", "Novel", "/data/user/0/app/files/saf_games/xyz", uri)
        val labels = duplicateLocationLabels(listOf(a, b))
        assertEquals(2, labels.values.toSet().size)
        assertEquals(a.path, labels["1"])
        assertEquals(b.path, labels["2"])
    }

    @Test fun emptyAndSingleGameLibrariesHaveNoRedundantShelfEntries() {
        val empty = libraryShelf(emptyList())
        assertNull(empty.featured)
        assertTrue(empty.recent.isEmpty())
        assertTrue(empty.unplayed.isEmpty())

        val game = game("1", "Story", "/games/Story")
        val single = libraryShelf(listOf(game))
        assertEquals(game, single.featured)
        assertTrue(single.recent.isEmpty())
        assertTrue(single.unplayed.isEmpty())
    }

    @Test fun playableHistoryIsFeaturedAndEachRemainingGameAppearsOnce() {
        val broken = game("1", "Novel", "/games/Original").copy(lastPlayedAt = 40, available = false)
        val recent = game("2", "Novel", "/games/Translation").copy(lastPlayedAt = 30)
        val older = game("3", "Older", "/games/Older").copy(lastPlayedAt = 10)
        val newest = game("4", "New", "/games/New").copy(addedAt = 50)
        val olderUnplayed = game("5", "Another", "/games/Another")
        val shelf = libraryShelf(listOf(olderUnplayed, older, recent, newest, broken))
        assertEquals(recent, shelf.featured)
        assertEquals(listOf(broken, older), shelf.recent)
        assertEquals(listOf(newest, olderUnplayed), shelf.unplayed)
        assertEquals(5, (listOfNotNull(shelf.featured) + shelf.recent + shelf.unplayed).map { it.id }.toSet().size)
    }

    @Test fun latestBrokenHistoryRemainsRepairableWhenThereIsNoPlayableHistory() {
        val broken = game("1", "Broken", "/games/Old").copy(lastPlayedAt = 20, available = false)
        val newGame = game("2", "New", "/games/New").copy(addedAt = 100)
        val shelf = libraryShelf(listOf(newGame, broken))
        assertEquals(broken, shelf.featured)
        assertEquals(listOf(newGame), shelf.unplayed)
        assertTrue(shelf.recent.isEmpty())
    }

    @Test fun aFreshLibraryFeaturesTheNewestAvailableGameButKeepsMissingRecords() {
        val broken = game("1", "Broken", "/games/Old").copy(addedAt = 40, available = false)
        val newGame = game("2", "New", "/games/New").copy(addedAt = 30)
        val oldGame = game("3", "Old", "/games/Older").copy(addedAt = 20)
        val shelf = libraryShelf(listOf(oldGame, broken, newGame))
        assertEquals(newGame, shelf.featured)
        assertEquals(listOf(broken, oldGame), shelf.unplayed)
        assertTrue(shelf.recent.isEmpty())
        assertEquals(broken, libraryShelf(listOf(broken)).featured)
    }
}
