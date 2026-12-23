package com.smalltyrant.hocgh.data

import androidx.test.core.app.ApplicationProvider
import com.smalltyrant.hocgh.model.DeckLibraryRecord
import com.smalltyrant.hocgh.model.SavedDeckRecord
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import android.database.sqlite.SQLiteDatabase

@RunWith(RobolectricTestRunner::class)
class StorageSafetyTest {
    private val paths = AppPaths(ApplicationProvider.getApplicationContext())

    @Test
    fun `incomplete app schema is rejected`() {
        SQLiteDatabase.create(null).useDb { db ->
            db.execSQL("CREATE TABLE prints(print_id INTEGER, card_number TEXT, name_ja TEXT, image_url TEXT)")
            assertTrue(runCatching { validateAppSchema(db) }.isFailure)
        }
    }

    @Test
    fun `invalid delta quantity and negative art are rejected`() {
        assertEquals(null, DeckCodeConverter.importHoloDelta("""{"oshi":["hBP09-001",0],"deck":[["hBP09-002",1000,0]]}"""))
        assertEquals(null, DeckCodeConverter.importHoloDelta("""{"oshi":["hBP09-001",-1]}"""))
    }

    @Test
    fun `missing main deck file recovers legacy backup`() {
        val file = paths.deckLibraryFile
        file.parentFile?.mkdirs()
        file.delete()
        File(file.path + ".bak").writeText("""{"version":1,"decks":[{"id":"one","title":"Recovered","entries":[]}]}""")
        assertEquals("Recovered", DeckStorage(paths).loadLibrary().decks.single().title)
    }

    @Test
    fun `atomic deck save round trips`() {
        val storage = DeckStorage(paths)
        val library = DeckLibraryRecord(decks = listOf(SavedDeckRecord("one", "Saved", emptyList(), 1L)))
        assertTrue(storage.saveLibrary(library))
        assertEquals(library, storage.loadLibrary())
    }

    @Test
    fun `corrupt main deck file recovers backup and preserves invalid copy`() {
        val storage = DeckStorage(paths)
        val file = paths.deckLibraryFile
        val first = DeckLibraryRecord(decks = listOf(SavedDeckRecord("1", "First", emptyList(), 1L)))
        val second = DeckLibraryRecord(decks = listOf(SavedDeckRecord("2", "Second", emptyList(), 2L)))
        assertTrue(storage.saveLibrary(first))
        assertTrue(storage.saveLibrary(second))
        file.writeText("{not-json")
        assertEquals("First", storage.loadLibrary().decks.single().title)
        val third = DeckLibraryRecord(decks = listOf(SavedDeckRecord("3", "Third", emptyList(), 3L)))
        assertTrue(storage.saveLibrary(third))
        assertEquals("Third", storage.loadLibrary().decks.single().title)
        assertTrue(file.parentFile!!.listFiles()!!.any { it.name.startsWith("${file.name}.invalid.") })
        assertEquals("First", DeckStorage(paths).run {
            val backup = File(file.parentFile, "${file.name}.bak")
            importText(backup.readText()).single().title
        })
    }

    @Test
    fun `missing replacement source preserves target`() {
        val dir = paths.dbFile.parentFile!!
        dir.mkdirs()
        val target = File(dir, "replace-test.sqlite")
        target.writeText("original")
        val failed = runCatching { UpdateRepository().replaceFile(File(dir, "missing-source.sqlite"), target) }.isFailure
        assertTrue(failed)
        assertEquals("original", target.readText())
    }
}
