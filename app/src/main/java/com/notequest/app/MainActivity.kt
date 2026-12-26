package com.notequest.app

import android.os.Bundle
import android.net.Uri
import android.graphics.BitmapFactory
import android.content.Intent
import androidx.core.content.FileProvider
import androidx.activity.compose.BackHandler
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.*
import androidx.room.withTransaction
import androidx.work.WorkManager
import com.google.gson.Gson
import com.google.gson.JsonParser
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.ZoneId

private val Ink=Color(0xFF080808)
private var ScreenBg by mutableStateOf(Color(0xFF080808))
private var Panel by mutableStateOf(Color(0xFF151515))
private var Panel2 by mutableStateOf(Color(0xFF202020))
private var Yellow by mutableStateOf(Color(0xFFFFD21F))
private var White by mutableStateOf(Color(0xFFF5F5F2))
private var Muted by mutableStateOf(Color(0xFF9A9A96))
private var Green by mutableStateOf(Color(0xFF70D69A))
private var Red by mutableStateOf(Color(0xFFFF827C))
private fun applySystemPalette(dark:Boolean){
 ScreenBg=if(dark)Color(0xFF080808) else Color(0xFFF5F5F2)
 Panel=if(dark)Color(0xFF151515) else Color(0xFFFFFFFF)
 Panel2=if(dark)Color(0xFF202020) else Color(0xFFE9E9E5)
 Yellow=if(dark)Color(0xFFFFD21F) else Color(0xFFD5A900)
 White=if(dark)Color(0xFFF5F5F2) else Color(0xFF171717)
 Muted=if(dark)Color(0xFF9A9A96) else Color(0xFF686862)
 Green=if(dark)Color(0xFF70D69A) else Color(0xFF147A42)
 Red=if(dark)Color(0xFFFF827C) else Color(0xFFC62828)
}

class MainActivity:ComponentActivity(){
 override fun onCreate(savedInstanceState:Bundle?){
  super.onCreate(savedInstanceState)
  val db=StudyDatabase.get(this)
  val vault=LocalVault(this)
  val router=ModelRouter(this)
  setContent {
   val dark=androidx.compose.foundation.isSystemInDarkTheme()
   SideEffect {
    applySystemPalette(dark)
    window.statusBarColor=if(dark)android.graphics.Color.BLACK else android.graphics.Color.rgb(245,245,242)
    window.navigationBarColor=if(dark)android.graphics.Color.BLACK else android.graphics.Color.rgb(245,245,242)
    val controller=androidx.core.view.WindowCompat.getInsetsController(window,window.decorView)
    controller.isAppearanceLightStatusBars=!dark
    controller.isAppearanceLightNavigationBars=!dark
   }
   val scheme=if(dark) darkColorScheme(primary=Yellow,onPrimary=Ink,secondary=Yellow,background=ScreenBg,surface=Panel,onSurface=White,surfaceVariant=Panel2,onSurfaceVariant=Muted)
    else lightColorScheme(primary=Ink,onPrimary=Color.White,secondary=Yellow,background=ScreenBg,surface=Panel,onSurface=White,surfaceVariant=Panel2,onSurfaceVariant=Muted)
   MaterialTheme(colorScheme=scheme){
    Surface(Modifier.fillMaxSize(),color=ScreenBg){NoteQuestApp(db,vault,router,this)}
   }
  }
 }
}

