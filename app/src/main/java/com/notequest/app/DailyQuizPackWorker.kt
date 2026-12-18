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
    val client=GeminiClient(apiKey,ModelRouter(applicationContext))
    val batchSize=4
    var generationCalls=0
    var lastGenerationError=""

    suspend fun generateBatch(
     typeCounts:Map<String,Int>,
     phase:String
    ):Int{
     if(typeCounts.isEmpty())return 0
     val generationTargets=QuestionSelector.oversampleTargets(typeCounts,1)
     val batchCount=generationTargets.values.sum()
     val historyToAvoid=if(pack.freshGeneration)revisionQuestions else allQuestions
     val excludedPrompts=(historyToAvoid.map{it.prompt}+revisionQuestions.map{it.prompt})
      .distinct().takeLast(80)
     val generated=client.generateQuestions(
      collectionId=collectionId,
      noteId=notes.last().id,
      text=combinedSource,
      count=batchCount,
      enabledTypes=typeCounts.keys,
      excludedPrompts=excludedPrompts,
      requestedTypeCounts=generationTargets,
      validSourceNoteIds=noteIds
     )
     generationCalls++
     if(generated.isFailure){
      lastGenerationError=generated.exceptionOrNull()?.message?:"Question generation failed."
      return 0
     }

     val additions=generated.getOrThrow()
      .filter{it.type in typeCounts.keys&&it.sourceNoteId in noteIds}
      .filter{candidate->
       QuestionSelector.isCandidatePromptAllowed(
        candidate.prompt,revisionQuestions,allQuestions,pack.freshGeneration
       )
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

     if(additions.isEmpty())return 0
     dao.addQuestions(additions)
     val refreshedBank=dao.getQuestions(collectionId)
     revisionQuestions=(if(pack.freshGeneration){
      QuestionSelector.freshPackQuestions(refreshedBank,dayKey,pack.revision,enabledTypes)
     }else{
      refreshedBank.filter{it.type in enabledTypes}
     }).distinctBy{QuestionSelector.normalize(it.prompt)}
     selected=QuestionSelector.makePack(
      revisionQuestions,requested,System.currentTimeMillis(),enabledTypes
     )
     return additions.size
    }

    // Phase 1: try to meet the preferred even distribution across enabled types.
    // Small batches keep JSON responses reliable and make failed formats easy to retry.
    val quotaAttemptLimit=((requested+batchSize-1)/batchSize*2+4).coerceIn(8,16)
    var quotaAttempts=0
    var consecutiveQuotaMisses=0
    while(
     selected.size<requested&&
      typeDeficits().isNotEmpty()&&
      quotaAttempts<quotaAttemptLimit&&
      consecutiveQuotaMisses<4
    ){
     val batchTypes=QuestionSelector.batchTargets(typeDeficits(),batchSize)
     if(batchTypes.isEmpty())break
     quotaAttempts++
     update(
      "WORKING",
      (18+(quotaAttempts.toFloat()/quotaAttemptLimit*46f).toInt()).coerceAtMost(65),
      "Balancing question formats · \${selected.size}/$requested ready…",
      actual=selected.size
     )
     val added=generateBatch(batchTypes,"quota")
     if(added==0)consecutiveQuotaMisses++ else consecutiveQuotaMisses=0
    }

    // Phase 2: every format selected by the user must appear at least once.
    // Give each missing format independent retries so one difficult format
    // cannot consume the retry budget for all other formats.
    val coverageMisses=enabledTypes.associateWith{0}.toMutableMap()
    var coverageAttempts=0
    val coverageLimit=enabledTypes.size*3
    while(
     !QuestionSelector.hasEnabledTypeCoverage(selected,enabledTypes)&&
      coverageAttempts<coverageLimit
    ){
     val counts=revisionQuestions.groupingBy{it.type}.eachCount()
     val missing=enabledTypes.sorted().filter{
      (counts[it]?:0)==0&&(coverageMisses[it]?:0)<3
     }
     if(missing.isEmpty())break
     val type=missing.first()
     coverageAttempts++
     update(
      "WORKING",
      (66+(coverageAttempts.toFloat()/coverageLimit.coerceAtLeast(1)*12f).toInt()).coerceAtMost(80),
      "Ensuring every selected question format is included · \${selected.size}/$requested ready…",
      actual=selected.size
     )
     val added=generateBatch(mapOf(type to 1),"coverage")
     if(added==0)coverageMisses[type]=(coverageMisses[type]?:0)+1
    }

    // Phase 3: fill any remaining slots by reallocating them to formats that
    // have already produced valid questions. The model may revisit a source
    // fact from a different angle; exact/near-identical prompts are still rejected.
    val fillAttemptLimit=((requested+batchSize-1)/batchSize*2+4).coerceIn(8,16)
    var fillAttempts=0
    var consecutiveFillMisses=0
    while(
     selected.size<requested&&
      fillAttempts<fillAttemptLimit&&
      consecutiveFillMisses<5
    ){
     val counts=revisionQuestions.groupingBy{it.type}.eachCount()
     val refillTypes=QuestionSelector.fallbackTypesForDeficits(targets,counts,enabledTypes)
      .ifEmpty{enabledTypes}
     val remaining=requested-selected.size
     val refillTargets=QuestionSelector.typeTargets(remaining,refillTypes)
     val batchTypes=QuestionSelector.batchTargets(refillTargets,minOf(batchSize,remaining))
     if(batchTypes.isEmpty())break
     fillAttempts++
     update(
      "WORKING",
      (80+(fillAttempts.toFloat()/fillAttemptLimit*10f).toInt()).coerceAtMost(90),
      "Creating varied questions to fill the remaining \${remaining} slot(s) · \${selected.size}/$requested ready…",
      actual=selected.size
     )
     val added=generateBatch(batchTypes,"fill")
     if(added==0)consecutiveFillMisses++ else consecutiveFillMisses=0
    }

    if(selected.size!=requested||!QuestionSelector.hasEnabledTypeCoverage(selected,enabledTypes)){
     val formatDetails=targets.entries.joinToString(", "){(type,target)->
      val have=revisionQuestions.count{it.type==type}
      "$type $have/$target"
     }
     val reason=if(lastGenerationError.isNotBlank()&&generationCalls==0){
      "Gemini request failed: $lastGenerationError"
     }else{
      "Only \${selected.size} of $requested valid questions could be generated. Format coverage: $formatDetails."
     }
     update(
      "FAILED",0,
      "$reason The app will not invent answers or use unsupported facts to fill the pack. Add more note detail, choose fewer formats, or retry with another Gemini model.",
      actual=selected.size
     )
     return@withContext Result.failure()
    }
    update("WORKING",94,"All $requested questions are ready. Verifying the source notes…",actual=selected.size)
   }

   selected=QuestionSelector.makePack(revisionQuestions,requested,System.currentTimeMillis(),enabledTypes)
   if(selected.size!=requested||!QuestionSelector.hasEnabledTypeCoverage(selected,enabledTypes)){
    update(
     "FAILED",0,
     "Final validation found \${selected.size}/$requested questions. No incomplete pack was marked ready.",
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
   update("READY",100,"Today's complete $requested-question pack is ready from all \${notes.size} saved notes.",ids,requested)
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
