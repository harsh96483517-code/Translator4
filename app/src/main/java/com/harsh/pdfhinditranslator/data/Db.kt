package com.harsh.pdfhinditranslator.data

import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "docs")
data class DocEntity(
    @PrimaryKey val id: String,
    val name: String,
    val originalPath: String,
    val pageCount: Int,
    val sizeBytes: Long,
    val thumbPath: String?,
    val kind: String, // TEXT, SCANNED, MIXED
    val addedAt: Long,
    val status: String = "IMPORTED", // IMPORTED QUEUED RUNNING OCR_REVIEW DONE FAILED CANCELLED
    val stage: String = "",
    val curPage: Int = 0,
    val totalPages: Int = 0,
    val percent: Int = 0,
    val etaSec: Int = -1,
    val error: String? = null,
    val translatedPath: String? = null,
    val summaryPath: String? = null,
    val failedPages: String = "",
    val ocrPages: Int = 0,
    val lastReadPage: Int = 0,
    val optionsJson: String = ""
)

@Entity(tableName = "history")
data class HistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val docId: String,
    val name: String,
    val finishedAt: Long,
    val status: String,
    val pagesDone: Int,
    val pagesTotal: Int,
    val failedCount: Int,
    val outputPath: String?
)

@Entity(tableName = "bookmarks")
data class BookmarkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val path: String,
    val page: Int
)

@Dao
interface AppDao {
    @Query("SELECT * FROM docs ORDER BY addedAt DESC") fun docs(): Flow<List<DocEntity>>
    @Query("SELECT * FROM docs WHERE id=:id") fun doc(id: String): Flow<DocEntity?>
    @Query("SELECT * FROM docs WHERE id=:id") suspend fun docOnce(id: String): DocEntity?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsert(d: DocEntity)
    @Query("UPDATE docs SET status=:status, error=:error WHERE id=:id") suspend fun setStatus(id: String, status: String, error: String?)
    @Query("UPDATE docs SET stage=:stage, curPage=:cur, totalPages=:total, percent=:pct, etaSec=:eta, status='RUNNING', error=NULL WHERE id=:id")
    suspend fun progress(id: String, stage: String, cur: Int, total: Int, pct: Int, eta: Int)
    @Query("UPDATE docs SET optionsJson=:json WHERE id=:id") suspend fun setOptions(id: String, json: String)
    @Query("UPDATE docs SET ocrPages=:n WHERE id=:id") suspend fun setOcrPages(id: String, n: Int)
    @Query("UPDATE docs SET name=:name WHERE id=:id") suspend fun rename(id: String, name: String)
    @Query("UPDATE docs SET lastReadPage=:p WHERE id=:id") suspend fun setLastRead(id: String, p: Int)
    @Query("UPDATE docs SET translatedPath=NULL, summaryPath=NULL, status='IMPORTED', failedPages='', percent=0, stage='', error=NULL WHERE id=:id")
    suspend fun clearTranslation(id: String)
    @Query("DELETE FROM docs WHERE id=:id") suspend fun delete(id: String)

    @Query("SELECT * FROM history ORDER BY finishedAt DESC LIMIT 50") fun history(): Flow<List<HistoryEntity>>
    @Insert suspend fun insertHistory(h: HistoryEntity)
    @Query("DELETE FROM history") suspend fun clearHistory()

    @Query("SELECT * FROM bookmarks WHERE path=:p ORDER BY page") fun bookmarks(p: String): Flow<List<BookmarkEntity>>
    @Insert suspend fun addBookmark(b: BookmarkEntity)
    @Query("DELETE FROM bookmarks WHERE path=:p AND page=:page") suspend fun removeBookmark(p: String, page: Int)
}

@Database(entities = [DocEntity::class, HistoryEntity::class, BookmarkEntity::class], version = 1, exportSchema = false)
abstract class AppDb : RoomDatabase() {
    abstract fun dao(): AppDao

    companion object {
        @Volatile private var inst: AppDb? = null
        fun get(ctx: Context): AppDb = inst ?: synchronized(this) {
            inst ?: Room.databaseBuilder(ctx.applicationContext, AppDb::class.java, "app.db")
                .fallbackToDestructiveMigration().build().also { inst = it }
        }
    }
}
