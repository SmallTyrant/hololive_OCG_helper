package com.smalltyrant.hocgh.data

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import java.util.concurrent.locks.ReentrantLock

internal val databaseFileLock = ReentrantLock()

internal fun validateAppSchema(db: SQLiteDatabase) {
    val required = mapOf(
        "prints" to setOf("print_id", "card_number", "name_ja", "image_url", "card_type", "color", "rarity", "product", "set_code"),
        "card_texts_ja" to setOf("print_id", "name", "effect_text"),
        "card_texts_ko" to setOf("print_id", "name", "effect_text"),
        "card_illustrations" to setOf("illustration_id", "card_number", "rarity", "image_url", "manage_id_jp", "is_default"),
    )
    for ((table, columns) in required) {
        val actual = db.rawQuery("PRAGMA table_info($table)", null).useCursor { cursor ->
            buildSet { while (cursor.moveToNext()) add(cursor.getString(1)) }
        }
        if (!actual.containsAll(columns)) throw java.io.IOException("DB is missing $table columns: ${columns - actual}")
    }
}

internal inline fun <T> Cursor.useCursor(block: (Cursor) -> T): T {
    return use(block)
}

internal inline fun <T> SQLiteDatabase.useDb(block: (SQLiteDatabase) -> T): T {
    return try {
        block(this)
    } finally {
        close()
    }
}

internal fun Cursor.getStringOrNull(index: Int): String? {
    if (index < 0 || isNull(index)) {
        return null
    }
    return getString(index)
}