@Composable
private fun NoteQuestApp(db:StudyDatabase,vault:LocalVault,router:ModelRouter,activity:MainActivity){
 val dao=db.dao()
 val scope=rememberCoroutineScope()
 val collections by dao.observeCollections().collectAsState(initial=emptyList())
 val completed by dao.observeCompletedSessions().collectAsState(initial=emptyList())
 val noteCount by dao.noteCount().collectAsState(initial=0)
 val questionCountTotal by dao.questionCount().collectAsState(initial=0)
 var page by rememberSaveable{mutableStateOf("Home")}
 var selectedCollectionId by rememberSaveable{mutableStateOf(0L)}
 var selectedNoteId by rememberSaveable{mutableStateOf(0L)}
 var newCollection by rememberSaveable{mutableStateOf("")}
 var key by remember{mutableStateOf("")}
 var modelStrategy by remember{mutableStateOf(router.strategy())}
 var selectedModel by remember{mutableStateOf(router.selected())}
 var modelList by remember{mutableStateOf(router.cachedModels())}
 var modelSearch by remember{mutableStateOf("")}
 var apiStatus by remember{mutableStateOf("Add your Gemini API key to connect AI.")}
 var busy by remember{mutableStateOf(false)}
 var processing by remember{mutableStateOf(false)}
 var showPhotoQueue by remember{mutableStateOf(false)}
 var photoQueue by remember{mutableStateOf<List<Uri>>(emptyList())}
 var pendingCaptureUri by remember{mutableStateOf<Uri?>(null)}
 val cameraTempFiles=remember{mutableStateMapOf<String,File>()}
 var processStage by remember{mutableStateOf("Preparing")}
 var processMessage by remember{mutableStateOf("")}
 var processProgress by remember{mutableFloatStateOf(0f)}
 var processPage by remember{mutableIntStateOf(0)}
 var processTotal by remember{mutableIntStateOf(0)}
 var toast by remember{mutableStateOf("")}
 var activeSession by remember{mutableStateOf<QuizSession?>(null)}
 var activeSessionId by rememberSaveable{mutableLongStateOf(0L)}
 var activeQuestions by remember{mutableStateOf<List<StudyQuestion>>(emptyList())}
 val answers=remember{mutableStateMapOf<Long,String>()}
 var questionIndex by rememberSaveable{mutableIntStateOf(0)}
 var resultSessionId by rememberSaveable{mutableLongStateOf(0L)}
 var selectedReviewSessionId by rememberSaveable{mutableLongStateOf(0L)}
 var resultSession by remember{mutableStateOf<QuizSession?>(null)}
 var resultQuestions by remember{mutableStateOf<List<StudyQuestion>>(emptyList())}
 var resultAnswers by remember{mutableStateOf<Map<Long,String>>(emptyMap())}
 var quizMessage by remember{mutableStateOf("")}
 var editingQuestionTypes by remember{mutableStateOf<StudyCollection?>(null)}
 var openPhotoAfterTypes by remember{mutableStateOf(false)}
 var questionCount by remember{mutableIntStateOf(router.questionCount())}
 var currentDay by remember{mutableStateOf(LocalDate.now(ZoneId.of("Asia/Colombo")).toString())}
 val selectedCollection=collections.firstOrNull{it.id==selectedCollectionId}
 val notes by remember(selectedCollectionId){dao.observeNotes(selectedCollectionId)}.collectAsState(initial=emptyList())
 val allNotes by dao.observeAllNotes().collectAsState(initial=emptyList())
 val selectedNote=allNotes.firstOrNull{it.id==selectedNoteId}
 val allQuestions by dao.observeAllQuestions().collectAsState(initial=emptyList())
 val todayDailyPacks by remember(currentDay){dao.observeDailyQuizPacks(currentDay)}.collectAsState(initial=emptyList())
 val resultSessionForUi=completed.firstOrNull{it.id==resultSessionId}?:resultSession
 val resultQuestionsForUi=resultSessionForUi?.let{session->
  readLongArray(session.questionIdsJson).mapNotNull{id->allQuestions.firstOrNull{it.id==id}}
 }?:resultQuestions
 val resultAnswersForUi=resultSessionForUi?.let{readAnswers(it.answersJson)}?:resultAnswers
 var questionCounts by remember{mutableStateOf<Map<Long,Int>>(emptyMap())}
 val noteSetsByCollection=allNotes
  .filter{it.analysisComplete&&it.fullText.isNotBlank()}
  .groupBy{it.collectionId}
 val noteFingerprints=collections.associate{collection->
  val types=collection.questionTypes.split(",").map{it.trim()}.filter{it.isNotBlank()}.toSet()
  collection.id to dailyPackFingerprint(noteSetsByCollection[collection.id].orEmpty(),types,questionCount)
 }
 val dailyPackMap=todayDailyPacks.associateBy{it.collectionId}
 val photoTodayNotes=notes.filter{note->
  note.analysisComplete&&Instant.ofEpochMilli(note.createdAt).atZone(ZoneId.of("Asia/Colombo")).toLocalDate().toString()==currentDay
 }
 val selectedTypes=selectedCollection?.questionTypes?.split(",")?.map{it.trim()}?.filter{it.isNotBlank()}?.toSet().orEmpty()
 val selectedFingerprint=dailyPackFingerprint(notes.filter{it.analysisComplete&&it.fullText.isNotBlank()},selectedTypes,questionCount)
 val selectedDailyPack=dailyPackMap[selectedCollectionId]
 val photoSessionCanAddToday=photoTodayNotes.isEmpty()||(
  selectedDailyPack!=null&&
   selectedDailyPack.sourceFingerprint==selectedFingerprint&&
   selectedDailyPack.status in setOf("READY","FAILED")
 )
 val eligibleDailyCollections=collections.filter{collection->
  collection.questionTypes.split(",").any{it.isNotBlank()}&&noteSetsByCollection[collection.id].orEmpty().isNotEmpty()
 }
 val dailyPackCandidates=eligibleDailyCollections.filter{collection->
  val pack=dailyPackMap[collection.id]
  val latestFingerprint=noteFingerprints[collection.id].orEmpty()
  isDailyPackCandidate(pack,latestFingerprint)
 }
 val dailyPackRunning=eligibleDailyCollections.any{collection->
  dailyPackMap[collection.id]?.status in setOf("QUEUED","WORKING")
 }
 val dailyPackProgress=if(eligibleDailyCollections.isEmpty())0 else
  (eligibleDailyCollections.sumOf{collection->dailyPackMap[collection.id]?.progress?:0}/eligibleDailyCollections.size).coerceIn(0,100)
 val dailyPackReadyCount=eligibleDailyCollections.count{collection->
  val pack=dailyPackMap[collection.id]
  pack?.status=="READY"&&pack.sourceFingerprint==noteFingerprints[collection.id]
 }
 val dailyPackFailure=eligibleDailyCollections.firstNotNullOfOrNull{collection->
  val pack=dailyPackMap[collection.id]
  if(pack?.status=="FAILED")pack.message else null
 }.orEmpty()

 val galleryPicker=rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(12)){uris:List<Uri>->
  if(uris.isNotEmpty()){
   photoQueue=(photoQueue+uris).distinct().take(12)
   if(photoQueue.size>=12)toast="Maximum of 12 photos per note."
  }
 }
 val cameraCapture=rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()){success->
  val uri=pendingCaptureUri
  pendingCaptureUri=null
  if(uri!=null){
   if(success){
    if(photoQueue.size<12)photoQueue=(photoQueue+uri).distinct()
    else{cameraTempFiles.remove(uri.toString())?.delete();toast="Maximum of 12 photos per note."}
   }else cameraTempFiles.remove(uri.toString())?.delete()
  }
 }
 fun cleanupCameraPhotos(uris:List<Uri>){
  uris.forEach{uri->cameraTempFiles.remove(uri.toString())?.delete()}
 }
 fun cancelPhotoQueue(){
  cleanupCameraPhotos(photoQueue)
  pendingCaptureUri?.let{cameraTempFiles.remove(it.toString())?.delete()}
  pendingCaptureUri=null
  photoQueue=emptyList()
  showPhotoQueue=false
 }
 fun openCameraForQueue(){
  try{
   val dir=File(activity.cacheDir,"notequest-camera")
   if(!dir.exists())dir.mkdirs()
   val file=File.createTempFile("notequest_photo_",".jpg",dir)
   val uri=FileProvider.getUriForFile(activity,"${activity.packageName}.fileprovider",file)
   cameraTempFiles[uri.toString()]=file
   pendingCaptureUri=uri
   cameraCapture.launch(uri)
  }catch(error:Exception){
   toast="Could not open the camera: ${error.message?: "Camera unavailable"}"
  }
 }
 fun startPhotoProcessing(uris:List<Uri>){
  if(uris.isEmpty()){toast="Add at least one photo first.";showPhotoQueue=true;return}
  val collection=selectedCollection
  if(collection==null){toast="Choose a collection first.";return}
  scope.launch{
   val existingNotes=dao.getNotes(collection.id).filter{it.analysisComplete&&it.fullText.isNotBlank()}
   val todaysNotes=existingNotes.filter{note->
    Instant.ofEpochMilli(note.createdAt).atZone(ZoneId.of("Asia/Colombo")).toLocalDate().toString()==currentDay
   }
   val currentTypes=collection.questionTypes.split(",").map{it.trim()}.filter{it.isNotBlank()}.toSet()
   val currentFingerprint=dailyPackFingerprint(existingNotes,currentTypes,router.questionCount())
   val existingPack=dao.getDailyQuizPack(collection.id,currentDay)
   val canAddToday=todaysNotes.isEmpty()||(
    existingPack!=null&&
     existingPack.sourceFingerprint==currentFingerprint&&
     existingPack.status in setOf("READY","FAILED")
   )
   if(!canAddToday){
    toast="Prepare today's quiz pack first. Once it is ready, you can add another note to this chat today."
    return@launch
   }
   processing=true
   processStage="Image reading";processMessage="Preparing selected pages"
   processProgress=0.03f;processPage=0;processTotal=uris.size
   try{
    val client=GeminiClient(vault.read(),router)
    val result=client.readImageUris(activity,uris){done,total,message->
     processPage=done;processTotal=total
     processMessage=message
     processProgress=0.05f+(done.toFloat()/total.coerceAtLeast(1))*0.55f
     if(done>=total){processStage="AI analysis";processMessage="Organizing extracted text";processProgress=0.68f}
    }
    val pair=result.getOrElse{throw it}
    processStage="Saving note";processMessage="Saving the original extraction and complete study note";processProgress=0.88f
    dao.addNote(StudyNote(
     collectionId=collection.id,title=pair.second.title,rawText=pair.first,
     fullText=pair.second.fullNote,summary=pair.second.summary,pageCount=uris.size,
     analysisComplete=pair.second.analysisCompleted
    ))
    val updatedNotes=dao.getNotes(collection.id).filter{it.analysisComplete&&it.fullText.isNotBlank()}
    val updatedFingerprint=dailyPackFingerprint(updatedNotes,currentTypes,router.questionCount())
    val previousPack=dao.getDailyQuizPack(collection.id,currentDay)
    if(previousPack!=null&&previousPack.sourceFingerprint!=updatedFingerprint){
     dao.putDailyQuizPack(previousPack.copy(
      status="STALE",progress=0,questionIdsJson="[]",actualCount=0,
      message="A new note was added. Today's quiz pack needs a fresh set from all notes.",
      completedAt=0L
     ))
    }
    cleanupCameraPhotos(uris)
    photoQueue=emptyList()
    processStage="Completed"
    processMessage=if(pair.second.analysisCompleted)"Your note was read and saved successfully." else "Original text was saved. Retry AI organization when ready."
    processProgress=1f
    toast=if(pair.second.analysisCompleted)"Your last note was read successfully. Today's quiz pack can now be rebuilt." else "Raw text saved. AI organization can be retried."
   }catch(error:Exception){
    processStage="Could not complete"
    processMessage=error.message?: "An unexpected error occurred while processing the photos."
    toast="Photo processing failed: "+processMessage
   }finally{
    processing=false
   }
  }
 }

 fun buildTodayQuizPacks(){
  scope.launch{
   var scheduled=0
   val freshCollections=dao.getCollections()
   for(collection in freshCollections){
    val sourceNotes=dao.getNotes(collection.id).filter{it.analysisComplete&&it.fullText.isNotBlank()}
    val types=collection.questionTypes.split(",").map{it.trim()}.filter{it.isNotBlank()}.toSet()
    if(sourceNotes.isEmpty()||types.isEmpty())continue

    val request=router.questionCount()
    val fingerprint=dailyPackFingerprint(sourceNotes,types,request)
    val existingToday=dao.getDailyQuizPack(collection.id,currentDay)
    if(!isDailyPackCandidate(existingToday,fingerprint))continue
    val latest=dao.getLatestDailyQuizPack(collection.id)
    val sourceChanged=latest==null||latest.sourceFingerprint!=fingerprint

    val revision=when{
     latest==null->1
     sourceChanged->(latest.revision+1).coerceAtLeast(1)
     existingToday!=null->existingToday.revision.coerceAtLeast(1)
     else->latest.revision.coerceAtLeast(1)
    }
    // Daily packs always come from the saved source notes; the bank is history only.
    val freshGeneration=true
    dao.putDailyQuizPack(
     DailyQuizPack(
      collectionId=collection.id,
      dayKey=currentDay,
      status="QUEUED",
      progress=0,
      requestedCount=request,
      actualCount=0,
      message=if(freshGeneration)"Preparing brand-new questions from all saved notes…" else "Selecting today's questions from the saved question bank…",
      sourceFingerprint=fingerprint,
      revision=revision,
      freshGeneration=freshGeneration
     )
    )
    DailyQuizPackWorker.schedule(activity,collection.id,currentDay)
    scheduled++
   }
   if(scheduled==0)toast="No additional chat packs need preparing. Existing work may still be running, or all current packs are up to date."
   else toast=if(scheduled==1)"Preparing today's quiz for 1 chat…" else "Preparing today's quizzes for $scheduled chats…"
  }
 }

 val exportLauncher=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")){uri->
  if(uri!=null)scope.launch{
   runCatching{
    val data=mapOf("schemaVersion" to 4,"collections" to dao.exportCollections(),"notes" to dao.exportNotes(),"questions" to dao.exportQuestions(),"sessions" to dao.exportSessions(),"dailyQuizPacks" to dao.exportDailyQuizPacks())
    val json=Gson().toJson(data)
    withContext(Dispatchers.IO){activity.contentResolver.openOutputStream(uri)?.use{it.write(json.toByteArray())}?:error("Cannot create backup file.")}
   }.onSuccess{toast="Backup exported successfully."}.onFailure{toast="Backup failed: " + it.message}
  }
 }
 val importLauncher=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->
  if(uri!=null)scope.launch{
   runCatching{
    val json=withContext(Dispatchers.IO){activity.contentResolver.openInputStream(uri)?.bufferedReader()?.use{it.readText()}?:error("Cannot read backup file.")}
    val root=JsonParser.parseString(json).asJsonObject
    val tc=object:TypeToken<List<StudyCollection>>(){}.type
    val tn=object:TypeToken<List<StudyNote>>(){}.type
    val tq=object:TypeToken<List<StudyQuestion>>(){}.type
    val ts=object:TypeToken<List<QuizSession>>(){}.type
    val td=object:TypeToken<List<DailyQuizPack>>(){}.type
    val cs=Gson().fromJson<List<StudyCollection>>(root.getAsJsonArray("collections"),tc)?:emptyList()
    val ns=Gson().fromJson<List<StudyNote>>(root.getAsJsonArray("notes"),tn)?:emptyList()
    val qs=(Gson().fromJson<List<StudyQuestion>>(root.getAsJsonArray("questions"),tq)?:emptyList())
     .map{it.copy(packDayKey=it.packDayKey.orEmpty(),questionStyle=it.questionStyle.orEmpty().ifBlank{"direct"})}
    val ss=Gson().fromJson<List<QuizSession>>(root.getAsJsonArray("sessions"),ts)?:emptyList()
    val ds=(root.getAsJsonArray("dailyQuizPacks")?.let{Gson().fromJson<List<DailyQuizPack>>(it,td)}?:emptyList())
     .map{it.copy(sourceFingerprint=it.sourceFingerprint.orEmpty())}
    db.withTransaction{
     dao.clearSessions();dao.clearDailyQuizPacks();dao.clearQuestions();dao.clearNotes();dao.clearCollections()
     if(cs.isNotEmpty())dao.restoreCollections(cs)
     if(ns.isNotEmpty())dao.restoreNotes(ns)
     if(qs.isNotEmpty())dao.restoreQuestions(qs)
     if(ss.isNotEmpty())dao.restoreSessions(ss)
     if(ds.isNotEmpty())dao.restoreDailyQuizPacks(ds)
    }
   }.onSuccess{toast="Backup restored successfully."}.onFailure{toast="Restore failed: " + it.message}
  }
 }

 LaunchedEffect(Unit){
  key=vault.read()
  router.fallbackNotice={message->toast=message}
 }
 LaunchedEffect(Unit){
  val zone=ZoneId.of("Asia/Colombo")
  while(true){
   val now=java.time.ZonedDateTime.now(zone)
   val nextMidnight=now.toLocalDate().plusDays(1).atStartOfDay(zone)
   val wait=java.time.Duration.between(now,nextMidnight).toMillis().coerceAtLeast(1000L)
   kotlinx.coroutines.delay(wait)
   currentDay=LocalDate.now(zone).toString()
  }
 }
 LaunchedEffect(collections,questionCountTotal){
  questionCounts=collections.associate{collection->
   collection.id to dao.getQuestions(collection.id).count{it.type in collection.questionTypes.split(",").map(String::trim).toSet()}
  }
 }
 LaunchedEffect(collections){if(selectedCollectionId==0L&&collections.isNotEmpty())selectedCollectionId=collections.first().id}

 LaunchedEffect(toast){if(toast.isNotBlank()){kotlinx.coroutines.delay(2000);if(toast.isNotBlank())toast=""}}

 BackHandler(enabled=page!="Home"){
  if(processing){
   toast="Note processing is still running."
  }else when(page){
   "Collection"->page="Chats"
   "NoteDetail"->page="Summary"
   "QuizRun"->{
    scope.launch{activeSession?.let{s->dao.saveQuizProgress(s.id,JSONObject(answers.mapKeys{it.key.toString()}).toString(),questionIndex)}}
    page="Quiz"
   }
   "Results"->page="Quiz"
   "QuizReview"->page="Progress"
   else->page="Home"
  }
 }
 fun restoreAnswers(session:QuizSession){
  answers.clear()
  val json=runCatching{JSONObject(session.answersJson)}.getOrDefault(JSONObject())
  val keys=json.keys()
  while(keys.hasNext()){val k=keys.next();val id=k.toLongOrNull()?:continue;answers[id]=json.optString(k)}
 }
 LaunchedEffect(activeSessionId){
  if(activeSessionId>0L&&activeSession?.id!=activeSessionId){
   val session=dao.getSession(activeSessionId)
   if(session!=null&&session.submittedAt==0L){
    val bank=dao.getQuestions(session.collectionId)
    val ids=readLongArray(session.questionIdsJson)
    val restored=ids.mapNotNull{id->bank.firstOrNull{it.id==id}}
    if(restored.isNotEmpty()){
     activeSession=session
     activeQuestions=restored
     restoreAnswers(session)
     questionIndex=session.currentIndex.coerceIn(0,restored.lastIndex)
    }else{
     activeSessionId=0L
     toast="This saved quiz is incomplete. Please generate a new daily pack."
     page="Quiz"
    }
   }else if(session==null||session.submittedAt>0){
    activeSessionId=0L
   }
  }
 }
 suspend fun startQuiz(collection:StudyCollection){
  quizMessage=""
  val dailyPack=dao.getDailyQuizPack(collection.id,currentDay)
  if(dailyPack?.status!="READY"){
   quizMessage="Today's fresh pack is not ready yet. Use Today Quiz Pack first."
   return
  }
  val sourceNotes=dao.getNotes(collection.id).filter{it.analysisComplete&&it.fullText.isNotBlank()}
  val currentTypes=collection.questionTypes.split(",").map{it.trim()}.filter{it.isNotBlank()}.toSet()
  val currentFingerprint=dailyPackFingerprint(sourceNotes,currentTypes,router.questionCount())
  if(dailyPack.sourceFingerprint!=currentFingerprint){
   dao.putDailyQuizPack(dailyPack.copy(
    status="STALE",progress=0,questionIdsJson="[]",actualCount=0,
    message="New notes were added. Build a fresh pack from all notes."
   ))
   quizMessage="New notes were added. Prepare today's fresh pack again."
   return
  }

  val revisionDayKey="$currentDay#${dailyPack.revision}"
  val completedToday=dao.getCompletedToday(collection.id,revisionDayKey)
  if(completedToday!=null){
   quizMessage="You've completed this note-set's quiz today. Add a new note and build a fresh pack to take another."
   return
  }
  val open=dao.getOpenSessionForDay(collection.id,revisionDayKey)
  if(open!=null){
   val bank=dao.getQuestions(collection.id)
   val ids=readLongArray(open.questionIdsJson)
   val order=ids.mapNotNull{id->bank.firstOrNull{it.id==id}}
   if(order.isNotEmpty()){
    activeSession=open;activeSessionId=open.id;activeQuestions=order
    restoreAnswers(open);questionIndex=open.currentIndex.coerceIn(0,order.lastIndex)
    page="QuizRun";return
   }
  }

  val bank=dao.getQuestions(collection.id)
  val ids=readLongArray(dailyPack.questionIdsJson)
  val pack=ids.mapNotNull{id->bank.firstOrNull{it.id==id}}
  val allowedTypes=collection.questionTypes.split(",").map{it.trim()}.filter{it.isNotBlank()}.toSet()
  // Daily packs now contain a rolling mix of pending and previously saved questions.
  val quizQuestions=pack.filter{it.type in allowedTypes}
  if(ids.isEmpty()||quizQuestions.size!=ids.size||quizQuestions.size!=dailyPack.actualCount){
   dao.putDailyQuizPack(dailyPack.copy(
    status="FAILED",progress=0,actualCount=quizQuestions.size,
    message="Some saved questions are missing. Generate today's pack again."
   ))
   quizMessage="Today's pack is incomplete. Use Today Quiz Pack to rebuild it."
   return
  }
  val sessionId=dao.addSession(
   QuizSession(
    collectionId=collection.id,
    dayKey=revisionDayKey,
    questionIdsJson=JSONArray(quizQuestions.map{it.id}).toString(),
    total=quizQuestions.size,
    currentIndex=0
   )
  )
  quizQuestions.forEach{dao.markShown(it.id,System.currentTimeMillis())}
  val session=dao.getSession(sessionId)
  activeSession=session;activeSessionId=sessionId
  activeQuestions=quizQuestions;answers.clear();questionIndex=0;page="QuizRun"
 }
 suspend fun submitQuiz(){
  val session=activeSession?:return
  var score=0
  activeQuestions.forEach{q->
   val encoded=answers[q.id].orEmpty()
   val actual=if(q.type=="word_order"){
    val words=QuestionSelector.choices(q.choicesJson)
    encoded.split(",").mapNotNull{it.toIntOrNull()}.mapNotNull{words.getOrNull(it)}.joinToString(" ")
   }else encoded
   val correct=QuestionSelector.normalize(actual)==QuestionSelector.normalize(q.correctAnswer)
   if(correct)score++
   dao.recordAnswer(q.id,if(correct)1 else 0,System.currentTimeMillis()+if(correct)3L*86_400_000 else 86_400_000)
  }
  val answerJson=JSONObject(answers.mapKeys{it.key.toString()}).toString()
  dao.saveQuizProgress(session.id,answerJson,questionIndex)
  dao.submitSession(
   session.id,System.currentTimeMillis(),score,activeQuestions.size,
   ((System.currentTimeMillis()-session.startedAt)/1000).coerceAtLeast(0)
  )
  resultSessionId=session.id
  resultSession=dao.getSession(session.id)
  resultQuestions=activeQuestions
  resultAnswers=answers.toMap()
  activeSession=null;activeSessionId=0L;page="Results"
 }

 Box(Modifier.fillMaxSize()) {
  Scaffold(
  containerColor=ScreenBg,
  bottomBar={
   if(page !in listOf("QuizRun","Results","NoteDetail")){
    NavigationBar(containerColor=Panel,contentColor=White,tonalElevation=0.dp){
     listOf("Home","Chats","Summary","Quiz","Progress","Settings").forEach{item->
      NavigationBarItem(selected=page==item,onClick={page=item},icon={Icon(when(item){"Home"->Icons.Default.Home;"Chats"->Icons.Default.Forum;"Summary"->Icons.Default.Description;"Quiz"->Icons.Default.Quiz;"Progress"->Icons.Default.Insights;else->Icons.Default.Settings},null)},label={Text(item,fontSize=9.sp)},colors=NavigationBarItemDefaults.colors(selectedIconColor=Yellow,selectedTextColor=Yellow,unselectedIconColor=Muted,unselectedTextColor=Muted,indicatorColor=Yellow.copy(alpha=.12f)))
     }
    }
   }
  }
 ){padding->
  Column(Modifier.fillMaxSize().padding(padding)){
   if(page !in listOf("QuizRun","Results","NoteDetail")){
    Row(Modifier.fillMaxWidth().padding(horizontal=20.dp,vertical=13.dp),verticalAlignment=Alignment.CenterVertically){
     Box(Modifier.size(36.dp).background(Color.White,RoundedCornerShape(11.dp)),contentAlignment=Alignment.Center){Image(painterResource(com.notequest.app.R.drawable.notequest_logo),contentDescription="NoteQuest logo",modifier=Modifier.size(34.dp),contentScale=androidx.compose.ui.layout.ContentScale.Fit)}
     Column(Modifier.padding(start=10.dp)){Text("NOTEQUEST",fontSize=14.sp,fontWeight=FontWeight.Black,letterSpacing=2.sp,color=White);Text("Your personal study space",fontSize=10.sp,color=Muted)}
     Spacer(Modifier.weight(1f));Box(Modifier.size(8.dp).background(Yellow,CircleShape))
    }
   }
   AnimatedContent(page,transitionSpec={fadeIn(tween(180)) togetherWith fadeOut(tween(100))},label="main_screen"){screen->
    when(screen){
     "Home"->HomeScreen(
      collections,noteCount,questionCountTotal,completed.size,
      dailyPackCandidates.size,eligibleDailyCollections.size,dailyPackReadyCount,dailyPackProgress,dailyPackRunning,dailyPackFailure,
      {buildTodayQuizPacks()},{page="Chats"},{page="Quiz"}
     )
     "Chats"->ChatsScreen(collections,newCollection,{newCollection=it},{name->scope.launch{
      val cleanName=name.trim()
      val id=dao.addCollection(StudyCollection(name=cleanName))
      selectedCollectionId=id;selectedNoteId=0L;newCollection="";page="Collection"
      editingQuestionTypes=StudyCollection(id=id,name=cleanName)
      openPhotoAfterTypes=true
     }},{c->selectedCollectionId=c.id;page="Collection"},{c->scope.launch{
      db.withTransaction{dao.deleteSessionsForCollection(c.id);dao.deleteDailyPacksForCollection(c.id);dao.deleteQuestionsForCollection(c.id);dao.deleteNotesForCollection(c.id);dao.deleteCollection(c.id)}
      if(selectedCollectionId==c.id)selectedCollectionId=0L
      if(allNotes.firstOrNull{it.id==selectedNoteId}?.collectionId==c.id)selectedNoteId=0L
      toast="Collection deleted."
     }},{c->editingQuestionTypes=c;openPhotoAfterTypes=false})
     "Collection"->CollectionScreen(
      selectedCollection,notes,processing,processStage,processMessage,processProgress,processPage,processTotal,photoQueue.size,!photoSessionCanAddToday,
      {if(!photoSessionCanAddToday)toast="Prepare today's quiz pack first. That unlocks another note session for this chat." else {editingQuestionTypes=selectedCollection;openPhotoAfterTypes=true}},
      {note->selectedNoteId=note.id;page="NoteDetail"},
      {startPhotoProcessing(photoQueue.toList())},
      {selectedCollection?.let{editingQuestionTypes=it;openPhotoAfterTypes=false}}
     )
     "Summary"->SummaryScreen(collections,allNotes,{note->selectedNoteId=note.id;page="NoteDetail"})
     "NoteDetail"->NoteDetailScreen(selectedNote,{page="Summary"},{note->
      scope.launch{
       val analysis=GeminiClient(vault.read(),router).analyzeNotes(note.rawText)
       if(analysis.isSuccess){
        val a=analysis.getOrThrow()
        val updated=note.copy(title=a.title,fullText=a.fullNote,summary=a.summary,analysisComplete=true)
        dao.updateNote(updated)
        toast="AI study note refreshed. Use Today Quiz Pack to prepare questions."
       }else toast="Analysis failed: "+(analysis.exceptionOrNull()?.message?:"Unknown error")
      }
     })
     "Quiz"->QuizHomeScreen(
      collections,questionCounts,questionCount,todayDailyPacks,noteFingerprints,completed,currentDay,
      dailyPackCandidates.size,eligibleDailyCollections.size,dailyPackReadyCount,dailyPackProgress,dailyPackRunning,dailyPackFailure,
      quizMessage,{quizMessage=""},{buildTodayQuizPacks()},{collection->scope.launch{startQuiz(collection)}}
     )
     "QuizRun"->QuizRunScreen(activeQuestions,answers,questionIndex,allNotes,{newIndex->
      questionIndex=newIndex
      scope.launch{activeSession?.let{s->dao.saveQuizProgress(s.id,JSONObject(answers.mapKeys{it.key.toString()}).toString(),newIndex)}}
     },{scope.launch{activeSession?.let{s->dao.saveQuizProgress(s.id,JSONObject(answers.mapKeys{it.key.toString()}).toString(),questionIndex)}}},{scope.launch{submitQuiz()}})
     "Results"->ResultsScreen(resultSessionForUi,resultQuestionsForUi,resultAnswersForUi,allNotes,{page="Progress"})
     "Progress"->ProgressScreen(completed,collections,noteCount,questionCountTotal,{session->selectedReviewSessionId=session.id;page="QuizReview"})
     "QuizReview"->QuizReviewScreen(
      completed.firstOrNull{it.id==selectedReviewSessionId},
      allQuestions,allNotes,
      {page="Progress"}
     )
     else->SettingsScreen(key,{key=it},modelStrategy,{modelStrategy=it;router.setStrategy(it)},selectedModel,{selectedModel=it;router.setSelected(it)},modelList,modelSearch,{modelSearch=it},apiStatus,busy,{
      scope.launch{
       busy=true;apiStatus="Checking API key and discovering compatible models…"
       vault.save(key)
       val result=GeminiClient(vault.read(),router).listModels()
       if(result.isSuccess){modelList=result.getOrThrow();router.saveModels(modelList);apiStatus="Connection successful. "+modelList.size+" models available."}
       else apiStatus=result.exceptionOrNull()?.message?:"Connection failed"
       busy=false
      }
     },{scope.launch{vault.save(key);apiStatus="API key saved securely on this device."}},questionCount,{questionCount=it;router.setQuestionCount(it)},{exportLauncher.launch("NoteQuest-backup.json")},{importLauncher.launch(arrayOf("application/json"))},{scope.launch{
       WorkManager.getInstance(activity).cancelAllWorkByTag(QuestionBankWorker.WORK_TAG)
       WorkManager.getInstance(activity).cancelAllWorkByTag(DailyQuizPackWorker.WORK_TAG)
       cleanupCameraPhotos(photoQueue)
       pendingCaptureUri?.let{cameraTempFiles.remove(it.toString())?.delete()}
       pendingCaptureUri=null;photoQueue=emptyList();showPhotoQueue=false
       db.withTransaction{dao.clearSessions();dao.clearDailyQuizPacks();dao.clearQuestions();dao.clearNotes();dao.clearCollections()}
       selectedCollectionId=0L;selectedNoteId=0L;activeSession=null;activeSessionId=0L;activeQuestions=emptyList();answers.clear()
       resultSessionId=0L;selectedReviewSessionId=0L;resultSession=null;resultQuestions=emptyList();resultAnswers=emptyMap();questionIndex=0
       page="Home";processStage="Preparing";processMessage="";processProgress=0f
       toast="All study data has been cleared. Your Gemini API key is kept."
      }})
    }
   }
  }
 }
 AnimatedVisibility(
  visible=toast.isNotBlank(),
  enter=slideInVertically(initialOffsetY={it})+fadeIn(tween(170)),
  exit=slideOutVertically(targetOffsetY={it})+fadeOut(tween(150)),
  modifier=Modifier.align(Alignment.BottomCenter).padding(horizontal=16.dp).padding(bottom=86.dp)
 ){
  Surface(modifier=Modifier.fillMaxWidth(.96f),shape=RoundedCornerShape(16.dp),color=Panel2,shadowElevation=8.dp){
   Row(Modifier.padding(horizontal=15.dp,vertical=12.dp),verticalAlignment=Alignment.CenterVertically){
    Icon(Icons.Default.Info,null,tint=Yellow,modifier=Modifier.size(18.dp))
    Text(toast,color=White,fontSize=13.sp,lineHeight=18.sp,modifier=Modifier.padding(start=10.dp))
   }
  }
 }
 if(showPhotoQueue){
  PhotoQueueDialog(
   uris=photoQueue,
   onCamera={openCameraForQueue()},
   onGallery={galleryPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))},
   onRemove={uri->photoQueue=photoQueue.filterNot{it==uri};cameraTempFiles.remove(uri.toString())?.delete()},
   onDone={val selected=photoQueue.toList();showPhotoQueue=false;startPhotoProcessing(selected)},
   onCancel={cancelPhotoQueue()}
  )
 }
 editingQuestionTypes?.let{target->
  QuestionTypesDialog(
   collection=target,
   onDismiss={editingQuestionTypes=null;openPhotoAfterTypes=false},
   onSave={types->
    scope.launch{
     val changed=target.questionTypes!=types.joinToString(",")
     val saved=target.copy(questionTypes=types.joinToString(","))
     dao.updateCollection(saved)
     editingQuestionTypes=null
     if(changed){
      val completedToday=dao.getCompletedToday(saved.id,currentDay)
      val openToday=dao.getOpenSessionForDay(saved.id,currentDay)
      if(completedToday==null&&openToday==null){
       dao.deleteDailyQuizPack(saved.id,currentDay)
       WorkManager.getInstance(activity).cancelUniqueWork("daily-quiz-pack-${saved.id}-${currentDay}")
      }
     }
     questionCounts=questionCounts+(saved.id to dao.getQuestions(saved.id).count{it.type in types})
     if(openPhotoAfterTypes){
      openPhotoAfterTypes=false
      showPhotoQueue=true
     }
     toast="Question types saved."
    }
   }
  )
 }
 }
}

