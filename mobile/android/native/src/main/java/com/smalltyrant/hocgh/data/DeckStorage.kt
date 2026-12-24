package com.smalltyrant.hocgh.data

import com.smalltyrant.hocgh.model.DeckEntryRecord
import com.smalltyrant.hocgh.model.DeckLibraryRecord
import com.smalltyrant.hocgh.model.SavedDeckRecord
import android.system.Os
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

class DeckStorage(private val paths: AppPaths) {
    companion object {
        private val fileLock = Any()
    }

    fun loadLibrary(): DeckLibraryRecord = synchronized(fileLock) {
        val file = paths.deckLibraryFile
        val backup = File(file.parentFile, "${file.name}.bak")
        for (candidate in listOf(file, backup)) {
            if (!candidate.exists() || !candidate.isFile) continue
            val decoded = runCatching {
                decodeLibrary(candidate.readText(Charsets.UTF_8))
            }.getOrNull()
            if (decoded != null) {
                return decoded
            }
        }
        return DeckLibraryRecord()
    }

    fun saveLibrary(library: DeckLibraryRecord): Boolean = synchronized(fileLock) {
        val file = paths.deckLibraryFile
        val parent = file.parentFile ?: return false
        return runCatching {
            parent.mkdirs()
            val backup = File(parent, "${file.name}.bak")
            if (file.exists() && file.isFile) {
                val previousBytes = file.readBytes()
                val validPrevious = runCatching {
                    decodeLibrary(String(previousBytes, Charsets.UTF_8))
                }.isSuccess
                if (validPrevious) {
                    writeAtomically(backup, previousBytes)
                } else {
                    val invalidCopy = File(parent, "${file.name}.invalid.${UUID.randomUUID()}")
                    writeAtomically(invalidCopy, previousBytes)
                }
            }
            val bytes = encodeLibrary(library).toByteArray(Charsets.UTF_8)
            writeAtomically(file, bytes)
            true
        }.getOrElse { false }
    }

    private fun writeAtomically(target: File, bytes: ByteArray) {
        val parent = target.parentFile ?: error("Missing parent directory for ${target.path}")
        parent.mkdirs()
        val temp = File(parent, "${target.name}.tmp.${UUID.randomUUID()}")
        try {
            FileOutputStream(temp).use { out ->
                out.write(bytes)
                out.flush()
                out.fd.sync()
            }
            replaceAtomically(temp, target)
        } finally {
            if (temp.exists()) {
                temp.delete()
            }
        }
    }

    private fun replaceAtomically(source: File, target: File) {
        val renamedByOs = runCatching {
            Os.rename(source.absolutePath, target.absolutePath)
            !source.exists() && target.exists()
        }.getOrDefault(false)
        if (renamedByOs) return
        runCatching {
            Files.move(
                source.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        }.recoverCatching {
            Files.move(
                source.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
            )
        }.getOrThrow()
    }

    fun exportText(decks: List<SavedDeckRecord>): String {
        return encodeLibrary(DeckLibraryRecord(decks = decks))
    }

    fun importText(raw: String): List<SavedDeckRecord> {
        return decodeLibrary(raw).decks
    }

    private fun encodeLibrary(library: DeckLibraryRecord): String {
        val root = JSONObject()
        root.put("version", library.version)
        val decksArray = JSONArray()
        library.decks.forEach { deck ->
            val deckObj = JSONObject()
            deckObj.put("id", deck.id)
            deckObj.put("title", deck.title)
            deckObj.put("updatedAt", deck.updatedAt)
            val entries = JSONArray()
            deck.entries.forEach { entry ->
                val entryObj = JSONObject()
                entryObj.put("printId", entry.printId)
                entryObj.put("cardNumber", entry.cardNumber)
                entryObj.put("qty", entry.qty)
                entry.selectedRarity?.let { entryObj.put("selectedRarity", it) }
                entries.put(entryObj)
            }
            deckObj.put("entries", entries)
            decksArray.put(deckObj)
        }
        root.put("decks", decksArray)
        return root.toString(2)
    }

    private fun decodeLibrary(raw: String): DeckLibraryRecord {
        val root = JSONObject(raw)
        val version = root.optInt("version", 1)
        val decksArray = root.optJSONArray("decks") ?: JSONArray()
        val decks = mutableListOf<SavedDeckRecord>()
        for (i in 0 until decksArray.length()) {
            val deckObj = decksArray.optJSONObject(i) ?: continue
            val deckId = deckObj.optString("id", "").ifBlank { java.util.UUID.randomUUID().toString() }
            val title = deckObj.optString("title", "덱")
            val updatedAt = deckObj.optLong("updatedAt", System.currentTimeMillis())
            val entriesArray = deckObj.optJSONArray("entries") ?: JSONArray()
            val entries = mutableListOf<DeckEntryRecord>()
            for (j in 0 until entriesArray.length()) {
                val entryObj = entriesArray.optJSONObject(j) ?: continue
                val printId = entryObj.optLong("printId", 0L)
                val cardNumber = entryObj.optString("cardNumber", "")
                val qty = entryObj.optInt("qty", 0).coerceAtLeast(0)
                val selectedRarity = entryObj.optString("selectedRarity", "").ifBlank { null }
                if (qty > 0 && (printId > 0 || cardNumber.isNotBlank())) {
                    entries += DeckEntryRecord(
                        printId = printId,
                        cardNumber = cardNumber,
                        qty = qty,
                        selectedRarity = selectedRarity,
                    )
                }
            }
            decks += SavedDeckRecord(
                id = deckId,
                title = title,
                entries = entries,
                updatedAt = updatedAt,
            )
        }
        return DeckLibraryRecord(version = version, decks = decks)
    }
}
