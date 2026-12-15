package com.notequest.app

import org.json.JSONArray
import kotlin.math.max
import kotlin.random.Random

object QuestionSelector {
 fun makePack(bank:List<StudyQuestion>,requested:Int,now:Long=System.currentTimeMillis()):List<StudyQuestion>{
  if(bank.isEmpty()||requested<=0)return emptyList()
  val chosen=mutableListOf<StudyQuestion>()
  val remaining=bank.toMutableList()
  val seenInPack=mutableSetOf<String>()
  while(chosen.size<requested&&remaining.isNotEmpty()){
   val candidates=remaining.filter{normalize(it.prompt) !in seenInPack}
   if(candidates.isEmpty())break
   val weighted=candidates.map{q->q to weight(q,now)}
   val sum=weighted.sumOf{it.second}
   var needle=Random.nextDouble()*sum
   var selected=weighted.last().first
   for((q,w) in weighted){needle-=w;if(needle<=0){selected=q;break}}
   chosen+=selected
   remaining.remove(selected)
   seenInPack.add(normalize(selected.prompt))
  }
  return chosen
 }
 private fun weight(q:StudyQuestion,now:Long):Double{
  val accuracy=if(q.timesShown==0)0.5 else q.timesCorrect.toDouble()/q.timesShown
  val unseen=if(q.timesShown==0)3.6 else 1.0/(q.timesShown+0.8)
  val weakness=(1.0-accuracy)*2.7
  val due=if(q.nextDueAt==0L||q.nextDueAt<=now)2.0 else 0.15
  val recency=if(q.lastShownAt==0L)1.0 else max(0.25,1.0-((now-q.lastShownAt).coerceAtLeast(0)/86_400_000.0).let{if(it<1.0)0.68 else if(it<2.0)0.82 else 1.0})
  val difficulty=when(q.difficulty.lowercase()){"hard"->1.18;"easy"->0.96;else->1.0}
  return max(0.1,(1.0+unseen+weakness+due)*recency*difficulty)
 }
 fun normalize(s:String)=s.lowercase().replace(Regex("[^\\p{L}\\p{N}]+")," ").trim().replace(Regex("\\s+")," ")
 fun choices(json:String): List<String> = try{val a=JSONArray(json);(0 until a.length()).map{a.optString(it)}}catch(_:Exception){emptyList()}
}