private val QUESTION_TYPE_OPTIONS=listOf(
 "multiple_choice" to ("Multiple Choice" to "Choose one correct answer from several options."),
 "true_false" to ("True / False" to "Decide whether a statement is correct."),
 "fill_blank" to ("Fill in the Blanks" to "Complete a sentence by selecting the missing word or phrase."),
 "word_order" to ("Word Order" to "Arrange shuffled words into the correct sentence.")
)

@Composable private fun QuestionTypesDialog(
 collection:StudyCollection,
 onDismiss:()->Unit,
 onSave:(Set<String>)->Unit
){
 val allTypes=QUESTION_TYPE_OPTIONS.map{it.first}.toSet()
 var selected by remember(collection.id){
  mutableStateOf(collection.questionTypes.split(",").map{it.trim()}.filter{it in allTypes}.toSet())
 }
 AlertDialog(
  onDismissRequest=onDismiss,
  title={Text("Question types",color=White,fontWeight=FontWeight.Bold)},
  text={
   Column(verticalArrangement=Arrangement.spacedBy(7.dp)){
    Text("Choose which question formats NoteQuest can generate for " + collection.name + ".",fontSize=12.sp,color=Muted,lineHeight=17.sp)
    QUESTION_TYPE_OPTIONS.forEach{(id,details)->
     val (title,description)=details
     Row(
      Modifier.fillMaxWidth().clickable{
       selected=if(id in selected)selected-id else selected+id
      }.padding(vertical=5.dp),
      verticalAlignment=Alignment.CenterVertically
     ){
      Checkbox(
       checked=id in selected,
       onCheckedChange={checked->selected=if(checked)selected+id else selected-id},
       colors=CheckboxDefaults.colors(checkedColor=Yellow,checkmarkColor=Ink,uncheckedColor=Muted)
      )
      Column(Modifier.padding(start=7.dp).weight(1f)){
       Text(title,color=White,fontWeight=FontWeight.SemiBold,fontSize=13.sp)
       Text(description,color=Muted,fontSize=10.sp,lineHeight=14.sp)
      }
     }
    }
    if(selected.isEmpty()){
     Text("Enable at least one question type to create quizzes.",color=Red,fontSize=11.sp)
    }
    TextButton(onClick={selected=allTypes}){Text("Enable all",color=Yellow)}
   }
  },
  confirmButton={
   TextButton(onClick={onSave(selected)},enabled=selected.isNotEmpty()){
    Text("Save",color=if(selected.isNotEmpty())Yellow else Muted)
   }
  },
  dismissButton={TextButton(onClick=onDismiss){Text("Cancel",color=White)}},
  containerColor=Panel
 )
}

