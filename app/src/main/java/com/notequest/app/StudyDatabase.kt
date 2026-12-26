package com.notequest.app

import android.content.Context
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName="collections")
data class StudyCollection(
 @PrimaryKey(autoGenerate=true) val id:Long=0,
 val name:String,
 @ColumnInfo(defaultValue="'multiple_choice,true_false,fill_blank,word_order'")
 val questionTypes:String="",
 val createdAt:Long=System.currentTimeMillis()
)

@Entity(tableName="notes", indices=[Index("collectionId")])
data class StudyNote(
 @PrimaryKey(autoGenerate=true) val id:Long=0,
 val collectionId:Long,
 val title:String,
 val rawText:String,
 val fullText:String,
 val summary:String,
 val pageCount:Int,
 @ColumnInfo(defaultValue="1") val analysisComplete:Boolean=true,
 val createdAt:Long=System.currentTimeMillis()
)

@Entity(tableName="questions", indices=[Index("collectionId"),Index("concept")])
data class StudyQuestion(
 @PrimaryKey(autoGenerate=true) val id:Long=0,
 val collectionId:Long,
 val noteId:Long,
 val prompt:String,
 val choicesJson:String,
 val correctAnswer:String,
 val explanation:String,
 @ColumnInfo(defaultValue="''") val sourceEvidence:String="",
 val concept:String,
 val difficulty:String,
 val type:String,
 @ColumnInfo(defaultValue="'direct'") val questionStyle:String="direct",
 val createdAt:Long=System.currentTimeMillis(),
 val timesShown:Int=0,
 val timesCorrect:Int=0,
 val lastShownAt:Long=0,
 val nextDueAt:Long=0,
 @ColumnInfo(defaultValue="''") val packDayKey:String="",
 @ColumnInfo(defaultValue="0") val packRevision:Int=0
)

@Entity(tableName="quiz_sessions", indices=[Index("collectionId"),Index("dayKey")])
data class QuizSession(
 @PrimaryKey(autoGenerate=true) val id:Long=0,
 val collectionId:Long,
 val dayKey:String,
 val questionIdsJson:String,
 val answersJson:String="{}",
 val startedAt:Long=System.currentTimeMillis(),
 val submittedAt:Long=0,
 val score:Int=0,
 val total:Int=0,
 val durationSeconds:Long=0,
 @ColumnInfo(defaultValue="0") val currentIndex:Int=0
)

@Entity(tableName="daily_quiz_packs",primaryKeys=["collectionId","dayKey"])
data class DailyQuizPack(
 val collectionId:Long,
 val dayKey:String,
 val questionIdsJson:String="[]",
 val status:String="QUEUED",
 val progress:Int=0,
 val requestedCount:Int=20,
 val actualCount:Int=0,
 val message:String="",
 val startedAt:Long=0,
 val completedAt:Long=0,
 @ColumnInfo(defaultValue="''") val sourceFingerprint:String="",
 @ColumnInfo(defaultValue="0") val revision:Int=0,
 @ColumnInfo(defaultValue="0") val freshGeneration:Boolean=false
)

