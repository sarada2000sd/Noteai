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
   var allQuestions=dao.getQuestions(collectionId)
   var allowed=allQuestions
    .filter{it.type in enabledTypes}
    .distinctBy{QuestionSelector.normalize(it.prompt)}
   val targets=QuestionSelector.typeTargets(requested,enabledTypes)

   fun typeDeficits():Map<String,Int>{
    val counts=allowed.groupingBy{it.type}.eachCount()
    return targets.mapValues{(type,target)->(target-(counts[type]?:0)).coerceAtLeast(0)}
     .filterValues{it>0}
   }
   var selected=QuestionSelector.makePack(allowed,requested,System.currentTimeMillis(),enabledTypes)

   if(selected.size<requested||typeDeficits().isNotEmpty()){
    update("WORKING",25,"Building today's pack in verified batches…",actual=selected.size)
    val apiKey=LocalVault(applicationContext).read()
    if(apiKey.isBlank()){
     val missing=typeDeficits()
     val details=if(missing.isEmpty())"" else " Missing type quotas: "+missing.entries.joinToString{it.key+" "+it.value}
     update("FAILED",0,"The question bank has ${selected.size}/$requested questions.$details Add a Gemini API key to generate the missing questions.",actual=selected.size)
     return@withContext Result.failure()
    }

    val client=GeminiClient(apiKey,ModelRouter(applicationContext))
    val batchSize=6
    val maxAttempts=((requested+batchSize-1)/batchSize*3+2).coerceIn(8,18)
    var attempts=0
    var consecutiveNoProgress=0
    var lastGenerationError=""

    while(attempts<maxAttempts&&(selected.size<requested||typeDeficits().isNotEmpty())){
     val deficits=typeDeficits()
     val batchTypes=QuestionSelector.batchTargets(deficits,batchSize)
     if(batchTypes.isEmpty())break

     val noteOrder=notes.sortedBy{note->allowed.count{it.noteId==note.id}}
     val note=noteOrder[attempts%noteOrder.size]
     val progress=30+((attempts.toFloat()/maxAttempts)*45f).toInt()
     val requestedThisBatch=batchTypes.values.sum()
     update(
      "WORKING",progress,
      "Generating batch ${attempts+1} · $requestedThisBatch question(s) from ${note.title}…",
      actual=selected.size
     )

     val generated=client.generateQuestions(
      collectionId=collectionId,
      noteId=note.id,
      text=note.fullText,
      count=requestedThisBatch,
      enabledTypes=batchTypes.keys,
      excludedPrompts=allQuestions.map{it.prompt},
      requestedTypeCounts=batchTypes
     )

     if(generated.isFailure){
      lastGenerationError=generated.exceptionOrNull()?.message?:"Question generation failed."
      consecutiveNoProgress++
     }else{
      val additions=generated.getOrThrow()
       .filter{it.type in batchTypes.keys}
       .filter{candidate->
        allQuestions.none{QuestionSelector.isSimilarQuestion(it.prompt,candidate.prompt)}
       }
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
       allQuestions=dao.getQuestions(collectionId)
       allowed=allQuestions
        .filter{it.type in enabledTypes}
        .distinctBy{QuestionSelector.normalize(it.prompt)}
       selected=QuestionSelector.makePack(allowed,requested,System.currentTimeMillis(),enabledTypes)
       consecutiveNoProgress=0
      }else{
       consecutiveNoProgress++
      }
     }
     attempts++
     if(consecutiveNoProgress>=4)break
    }

    val finalDeficits=typeDeficits()
    if(selected.size<requested||finalDeficits.isNotEmpty()){
     val formatDetails=targets.entries.joinToString(", "){(type,target)->
      val have=allowed.count{it.type==type}
      "$type $have/$target"
     }
     val detail=if(lastGenerationError.isNotBlank()&&selected.size==0){
      "Gemini could not generate valid questions: $lastGenerationError"
     }else{
      "Generated ${selected.size}/$requested valid questions. Format coverage: $formatDetails."
     }
     update(
      "FAILED",0,
      "$detail The app stopped after $attempts batches to avoid repeating the same failed request. Add more source notes or adjust enabled question types, then tap Retry.",
      actual=selected.size
     )
     return@withContext Result.failure()
    }
    update("WORKING",88,"Checking the final question count and format balance…",actual=selected.size)
   }

   selected=QuestionSelector.makePack(allowed,requested,System.currentTimeMillis(),enabledTypes)
   if(selected.size!=requested){
    update(
     "FAILED",0,
     "Final pack validation failed: ${selected.size}/$requested unique questions are available. No incomplete pack was marked ready.",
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