@Composable private fun ScreenTitle(title:String,subtitle:String){
 Column(Modifier.padding(top=9.dp,bottom=13.dp)){Text(title,fontSize=27.sp,fontWeight=FontWeight.Bold,letterSpacing=(-.7).sp,color=White);Text(subtitle,fontSize=12.sp,color=Muted,modifier=Modifier.padding(top=4.dp))}
}
@Composable private fun DailyPackActionCard(
 candidateCount:Int,totalEligible:Int,readyCount:Int,progress:Int,running:Boolean,failure:String,onBuild:()->Unit
){
 Card(modifier=Modifier.fillMaxWidth(),colors=CardDefaults.cardColors(containerColor=Panel),shape=RoundedCornerShape(18.dp)){
  Column(Modifier.padding(13.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
   Button(
    onClick=onBuild,enabled=candidateCount>0,
    modifier=Modifier.fillMaxWidth().height(52.dp),
    colors=ButtonDefaults.buttonColors(containerColor=Green,contentColor=Ink,disabledContainerColor=if(readyCount>0)Green.copy(alpha=.24f) else Panel2,disabledContentColor=Muted),
    shape=RoundedCornerShape(18.dp)
   ){
    Icon(if(running)Icons.Default.Sync else Icons.Default.CalendarToday,null)
    Text(when{
     candidateCount>0&&failure.isNotBlank()->"  RETRY UPDATED QUIZ PACKS"
     candidateCount>0&&running->"  BUILD NEW CHAT PACK"
     candidateCount>0->"  TODAY QUIZ PACK"
     running->"  BUILDING TODAY'S PACK"
     totalEligible>0->"  TODAY'S PACKS READY"
     else->"  TODAY QUIZ PACK"
    },fontWeight=FontWeight.ExtraBold,letterSpacing=.8.sp)
   }
   when{
    running->{
     Row(verticalAlignment=Alignment.CenterVertically){
      Text("Working · $progress%",fontSize=11.sp,fontWeight=FontWeight.SemiBold,color=Green)
      Spacer(Modifier.weight(1f))
      Text("$readyCount / $totalEligible chats ready",fontSize=10.sp,color=Muted)
     }
     if(candidateCount>0)Text("$candidateCount additional chat(s) have new notes ready for a separate pack.",fontSize=10.sp,color=Muted,lineHeight=14.sp)
     LinearProgressIndicator(progress={progress.coerceIn(0,100)/100f},modifier=Modifier.fillMaxWidth(),color=Green,trackColor=Panel2)
    }
    candidateCount>0->Text("$candidateCount chat(s) have new or unfinished daily packs. Only those chat packs will be prepared.",fontSize=10.sp,color=Muted,lineHeight=14.sp)
    totalEligible>0->Text("All $totalEligible eligible chat pack(s) are ready for today. New chats with completed notes can be added later.",fontSize=10.sp,color=Muted,lineHeight=14.sp)
    else->Text("Add a completed note to a chat to enable today's quiz pack.",fontSize=10.sp,color=Muted,lineHeight=14.sp)
   }
   if(failure.isNotBlank()&&!running&&candidateCount>0)Text(failure,fontSize=10.sp,color=Red,lineHeight=14.sp,maxLines=3,overflow=TextOverflow.Ellipsis)
  }
 }
}

@Composable private fun HomeScreen(
 collections:List<StudyCollection>,notes:Int,questions:Int,completed:Int,
 dailyCandidates:Int,dailyEligible:Int,dailyReady:Int,dailyProgress:Int,dailyRunning:Boolean,dailyFailure:String,
 onBuildDaily:()->Unit,onCollections:()->Unit,onQuiz:()->Unit
){
 Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal=20.dp),verticalArrangement=Arrangement.spacedBy(15.dp)){
  Text("YOUR STUDY DASHBOARD",fontSize=10.sp,fontWeight=FontWeight.Bold,letterSpacing=1.5.sp,color=Muted)
  Text("Make today\ncount.",fontSize=39.sp,lineHeight=43.sp,fontWeight=FontWeight.Black,color=White)
  Card(colors=CardDefaults.cardColors(containerColor=Yellow),shape=RoundedCornerShape(24.dp),modifier=Modifier.fillMaxWidth()){
   Column(Modifier.padding(20.dp)){
    Text("YOUR NEXT SESSION",fontSize=10.sp,fontWeight=FontWeight.ExtraBold,letterSpacing=1.2.sp,color=Ink)
    Text("A little progress adds up.",fontSize=23.sp,fontWeight=FontWeight.Bold,color=Ink,modifier=Modifier.padding(top=9.dp))
    Text("Build a habit, one question at a time.",fontSize=12.sp,color=Ink.copy(alpha=.75f),modifier=Modifier.padding(top=4.dp))
    Button(onClick=onQuiz,modifier=Modifier.padding(top=15.dp),colors=ButtonDefaults.buttonColors(containerColor=Ink,contentColor=Color.White),shape=RoundedCornerShape(13.dp)){
     Text("Start learning",color=Color.White)
     Icon(Icons.Default.ArrowForward,null,Modifier.padding(start=7.dp),tint=Color.White)
    }
   }
  }
  DailyPackActionCard(dailyCandidates,dailyEligible,dailyReady,dailyProgress,dailyRunning,dailyFailure,onBuildDaily)
  Row(horizontalArrangement=Arrangement.spacedBy(9.dp)){
   MiniMetric(notes.toString(),"Notes",Modifier.weight(1f))
   MiniMetric(questions.toString(),"Questions",Modifier.weight(1f))
   MiniMetric(completed.toString(),"Quizzes",Modifier.weight(1f))
  }
  Row(verticalAlignment=Alignment.CenterVertically){
   Text("Your collections",fontWeight=FontWeight.Bold,fontSize=18.sp,color=White)
   Spacer(Modifier.weight(1f))
   TextButton(onClick=onCollections){Text("See all",color=Yellow)}
  }
  if(collections.isEmpty())EmptyCard("No collections yet","Create your first study collection to begin.")
  else collections.take(4).forEach{CollectionTile(it.name,"Open notes and quiz bank",onCollections)}
 }
}
@Composable private fun ChatsScreen(items:List<StudyCollection>,value:String,onValue:(String)->Unit,onCreate:(String)->Unit,onOpen:(StudyCollection)->Unit,onDelete:(StudyCollection)->Unit,onEditTypes:(StudyCollection)->Unit){
 var deleteTarget by remember{mutableStateOf<StudyCollection?>(null)}
 Column(Modifier.fillMaxSize().padding(horizontal=20.dp)){
  ScreenTitle("Your collections","Keep each subject in its own study space.")
  Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
   OutlinedTextField(value,onValue,Modifier.weight(1f),placeholder={Text("New collection name")},singleLine=true,shape=RoundedCornerShape(14.dp))
   Button(onClick={if(value.isNotBlank())onCreate(value)},enabled=value.isNotBlank(),colors=ButtonDefaults.buttonColors(containerColor=Yellow,contentColor=Ink),shape=RoundedCornerShape(13.dp),modifier=Modifier.height(54.dp)){Icon(Icons.Default.Add,null)}
  }
  Spacer(Modifier.height(14.dp))
  if(items.isEmpty())EmptyCard("Start your first collection","For example, Automobile Technology or German A1.")
  else LazyColumn(verticalArrangement=Arrangement.spacedBy(10.dp)){items(items,key={it.id}){item->CollectionTile(item.name,"Open collection",{onOpen(item)},{deleteTarget=item},{onEditTypes(item)})}}
 }
 if(deleteTarget!=null){
  AlertDialog(
   onDismissRequest={deleteTarget=null},
   title={Text("Delete collection?",color=White)},
   text={Text("This permanently deletes "+deleteTarget!!.name+" and its notes, question bank and quiz history from this device.",color=Muted)},
   confirmButton={TextButton(onClick={val target=deleteTarget;deleteTarget=null;if(target!=null)onDelete(target)}){Text("Delete",color=Red)}},
   dismissButton={TextButton(onClick={deleteTarget=null}){Text("Cancel",color=White)}},
   containerColor=Panel
  )
 }
}
@Composable private fun PhotoQueueDialog(
 uris:List<Uri>,
 onCamera:()->Unit,
 onGallery:()->Unit,
 onRemove:(Uri)->Unit,
 onDone:()->Unit,
 onCancel:()->Unit
){
 Dialog(onDismissRequest=onCancel,properties=DialogProperties(usePlatformDefaultWidth=false)){
  Surface(
   modifier=Modifier.fillMaxWidth().padding(horizontal=18.dp).heightIn(max=620.dp),
   shape=RoundedCornerShape(24.dp),
   color=Panel,
   tonalElevation=8.dp
  ){
   Column(Modifier.padding(18.dp),verticalArrangement=Arrangement.spacedBy(13.dp)){
    Row(verticalAlignment=Alignment.CenterVertically){
     Column(Modifier.weight(1f)){
      Text("Add notebook photos",fontSize=20.sp,fontWeight=FontWeight.Bold,color=White)
      Text("Capture new pages or choose existing photos.",fontSize=11.sp,color=Muted,modifier=Modifier.padding(top=3.dp))
     }
     IconButton(onClick=onCancel){Icon(Icons.Default.Close,null,tint=Muted)}
    }
    Row(horizontalArrangement=Arrangement.spacedBy(9.dp)){
     Button(onClick=onCamera,modifier=Modifier.weight(1f),colors=ButtonDefaults.buttonColors(containerColor=Yellow,contentColor=Ink),shape=RoundedCornerShape(13.dp)){
      Icon(Icons.Default.CameraAlt,null);Text("  Camera")
     }
     OutlinedButton(onClick=onGallery,modifier=Modifier.weight(1f),colors=ButtonDefaults.outlinedButtonColors(contentColor=White),shape=RoundedCornerShape(13.dp)){
      Icon(Icons.Default.PhotoLibrary,null);Text("  Gallery")
     }
    }
    Row(verticalAlignment=Alignment.CenterVertically){
     Text("Selected photos",fontWeight=FontWeight.SemiBold,color=White)
     Spacer(Modifier.weight(1f))
     Text("${uris.size} / 12",fontSize=11.sp,color=Muted)
    }
    if(uris.isEmpty()){
     Box(Modifier.fillMaxWidth().height(132.dp).background(Panel2,RoundedCornerShape(16.dp)),contentAlignment=Alignment.Center){
      Column(horizontalAlignment=Alignment.CenterHorizontally){
       Icon(Icons.Default.AddPhotoAlternate,null,tint=Muted,modifier=Modifier.size(30.dp))
       Text("No photos added yet",fontSize=12.sp,color=Muted,modifier=Modifier.padding(top=7.dp))
      }
     }
    }else{
     LazyRow(horizontalArrangement=Arrangement.spacedBy(9.dp),contentPadding=PaddingValues(vertical=2.dp)){
      items(uris,key={it.toString()}){uri->PhotoQueuePreview(uri){onRemove(uri)}}
     }
    }
    Row(horizontalArrangement=Arrangement.spacedBy(9.dp)){
     OutlinedButton(onClick=onCancel,modifier=Modifier.weight(1f),shape=RoundedCornerShape(13.dp),colors=ButtonDefaults.outlinedButtonColors(contentColor=White)){
      Text("Cancel")
     }
     Button(onClick=onDone,enabled=uris.isNotEmpty(),modifier=Modifier.weight(1f),shape=RoundedCornerShape(13.dp),colors=ButtonDefaults.buttonColors(containerColor=Yellow,contentColor=Ink)){
      Text("Done")
     }
    }
    Text("Photos stay temporary and are removed from the app cache after successful processing. Gallery originals are never deleted.",fontSize=10.sp,color=Muted,lineHeight=14.sp)
   }
  }
 }
}

@Composable private fun PhotoQueuePreview(uri:Uri,onRemove:()->Unit){
 val context=LocalContext.current
 val bitmap by produceState<android.graphics.Bitmap?>(initialValue=null,key1=uri){
  value=withContext(Dispatchers.IO){
   runCatching{
    // Decode only a small preview. Notebook originals are decoded separately for AI processing.
    val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true}
    context.contentResolver.openInputStream(uri)?.use{input->
     BitmapFactory.decodeStream(input,null,bounds)
    }
    require(bounds.outWidth>0&&bounds.outHeight>0){"Unsupported preview image"}
    var sample=1
    while(bounds.outWidth/sample>320||bounds.outHeight/sample>320)sample*=2
    context.contentResolver.openInputStream(uri)?.use{input->
     BitmapFactory.decodeStream(
      input,null,
      BitmapFactory.Options().apply{
       inSampleSize=sample
       inPreferredConfig=android.graphics.Bitmap.Config.RGB_565
       inDither=true
      }
     )
    }
   }.getOrNull()
  }
 }
 // Do not call Bitmap.recycle() here: Compose Image may still retain the bitmap
 // during recomposition / exit transitions. Let the bitmap be reclaimed by GC.
 Card(colors=CardDefaults.cardColors(containerColor=Panel2),shape=RoundedCornerShape(13.dp),modifier=Modifier.width(112.dp)){
  Box(Modifier.height(124.dp).fillMaxWidth()){
   val preview=bitmap
   if(preview!=null&&!preview.isRecycled){
    Image(
     bitmap=preview.asImageBitmap(),
     contentDescription="Selected notebook photo",
     modifier=Modifier.fillMaxSize(),
     contentScale=androidx.compose.ui.layout.ContentScale.Crop,
     filterQuality=androidx.compose.ui.graphics.FilterQuality.Low
    )
   }else{
    Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center){
     Icon(Icons.Default.Image,null,tint=Muted,modifier=Modifier.size(32.dp))
    }
   }
   IconButton(onClick=onRemove,modifier=Modifier.align(Alignment.TopEnd).size(30.dp).background(Panel.copy(alpha=.9f),CircleShape)){
    Icon(Icons.Default.Close,null,tint=Red,modifier=Modifier.size(17.dp))
   }
  }
 }
}

