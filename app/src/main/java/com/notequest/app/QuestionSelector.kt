package com.notequest.app

import org.json.JSONArray
import kotlin.math.max
import kotlin.random.Random

object QuestionSelector {
 fun typeTargets(requested:Int,enabledTypes:Set<String>):Map<String,Int>{
  if(requested<=0||enabledTypes.isEmpty())return emptyMap()
  val types=enabledTypes.sorted()
  val base=requested/types.size
  val remainder=requested%types.size
  return types.mapIndexed{index,type->type to (base+if(index<remainder)1 else 0)}.toMap()
 }

 fun oversampleTargets(required:Map<String,Int>,extraPerType:Int=1):Map<String,Int>{
  if(extraPerType<=0)return required.filterValues{it>0}
  return required.filterValues{it>0}.mapValues{(_,count)->count+extraPerType}
 }

 fun batchTargets(deficits:Map<String,Int>,maxBatch:Int):Map<String,Int>{
  if(maxBatch<=0)return emptyMap()
  val limits=deficits.filterValues{it>0}.toSortedMap()
  if(limits.isEmpty())return emptyMap()
  val allocated=linkedMapOf<String,Int>()
  repeat(maxBatch){
   val next=limits.keys
    .filter{(allocated[it]?:0)<(limits[it]?:0)}
    .minByOrNull{type->
     (allocated[type]?:0).toDouble()/(limits[type]?:1).toDouble()
    }?:return@repeat
   allocated[next]=(allocated[next]?:0)+1
  }
  return allocated.filterValues{it>0}
 }

 fun freshPackQuestions(
  bank:List<StudyQuestion>,
  dayKey:String,
  revision:Int,
  enabledTypes:Set<String>
 ):List<StudyQuestion> = bank.filter{
  it.packDayKey==dayKey&&it.packRevision==revision&&it.type in enabledTypes
 }

 fun hasEnabledTypeCoverage(
  questions:List<StudyQuestion>,
  enabledTypes:Set<String>
 ):Boolean{
  if(questions.isEmpty()||enabledTypes.isEmpty())return false
  val uniqueCount=questions.map{normalize(it.prompt)}.distinct().size
  return uniqueCount==questions.size&&enabledTypes.all{type->
   questions.any{it.type==type}
  }
 }

 fun fallbackTypesForDeficits(
  targets:Map<String,Int>,
  currentCounts:Map<String,Int>,
  enabledTypes:Set<String>
 ):Set<String>{
  val typesAtTarget=enabledTypes.filter{(currentCounts[it]?:0)>=(targets[it]?:0)}
  val fallback=if(typesAtTarget.isNotEmpty())typesAtTarget else enabledTypes.filter{(currentCounts[it]?:0)>0}
  return fallback.toSet()
 }

 fun makePack(
  bank:List<StudyQuestion>,
  requested:Int,
  now:Long=System.currentTimeMillis(),
  enabledTypes:Set<String> = bank.map{it.type}.toSet(),
  priorityIds:Set<Long> = emptySet()
 ):List<StudyQuestion>{
  if(bank.isEmpty()||requested<=0||enabledTypes.isEmpty())return emptyList()

  // Ignore exact prompt duplicates. Near-duplicates remain eligible but are
  // heavily down-weighted, so a small bank can still fill a requested pack.
  val candidates=bank.asSequence()
   .filter{it.type in enabledTypes}
   .distinctBy{normalize(it.prompt)}
   .toList()
  if(candidates.isEmpty())return emptyList()

  val chosen=mutableListOf<StudyQuestion>()
  val remaining=candidates.toMutableList()
  val target=typeTargets(requested,enabledTypes)
  val hasDirect=remaining.any{it.questionStyle!="application"}
  val hasApplication=remaining.any{it.questionStyle=="application"}

  if(hasDirect&&hasApplication){
   // Keep the intended 70/30 learning mix whenever both styles exist.
   val applicationQuota=(requested*30+50)/100
   val styleTargets=linkedMapOf("direct" to requested-applicationQuota,"application" to applicationQuota)
   for((style,styleQuota) in styleTargets){
    val styleTypeTargets=typeTargets(styleQuota,enabledTypes)
    for((type,quota) in styleTypeTargets){
     repeat(quota){
      val pool=remaining.filter{it.type==type&&
       (if(style=="direct")it.questionStyle!="application" else it.questionStyle=="application")}
      if(pool.isEmpty())return@repeat
      chosen+=pickWeighted(pool,chosen,candidates,now,priorityIds)
      remaining.remove(chosen.last())
     }
    }
   }
  }else{
   // Legacy question banks may contain only direct questions. Use their full pool.
   for((type,quota) in target){
    repeat(quota){
     val pool=remaining.filter{it.type==type}
     if(pool.isEmpty())return@repeat
     chosen+=pickWeighted(pool,chosen,candidates,now,priorityIds)
     remaining.remove(chosen.last())
    }
   }
  }

  // Reallocate unavailable style/type slots instead of returning a short quiz.
  while(chosen.size<requested&&remaining.isNotEmpty()){
   val selected=pickWeighted(remaining,chosen,candidates,now,priorityIds)
   chosen+=selected
   remaining.remove(selected)
  }
  return chosen
 }

