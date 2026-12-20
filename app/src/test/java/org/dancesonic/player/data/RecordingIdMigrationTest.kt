package org.dancesonic.player.data

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.dancesonic.player.data.db.DanceSonicDatabase
import org.dancesonic.player.data.db.MIGRATION_21_22
import org.dancesonic.player.data.db.recordingKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RecordingIdMigrationTest {
    /**
     * Builds a version 21 database from its exported schema, migrates it, and lets Room open it: Room checks that the
     * migrated tables match the version 22 schema and refuses to open them otherwise.
     */
    @Test
    fun `migration 21 to 22 adds an empty recording id and keeps every track`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-21-22.db"
        context.deleteDatabase(name)
        createVersion21(context, name) { db ->
            db.execSQL("INSERT INTO artist (id, name, syncedAt) VALUES ('ar-1', 'Duo', 1)")
            db.execSQL("INSERT INTO album (id, artistId, name, syncedAt) VALUES ('al-1', 'ar-1', 'Album', 1)")
            db.execSQL(
                "INSERT INTO track (id, albumId, artistName, title, mbid, syncedAt) VALUES " +
                    "('s-1', 'al-1', 'Duo', 'Tagged', '$MBID', 1), ('s-2', 'al-1', 'Duo', 'Untagged', NULL, 1)",
            )
        }

        val room =
            Room
                .databaseBuilder(context, DanceSonicDatabase::class.java, name)
                .addMigrations(MIGRATION_21_22)
                .allowMainThreadQueries()
                .build()
        try {
            runBlocking {
                val tagged = room.trackDao().get("s-1")
                val untagged = room.trackDao().get("s-2")
                assertEquals(MBID, tagged?.recordingKey)
                assertNull(untagged?.recordingId)
                assertNull(untagged?.recordingKey)
                assertNull(untagged?.recordingCheckedAt)
                assertEquals(listOf(MBID), room.trackDao().allMbids())
            }
        } finally {
            room.close()
            context.deleteDatabase(name)
        }
    }

    private fun createVersion21(
        context: Context,
        name: String,
        seed: (SupportSQLiteDatabase) -> Unit,
    ) {
        val schema =
            Json
                .parseToJsonElement(File(SCHEMA_21).readText())
                .jsonObject
                .getValue("database")
                .jsonObject
        val config =
            SupportSQLiteOpenHelper.Configuration
                .builder(context)
                .name(name)
                .callback(
                    object : SupportSQLiteOpenHelper.Callback(VERSION_21) {
                        override fun onCreate(db: SupportSQLiteDatabase) {
                            schemaStatements(schema).forEach(db::execSQL)
                            seed(db)
                        }

                        override fun onUpgrade(
                            db: SupportSQLiteDatabase,
                            oldVersion: Int,
                            newVersion: Int,
                        ) = Unit
                    },
                ).build()
        FrameworkSQLiteOpenHelperFactory().create(config).use { it.writableDatabase }
    }

    /** Every statement that creates the schema: tables, their indices, views, and Room's identity table. */
    private fun schemaStatements(schema: JsonObject): List<String> {
        val entities = schema.getValue("entities").jsonArray.map { it.jsonObject }
        val tables =
            entities.flatMap { entity ->
                val table = entity.getValue("tableName").jsonPrimitive.content
                val indices = entity["indices"]?.jsonArray.orEmpty().map { it.jsonObject }
                (listOf(entity) + indices).map {
                    it
                        .getValue("createSql")
                        .jsonPrimitive.content
                        .named(table)
                }
            }
        val views =
            schema["views"]?.jsonArray.orEmpty().map {
                val view = it.jsonObject
                view
                    .getValue("createSql")
                    .jsonPrimitive.content
                    .named(view.getValue("viewName").jsonPrimitive.content)
            }
        val setup = schema.getValue("setupQueries").jsonArray.map { it.jsonPrimitive.content }
        return tables + views + setup
    }

    private fun String.named(table: String): String = replace("\${TABLE_NAME}", table).replace("\${VIEW_NAME}", table)

    private companion object {
        const val MBID = "7f9c2a1e-0d3b-4c5a-9e8f-1a2b3c4d5e6f"
        const val VERSION_21 = 21

        /** Robolectric runs with the module directory as the working directory. */
        const val SCHEMA_21 = "schemas/org.dancesonic.player.data.db.DanceSonicDatabase/21.json"
    }
}
