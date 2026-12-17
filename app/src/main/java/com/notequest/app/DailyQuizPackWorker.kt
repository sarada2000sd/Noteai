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
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

fun noteSetFingerprint(notes:List<StudyNote>):String{
 val source=notes
  .filter{it.analysisComplete&&it.fullText.isNotBlank()}
  .sortedBy{it.id}
  .joinToString("\u001e"){note->
   "${note.id}\u001f${note.createdAt}\u001f${note.fullText}"
  }
 val bytes=MessageDigest.getInstance("SHA-256").digest(source.toByteArray(Charsets.UTF_8))
 return bytes.joinToString(""){(it.toInt() and 0xff).toString(16).padStart(2,'0')}
}

fun dailyPackFingerprint(notes:List<StudyNote>,enabledTypes:Set<String>,requestedCount:Int):String{
 val source=noteSetFingerprint(notes)+"\\u001e"+enabledTypes.sorted().joinToString(",")+"\\u001e"+requestedCount
 val bytes=MessageDigest.getInstance("SHA-256").digest(source.toByteArray(Charsets.UTF_8))
 return bytes.joinToString(""){(it.toInt() and 0xff).toString(16).padStart(2,'0')}
}

fun isDailyPackCandidate(pack:DailyQuizPack?,currentFingerprint:String):Boolean{
 if(pack!=null&&pack.status in setOf("QUEUED","WORKING"))return false
 return pack==null||
  pack.sourceFingerprint!=currentFingerprint||
  pack.status in setOf("FAILED","STALE")
}

