package ru.mailmind.app.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        AccountEntity::class,
        FolderEntity::class,
        MessageEntity::class,
        ClassificationCacheEntity::class,
    ],
    version = 2,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun accountDao(): AccountDao
    abstract fun folderDao(): FolderDao
    abstract fun messageDao(): MessageDao
    abstract fun classificationCacheDao(): ClassificationCacheDao

    companion object {
        fun create(context: Context): AppDatabase =
            Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, "mailmind.db")
                .addMigrations(MIGRATION_1_2)
                .fallbackToDestructiveMigration()
                .build()

        /**
         * Добавляет кэш разметки по RFC Message-ID и один раз заполняет его
         * разметкой уже существующих писем. Сами письма и аккаунты не меняются.
         */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `classification_cache` (" +
                        "`accountId` INTEGER NOT NULL, " +
                        "`messageId` TEXT NOT NULL, " +
                        "`category` TEXT NOT NULL, " +
                        "`importance` INTEGER NOT NULL, " +
                        "`needsReply` INTEGER NOT NULL, " +
                        "`summary` TEXT NOT NULL, " +
                        "`reason` TEXT NOT NULL, " +
                        "`confidence` REAL NOT NULL, " +
                        "`classifiedAt` INTEGER NOT NULL, " +
                        "`classificationSource` TEXT NOT NULL, " +
                        "PRIMARY KEY(`accountId`, `messageId`))",
                )
                // Синтетические Message-ID для писем без заголовка содержат
                // @mailmind.local и зависят от папки/UID — их кэшировать нельзя.
                val realId = "m.messageId IS NOT NULL AND TRIM(m.messageId) <> '' " +
                    "AND m.messageId NOT LIKE '%@mailmind.local' " +
                    "AND m.category IS NOT NULL AND m.classificationSource IS NOT NULL"
                db.execSQL(
                    "INSERT OR REPLACE INTO `classification_cache` " +
                        "(`accountId`, `messageId`, `category`, `importance`, `needsReply`, " +
                        "`summary`, `reason`, `confidence`, `classifiedAt`, `classificationSource`) " +
                        "SELECT m.accountId, TRIM(m.messageId), m.category, m.importance, m.needsReply, " +
                        "COALESCE(m.summary, ''), COALESCE(m.reason, ''), COALESCE(m.confidence, 0.0), " +
                        "COALESCE(m.classifiedAt, 0), m.classificationSource " +
                        "FROM messages m WHERE $realId AND NOT EXISTS (" +
                        "SELECT 1 FROM messages b WHERE b.accountId = m.accountId " +
                        "AND TRIM(b.messageId) = TRIM(m.messageId) " +
                        "AND b.messageId NOT LIKE '%@mailmind.local' " +
                        "AND b.category IS NOT NULL AND b.classificationSource IS NOT NULL AND (" +
                        "(CASE b.classificationSource WHEN 'AI' THEN 1 ELSE 0 END) > " +
                        "(CASE m.classificationSource WHEN 'AI' THEN 1 ELSE 0 END) OR (" +
                        "(CASE b.classificationSource WHEN 'AI' THEN 1 ELSE 0 END) = " +
                        "(CASE m.classificationSource WHEN 'AI' THEN 1 ELSE 0 END) " +
                        "AND COALESCE(b.classifiedAt, 0) > COALESCE(m.classifiedAt, 0))))",
                )
            }
        }
    }
}