 private fun pickWeighted(
  pool:List<StudyQuestion>,
  chosen:List<StudyQuestion>,
  bank:List<StudyQuestion>,
  now:Long,
  priorityIds:Set<Long>
 ):StudyQuestion{
  val weighted=pool.map{question->
   val nearDuplicate=chosen.any{isSimilarQuestion(question.prompt,it.prompt)}
   val diversityPenalty=if(nearDuplicate)0.22 else 1.0
   val pendingBoost=if(question.id in priorityIds)4.5 else 1.0
   question to (weight(question,bank,now)*diversityPenalty*pendingBoost)
  }
  val total=weighted.sumOf{it.second}
  if(total<=0.0)return pool.first()
  var needle=Random.nextDouble()*total
  for((question,score) in weighted){
   needle-=score
   if(needle<=0)return question
  }
  return weighted.last().first
 }

 private fun weight(q:StudyQuestion,bank:List<StudyQuestion>,now:Long):Double{
  val conceptBank=bank.filter{it.concept.equals(q.concept,true)}
  val practiced=conceptBank.count{it.timesShown>0}
  val coverage=if(conceptBank.isEmpty())0.0 else 1.0-practiced.toDouble()/conceptBank.size
  val accuracy=if(q.timesShown==0)0.5 else q.timesCorrect.toDouble()/q.timesShown
  val unseen=if(q.timesShown==0)3.6 else 1.0/(q.timesShown+0.8)
  val weakness=(1.0-accuracy)*2.7
  val due=if(q.nextDueAt==0L||q.nextDueAt<=now)2.0 else 0.15
  val ageDays=(now-q.lastShownAt).coerceAtLeast(0)/86_400_000.0
  val recency=if(q.lastShownAt==0L)1.0 else when{
   ageDays<1.0->0.55
   ageDays<2.0->0.75
   ageDays<3.0->0.9
   else->1.0
  }
  val difficulty=when(q.difficulty.lowercase()){
   "hard"->1.18
   "easy"->0.96
   else->1.0
  }
  return max(0.1,(1.0+unseen+weakness+due+coverage*2.4)*recency*difficulty)
 }

 fun normalize(s:String)=s.lowercase()
  .replace(Regex("[^\\p{L}\\p{N}]+")," ")
  .trim().replace(Regex("\\s+")," ")

 fun isSimilarQuestion(a:String,b:String):Boolean{
  val left=normalize(a)
  val right=normalize(b)
  if(left==right)return true
  val stopWords=setOf(
   "a","an","the","is","are","was","were","be","been","being","do","does","did",
   "what","which","who","when","where","why","how","can","could","would","should",
   "of","in","on","at","to","for","from","with","by","and","or","as","about",
   "explain","describe","define","state","name","give","identify","tell"
  )
  val x=left.split(" ").filter{it.length>1&&it !in stopWords}.toSet()
  val y=right.split(" ").filter{it.length>1&&it !in stopWords}.toSet()
  if(x.isEmpty()||y.isEmpty())return false
  if(x.size<=2||y.size<=2)return x==y
  val overlap=(x intersect y).size
  val union=(x union y).size
  return overlap>=3&&overlap.toDouble()/union>=0.82
 }

 fun isCandidatePromptAllowed(
  prompt:String,
  currentRevision:List<StudyQuestion>,
  historicalQuestions:List<StudyQuestion>,
  freshGeneration:Boolean
 ):Boolean{
  // Prevent repeated wording only inside the pack currently being assembled.
  // Earlier prompts become eligible again through the rolling revision cycle.
  return currentRevision.none{isSimilarQuestion(prompt,it.prompt)}
 }

 fun choices(json:String):List<String> = try{
  val array=JSONArray(json)
  (0 until array.length()).map{array.optString(it)}
 }catch(_:Exception){emptyList()}
}