@Composable private fun CollectionScreen(
 collection:StudyCollection?,notes:List<StudyNote>,processing:Boolean,stage:String,message:String,progress:Float,done:Int,total:Int,
 selectedPhotoCount:Int,photoSessionBlockedToday:Boolean,onAdd:()->Unit,onOpen:(StudyNote)->Unit,onRetry:()->Unit,onEditQuestionTypes:()->Unit
){
 val lastSuccessfulNote=notes.firstOrNull{it.analysisComplete}
 Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal=20.dp)){
  ScreenTitle(collection?.name?:"Collection","Your notes, full study material and question bank.")
  Card(Modifier.fillMaxWidth().padding(bottom=10.dp),colors=CardDefaults.cardColors(containerColor=Panel),shape=RoundedCornerShape(15.dp)){
   Row(Modifier.padding(horizontal=13.dp,vertical=11.dp),verticalAlignment=Alignment.CenterVertically){
    Column(Modifier.weight(1f)){
     Text("Question types",color=White,fontWeight=FontWeight.SemiBold,fontSize=13.sp)
     Text(collection?.questionTypes?.split(",")?.count{it.isNotBlank()}?.toString()+" enabled",color=Muted,fontSize=11.sp,modifier=Modifier.padding(top=3.dp))
    }
    TextButton(onClick=onEditQuestionTypes){Icon(Icons.Default.Edit,null,tint=Yellow);Text(" Edit",color=Yellow)}
   }
  }
  Button(onClick=onAdd,enabled=!processing&&!photoSessionBlockedToday&&collection!=null,
   modifier=Modifier.fillMaxWidth().height(52.dp),colors=ButtonDefaults.buttonColors(containerColor=Yellow,contentColor=Ink),shape=RoundedCornerShape(15.dp)){
   Icon(Icons.Default.AddPhotoAlternate,null)
   Text(if(photoSessionBlockedToday)"  Build today's pack to unlock photos" else "  Add notebook photos")
  }
  if(photoSessionBlockedToday)Text("After a successful note is saved, prepare today's quiz pack. That unlocks one more note session for this chat. Each new pack uses all notes in the chat.",fontSize=11.sp,color=Muted,modifier=Modifier.padding(top=5.dp))
  if(processing){
   Card(Modifier.fillMaxWidth().padding(top=12.dp),colors=CardDefaults.cardColors(containerColor=Panel),shape=RoundedCornerShape(17.dp)){
    Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
     Row(verticalAlignment=Alignment.CenterVertically){CircularProgressIndicator(modifier=Modifier.size(18.dp),strokeWidth=2.dp,color=Yellow);Text("  "+stage,fontWeight=FontWeight.Bold,color=White)}
     Text(message,color=Muted,fontSize=12.sp)
     LinearProgressIndicator(progress={progress.coerceIn(0f,1f)},modifier=Modifier.fillMaxWidth(),color=Yellow,trackColor=Panel2)
     if(total>0)Text("Pages $done of $total",fontSize=11.sp,color=Muted)
    }
   }
  }
  if(!processing&&stage=="Could not complete"){
   Card(Modifier.fillMaxWidth().padding(top=12.dp),colors=CardDefaults.cardColors(containerColor=Panel),shape=RoundedCornerShape(17.dp)){
    Column(Modifier.padding(15.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
     Row(verticalAlignment=Alignment.CenterVertically){Icon(Icons.Default.ErrorOutline,null,tint=Red);Text("  Photo processing failed",color=Red,fontWeight=FontWeight.Bold)}
     Text(message.ifBlank{"An unexpected error occurred."},color=White,fontSize=12.sp,lineHeight=18.sp)
     if(selectedPhotoCount>0){
      Text("$selectedPhotoCount selected photos are kept temporarily for retry.",fontSize=11.sp,color=Muted)
      Button(onClick=onRetry,modifier=Modifier.fillMaxWidth(),colors=ButtonDefaults.buttonColors(containerColor=Yellow,contentColor=Ink),shape=RoundedCornerShape(12.dp)){Icon(Icons.Default.Refresh,null);Text("  Retry processing")}
      TextButton(onClick=onAdd,enabled=!photoSessionBlockedToday){Text("Change selected photos",color=Yellow)}
     }
    }
   }
  }
  if(lastSuccessfulNote!=null){
   Card(Modifier.fillMaxWidth().padding(top=13.dp),colors=CardDefaults.cardColors(containerColor=Panel),shape=RoundedCornerShape(16.dp)){
    Row(Modifier.padding(14.dp),verticalAlignment=Alignment.CenterVertically){
     Icon(Icons.Default.CheckCircle,null,tint=Green,modifier=Modifier.size(22.dp))
     Column(Modifier.padding(start=10.dp).weight(1f)){
      Text("Your last note was read successfully",fontWeight=FontWeight.Bold,color=Green,fontSize=12.sp)
      Text(formatNoteDate(lastSuccessfulNote.createdAt),fontSize=10.sp,color=Muted,modifier=Modifier.padding(top=4.dp))
     }
    }
   }
  }
  if(notes.isNotEmpty()){
   Text("Saved notes",fontSize=18.sp,fontWeight=FontWeight.Bold,color=White,modifier=Modifier.padding(top=19.dp,bottom=9.dp))
   notes.forEach{note->
    Card(Modifier.fillMaxWidth().padding(bottom=9.dp).clickable{onOpen(note)},colors=CardDefaults.cardColors(containerColor=Panel),shape=RoundedCornerShape(16.dp)){
     Column(Modifier.padding(15.dp)){
      Text(note.title,color=White,fontWeight=FontWeight.Bold)
      Text(formatNoteDate(note.createdAt)+" · "+note.pageCount+" pages",fontSize=11.sp,color=Muted,modifier=Modifier.padding(top=4.dp))
      Text(note.summary.take(150),fontSize=12.sp,color=Muted,modifier=Modifier.padding(top=8.dp))
     }
    }
   }
  }else EmptyCard("No notes yet","Choose your question types, then add notebook photos from the camera or gallery.")
  Text("Photos are processed temporarily. Raw extraction and complete study notes are saved locally; image files are not stored in NoteQuest.",fontSize=11.sp,color=Muted,modifier=Modifier.padding(top=8.dp,bottom=22.dp))
 }
}
@Composable private fun SummaryScreen(
 items:List<StudyCollection>,
 allNotes:List<StudyNote>,
 onOpen:(StudyNote)->Unit
){
 var expandedIds by remember{mutableStateOf(setOf<Long>())}
 Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal=20.dp)){
  ScreenTitle("Study notes","Browse every saved note, grouped by collection.")
  if(items.isEmpty()){
   EmptyCard("No collections yet","Create a collection and add notebook photos to build your study library.")
  }else{
   items.forEach{collection->
    val chatNotes=allNotes.filter{it.collectionId==collection.id}
    val expanded=collection.id in expandedIds
    Card(
     modifier=Modifier.fillMaxWidth().padding(bottom=11.dp),
     colors=CardDefaults.cardColors(containerColor=Panel),
     shape=RoundedCornerShape(18.dp)
    ){
     Column(Modifier.padding(14.dp)){
      Row(
       Modifier.fillMaxWidth().clickable{
        expandedIds=if(expanded)expandedIds-collection.id else expandedIds+collection.id
       },
       verticalAlignment=Alignment.CenterVertically
      ){
       Box(Modifier.size(40.dp).background(Yellow.copy(alpha=.13f),RoundedCornerShape(12.dp)),contentAlignment=Alignment.Center){
        Icon(Icons.Default.FolderOpen,null,tint=Yellow)
       }
       Column(Modifier.weight(1f).padding(start=11.dp)){
        Text(collection.name,color=White,fontWeight=FontWeight.Bold)
        Text(
         if(chatNotes.isEmpty())"No saved notes" else "${chatNotes.size} saved notes",
         color=Muted,fontSize=11.sp,modifier=Modifier.padding(top=3.dp)
        )
       }
       Icon(if(expanded)Icons.Default.ExpandLess else Icons.Default.ExpandMore,null,tint=Muted)
      }
      if(expanded){
       if(chatNotes.isEmpty()){
        Text("Add notebook photos to create your first study note.",color=Muted,fontSize=12.sp,modifier=Modifier.padding(top=12.dp))
       }else{
        HorizontalDivider(color=Panel2,modifier=Modifier.padding(vertical=12.dp))
        chatNotes.forEach{note->
         Surface(
          onClick={onOpen(note)},
          color=Panel2,
          shape=RoundedCornerShape(14.dp),
          modifier=Modifier.fillMaxWidth().padding(bottom=8.dp)
         ){
          Column(Modifier.padding(13.dp)){
           Text(note.title,color=White,fontWeight=FontWeight.SemiBold,fontSize=14.sp)
           Text(formatNoteDate(note.createdAt),color=Yellow,fontSize=10.sp,modifier=Modifier.padding(top=4.dp))
           Text(note.summary.take(220),color=Muted,fontSize=11.sp,lineHeight=16.sp,modifier=Modifier.padding(top=7.dp))
           Text("Open complete study note  →",color=Yellow,fontSize=11.sp,fontWeight=FontWeight.SemiBold,modifier=Modifier.padding(top=9.dp))
          }
         }
        }
       }
      }
     }
    }
   }
  }
 }
}

private fun formatNoteDate(timestamp:Long):String=runCatching{
 DateTimeFormatter.ofPattern("dd MMM yyyy · hh:mm a",Locale.ENGLISH)
  .withZone(ZoneId.of("Asia/Colombo"))
  .format(Instant.ofEpochMilli(timestamp))
}.getOrDefault("Date unavailable")