@Dao
interface StudyDao {
 @Query("SELECT * FROM collections ORDER BY createdAt DESC") fun observeCollections():Flow<List<StudyCollection>>
 @Query("SELECT * FROM collections ORDER BY createdAt DESC") suspend fun getCollections():List<StudyCollection>
 @Insert suspend fun addCollection(item:StudyCollection):Long
 @Update suspend fun updateCollection(item:StudyCollection)
 @Query("SELECT * FROM collections WHERE id=:id LIMIT 1") suspend fun getCollection(id:Long):StudyCollection?
 @Query("DELETE FROM quiz_sessions WHERE collectionId=:id") suspend fun deleteSessionsForCollection(id:Long)
 @Query("DELETE FROM daily_quiz_packs WHERE collectionId=:id") suspend fun deleteDailyPacksForCollection(id:Long)
 @Query("DELETE FROM questions WHERE collectionId=:id") suspend fun deleteQuestionsForCollection(id:Long)
 @Query("DELETE FROM notes WHERE collectionId=:id") suspend fun deleteNotesForCollection(id:Long)
 @Query("DELETE FROM collections WHERE id=:id") suspend fun deleteCollection(id:Long)
 @Query("SELECT * FROM notes WHERE collectionId=:collectionId ORDER BY createdAt DESC") fun observeNotes(collectionId:Long):Flow<List<StudyNote>>
 @Query("SELECT * FROM notes WHERE collectionId=:collectionId ORDER BY createdAt DESC") suspend fun getNotes(collectionId:Long):List<StudyNote>
 @Query("SELECT * FROM notes ORDER BY createdAt DESC") fun observeAllNotes():Flow<List<StudyNote>>
 @Insert suspend fun addNote(note:StudyNote):Long
 @Update suspend fun updateNote(note:StudyNote)
 @Query("SELECT * FROM notes WHERE id=:noteId LIMIT 1") suspend fun getNote(noteId:Long):StudyNote?
 @Query("SELECT COUNT(*) FROM questions WHERE noteId=:noteId") suspend fun countQuestionsForNote(noteId:Long):Int
 @Query("SELECT * FROM questions WHERE collectionId=:collectionId") suspend fun getQuestions(collectionId:Long):List<StudyQuestion>
 @Query("SELECT * FROM questions") fun observeAllQuestions():Flow<List<StudyQuestion>>
 @Insert suspend fun addQuestions(items:List<StudyQuestion>):List<Long>
 @Query("UPDATE questions SET lastShownAt=:now WHERE id=:id") suspend fun markShown(id:Long,now:Long)
 @Query("UPDATE questions SET timesShown=timesShown+1,timesCorrect=timesCorrect+:correct,nextDueAt=:due WHERE id=:id") suspend fun recordAnswer(id:Long,correct:Int,due:Long)
 @Insert suspend fun addSession(session:QuizSession):Long
 @Query("SELECT * FROM quiz_sessions WHERE id=:id LIMIT 1") suspend fun getSession(id:Long):QuizSession?
 @Query("SELECT * FROM quiz_sessions WHERE collectionId=:collectionId AND dayKey=:dayKey AND submittedAt=0 ORDER BY startedAt DESC LIMIT 1") suspend fun getOpenSessionForDay(collectionId:Long,dayKey:String):QuizSession?
 @Query("SELECT * FROM quiz_sessions WHERE collectionId=:collectionId AND dayKey=:dayKey AND submittedAt>0 LIMIT 1") suspend fun getCompletedToday(collectionId:Long,dayKey:String):QuizSession?
 @Query("UPDATE quiz_sessions SET answersJson=:answers,currentIndex=:currentIndex WHERE id=:id") suspend fun saveQuizProgress(id:Long,answers:String,currentIndex:Int)
 @Query("UPDATE quiz_sessions SET answersJson=:answers WHERE id=:id") suspend fun saveAnswers(id:Long,answers:String)
 @Query("UPDATE quiz_sessions SET submittedAt=:submittedAt,score=:score,total=:total,durationSeconds=:duration WHERE id=:id") suspend fun submitSession(id:Long,submittedAt:Long,score:Int,total:Int,duration:Long)
 @Insert(onConflict=OnConflictStrategy.REPLACE) suspend fun putDailyQuizPack(pack:DailyQuizPack)
 @Query("SELECT * FROM daily_quiz_packs WHERE dayKey=:dayKey") fun observeDailyQuizPacks(dayKey:String):Flow<List<DailyQuizPack>>
 @Query("SELECT * FROM daily_quiz_packs WHERE dayKey=:dayKey") suspend fun getDailyQuizPacks(dayKey:String):List<DailyQuizPack>
 @Query("SELECT * FROM daily_quiz_packs WHERE collectionId=:collectionId AND dayKey=:dayKey LIMIT 1") suspend fun getDailyQuizPack(collectionId:Long,dayKey:String):DailyQuizPack?
 @Query("SELECT * FROM daily_quiz_packs WHERE collectionId=:collectionId ORDER BY dayKey DESC") suspend fun getDailyQuizPacksForCollection(collectionId:Long):List<DailyQuizPack>
 @Query("SELECT * FROM daily_quiz_packs WHERE collectionId=:collectionId ORDER BY dayKey DESC LIMIT 1") suspend fun getLatestDailyQuizPack(collectionId:Long):DailyQuizPack?
 @Query("DELETE FROM daily_quiz_packs WHERE collectionId=:collectionId AND dayKey=:dayKey") suspend fun deleteDailyQuizPack(collectionId:Long,dayKey:String)
 @Query("DELETE FROM daily_quiz_packs") suspend fun clearDailyQuizPacks()
 @Query("SELECT * FROM daily_quiz_packs") suspend fun exportDailyQuizPacks():List<DailyQuizPack>
 @Insert suspend fun restoreDailyQuizPacks(items:List<DailyQuizPack>)
 @Query("SELECT * FROM quiz_sessions WHERE submittedAt>0 ORDER BY submittedAt DESC") fun observeCompletedSessions():Flow<List<QuizSession>>
 @Query("SELECT * FROM quiz_sessions WHERE collectionId=:collectionId AND submittedAt>0 ORDER BY submittedAt DESC") suspend fun getCompletedSessions(collectionId:Long):List<QuizSession>
 @Query("SELECT * FROM quiz_sessions WHERE collectionId=:collectionId AND submittedAt=0") suspend fun getOpenSessions(collectionId:Long):List<QuizSession>
 @Query("SELECT COUNT(*) FROM notes") fun noteCount():Flow<Int>
 @Query("SELECT COUNT(*) FROM questions") fun questionCount():Flow<Int>
 @Query("SELECT COUNT(*) FROM quiz_sessions WHERE submittedAt>0") fun quizCount():Flow<Int>
 @Query("SELECT * FROM collections") suspend fun exportCollections():List<StudyCollection>
 @Query("SELECT * FROM notes") suspend fun exportNotes():List<StudyNote>
 @Query("SELECT * FROM questions") suspend fun exportQuestions():List<StudyQuestion>
 @Query("SELECT * FROM quiz_sessions") suspend fun exportSessions():List<QuizSession>
 @Query("DELETE FROM quiz_sessions") suspend fun clearSessions()
 @Query("DELETE FROM questions") suspend fun clearQuestions()
 @Query("DELETE FROM notes") suspend fun clearNotes()
 @Query("DELETE FROM collections") suspend fun clearCollections()
 @Insert suspend fun restoreCollections(items:List<StudyCollection>)
 @Insert suspend fun restoreNotes(items:List<StudyNote>)
 @Insert suspend fun restoreQuestions(items:List<StudyQuestion>)
 @Insert suspend fun restoreSessions(items:List<QuizSession>)
}