fun dailyPackSourceMatches(
 expectedFingerprint:String,
 notes:List<StudyNote>,
 enabledTypes:Set<String>,
 requestedCount:Int
):Boolean = expectedFingerprint==dailyPackFingerprint(notes,enabledTypes,requestedCount)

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
    completedAt=if(status=="READY"||status=="FAILED"||status=="STALE")System.currentTimeMillis() else 0L
   )
   dao.putDailyQuizPack(pack)
  }

  try{
   update("WORKING",4,"Reading all saved notes in this chat…")
   val collection=dao.getCollection(collectionId)
    ?:run{update("FAILED",0,"This collection no longer exists.");return@withContext Result.failure()}
   val enabledTypes=collection.questionTypes.split(",").map{it.trim()}.filter{it.isNotBlank()}.toSet()
   if(enabledTypes.isEmpty()){
    update("FAILED",0,"Enable at least one question type in this collection.")
    return@withContext Result.failure()
   }

   val notes=dao.getNotes(collectionId)
    .filter{it.analysisComplete&&it.fullText.isNotBlank()}
    .sortedBy{it.createdAt}
   if(notes.isEmpty()){
    update("FAILED",0,"No completed study notes are available yet.")
    return@withContext Result.failure()
   }

   val fingerprint=dailyPackFingerprint(notes,enabledTypes,pack.requestedCount)
   if(pack.sourceFingerprint.isNotBlank()&&!dailyPackSourceMatches(pack.sourceFingerprint,notes,enabledTypes,pack.requestedCount)){
    update("STALE",0,"New notes were added. Tap Today Quiz Pack again to rebuild from all notes.")
    return@withContext Result.failure()
   }
   if(pack.sourceFingerprint.isBlank()){
    pack=pack.copy(sourceFingerprint=fingerprint)
    dao.putDailyQuizPack(pack)
   }

   val requested=pack.requestedCount.coerceIn(5,40)
   val allQuestions=dao.getQuestions(collectionId)
   var revisionQuestions=(if(pack.freshGeneration){
    QuestionSelector.freshPackQuestions(allQuestions,dayKey,pack.revision,enabledTypes)
   }else{
    allQuestions.filter{it.type in enabledTypes}
   }).distinctBy{QuestionSelector.normalize(it.prompt)}
   val targets=QuestionSelector.typeTargets(requested,enabledTypes)

   fun typeDeficits():Map<String,Int>{
    val counts=revisionQuestions.groupingBy{it.type}.eachCount()
    return targets.mapValues{(type,target)->(target-(counts[type]?:0)).coerceAtLeast(0)}
     .filterValues{it>0}
   }

   var selected=QuestionSelector.makePack(revisionQuestions,requested,System.currentTimeMillis(),enabledTypes)
   if(selected.size<requested||typeDeficits().isNotEmpty()){
    update(
     "WORKING",15,
     if(pack.freshGeneration)"Preparing a brand-new question set from all saved notes…" else "Filling missing formats from the saved question bank…",
     actual=selected.size
    )
    val apiKey=LocalVault(applicationContext).read()
    if(apiKey.isBlank()){
     update("FAILED",0,"Add your Gemini API key in Settings to generate today's fresh questions.",actual=selected.size)
     return@withContext Result.failure()
    }

    val noteIds=notes.map{it.id}.toSet()
    val combinedSource=notes.joinToString("\n\n") { note->
     "[SOURCE_NOTE_ID: ${note.id} | NOTE_TITLE: ${note.title}]\n${note.fullText}"
    }
    val excludedPrompts=allQuestions
     .sortedByDescending{it.createdAt}
     .map{it.prompt}
     .distinct()
    val client=GeminiClient(apiKey,ModelRouter(applicationContext))
    val batchSize=6
    val maxAttempts=((requested+batchSize-1)/batchSize*4+4).coerceIn(12,24)
    var attempts=0
    var consecutiveNoProgress=0
    var lastGenerationError=""

    while(attempts<maxAttempts&&(selected.size<requested||typeDeficits().isNotEmpty())){
     val deficits=typeDeficits()
     val batchTypes=QuestionSelector.batchTargets(deficits,batchSize)
     if(batchTypes.isEmpty())break
     val requestedThisBatch=batchTypes.values.sum()
     val progress=22+((attempts.toFloat()/maxAttempts)*58f).toInt()
     update(
      "WORKING",progress,
      "Generating fresh batch ${attempts+1} · ${selected.size}/$requested questions ready…",
      actual=selected.size
     )

     val generated=client.generateQuestions(
      collectionId=collectionId,
      noteId=notes.last().id,
      text=combinedSource,
      count=requestedThisBatch,
      enabledTypes=batchTypes.keys,
      excludedPrompts=(excludedPrompts+revisionQuestions.map{it.prompt}).distinct(),
      requestedTypeCounts=batchTypes,
      validSourceNoteIds=noteIds
     )

     if(generated.isFailure){
      lastGenerationError=generated.exceptionOrNull()?.message?:"Question generation failed."
      consecutiveNoProgress++
     }else{
      val additions=generated.getOrThrow()
       .filter{it.type in batchTypes.keys&&it.sourceNoteId in noteIds}
       .filter{candidate->
        allQuestions.none{QuestionSelector.isSimilarQuestion(it.prompt,candidate.prompt)}&&
         revisionQuestions.none{QuestionSelector.isSimilarQuestion(it.prompt,candidate.prompt)}
       }
       .map{q->
        StudyQuestion(
         collectionId=collectionId,
         noteId=q.sourceNoteId,
         prompt=q.prompt,
         choicesJson=JSONArray(q.choices).toString(),
         correctAnswer=q.answer,
         explanation=q.explanation,
         sourceEvidence=q.sourceEvidence,
         concept=q.concept,
         difficulty=q.difficulty,
         type=q.type,
         packDayKey=dayKey,
         packRevision=pack.revision
        )
       }

      if(additions.isNotEmpty()){
       dao.addQuestions(additions)
       val refreshedBank=dao.getQuestions(collectionId)
       revisionQuestions=(if(pack.freshGeneration){
        QuestionSelector.freshPackQuestions(refreshedBank,dayKey,pack.revision,enabledTypes)
       }else{
        refreshedBank.filter{it.type in enabledTypes}
       }).distinctBy{QuestionSelector.normalize(it.prompt)}
       selected=QuestionSelector.makePack(revisionQuestions,requested,System.currentTimeMillis(),enabledTypes)
       consecutiveNoProgress=0
      }else{
       consecutiveNoProgress++
      }
     }
     attempts++
     if(consecutiveNoProgress>=5)break
    }



    if(selected.size<requested&&attempts<maxAttempts){
     val initialCounts=revisionQuestions.groupingBy{it.type}.eachCount()
     val fallbackTypes=QuestionSelector.fallbackTypesForDeficits(targets,initialCounts,enabledTypes)
     var fallbackNoProgress=0
     var fallbackAttempt=0
     while(
      attempts<maxAttempts&&
       selected.size<requested&&
       fallbackTypes.isNotEmpty()&&
       fallbackNoProgress<5
     ){
      val remaining=requested-selected.size
      val batchTypes=QuestionSelector.batchTargets(
       QuestionSelector.typeTargets(remaining,fallbackTypes),
       minOf(batchSize,remaining)
      )
      if(batchTypes.isEmpty())break
      val requestedThisBatch=batchTypes.values.sum()
      fallbackAttempt++
      update(
       "WORKING",
       (78+(fallbackAttempt.toFloat()/5f*10f).toInt()).coerceAtMost(88),
       "Filling the remaining $remaining question slot(s) using the enabled formats that have enough source coverage…",
       actual=selected.size
      )
      val generated=client.generateQuestions(
       collectionId=collectionId,
       noteId=notes.last().id,
       text=combinedSource,
       count=requestedThisBatch,
       enabledTypes=batchTypes.keys,
       excludedPrompts=(excludedPrompts+revisionQuestions.map{it.prompt}).distinct(),
       requestedTypeCounts=batchTypes,
       validSourceNoteIds=noteIds
      )
      if(generated.isFailure){
       lastGenerationError=generated.exceptionOrNull()?.message?:"Question generation failed."
       fallbackNoProgress++
      }else{
       val additions=generated.getOrThrow()
        .filter{it.type in batchTypes.keys&&it.sourceNoteId in noteIds}
        .filter{candidate->
         allQuestions.none{QuestionSelector.isSimilarQuestion(it.prompt,candidate.prompt)}&&
          revisionQuestions.none{QuestionSelector.isSimilarQuestion(it.prompt,candidate.prompt)}
        }
        .map{q->
         StudyQuestion(
          collectionId=collectionId,
          noteId=q.sourceNoteId,
          prompt=q.prompt,
          choicesJson=JSONArray(q.choices).toString(),
          correctAnswer=q.answer,
          explanation=q.explanation,
          sourceEvidence=q.sourceEvidence,
          concept=q.concept,
          difficulty=q.difficulty,
          type=q.type,
          packDayKey=dayKey,
          packRevision=pack.revision
         )
        }
       if(additions.isNotEmpty()){
        dao.addQuestions(additions)
        val refreshedBank=dao.getQuestions(collectionId)
        revisionQuestions=QuestionSelector.freshPackQuestions(
         refreshedBank,dayKey,pack.revision,enabledTypes
        ).distinctBy{QuestionSelector.normalize(it.prompt)}
        selected=QuestionSelector.makePack(
         revisionQuestions,requested,System.currentTimeMillis(),enabledTypes
        )
        fallbackNoProgress=0
       }else{
        fallbackNoProgress++
       }
      }
      attempts++
     }
    }

    if(!QuestionSelector.hasEnabledTypeCoverage(selected,enabledTypes)){
     val formatDetails=targets.entries.joinToString(", "){(type,target)->
      val have=revisionQuestions.count{it.type==type}
      "$type $have/$target"
     }
     val detail=if(lastGenerationError.isNotBlank()&&selected.isEmpty()){
      "Gemini could not generate valid questions: $lastGenerationError"
     }else{
      "Generated ${selected.size}/$requested fresh questions. Format coverage: $formatDetails."
     }
     update(
      "FAILED",0,
      "$detail At least one enabled question format has no valid question yet. Add more suitable note content or adjust the enabled formats, then retry.",
      actual=selected.size
     )
     return@withContext Result.failure()
    }
    if(selected.size<requested){
     update(
      "WORKING",90,
      "Preparing a shorter ${selected.size}-question pack. Every enabled format is represented; the remaining slots could not be filled from these notes.",
      actual=selected.size
     )
    }else{
     update("WORKING",90,"Checking the new pack and its source notes…",actual=selected.size)
    }
   }

   selected=QuestionSelector.makePack(revisionQuestions,requested,System.currentTimeMillis(),enabledTypes)
   if(!QuestionSelector.hasEnabledTypeCoverage(selected,enabledTypes)){
    update(
     "FAILED",0,
     "Final pack validation failed: there is not at least one valid question for every enabled format.",
     actual=selected.size
    )
    return@withContext Result.failure()
   }

   val latestNotes=dao.getNotes(collectionId).filter{it.analysisComplete&&it.fullText.isNotBlank()}
   if(!dailyPackSourceMatches(fingerprint,latestNotes,enabledTypes,requested)){
    update("STALE",0,"Notes changed during generation. Tap Today Quiz Pack again to build from the latest notes.")
    return@withContext Result.failure()
   }


   val ids=JSONArray(selected.map{it.id}).toString()
   val readyMessage=if(selected.size<requested){
    "Today's quiz is ready with ${selected.size} of $requested questions. Every enabled format is included; the remaining slots could not be filled from the current notes."
   }else{
    "Today's fresh quiz pack is ready from all ${notes.size} saved notes."
   }
   update("READY",100,readyMessage,ids,selected.size)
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
