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
import org.json.JSONObject
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

private fun readQuestionIds(json:String):List<Long> = try{
 val array=JSONArray(json)
 (0 until array.length()).map{array.optLong(it)}.filter{it>0L}
}catch(_:Exception){emptyList()}

private fun readAnsweredQuestionIds(json:String,questions:List<StudyQuestion>):Set<Long> = try{
 val answers=JSONObject(json)
 answers.keys().asSequence().mapNotNull{key->
  val id=key.toLongOrNull()?:return@mapNotNull null
  val question=questions.firstOrNull{it.id==id}?:return@mapNotNull null
  val value=answers.optString(key)
  val complete=if(question.type=="word_order"){
   val selected=value.split(",").mapNotNull{it.toIntOrNull()}
   val total=QuestionSelector.choices(question.choicesJson).size
   total>0&&selected.size==total
  }else value.isNotBlank()
  id.takeIf{complete}
 }.toSet()
}catch(_:Exception){emptySet()}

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
   // Rolling pool: all valid questions from every saved note remain eligible.
   // Questions from unfinished earlier packs receive a strong priority boost.
   val previousPacks=dao.getDailyQuizPacksForCollection(collectionId).filter{it.dayKey!=dayKey&&it.status=="READY"}
   val completedQuestionIds=dao.getCompletedSessions(collectionId)
    .flatMap{readQuestionIds(it.questionIdsJson)}.toSet()
   // In an interrupted quiz, answered questions are already attempted; only unanswered ones roll forward.
   val answeredInOpenSessions=dao.getOpenSessions(collectionId)
    .flatMap{readAnsweredQuestionIds(it.answersJson,allQuestions)}.toSet()
   val alreadyAttemptedIds=completedQuestionIds+answeredInOpenSessions
   val pendingQuestionIds=(previousPacks.flatMap{readQuestionIds(it.questionIdsJson)}+
    allQuestions.filter{it.packDayKey==dayKey&&it.packRevision!=pack.revision}.map{it.id})
    .filter{it !in alreadyAttemptedIds}.toSet()
   var revisionQuestions=allQuestions.filter{it.type in enabledTypes}
    .distinctBy{QuestionSelector.normalize(it.prompt)}
   var freshQuestions=QuestionSelector.freshPackQuestions(allQuestions,dayKey,pack.revision,enabledTypes)
    .distinctBy{QuestionSelector.normalize(it.prompt)}
   val targets=QuestionSelector.typeTargets(requested,enabledTypes)

   fun typeDeficits():Map<String,Int>{
    val counts=freshQuestions.groupingBy{it.type}.eachCount()
    return targets.mapValues{(type,target)->(target-(counts[type]?:0)).coerceAtLeast(0)}
     .filterValues{it>0}
   }

   var selected=QuestionSelector.makePack(revisionQuestions,requested,System.currentTimeMillis(),enabledTypes,pendingQuestionIds)
   if(freshQuestions.size<requested){
    update(
     "WORKING",15,
     "Generating a completely new question set from all saved notes…",
     actual=selected.size
    )
    val apiKey=LocalVault(applicationContext).read()
    if(apiKey.isBlank()&&selected.size<requested){
     update("FAILED",0,"Add your Gemini API key in Settings. The saved rolling question pool does not yet contain enough questions for the requested pack.",actual=selected.size)
     return@withContext Result.failure()
    }
    if(apiKey.isNotBlank()){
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
     // Avoid duplicates only inside today's active pack revision.
     // Earlier-day prompts are deliberately eligible again for revision.
     val excludedPrompts=revisionQuestions
      .filter{it.packDayKey==dayKey&&it.packRevision==pack.revision}
      .map{it.prompt}.distinct().takeLast(180)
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
        candidate.prompt,
        revisionQuestions.filter{it.packDayKey==dayKey&&it.packRevision==pack.revision},
        emptyList(),true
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
        questionStyle=q.questionStyle,
        packDayKey=dayKey,
        packRevision=pack.revision
       )
      }

     if(additions.isEmpty())return 0
     dao.addQuestions(additions)
     val refreshedBank=dao.getQuestions(collectionId)
     revisionQuestions=refreshedBank.filter{it.type in enabledTypes}
      .distinctBy{QuestionSelector.normalize(it.prompt)}
     freshQuestions=QuestionSelector.freshPackQuestions(refreshedBank,dayKey,pack.revision,enabledTypes)
      .distinctBy{QuestionSelector.normalize(it.prompt)}
     selected=QuestionSelector.makePack(
      revisionQuestions,requested,System.currentTimeMillis(),enabledTypes,pendingQuestionIds
     )
     return additions.size
    }

    // Phase 1: try to meet the preferred even distribution across enabled types.
    // Small batches keep JSON responses reliable and make failed formats easy to retry.
    val quotaAttemptLimit=((requested+batchSize-1)/batchSize*2+4).coerceIn(8,16)
    var quotaAttempts=0
    var consecutiveQuotaMisses=0
    while(
     freshQuestions.size<requested&&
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
      "Generating fresh questions · ${freshQuestions.size}/$requested ready…",
      actual=selected.size
     )
     val added=generateBatch(batchTypes,"quota")
     if(added==0)consecutiveQuotaMisses++ else consecutiveQuotaMisses=0
    }

    // A selected format with no valid source questions does not block the pack.
    // Remaining slots are reallocated to other enabled formats.

    // Phase 3: fill any remaining slots by reallocating them to formats that
    // have already produced valid questions. The model may revisit a source
    // fact from a different angle; exact/near-identical prompts are still rejected.
    val fillAttemptLimit=((requested+batchSize-1)/batchSize*2+4).coerceIn(8,16)
    var fillAttempts=0
    var consecutiveFillMisses=0
    while(
     freshQuestions.size<requested&&
      fillAttempts<fillAttemptLimit&&
      consecutiveFillMisses<5
    ){
     val counts=freshQuestions.groupingBy{it.type}.eachCount()
     val refillTypes=QuestionSelector.fallbackTypesForDeficits(targets,counts,enabledTypes)
      .ifEmpty{enabledTypes}
     val remaining=requested-freshQuestions.size
     val refillTargets=QuestionSelector.typeTargets(remaining,refillTypes)
     val batchTypes=QuestionSelector.batchTargets(refillTargets,minOf(batchSize,remaining))
     if(batchTypes.isEmpty())break
     fillAttempts++
     update(
      "WORKING",
      (80+(fillAttempts.toFloat()/fillAttemptLimit*10f).toInt()).coerceAtMost(90),
      "Creating new note-based questions · ${freshQuestions.size}/$requested ready…",
      actual=selected.size
     )
     val added=generateBatch(batchTypes,"fill")
     if(added==0)consecutiveFillMisses++ else consecutiveFillMisses=0
    }

    if(selected.size!=requested){
     val formatDetails=targets.entries.joinToString(", "){(type,target)->
      val have=revisionQuestions.count{it.type==type}
      "$type $have/$target"
     }
     val reason=if(lastGenerationError.isNotBlank()){
      "Gemini generation error: $lastGenerationError. Only ${selected.size} of $requested valid questions were prepared. Format coverage: $formatDetails."
     }else{
      "Only ${selected.size} of $requested valid questions could be generated. Gemini returned too few questions that passed source and answer validation. Format coverage: $formatDetails."
     }
     update(
      "FAILED",0,
      "$reason The app will not invent answers or use unsupported facts to fill the pack. Add more note detail, choose fewer formats, or retry with another Gemini model.",
      actual=selected.size
     )
     return@withContext Result.failure()
    }
    update("WORKING",94,"New questions generated. Mixing them with unfinished and due revision questions…",actual=selected.size)
    }
   }

   selected=QuestionSelector.makePack(revisionQuestions,requested,System.currentTimeMillis(),enabledTypes,pendingQuestionIds)
   if(selected.size!=requested){
    update(
     "FAILED",0,
     "Final validation found ${selected.size}/$requested questions. No incomplete pack was marked ready.",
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
   update("READY",100,"Today's $requested-question rolling revision pack mixes unfinished questions with questions selected from all saved notes.",ids,requested)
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