@Database(entities=[StudyCollection::class,StudyNote::class,StudyQuestion::class,QuizSession::class,DailyQuizPack::class],version=8,exportSchema=false)
abstract class StudyDatabase:RoomDatabase(){
 abstract fun dao():StudyDao
 companion object{
  @Volatile private var INSTANCE:StudyDatabase?=null
  private val MIGRATION_1_2=object:Migration(1,2){
   override fun migrate(database:SupportSQLiteDatabase){
    database.execSQL("ALTER TABLE notes ADD COLUMN analysisComplete INTEGER NOT NULL DEFAULT 1")
   }
  }
  private val MIGRATION_2_3=object:Migration(2,3){
   override fun migrate(database:SupportSQLiteDatabase){
    database.execSQL("ALTER TABLE questions ADD COLUMN sourceEvidence TEXT NOT NULL DEFAULT ''")
   }
  }
  private val MIGRATION_3_4=object:Migration(3,4){
   override fun migrate(database:SupportSQLiteDatabase){
    database.execSQL("ALTER TABLE collections ADD COLUMN questionTypes TEXT NOT NULL DEFAULT 'multiple_choice,true_false,fill_blank,word_order'")
   }
  }
  private val MIGRATION_4_5=object:Migration(4,5){
   override fun migrate(database:SupportSQLiteDatabase){
    database.execSQL("ALTER TABLE quiz_sessions ADD COLUMN currentIndex INTEGER NOT NULL DEFAULT 0")
    database.execSQL("CREATE TABLE IF NOT EXISTS daily_quiz_packs (collectionId INTEGER NOT NULL, dayKey TEXT NOT NULL, questionIdsJson TEXT NOT NULL, status TEXT NOT NULL, progress INTEGER NOT NULL, requestedCount INTEGER NOT NULL, actualCount INTEGER NOT NULL, message TEXT NOT NULL, startedAt INTEGER NOT NULL, completedAt INTEGER NOT NULL, PRIMARY KEY(collectionId,dayKey))")
   }
  }
  private val MIGRATION_5_6=object:Migration(5,6){
   override fun migrate(database:SupportSQLiteDatabase){
    database.execSQL("ALTER TABLE questions ADD COLUMN packDayKey TEXT NOT NULL DEFAULT ''")
    database.execSQL("ALTER TABLE questions ADD COLUMN packRevision INTEGER NOT NULL DEFAULT 0")
    database.execSQL("ALTER TABLE daily_quiz_packs ADD COLUMN sourceFingerprint TEXT NOT NULL DEFAULT ''")
    database.execSQL("ALTER TABLE daily_quiz_packs ADD COLUMN revision INTEGER NOT NULL DEFAULT 0")
   }
  }
  private val MIGRATION_6_7=object:Migration(6,7){
   override fun migrate(database:SupportSQLiteDatabase){
    database.execSQL("ALTER TABLE daily_quiz_packs ADD COLUMN freshGeneration INTEGER NOT NULL DEFAULT 0")
   }
  }
  private val MIGRATION_7_8=object:Migration(7,8){
   override fun migrate(database:SupportSQLiteDatabase){
    database.execSQL("ALTER TABLE questions ADD COLUMN questionStyle TEXT NOT NULL DEFAULT 'direct'")
   }
  }
  fun get(context:Context):StudyDatabase=INSTANCE?: synchronized(this){
   INSTANCE?:Room.databaseBuilder(context.applicationContext,StudyDatabase::class.java,"notequest.db")
    .addMigrations(MIGRATION_1_2,MIGRATION_2_3,MIGRATION_3_4,MIGRATION_4_5,MIGRATION_5_6,MIGRATION_6_7,MIGRATION_7_8)
    .build().also{INSTANCE=it}
  }
 }
}