@Composable private fun NoteDetailScreen(note:StudyNote?,onBack:()->Unit,onRetry:(StudyNote)->Unit){
 Column(Modifier.fillMaxSize().padding(horizontal=20.dp)){
  Row(verticalAlignment=Alignment.CenterVertically){IconButton(onClick=onBack){Icon(Icons.Default.ArrowBack,null,tint=White)};Text("Study note",fontSize=22.sp,fontWeight=FontWeight.Bold,color=White)}
  if(note!=null)Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom=24.dp)){
   Text(note.title,fontSize=25.sp,fontWeight=FontWeight.Bold,color=White,modifier=Modifier.padding(top=12.dp,bottom=5.dp))
   Text("Added ${formatNoteDate(note.createdAt)}",fontSize=11.sp,color=Yellow,modifier=Modifier.padding(bottom=12.dp))
   Card(colors=CardDefaults.cardColors(containerColor=Panel),shape=RoundedCornerShape(16.dp)){Column(Modifier.padding(15.dp)){Text("OVERVIEW",fontSize=10.sp,fontWeight=FontWeight.Bold,letterSpacing=1.3.sp,color=Yellow);Text(note.summary,color=White,fontSize=13.sp,modifier=Modifier.padding(top=8.dp))}}
   if(!note.analysisComplete){
    Card(colors=CardDefaults.cardColors(containerColor=Panel),shape=RoundedCornerShape(14.dp),modifier=Modifier.padding(top=12.dp)){
     Column(Modifier.padding(13.dp)){Text("AI organization is pending",color=Yellow,fontWeight=FontWeight.Bold);Text("The original extraction is safe. Retry to organize it into complete study notes.",color=Muted,fontSize=11.sp,modifier=Modifier.padding(top=5.dp));Button(onClick={onRetry(note)},modifier=Modifier.padding(top=9.dp),colors=ButtonDefaults.buttonColors(containerColor=Yellow,contentColor=Ink)){Text("Retry AI organization")}}
    }
   }
   Text(note.fullText,color=White,fontSize=14.sp,lineHeight=22.sp,modifier=Modifier.padding(top=18.dp))
   Text("Source text retained for verification",color=Yellow,fontSize=11.sp,fontWeight=FontWeight.SemiBold,modifier=Modifier.padding(top=18.dp))
   Text(note.rawText,color=Muted,fontSize=11.sp,lineHeight=17.sp,modifier=Modifier.padding(top=7.dp))
  }
 }
}
@Composable private fun QuizHomeScreen(
 items:List<StudyCollection>,
 questionCounts:Map<Long,Int>,
 requestedCount:Int,
 dailyPacks:List<DailyQuizPack>,
 currentFingerprints:Map<Long,String>,
 completed:List<QuizSession>,
 currentDay:String,
 dailyCandidates:Int,
 dailyEligible:Int,
 dailyReady:Int,
 dailyProgress:Int,
 dailyRunning:Boolean,
 dailyFailure:String,
 message:String,
 onDismiss:()->Unit,
 onBuildDaily:()->Unit,
 onStart:(StudyCollection)->Unit
){
 val packByCollection=dailyPacks.associateBy{it.collectionId}
 Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal=20.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
  ScreenTitle("Daily quiz","Complete today's prepared pack for each chat.")
  DailyPackActionCard(dailyCandidates,dailyEligible,dailyReady,dailyProgress,dailyRunning,dailyFailure,onBuildDaily)
  if(items.isEmpty()){
   EmptyCard("No collections yet","Create a collection and add notebook photos to build a question bank.")
  }else{
   items.forEach{collection->
    val pack=packByCollection[collection.id]
    val packMatchesCurrentNotes=pack!=null&&pack.sourceFingerprint==currentFingerprints[collection.id]
    val revisionDayKey="$currentDay#${pack?.revision?:0}"
    val completedToday=packMatchesCurrentNotes&&completed.any{it.collectionId==collection.id&&it.dayKey==revisionDayKey&&it.submittedAt>0}
    val bankCount=questionCounts[collection.id]?:0
    val canStart=pack?.status=="READY"&&packMatchesCurrentNotes&&!completedToday
    val statusText=when{
     pack!=null&&!packMatchesCurrentNotes->"New notes added · rebuild today's pack"
     completedToday->"Completed for this note set today"
     pack?.status=="READY"&&!packMatchesCurrentNotes->"New notes added · rebuild today's pack"
     pack?.status=="READY"->"${pack.actualCount} fresh questions ready"
     pack?.status=="WORKING"->"Preparing today's pack · ${pack.progress}%"
     pack?.status=="QUEUED"->"Waiting to prepare today's pack"
     pack?.status=="FAILED"->"Pack needs a retry"
     pack?.status=="STALE"->"New notes added · rebuild today's pack"
     bankCount==0->"No saved questions yet"
     else->"Waiting for Today Quiz Pack"
    }
    Card(colors=CardDefaults.cardColors(containerColor=Panel),shape=RoundedCornerShape(19.dp),modifier=Modifier.fillMaxWidth()){
     Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(9.dp)){
      Row(verticalAlignment=Alignment.CenterVertically){
       Box(Modifier.size(40.dp).background(Yellow.copy(alpha=.13f),RoundedCornerShape(12.dp)),contentAlignment=Alignment.Center){
        Icon(Icons.Default.FolderOpen,null,tint=Yellow)
       }
       Column(Modifier.weight(1f).padding(start=11.dp)){
        Text(collection.name,color=White,fontWeight=FontWeight.Bold,fontSize=15.sp)
        Text(statusText,color=if(completedToday)Green else Muted,fontSize=11.sp,modifier=Modifier.padding(top=3.dp))
       }
       Text("${pack?.actualCount?:requestedCount}",fontSize=18.sp,fontWeight=FontWeight.Bold,color=Yellow)
      }
      when(pack?.status){
       "WORKING","QUEUED"->LinearProgressIndicator(
        progress={(pack.progress.coerceIn(0,100))/100f},
        modifier=Modifier.fillMaxWidth(),color=Green,trackColor=Panel2
       )
       "FAILED"->Text(pack.message,fontSize=10.sp,color=Red,lineHeight=14.sp)
       "READY"->Text(
        if(pack.actualCount<pack.requestedCount){
         "Partial pack · ${pack.actualCount}/${pack.requestedCount} questions · All enabled formats represented"
        }else{
         "Mixed questions · Selected formats only · Answers shown after submission"
        },
        color=Muted,fontSize=10.sp,lineHeight=14.sp
       )
      }
      Button(
       onClick={onStart(collection)},
       enabled=canStart,
       modifier=Modifier.fillMaxWidth().height(47.dp),
       colors=ButtonDefaults.buttonColors(containerColor=Yellow,contentColor=Ink),
       shape=RoundedCornerShape(13.dp)
      ){
       Icon(if(completedToday)Icons.Default.CheckCircle else Icons.Default.PlayArrow,null)
       Text(
        when{
         completedToday->"  Completed for this note set"
         pack?.status=="READY"&&packMatchesCurrentNotes->"  Start / resume quiz"
         else->"  Waiting for fresh daily pack"
        },fontWeight=FontWeight.Bold
       )
      }
     }
    }
   }
  }
  if(message.isNotBlank()){
   Text(message,color=Yellow,fontSize=12.sp,modifier=Modifier.padding(top=5.dp))
   TextButton(onClick=onDismiss){Text("Dismiss",color=Muted)}
  }
 }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable private fun QuizRunScreen(
 questions:List<StudyQuestion>,
 answers:SnapshotStateMap<Long,String>,
 index:Int,
 notes:List<StudyNote>,
 onIndex:(Int)->Unit,
 onSave:()->Unit,
 onSubmit:()->Unit
){
 val q=questions.getOrNull(index)
 val wordOrder=remember(q?.id){mutableStateListOf<Int>()}
 val rawAnswer=q?.let{answers[it.id].orEmpty()}.orEmpty()
 val wordChoices=q?.let{QuestionSelector.choices(it.choicesJson)}.orEmpty()
 val answered=when(q?.type){
  "word_order"->rawAnswer.split(",").mapNotNull{it.toIntOrNull()}.size==wordChoices.size&&wordChoices.isNotEmpty()
  else->rawAnswer.isNotBlank()
 }
 val shownAnswer=q?.let{displayAnswer(it,rawAnswer)}.orEmpty()
 val correct=answered&&q!=null&&QuestionSelector.normalize(shownAnswer)==QuestionSelector.normalize(q.correctAnswer)
 val completedAnswers=questions.filter{question->
  val raw=answers[question.id].orEmpty()
  if(question.type=="word_order"){
   val count=raw.split(",").mapNotNull{it.toIntOrNull()}.size
   count==QuestionSelector.choices(question.choicesJson).size&&count>0
  }else raw.isNotBlank()
 }
 val correctCount=completedAnswers.count{question->
  QuestionSelector.normalize(displayAnswer(question,answers[question.id].orEmpty()))==QuestionSelector.normalize(question.correctAnswer)
 }
 val wrongCount=completedAnswers.size-correctCount
 val shake=remember(q?.id){Animatable(0f)}
 val feedbackScroll=rememberScrollState()
 val feedbackScope=rememberCoroutineScope()
 var showCelebration by remember(q?.id){mutableStateOf(false)}
 LaunchedEffect(q?.id){
  feedbackScroll.scrollTo(0)
  wordOrder.clear()
  q?.let{answers[it.id]}?.split(",")?.mapNotNull{it.toIntOrNull()}?.let{wordOrder.addAll(it)}
 }
 LaunchedEffect(q?.id,answered,correct){
  if(answered&&!correct){
   repeat(2){
    shake.animateTo(8f,tween(45));shake.animateTo(-8f,tween(45))
   }
   shake.animateTo(0f,tween(55))
  }else if(answered&&correct){
   showCelebration=true
   delay(500)
   showCelebration=false
  }
 }
 BoxWithConstraints(Modifier.fillMaxSize()){
  val compact=maxHeight<700.dp
  val promptSize=if(compact)19.sp else 21.sp
  val promptLine=if(compact)24.sp else 27.sp
  Column(Modifier.fillMaxSize().padding(horizontal=16.dp,vertical=5.dp)){
   Row(Modifier.fillMaxWidth().heightIn(min=36.dp),verticalAlignment=Alignment.CenterVertically){
    TextButton(onClick=onSave,contentPadding=PaddingValues(horizontal=7.dp,vertical=4.dp)){
     Icon(Icons.Default.Save,null,tint=Yellow,modifier=Modifier.size(19.dp))
     Text("  Saved",color=Yellow,fontWeight=FontWeight.SemiBold)
    }
    Spacer(Modifier.weight(1f))
    if(answered)TextButton(onClick={feedbackScope.launch{feedbackScroll.animateScrollTo(feedbackScroll.maxValue)}},contentPadding=PaddingValues(horizontal=5.dp,vertical=2.dp)){
     Icon(Icons.Default.KeyboardArrowDown,null,tint=Yellow,modifier=Modifier.size(16.dp));Text("Note",fontSize=10.sp,color=Yellow)
    }else Text("QUIZ IN PROGRESS",fontSize=10.sp,fontWeight=FontWeight.Bold,letterSpacing=1.sp,color=Muted)
   }
   Row(Modifier.fillMaxWidth().padding(top=1.dp),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically){
    Text("Question ${index+1} of ${questions.size}",fontSize=12.sp,color=Muted)
    Row(horizontalArrangement=Arrangement.spacedBy(10.dp),verticalAlignment=Alignment.CenterVertically){
     Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(3.dp)){
      Icon(Icons.Default.CheckCircle,null,tint=Green,modifier=Modifier.size(15.dp))
      Text(correctCount.toString(),fontSize=12.sp,color=Green,fontWeight=FontWeight.Bold)
     }
     Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(3.dp)){
      Icon(Icons.Default.Cancel,null,tint=Red,modifier=Modifier.size(15.dp))
      Text(wrongCount.toString(),fontSize=12.sp,color=Red,fontWeight=FontWeight.Bold)
     }
     Text("${(index+1)*100/questions.size.coerceAtLeast(1)}%",fontSize=11.sp,color=Yellow)
    }
   }
   LinearProgressIndicator(
    progress={(index+1).toFloat()/questions.size.coerceAtLeast(1)},
    modifier=Modifier.fillMaxWidth().padding(top=6.dp,bottom=if(compact)8.dp else 11.dp),
    color=Yellow,trackColor=Panel2
   )
   if(q!=null){
    val prompt=if(q.type=="word_order")"Reorder the words to form a correct sentence." else q.prompt
    Text(prompt,fontSize=promptSize,fontWeight=FontWeight.Bold,lineHeight=promptLine,maxLines=5,overflow=TextOverflow.Ellipsis,color=White,modifier=Modifier.fillMaxWidth().padding(bottom=if(compact)8.dp else 11.dp))
    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(feedbackScroll)){
     if(q.type=="word_order"){
      Text("Your sentence",fontSize=11.sp,fontWeight=FontWeight.SemiBold,color=Muted,modifier=Modifier.padding(bottom=5.dp))
      Surface(
       modifier=Modifier.fillMaxWidth().offset(x=shake.value.dp),
       shape=RoundedCornerShape(13.dp),
       color=if(answered&&correct)Green.copy(alpha=.10f) else if(answered)Red.copy(alpha=.10f) else Panel2,
       border=BorderStroke(1.dp,if(answered&&correct)Green else if(answered)Red else Yellow.copy(alpha=.25f))
      ){
       if(wordOrder.isEmpty()){
        Box(Modifier.fillMaxWidth().defaultMinSize(minHeight=48.dp).padding(10.dp),contentAlignment=Alignment.CenterStart){Text("Tap the words below to build your answer",fontSize=11.sp,color=Muted)}
       }else{
        FlowRow(Modifier.fillMaxWidth().padding(horizontal=8.dp,vertical=7.dp),horizontalArrangement=Arrangement.spacedBy(6.dp),verticalArrangement=Arrangement.spacedBy(5.dp)){
         wordOrder.forEachIndexed{position,choiceIndex->
          val word=wordChoices.getOrElse(choiceIndex){""}
          Surface(
           onClick={if(!answered){wordOrder.removeAt(position);answers[q.id]=wordOrder.joinToString(",");onSave()}},
           enabled=!answered,
           shape=RoundedCornerShape(9.dp),
           color=if(answered&&correct)Green.copy(alpha=.16f) else if(answered)Red.copy(alpha=.15f) else Yellow.copy(alpha=.16f),
           border=BorderStroke(1.dp,if(answered&&correct)Green else if(answered)Red else Yellow.copy(alpha=.6f))
          ){Text(word,color=if(answered&&correct)Green else if(answered)Red else Yellow,fontSize=12.sp,fontWeight=FontWeight.SemiBold,modifier=Modifier.padding(horizontal=9.dp,vertical=7.dp))}
         }
        }
       }
      }
      Row(Modifier.fillMaxWidth().padding(top=8.dp,bottom=5.dp),verticalAlignment=Alignment.CenterVertically){
       Text("Available words",fontSize=11.sp,fontWeight=FontWeight.SemiBold,color=Muted)
       Spacer(Modifier.weight(1f))
       TextButton(onClick={wordOrder.clear();answers.remove(q.id);onSave()},enabled=!answered&&wordOrder.isNotEmpty(),contentPadding=PaddingValues(horizontal=5.dp,vertical=1.dp)){Text("Clear",fontSize=11.sp,color=Yellow)}
      }
      Surface(modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(13.dp),color=Panel,border=BorderStroke(1.dp,Panel2)){
       FlowRow(Modifier.fillMaxWidth().padding(horizontal=8.dp,vertical=8.dp),horizontalArrangement=Arrangement.spacedBy(6.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
        wordChoices.forEachIndexed{choiceIndex,word->
         if(choiceIndex !in wordOrder){
          Surface(
           onClick={
            if(!answered){
             wordOrder.add(choiceIndex)
             answers[q.id]=wordOrder.joinToString(",")
             onSave()
            }
           },
           enabled=!answered,
           shape=RoundedCornerShape(9.dp),color=Panel2,border=BorderStroke(1.dp,Muted.copy(alpha=.23f))
          ){Text(word,color=White,fontSize=12.sp,fontWeight=FontWeight.Medium,modifier=Modifier.padding(horizontal=10.dp,vertical=7.dp))}
         }
        }
       }
      }
     }else{
      val choices=QuestionSelector.choices(q.choicesJson)
      Column(verticalArrangement=Arrangement.spacedBy(if(compact)6.dp else 8.dp)){
       choices.forEachIndexed{choiceIndex,choice->
        val selected=rawAnswer==choice
        val isCorrectChoice=QuestionSelector.normalize(choice)==QuestionSelector.normalize(q.correctAnswer)
        val choiceColor=when{
         answered&&isCorrectChoice->Green
         answered&&selected&&!correct->Red
         selected&&!answered->Yellow
         selected&&correct->Green
         else->Panel2
        }
        val choiceBackground=when{
         answered&&isCorrectChoice->Green.copy(alpha=.13f)
         answered&&selected&&!correct->Red.copy(alpha=.13f)
         selected&&correct->Green.copy(alpha=.13f)
         selected->Yellow.copy(alpha=.12f)
         else->Panel
        }
        Surface(
         onClick={if(!answered){answers[q.id]=choice;onSave()}},
         enabled=!answered,
         shape=RoundedCornerShape(13.dp),
         color=choiceBackground,
         border=BorderStroke(if(selected||answered&&isCorrectChoice)1.5.dp else 1.dp,if(selected||answered&&isCorrectChoice)choiceColor else Panel2),
         modifier=Modifier.fillMaxWidth().defaultMinSize(minHeight=if(compact)46.dp else 50.dp).offset(x=if(answered&&selected&&!correct)shake.value.dp else 0.dp)
        ){
         Row(Modifier.padding(horizontal=12.dp,vertical=if(compact)8.dp else 10.dp),verticalAlignment=Alignment.CenterVertically){
          Box(Modifier.size(24.dp).border(1.dp,choiceColor,CircleShape),contentAlignment=Alignment.Center){
           Text(('A'.code+choiceIndex).toChar().toString(),fontSize=10.sp,color=choiceColor,fontWeight=FontWeight.Bold)
          }
          Text(choice,color=White,fontSize=13.sp,modifier=Modifier.padding(start=11.dp).weight(1f))
          if(answered&&isCorrectChoice)Icon(Icons.Default.CheckCircle,null,tint=Green,modifier=Modifier.size(19.dp))
          else if(answered&&selected&&!correct)Icon(Icons.Default.Cancel,null,tint=Red,modifier=Modifier.size(19.dp))
          else if(selected)Icon(Icons.Default.RadioButtonChecked,null,tint=Yellow,modifier=Modifier.size(19.dp))
         }
        }
       }
      }
     }
     if(answered){
      val note=notes.firstOrNull{it.id==q.noteId}
      Card(
       Modifier.fillMaxWidth().padding(top=12.dp,bottom=12.dp),
       colors=CardDefaults.cardColors(containerColor=Panel2),
       shape=RoundedCornerShape(15.dp)
      ){
       Column(Modifier.padding(13.dp),verticalArrangement=Arrangement.spacedBy(7.dp)){
        Row(verticalAlignment=Alignment.CenterVertically){
         Icon(if(correct)Icons.Default.CheckCircle else Icons.Default.Cancel,null,tint=if(correct)Green else Red,modifier=Modifier.size(19.dp))
         Text(if(correct)"Correct answer" else "Incorrect answer",fontWeight=FontWeight.Bold,fontSize=14.sp,color=if(correct)Green else Red,modifier=Modifier.padding(start=7.dp))
        }
        if(!correct){
         Text("Your answer: $shownAnswer",fontSize=12.sp,color=Red)
         Text("Correct answer: ${q.correctAnswer}",fontSize=12.sp,color=Green,fontWeight=FontWeight.SemiBold)
        }
        Text("Explanation",fontSize=10.sp,fontWeight=FontWeight.Bold,color=Muted)
        Text(q.explanation,fontSize=12.sp,color=White,lineHeight=17.sp)
        if(note!=null){
         Divider(color=Muted.copy(alpha=.25f))
         Text("Related note · ${note.title}",fontSize=11.sp,fontWeight=FontWeight.Bold,color=White)
         if(q.sourceEvidence.isNotBlank()){
          Text("Relevant passage",fontSize=10.sp,fontWeight=FontWeight.SemiBold,color=Muted)
          Text(q.sourceEvidence,fontSize=12.sp,color=Yellow,lineHeight=17.sp)
         }
         if(note.summary.isNotBlank())Text(note.summary,fontSize=11.sp,color=Muted,lineHeight=16.sp)
        }else if(q.sourceEvidence.isNotBlank()){
         Text("Note evidence",fontSize=10.sp,fontWeight=FontWeight.Bold,color=Muted)
         Text(q.sourceEvidence,fontSize=12.sp,color=Yellow,lineHeight=17.sp)
        }
       }
      }
     }
    }
   }
   Row(horizontalArrangement=Arrangement.spacedBy(9.dp),modifier=Modifier.fillMaxWidth().padding(top=8.dp,bottom=8.dp)){
    OutlinedButton(onClick={onSave();onIndex((index-1).coerceAtLeast(0))},enabled=index>0,modifier=Modifier.weight(1f).height(48.dp),shape=RoundedCornerShape(13.dp)){Text("Previous")}
    if(index<questions.lastIndex){
     Button(onClick={showCelebration=false;onSave();onIndex(index+1)},enabled=answered,modifier=Modifier.weight(1f).height(48.dp),colors=ButtonDefaults.buttonColors(containerColor=Yellow,contentColor=Ink),shape=RoundedCornerShape(13.dp)){Text("Next",fontWeight=FontWeight.Bold)}
    }else{
     Button(onClick=onSubmit,enabled=answered,modifier=Modifier.weight(1f).height(48.dp),colors=ButtonDefaults.buttonColors(containerColor=Yellow,contentColor=Ink),shape=RoundedCornerShape(13.dp)){Text("Submit quiz",fontWeight=FontWeight.Bold)}
    }
   }
  }
  if(showCelebration)CelebrationBurst()
 }
}

