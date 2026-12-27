package app.pulse.desktop

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlin.test.Test
import kotlin.test.assertEquals

class LibraryModelTest {
    private val first = Track("a", "One", "Artist", null, 100)
    private val second = Track("b", "Two", "Artist", null, 100)

    private class FakeLibrary : LibraryModel.Source {
        var account = Account.Info("User", null)
        var restoring = false
        override val session get() = account.session.takeUnless { restoring }
        val snapshot = CompletableDeferred<List<Track>>()
        val write = CompletableDeferred<Boolean>()
        val changes = mutableListOf<Boolean>()

        override suspend fun tracks(id: String) = Result.success(snapshot.await())
        override suspend fun playlists() = Result.success(emptyList<LibraryModel.Playlist>())
        override suspend fun setLiked(id: String, like: Boolean): Boolean {
            changes.add(like)
            return write.await()
        }
    }

    @Test
    fun likeWorksBeforeRestoredAccountDetailsArrive() {
        val source = FakeLibrary().apply { restoring = true }
        val library = LibraryModel(CoroutineScope(Dispatchers.Unconfined), source)
        source.restoring = false
        library.toggleLike(first)
        source.write.complete(true)
        source.snapshot.complete(listOf(second))
        assertEquals(listOf(true), source.changes)
        assertEquals(listOf(first, second), library.liked.value)
    }

    @Test
    fun lateRefreshKeepsConfirmedLikeAndOtherTracks() {
        val source = FakeLibrary()
        val library = LibraryModel(CoroutineScope(Dispatchers.Unconfined), source)
        library.refresh()
        library.toggleLike(first)
        source.write.complete(true)
        source.snapshot.complete(listOf(second))
        assertEquals(listOf(first, second), library.liked.value)
        assertEquals(setOf("a", "b"), library.likedIds.value)
    }

    @Test
    fun refreshDuringRejectionRollsBackWhenTheWriteFails() {
        val source = FakeLibrary()
        val library = LibraryModel(CoroutineScope(Dispatchers.Unconfined), source)
        library.toggleLike(first)
        library.refresh()
        source.snapshot.complete(listOf(second))
        assertEquals(listOf(first, second), library.liked.value)
        source.write.complete(false)
        assertEquals(listOf(second), library.liked.value)
        assertEquals(setOf("b"), library.likedIds.value)
    }

    @Test
    fun updatedAvatarDoesNotLockTheLikeButton() {
        val source = FakeLibrary()
        val library = LibraryModel(CoroutineScope(Dispatchers.Unconfined), source)
        library.toggleLike(first)
        source.account = source.account.copy(avatar = "image")
        source.write.complete(true)
        library.toggleLike(first)
        assertEquals(listOf(true, false), source.changes)
        assertEquals(emptySet(), library.likedIds.value)
    }

    @Test
    fun failedUnlikeCannotRestoreATrackIntoAnotherAccount() {
        val source = FakeLibrary()
        val library = LibraryModel(CoroutineScope(Dispatchers.Unconfined), source)
        source.snapshot.complete(listOf(first))
        library.refresh()
        library.toggleLike(first)
        source.account = Account.Info("User", null)
        source.write.complete(false)
        assertEquals(emptySet(), library.likedIds.value)
    }
}
