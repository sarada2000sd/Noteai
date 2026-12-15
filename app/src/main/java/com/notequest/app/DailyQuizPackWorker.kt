package com.notequest.app

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.WorkManager
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.ExistingWorkPolicy
import androidx.work.workDataOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.util.concurrent.TimeUnit

class DailyQuizPackWorker(context:Context,params:WorkerParameters):CoroutineWorker(context,params){
 override suspend fun doWork():Result=withContext(Dispatchers.IO){
  val collectionId=inputData.getLong(KEY_COLLECTION_ID,-1L)
  val dayKey=inputData.getString(KEY_DAY_KEY).orEmpty()
  if(collectionId<=0||dayKey.isBlank())return@withContext Result.failure()

  val dao=StudyDatabase.get(applicationContext).dao()
  var pack=dao.getDailyQuizPack(collectionId,dayKey)?:return@withContext Result.failure()
  if(pack.status=="READY")return@withContext Result.success()

  suspend fun update(
   status:String,
   progress:Int,
   message:String,
   ids:String=pack.questionIdsJson,
   actual:Int=pack.actualCount
  ){
   pack=pack.copy(
    status=status,
    progress=progress.coerceIn(0,100),
    message=message,
    questionIdsJson=ids,
    actualCount=actual,
    startedAt=if(pack.startedAt==0L)System.currentTimeMillis() else pack.startedAt,
    completedAt=if(status=="READY"||status=="FAILED")System.currentTimeMillis() else 0L
   )
   dao.putDailyQuizPack(pack)
  }

  try{
   update("WORKING",5,"Checking saved notes and question bank…")
   val collection=dao.getCollection(collectionId)
    ?:run{update("FAILED",0,"This collection no longer exists.");return@withContext Result.failure()}
   val enabledTypes=collection.questionTypes.split(",").map{it.trim()}.filter{it.isNotBlank()}.toSet()
   if(enabledTypes.isEmpty()){
    update("FAILED",0,"Enable at least one question type in this collection.")
    return@withContext Result.failure()
   }
   val notes=dao.getNotes(collectionId).filter{it.analysisComplete&&it.fullText.isNotBlank()}
   if(notes.isEmpty()){
    update("FAILED",0,"No completed study notes are available yet.")
    return@withContext Result.failure()
   }

   val requested=pack.requestedCount.coerceIn(5,40)
   val allQuestions=dao.getQuestions(collectionId)
   var allowed=allQuestions.filter{it.type in enabledTypes}
   var selected=QuestionSelector.makePack(allowed,requested,System.currentTimeMillis(),enabledTypes)
   fun missingTypes():Set<String> = enabledTypes-allowed.map{it.type}.toSet()

   if(selected.size<requested||missingTypes().isNotEmpty()){
    val missing=requested-selected.size
    update("WORKING",25,"Preparing more questions for the enabled formats…",actual=selected.size)
    val apiKey=LocalVault(applicationContext).read()
    if(apiKey.isBlank()){
     update("FAILED",0,"The question bank has ${selected.size}/$requested questions. Add a Gemini API key to generate the missing questions.",actual=selected.size)
     return@withContext Result.failure()
    }

    val client=GeminiClient(apiKey,ModelRouter(applicationContext))
    val orderedNotes=notes.sortedBy{note->
     allQuestions.count{it.noteId==note.id}
    }
    var lastGenerationError=""
    var generatedAny=false
    for((noteIndex,note) in orderedNotes.withIndex()){
     if(selected.size>=requested&&missingTypes().isEmpty())break
     val stillMissing=(requested-selected.size).coerceAtLeast(0)
     val typesToGenerate=missingTypes().ifEmpty{enabledTypes}
     val generationCount=(stillMissing+typesToGenerate.size*2+3).coerceIn(6,24)
     val generationProgress=42+((noteIndex.toFloat()/orderedNotes.size.coerceAtLeast(1))*30f).toInt()
     update(
      "WORKING",generationProgress,
      "Generating questions from note ${noteIndex+1} of ${orderedNotes.size}…",
      actual=selected.size
     )
     val generated=client.generateQuestions(
      collectionId,note.id,note.fullText,generationCount,typesToGenerate
     )
     if(generated.isFailure){
      lastGenerationError=generated.exceptionOrNull()?.message?:"Question generation failed."
      continue
     }
     val latestExisting=dao.getQuestions(collectionId)
     val additions=generated.getOrThrow()
      .filter{it.type in enabledTypes}
      .filter{candidate->latestExisting.none{QuestionSelector.isSimilarQuestion(it.prompt,candidate.prompt)}}
      .map{q->
       StudyQuestion(
        collectionId=collectionId,
        noteId=note.id,
        prompt=q.prompt,
        choicesJson=JSONArray(q.choices).toString(),
        correctAnswer=q.answer,
        explanation=q.explanation,
        sourceEvidence=q.sourceEvidence,
        concept=q.concept,
        difficulty=q.difficulty,
        type=q.type
       )
      }
     if(additions.isNotEmpty()){
      dao.addQuestions(additions)
      generatedAny=true
     }
     allowed=dao.getQuestions(collectionId).filter{it.type in enabledTypes}
     selected=QuestionSelector.makePack(allowed,requested,System.currentTimeMillis(),enabledTypes)
    }
    if(!generatedAny&&selected.size<requested&&lastGenerationError.isNotBlank()){
     update(
      "FAILED",0,
      "Could not complete today's pack: $lastGenerationError",
      actual=selected.size
     )
     return@withContext Result.failure()
    }
    update("WORKING",78,"Balancing questions across the enabled formats…",actual=selected.size)
   }

   val missingAtEnd=missingTypes()
   if(selected.size<requested||missingAtEnd.isNotEmpty()){
    val detail=if(missingAtEnd.isNotEmpty())"No valid questions were available for: ${missingAtEnd.joinToString(", ")}." else "Only ${selected.size}/$requested distinct questions are available."
    update(
     "FAILED",0,
     "$detail Add more notes or enable other question types, then retry.",
     actual=selected.size
    )
    return@withContext Result.failure()
   }

   val ids=JSONArray(selected.map{it.id}).toString()
   update("READY",100,"Today's quiz pack is ready.",ids,selected.size)
   Result.success()
  }catch(cancelled:kotlinx.coroutines.CancellationException){
   throw cancelled
  }catch(error:Exception){
   val reason=error.message?: "An unexpected error interrupted pack generation."
   update("FAILED",0,"Today's pack was not completed: $reason")
   Result.failure()
  }
 }

 companion object{
  private const val KEY_COLLECTION_ID="collection_id"
  private const val KEY_DAY_KEY="day_key"
  const val WORK_TAG="notequest_daily_quiz_pack"

  fun schedule(context:Context,collectionId:Long,dayKey:String){
   val request=OneTimeWorkRequestBuilder<DailyQuizPackWorker>()
    .setInputData(workDataOf(KEY_COLLECTION_ID to collectionId,KEY_DAY_KEY to dayKey))
    .addTag(WORK_TAG)
    .setBackoffCriteria(androidx.work.BackoffPolicy.EXPONENTIAL,30,TimeUnit.SECONDS)
    .build()
   WorkManager.getInstance(context).enqueueUniqueWork(
    "daily-quiz-pack-$collectionId-$dayKey",
    ExistingWorkPolicy.REPLACE,
    request
   )
  }
 }
}
