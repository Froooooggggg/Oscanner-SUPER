package dev.olaf.oscanner.core.data.db

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        FolderEntity::class,
        DocumentEntity::class,
        PageEntity::class,
        PageFts::class,
        TagEntity::class,
        DocumentTagCrossRef::class,
    ],
    version = 5,
    exportSchema = true,
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3), AutoMigration(from = 3, to = 4)],
)
abstract class OscannerDatabase : RoomDatabase() {
    abstract fun documents(): DocumentDao
    abstract fun folders(): FolderDao
    abstract fun pages(): PageDao
    abstract fun tags(): TagDao

    companion object {
        fun create(context: Context): OscannerDatabase =
            Room.databaseBuilder(context, OscannerDatabase::class.java, "oscanner.db")
                .addMigrations(upgradePages).build()

        internal val upgradePages = object : androidx.room.migration.Migration(4, 5) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE pages ADD COLUMN revision INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE pages ADD COLUMN rebuilt INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE documents ADD COLUMN sourceJob TEXT")
                db.execSQL("UPDATE pages SET rebuilt = 1 WHERE originalPath LIKE '%/rebuild-%/original.jpg'")
                // v4 could keep an unmasked cache across a failed edit. Never trust it after upgrade.
                db.execSQL("""UPDATE pages SET revision = 1, renderPath = NULL, thumbPath = NULL,
                    ocrText = NULL WHERE editsJson LIKE '%"redact"%'""")
                // Room suspends external-content FTS triggers during schema upgrades.
                db.execSQL("INSERT INTO pages_fts(pages_fts) VALUES('rebuild')")
            }
        }
    }
}
