package com.kieronquinn.app.pixellaunchermods.xposed

import android.content.ComponentName
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.os.SystemClock
import java.io.File

/**
 * Replaced components published into the Pixel Launcher icon database by the root service.
 * The launcher process can read its own database, so the Vector hook does not need another app.
 */
internal object AnimationIconConfig {

    private const val REFRESH_INTERVAL_MS = 1000L

    private val lock = Any()
    private var cachedAt = 0L
    private var cachedStamp = 0L
    private var cached = Override(enabled = false, components = emptySet())

    fun matches(context: Context, component: ComponentName): Boolean {
        val override = read(context)
        if (!override.enabled || override.components.isEmpty()) return false
        val full = component.flattenToString()
        if (full in override.components) return true
        return component.flattenToShortString() in override.components
    }

    private fun read(context: Context): Override {
        val databaseFile = context.getDatabasePath("app_icons.db")
        val now = SystemClock.elapsedRealtime()
        val stamp = databaseFile.lastModified()
        synchronized(lock) {
            if (now - cachedAt < REFRESH_INTERVAL_MS && stamp == cachedStamp) {
                return cached
            }
        }
        val loaded = load(databaseFile)
        synchronized(lock) {
            cached = loaded
            cachedAt = now
            cachedStamp = stamp
        }
        return loaded
    }

    private fun load(databaseFile: File): Override {
        if (!databaseFile.exists()) return Override(false, emptySet())
        return try {
            SQLiteDatabase.openDatabase(
                databaseFile.absolutePath,
                null,
                SQLiteDatabase.OPEN_READONLY
            ).use { database ->
                val enabled = database.rawQuery(
                    "SELECT enabled FROM plm_animation_config WHERE id=1",
                    null
                ).use { cursor ->
                    cursor.moveToFirst() && cursor.getInt(0) == 1
                }
                if (!enabled) return Override(false, emptySet())
                val components = HashSet<String>()
                database.rawQuery(
                    "SELECT componentName FROM plm_animation_icons",
                    null
                ).use { cursor ->
                    while (cursor.moveToNext()) {
                        cursor.getString(0)?.let(components::add)
                    }
                }
                Override(true, components)
            }
        } catch (_: Exception) {
            Override(false, emptySet())
        }
    }

    private data class Override(
        val enabled: Boolean,
        val components: Set<String>
    )
}
