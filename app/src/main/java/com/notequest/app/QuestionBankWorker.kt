package com.notequest.app

import android.content.Context
import androidx.work.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

class QuestionBankWorker(context:Context,params:WorkerParameters):CoroutineWorker(context,params){
 override suspend fun doWork():Result=withContext(Dispatchers.IO){
  val noteId=inputData.getLong(KEY_NOTE_ID,-1L)
  val collectionId=inputData.getLong(KEY_COLLECTION_ID,-1L)
  if(noteId<=0||collectionId<=0)return@withContext Result.failure()
  val key=LocalVault(applicationContext).read()
  if(key.isBlank())return@withContext Result.failure()
  val dao=StudyDatabase.get(applicationContext).dao()
  val note=dao.getNote(noteId)?:return@withContext Result.failure()
  if(!note.analysisComplete)return@withContext Result.failure()
  val collection=dao.getCollection(collectionId)?:return@withContext Result.failure()
  val enabledTypes=collection.questionTypes.split(",").map{it.trim()}.filter{it.isNotBlank()}.toSet()
  if(enabledTypes.isEmpty())return@withContext Result.success()
  val existing=dao.getQuestions(collectionId)
  val existingForNote=existing.filter{it.noteId==noteId}
  val missingTypes=enabledTypes-existingForNote.map{it.type}.toSet()
  if(missingTypes.isEmpty())return@withContext Result.success()
  val result=GeminiClient(key,ModelRouter(applicationContext)).generateQuestions(
   collectionId,noteId,note.fullText,30,missingTypes
  )
  if(result.isFailure)return@withContext if(runAttemptCount<5)Result.retry() else Result.failure()
  val bank=result.getOrThrow()
   .filter{q->q.type in missingTypes&&existing.none{QuestionSelector.isSimilarQuestion(it.prompt,q.prompt)}}
   .map{q->StudyQuestion(collectionId=collectionId,noteId=noteId,prompt=q.prompt,choicesJson=org.json.JSONArray(q.choices).toString(),correctAnswer=q.answer,explanation=q.explanation,sourceEvidence=q.sourceEvidence,concept=q.concept,difficulty=q.difficulty,type=q.type)}
  if(bank.isNotEmpty())dao.addQuestions(bank)
  val generatedTypes=bank.map{it.type}.toSet()
  if((missingTypes-generatedTypes).isNotEmpty()&&runAttemptCount<2)Result.retry()
  else Result.success()
 }
 companion object{
  const val WORK_TAG="notequest_question_bank"
  private const val KEY_NOTE_ID="note_id"
  private const val KEY_COLLECTION_ID="collection_id"
  fun schedule(context:Context,collectionId:Long,noteId:Long){
   val request=OneTimeWorkRequestBuilder<QuestionBankWorker>()
    .setInputData(workDataOf(KEY_NOTE_ID to noteId,KEY_COLLECTION_ID to collectionId))
    .addTag(WORK_TAG)
    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL,30,TimeUnit.SECONDS)
    .build()
   WorkManager.getInstance(context).enqueueUniqueWork("question-bank-$noteId",ExistingWorkPolicy.KEEP,request)
  }
 }
}
