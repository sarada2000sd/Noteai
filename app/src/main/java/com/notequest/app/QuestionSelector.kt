package com.notequest.app

import org.json.JSONArray
import kotlin.math.max
import kotlin.random.Random

object QuestionSelector {
 fun makePack(
  bank:List<StudyQuestion>,
  requested:Int,
  now:Long=System.currentTimeMillis(),
  enabledTypes:Set<String> = bank.map{it.type}.toSet()
 ):List<StudyQuestion>{
  if(bank.isEmpty()||requested<=0||enabledTypes.isEmpty())return emptyList()

  // Exact duplicates are removed, but near-duplicates are only deprioritized.
  // This prevents the pack from silently shrinking below the requested count
  // when the bank contains enough distinct questions.
  val candidates=bank
   .asSequence()
   .filter{it.type in enabledTypes}
   .distinctBy{normalize(it.prompt)}
   .toList()
  if(candidates.isEmpty())return emptyList()

  val chosen=mutableListOf<StudyQuestion>()
  val remaining=candidates.toMutableList()
  val typeCapacities=candidates.groupingBy{it.type}.eachCount()
  val selectedByType=mutableMapOf<String,Int>()

  while(chosen.size<requested&&remaining.isNotEmpty()){
   val availableByType=remaining.groupBy{it.type}
   val chosenType=availableByType.keys.minByOrNull{type->
    val capacity=typeCapacities[type]?:1
    (selectedByType[type]?:0).toDouble()/capacity.toDouble()
   }?:break

   val pool=availableByType[chosenType].orEmpty()
   val weighted=pool.map{question->
    val nearDuplicate=chosen.any{isSimilarQuestion(question.prompt,it.prompt)}
    val diversityPenalty=if(nearDuplicate)0.22 else 1.0
    question to (weight(question,candidates,now)*diversityPenalty)
   }
   val sum=weighted.sumOf{it.second}
   var needle=Random.nextDouble()*sum
   var selected=weighted.last().first
   for((question,weight) in weighted){
    needle-=weight
    if(needle<=0){selected=question;break}
   }
   chosen+=selected
   remaining.remove(selected)
   selectedByType[chosenType]=(selectedByType[chosenType]?:0)+1
  }
  return chosen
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
  val x=normalize(a).split(" ").filter{it.length>2}.toSet()
  val y=normalize(b).split(" ").filter{it.length>2}.toSet()
  if(x.isEmpty()||y.isEmpty())return normalize(a)==normalize(b)
  val union=x union y
  return union.isNotEmpty()&&(x intersect y).size.toDouble()/union.size>=0.88
 }

 fun choices(json:String):List<String> = try{
  val array=JSONArray(json)
  (0 until array.length()).map{array.optString(it)}
 }catch(_:Exception){emptyList()}
}