@Composable private fun CelebrationBurst(){
 val progress=remember{Animatable(0f)}
 LaunchedEffect(Unit){progress.animateTo(1f,tween(500))}
 BoxWithConstraints(Modifier.fillMaxSize()){
  val p=progress.value
  listOf("🎊","❤️","👏").forEachIndexed{index,emoji->
   val side=if(index==0)-1f else if(index==1)1f else 0f
   Text(
    emoji,fontSize=23.sp,
    modifier=Modifier.align(Alignment.TopCenter)
     .offset(x=(side*78f*(1f-p)).dp,y=(27f-30f*p).dp)
     .graphicsLayer{alpha=1f-p;rotationZ=side*17f*(1f-p)}
   )
  }
 }
}


@Composable private fun ResultsScreen(
 session:QuizSession?,
 questions:List<StudyQuestion>,
 answers:Map<Long,String>,
 notes:List<StudyNote>,
 onProgress:()->Unit
){
 val score=session?.score?:0
 val total=session?.total?:questions.size
 Column(Modifier.fillMaxSize().padding(horizontal=20.dp)){
  ScreenTitle("Quiz results","Review every answer and the note behind it.")
  Row(horizontalArrangement=Arrangement.spacedBy(9.dp)){
   MiniMetric("$score/$total","Correct",Modifier.weight(1f))
   MiniMetric((if(total>0)score*100/total else 0).toString()+"%","Accuracy",Modifier.weight(1f))
   MiniMetric((total-score).toString(),"Incorrect",Modifier.weight(1f))
  }
  Button(onClick=onProgress,modifier=Modifier.fillMaxWidth().padding(top=12.dp,bottom=10.dp),colors=ButtonDefaults.buttonColors(containerColor=Yellow,contentColor=Ink),shape=RoundedCornerShape(13.dp)){Text("View progress")}
  LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(9.dp),contentPadding=PaddingValues(bottom=20.dp)){
   items(questions,key={it.id}){q->
    val raw=answers[q.id].orEmpty()
    val user=displayAnswer(q,raw)
    val correct=QuestionSelector.normalize(user)==QuestionSelector.normalize(q.correctAnswer)
    val note=notes.firstOrNull{it.id==q.noteId}
    Card(colors=CardDefaults.cardColors(containerColor=Panel),shape=RoundedCornerShape(15.dp)){
     Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
      Row(verticalAlignment=Alignment.CenterVertically){
       Icon(if(correct)Icons.Default.CheckCircle else Icons.Default.Cancel,null,tint=if(correct)Green else Red,modifier=Modifier.size(18.dp))
       Text(if(correct)"Correct" else "Incorrect",fontSize=12.sp,fontWeight=FontWeight.Bold,color=if(correct)Green else Red,modifier=Modifier.padding(start=6.dp))
      }
      Text(q.prompt,color=White,fontWeight=FontWeight.Bold,fontSize=14.sp,lineHeight=19.sp)
      Text("Your answer: $user",fontSize=12.sp,color=if(correct)Green else Red)
      Text("Correct answer: ${q.correctAnswer}",fontSize=12.sp,color=Green)
      Text(q.explanation,fontSize=11.sp,color=Muted,lineHeight=16.sp)
      if(note!=null){
       Divider(color=Panel2)
       Text("Related note · ${note.title}",fontSize=11.sp,fontWeight=FontWeight.SemiBold,color=White)
       if(q.sourceEvidence.isNotBlank())Text(q.sourceEvidence,fontSize=11.sp,color=Yellow,lineHeight=16.sp)
       if(note.summary.isNotBlank())Text(note.summary,fontSize=10.sp,color=Muted,lineHeight=15.sp)
      }
     }
    }
   }
  }
 }
}

@Composable private fun ProgressScreen(
 sessions:List<QuizSession>,
 collections:List<StudyCollection>,
 noteCount:Int,
 questionCount:Int,
 onOpen:(QuizSession)->Unit
){
 val total=sessions.sumOf{it.total}
 val correct=sessions.sumOf{it.score}
 val accuracy=if(total==0)0 else correct*100/total
 Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal=20.dp)){
  ScreenTitle("Your progress","Track consistency, accuracy and learning activity.")
  Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
   MiniMetric("$accuracy%","Accuracy",Modifier.weight(1f))
   MiniMetric(sessions.size.toString(),"Quizzes",Modifier.weight(1f))
   MiniMetric(correct.toString(),"Correct",Modifier.weight(1f))
  }
  val latest=sessions.firstOrNull()
  if(latest!=null){
   val latestName=collections.firstOrNull{it.id==latest.collectionId}?.name?:"Study collection"
   Card(Modifier.fillMaxWidth().padding(top=12.dp),colors=CardDefaults.cardColors(containerColor=Panel2),shape=RoundedCornerShape(16.dp)){
    Row(Modifier.padding(14.dp),verticalAlignment=Alignment.CenterVertically){
     Column(Modifier.weight(1f)){
      Text("Latest quiz",fontSize=10.sp,fontWeight=FontWeight.Bold,color=Muted)
      Text(latestName,fontSize=13.sp,fontWeight=FontWeight.SemiBold,color=White,modifier=Modifier.padding(top=3.dp))
      Text(formatNoteDate(latest.submittedAt),fontSize=10.sp,color=Muted,modifier=Modifier.padding(top=2.dp))
     }
     Column(horizontalAlignment=Alignment.End){
      Text("${latest.score}/${latest.total}",fontSize=21.sp,fontWeight=FontWeight.Bold,color=Yellow)
      Text((if(latest.total>0)latest.score*100/latest.total else 0).toString()+"%",fontSize=11.sp,color=Muted)
     }
    }
   }
  }
  Card(Modifier.fillMaxWidth().padding(top=14.dp),colors=CardDefaults.cardColors(containerColor=Panel),shape=RoundedCornerShape(18.dp)){
   Column(Modifier.padding(16.dp)){
    Text("Learning overview",fontWeight=FontWeight.Bold,color=White)
    Text("$noteCount saved notes · $questionCount questions in your bank",fontSize=12.sp,color=Muted,modifier=Modifier.padding(top=7.dp))
    Text((sessions.sumOf{it.durationSeconds}/60).toString()+" minutes in completed quizzes",fontSize=12.sp,color=Muted,modifier=Modifier.padding(top=4.dp))
   }
  }
  Text("Recent quizzes",fontSize=18.sp,fontWeight=FontWeight.Bold,color=White,modifier=Modifier.padding(top=18.dp,bottom=9.dp))
  if(sessions.isEmpty())EmptyCard("Your progress starts here","Complete a quiz to see your learning statistics.")
  else sessions.take(30).forEach{session->
   val name=collections.firstOrNull{it.id==session.collectionId}?.name?:"Study collection"
   Card(
    Modifier.fillMaxWidth().padding(bottom=8.dp).clickable{onOpen(session)},
    colors=CardDefaults.cardColors(containerColor=Panel),
    shape=RoundedCornerShape(14.dp)
   ){
    Row(Modifier.padding(14.dp),verticalAlignment=Alignment.CenterVertically){
     Column(Modifier.weight(1f)){
      Text(name,color=White,fontWeight=FontWeight.SemiBold)
      Text(session.total.toString()+" questions · "+formatNoteDate(session.submittedAt),color=Muted,fontSize=10.sp,modifier=Modifier.padding(top=3.dp))
      Text("Tap to review answers",color=Yellow,fontSize=10.sp,modifier=Modifier.padding(top=5.dp))
     }
     Text(session.score.toString()+"/"+session.total,color=Yellow,fontWeight=FontWeight.Bold)
     Icon(Icons.Default.ChevronRight,null,tint=Muted,modifier=Modifier.padding(start=5.dp))
    }
   }
  }
 }
}

