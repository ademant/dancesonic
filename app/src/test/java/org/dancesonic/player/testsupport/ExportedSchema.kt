package org.dancesonic.player.testsupport

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

/** Robolectric runs with the module directory as the working directory. */
private const val SCHEMA_DIR = "schemas/org.dancesonic.player.data.db.DanceSonicDatabase"

/**
 * Creates database [name] at schema [version] from the schema Room exported for it, and lets [seed] fill it, so a
 * migration test starts from exactly what that version shipped. Room checks the migrated tables when it opens them.
 */
fun createFromExportedSchema(
    context: Context,
    name: String,
    version: Int,
    seed: (SupportSQLiteDatabase) -> Unit,
) {
    val schema =
        Json
            .parseToJsonElement(File("$SCHEMA_DIR/$version.json").readText())
            .jsonObject
            .getValue("database")
            .jsonObject
    val config =
        SupportSQLiteOpenHelper.Configuration
            .builder(context)
            .name(name)
            .callback(
                object : SupportSQLiteOpenHelper.Callback(version) {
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