@Composable private fun QuizReviewScreen(
 session:QuizSession?,
 allQuestions:List<StudyQuestion>,
 allNotes:List<StudyNote>,
 onBack:()->Unit
){
 if(session==null){
  Column(Modifier.fillMaxSize().padding(horizontal=20.dp)){
   Row(verticalAlignment=Alignment.CenterVertically){
    IconButton(onClick=onBack){Icon(Icons.Default.ArrowBack,null,tint=White)}
    Text("Quiz review",fontSize=21.sp,fontWeight=FontWeight.Bold,color=White)
   }
   EmptyCard("Quiz record unavailable","This quiz record may have been removed from this device.")
  }
  return
 }
 val questions=readLongArray(session.questionIdsJson).mapNotNull{id->allQuestions.firstOrNull{it.id==id}}
 val answers=readAnswers(session.answersJson)
 val wrong=questions.count{question->
  QuestionSelector.normalize(displayAnswer(question,answers[question.id].orEmpty()))!=QuestionSelector.normalize(question.correctAnswer)
 }
 Column(Modifier.fillMaxSize().padding(horizontal=18.dp)){
  Row(verticalAlignment=Alignment.CenterVertically){
   IconButton(onClick=onBack){Icon(Icons.Default.ArrowBack,null,tint=White)}
   Column{
    Text("Quiz review",fontSize=22.sp,fontWeight=FontWeight.Bold,color=White)
    Text(formatNoteDate(session.submittedAt),fontSize=10.sp,color=Muted)
   }
  }
  Row(horizontalArrangement=Arrangement.spacedBy(8.dp),modifier=Modifier.padding(vertical=9.dp)){
   MiniMetric("${session.score}/${session.total}","Correct",Modifier.weight(1f))
   MiniMetric((if(session.total>0)session.score*100/session.total else 0).toString()+"%","Accuracy",Modifier.weight(1f))
   MiniMetric(wrong.toString(),"Incorrect",Modifier.weight(1f))
  }
  LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(9.dp),contentPadding=PaddingValues(bottom=22.dp)){
   items(questions,key={it.id}){question->
    val user=displayAnswer(question,answers[question.id].orEmpty())
    val correct=QuestionSelector.normalize(user)==QuestionSelector.normalize(question.correctAnswer)
    val note=allNotes.firstOrNull{it.id==question.noteId}
    Card(colors=CardDefaults.cardColors(containerColor=Panel),shape=RoundedCornerShape(16.dp),modifier=Modifier.fillMaxWidth()){
     Column(Modifier.padding(15.dp),verticalArrangement=Arrangement.spacedBy(7.dp)){
      Row(verticalAlignment=Alignment.CenterVertically){
       Icon(if(correct)Icons.Default.CheckCircle else Icons.Default.Cancel,null,tint=if(correct)Green else Red,modifier=Modifier.size(18.dp))
       Text(if(correct)"Correct" else "Incorrect",fontSize=11.sp,fontWeight=FontWeight.Bold,color=if(correct)Green else Red,modifier=Modifier.padding(start=6.dp))
      }
      Text(question.prompt,color=White,fontWeight=FontWeight.Bold,fontSize=14.sp,lineHeight=20.sp)
      Text("Your answer",fontSize=10.sp,fontWeight=FontWeight.Bold,color=Muted)
      Text(user,color=if(correct)Green else Red,fontSize=13.sp)
      Text("Correct answer",fontSize=10.sp,fontWeight=FontWeight.Bold,color=Muted)
      Text(question.correctAnswer,color=Green,fontSize=13.sp)
      Text("Explanation",fontSize=10.sp,fontWeight=FontWeight.Bold,color=Muted)
      Text(question.explanation,color=White,fontSize=12.sp,lineHeight=18.sp)
      if(question.sourceEvidence.isNotBlank()){
       Text("Source evidence",fontSize=10.sp,fontWeight=FontWeight.Bold,color=Muted)
       Text(question.sourceEvidence,color=Yellow,fontSize=11.sp,lineHeight=16.sp)
      }
      if(note!=null){
       Divider(color=Panel2)
       Text("From note: "+note.title,fontSize=11.sp,fontWeight=FontWeight.SemiBold,color=White)
       Text(note.summary,fontSize=11.sp,color=Muted,lineHeight=16.sp)
      }
     }
    }
   }
  }
 }
}

private fun readAnswers(json:String):Map<Long,String>{
 val result=mutableMapOf<Long,String>()
 val root=runCatching{JSONObject(json)}.getOrDefault(JSONObject())
 val keys=root.keys()
 while(keys.hasNext()){
  val key=keys.next()
  key.toLongOrNull()?.let{id->result[id]=root.optString(key)}
 }
 return result
}

@Composable private fun SettingsScreen(key:String,onKey:(String)->Unit,strategy:String,onStrategy:(String)->Unit,selectedModel:String,onModel:(String)->Unit,models:List<String>,search:String,onSearch:(String)->Unit,status:String,busy:Boolean,onRefresh:()->Unit,onSave:()->Unit,questionCount:Int,onQuestionCount:(Int)->Unit,onExport:()->Unit,onImport:()->Unit,onClearAllData:()->Unit){
 var showClearDialog by remember{mutableStateOf(false)}
 Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal=20.dp),verticalArrangement=Arrangement.spacedBy(13.dp)){
  ScreenTitle("Settings","Manage your AI connection, quiz preferences and local data.")
  SettingsCard("Gemini API"){
   OutlinedTextField(key,onKey,Modifier.fillMaxWidth(),label={Text("API key")},placeholder={Text("Paste your Gemini API key")},singleLine=true,visualTransformation=PasswordVisualTransformation(),shape=RoundedCornerShape(13.dp))
   Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){Button(onClick=onSave,modifier=Modifier.weight(1f),colors=ButtonDefaults.buttonColors(containerColor=Yellow,contentColor=Ink),shape=RoundedCornerShape(12.dp)){Text("Save key")};OutlinedButton(onClick=onRefresh,enabled=!busy,modifier=Modifier.weight(1f),shape=RoundedCornerShape(12.dp)){if(busy)CircularProgressIndicator(Modifier.size(15.dp),strokeWidth=2.dp) else Icon(Icons.Default.Refresh,null);Text("  Find models")}}
   Text(status,fontSize=11.sp,color=Muted)
  }
  SettingsCard("Model selection"){
   listOf("Auto","Last successful","Manual").forEach{option->Row(Modifier.fillMaxWidth().clickable{onStrategy(option)},verticalAlignment=Alignment.CenterVertically){RadioButton(strategy==option,{onStrategy(option)},colors=RadioButtonDefaults.colors(selectedColor=Yellow));Column{Text(option,color=White,fontWeight=FontWeight.SemiBold);Text(when(option){"Auto"->"Use available models and remember successful choices by task.";"Last successful"->"Prefer the last model that completed each task.";"Manual"->"Prefer your selected model, with a fallback if unavailable.";else->""},fontSize=10.sp,color=Muted)}}}
   if(strategy=="Manual"){
    OutlinedTextField(
     search,onSearch,Modifier.fillMaxWidth(),
     placeholder={Text("Search available models")},singleLine=true,
     leadingIcon={Icon(Icons.Default.Search,null)}
    )
    if(models.isEmpty()){
     Text("Save your API key and select Find models to load compatible models.",fontSize=11.sp,color=Muted)
    }else{
     Column(Modifier.heightIn(max=230.dp).verticalScroll(rememberScrollState())){
      models.filter{it.contains(search,true)}.forEach{modelName->
       Row(Modifier.fillMaxWidth().clickable{onModel(modelName)},verticalAlignment=Alignment.CenterVertically){
        RadioButton(selectedModel==modelName,{onModel(modelName)},colors=RadioButtonDefaults.colors(selectedColor=Yellow))
        Text(modelName,color=White,fontSize=12.sp)
       }
      }
     }
    }
   }else{
    Text("The model list is hidden. Select Manual to choose a specific model.",fontSize=11.sp,color=Muted)
   }
  }
  SettingsCard("Quiz preferences"){
   Row(verticalAlignment=Alignment.CenterVertically){Text("Questions per quiz",color=White,fontWeight=FontWeight.SemiBold);Spacer(Modifier.weight(1f));Text(questionCount.toString(),color=Yellow,fontWeight=FontWeight.Bold)}
   Slider(value=questionCount.toFloat(),onValueChange={onQuestionCount(it.toInt())},valueRange=5f..40f,steps=6,colors=SliderDefaults.colors(thumbColor=Yellow,activeTrackColor=Yellow))
   Text("Question packs are selected locally. Coverage, weak areas and revision dates influence selection; recently used questions get a soft penalty, never a permanent ban.",fontSize=11.sp,color=Muted)
  }
  SettingsCard("Backup & restore"){
   Text("Export or restore collections, notes, question bank, quiz history and progress. Photos are never included.",fontSize=11.sp,color=Muted)
   Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
    OutlinedButton(onClick=onExport,modifier=Modifier.weight(1f),shape=RoundedCornerShape(12.dp)){Icon(Icons.Default.Download,null);Text("  Export")}
    OutlinedButton(onClick=onImport,modifier=Modifier.weight(1f),shape=RoundedCornerShape(12.dp)){Icon(Icons.Default.Upload,null);Text("  Restore")}
   }
  }
  Text("Study data stays on this device. Selected photos and note text are sent to Gemini only when AI processing is requested. The app does not upload its database to a cloud service.",fontSize=11.sp,color=Muted,modifier=Modifier.padding(bottom=4.dp))
  SettingsCard("Data management"){
   Text("Delete one collection from Chats, or clear every collection, note, question and quiz result stored on this device.",fontSize=11.sp,color=Muted)
   OutlinedButton(onClick={showClearDialog=true},modifier=Modifier.fillMaxWidth(),colors=ButtonDefaults.outlinedButtonColors(contentColor=Red),border=BorderStroke(1.dp,Red.copy(alpha=.65f)),shape=RoundedCornerShape(12.dp)){
    Icon(Icons.Default.DeleteForever,null);Text("  Clear all study data")
   }
   Text("Your Gemini API key and model preferences will be kept.",fontSize=10.sp,color=Muted)
  }
  Column(Modifier.fillMaxWidth().padding(top=10.dp,bottom=24.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(3.dp)){
   Text("DEVELOPED BY",fontSize=9.sp,fontWeight=FontWeight.Bold,letterSpacing=1.4.sp,color=Muted)
   Text("Sarada Nawarathna  ·  ChatGPT",fontSize=12.sp,fontWeight=FontWeight.SemiBold,color=White)
   Text("NoteQuest",fontSize=10.sp,color=Muted)
  }
 }
 if(showClearDialog){
  AlertDialog(
   onDismissRequest={showClearDialog=false},
   title={Text("Clear all study data?",color=White)},
   text={Text("This permanently deletes every collection, saved note, question and quiz result on this device. Export a backup first if you may need this data. Your Gemini API key and model preferences will remain.",color=Muted)},
   confirmButton={TextButton(onClick={showClearDialog=false;onClearAllData()}){Text("Clear all data",color=Red)}},
   dismissButton={TextButton(onClick={showClearDialog=false}){Text("Cancel",color=White)}},
   containerColor=Panel
  )
 }
}
@Composable private fun SettingsCard(title:String,content:@Composable ColumnScope.()->Unit){
 Card(colors=CardDefaults.cardColors(containerColor=Panel),shape=RoundedCornerShape(19.dp),modifier=Modifier.fillMaxWidth()){Column(Modifier.padding(15.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){Text(title,fontSize=16.sp,fontWeight=FontWeight.Bold,color=White);content()}}
}
@Composable private fun CollectionDropdown(items:List<StudyCollection>,selected:Long,onSelect:(Long)->Unit){
 var expanded by remember{mutableStateOf(false)}
 Box{
  OutlinedButton(onClick={expanded=true},modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(13.dp)){Text(items.firstOrNull{it.id==selected}?.name?:"Choose collection",modifier=Modifier.weight(1f),textAlign=TextAlign.Start);Icon(Icons.Default.ExpandMore,null)}
  DropdownMenu(expanded=expanded,onDismissRequest={expanded=false}){items.forEach{DropdownMenuItem(text={Text(it.name)},onClick={expanded=false;onSelect(it.id)})}}
 }
}
@Composable private fun CollectionTile(name:String,subtitle:String,onClick:()->Unit,onDelete:(()->Unit)?=null,onEdit:(()->Unit)?=null){
 Card(Modifier.fillMaxWidth().clickable{onClick()},colors=CardDefaults.cardColors(containerColor=Panel),shape=RoundedCornerShape(17.dp)){Row(Modifier.padding(15.dp),verticalAlignment=Alignment.CenterVertically){Box(Modifier.size(40.dp).background(Yellow.copy(alpha=.13f),RoundedCornerShape(12.dp)),contentAlignment=Alignment.Center){Icon(Icons.Default.FolderOpen,null,tint=Yellow)};Column(Modifier.weight(1f).padding(start=12.dp)){Text(name,color=White,fontWeight=FontWeight.Bold);Text(subtitle,color=Muted,fontSize=11.sp,modifier=Modifier.padding(top=3.dp))};if(onEdit!=null)IconButton(onClick=onEdit){Icon(Icons.Default.Edit,null,tint=Yellow)};if(onDelete!=null)IconButton(onClick=onDelete){Icon(Icons.Default.DeleteOutline,null,tint=Red)}else if(onEdit==null)Icon(Icons.Default.ChevronRight,null,tint=Muted)}}
}
@Composable private fun MiniMetric(value:String,label:String,modifier:Modifier){
 Card(modifier,colors=CardDefaults.cardColors(containerColor=Panel),shape=RoundedCornerShape(15.dp)){Column(Modifier.padding(13.dp)){Text(value,fontSize=21.sp,fontWeight=FontWeight.Bold,color=White);Text(label,fontSize=10.sp,color=Muted)}}
}
@Composable private fun EmptyCard(title:String,description:String){
 Card(Modifier.fillMaxWidth(),colors=CardDefaults.cardColors(containerColor=Panel),shape=RoundedCornerShape(17.dp)){Column(Modifier.padding(18.dp)){Text(title,fontWeight=FontWeight.Bold,color=White);Text(description,fontSize=12.sp,color=Muted,modifier=Modifier.padding(top=5.dp))}}
}
private fun readLongArray(json:String): List<Long> = try{val a=JSONArray(json);(0 until a.length()).map{a.optLong(it)}}catch(_:Exception){emptyList()}
private fun displayAnswer(q:StudyQuestion,raw:String):String=if(q.type=="word_order"){val words=QuestionSelector.choices(q.choicesJson);raw.split(",").mapNotNull{it.toIntOrNull()}.mapNotNull{words.getOrNull(it)}.joinToString(" ")}else raw.ifBlank{"Not answered"}
