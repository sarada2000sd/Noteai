package com.notequest.app

import org.junit.Assert.*
import org.junit.Test

class QuestionSelectorTest {
 private fun question(
  id:Long,
  prompt:String,
  type:String="multiple_choice",
  concept:String="unit",
  shown:Int=0,
  correct:Int=0
 )=StudyQuestion(
  id=id,collectionId=1,noteId=1,prompt=prompt,
  choicesJson="[\"A\",\"B\",\"C\"]",
  correctAnswer="A",explanation="Source explanation",
  concept=concept,difficulty="medium",type=type,
  timesShown=shown,timesCorrect=correct
 )

 @Test fun rollingPackKeepsSeventyThirtyStyleMixWhenBothStylesExist(){
  val bank=buildList{
   repeat(14){add(question(it.toLong()+1,"Direct recall concept $it.").copy(questionStyle="direct"))}
   repeat(6){add(question(it.toLong()+101,"Application example concept $it.").copy(questionStyle="application"))}
  }
  val pack=QuestionSelector.makePack(bank,20,1_000_000L)
  assertEquals(20,pack.size)
  assertEquals(14,pack.count{it.questionStyle=="direct"})
  assertEquals(6,pack.count{it.questionStyle=="application"})
 }

 @Test fun unavailableApplicationSlotsFallBackToDirectQuestions(){
  val bank=buildList{
   repeat(18){add(question(it.toLong()+1,"Direct recall concept $it.").copy(questionStyle="direct"))}
   repeat(2){add(question(it.toLong()+101,"Application example concept $it.").copy(questionStyle="application"))}
  }
  val pack=QuestionSelector.makePack(bank,20,1_000_000L)
  assertEquals(20,pack.size)
  assertEquals(2,pack.count{it.questionStyle=="application"})
 }

 @Test fun packFillsRequestedCountWhenEnoughDistinctQuestionsExist(){
  val bank=(1L..24L).map{question(it,"Explain engine system concept number $it.")}
  val pack=QuestionSelector.makePack(bank,20,1_000_000L)
  assertEquals(20,pack.size)
  assertEquals(20,pack.map{QuestionSelector.normalize(it.prompt)}.distinct().size)
 }

 @Test fun packReturnsOnlyAvailableUniqueQuestionsWhenBankIsTooSmall(){
  val bank=listOf(
   question(1,"Define compression ratio."),
   question(2,"Explain the purpose of a crankshaft.")
  )
  assertEquals(2,QuestionSelector.makePack(bank,20,1_000_000L).size)
 }

 @Test fun onlyEnabledQuestionTypesEnterThePack(){
  val bank=listOf(
   question(1,"What is an ECU?","multiple_choice"),
   question(2,"A thermostat regulates coolant temperature.","true_false"),
   question(3,"Fill the blank about the alternator.","fill_blank"),
   question(4,"Arrange words to describe a piston.","word_order")
  )
  val enabled=setOf("true_false","word_order")
  val pack=QuestionSelector.makePack(bank,20,1_000_000L,enabled)
  assertEquals(2,pack.size)
  assertTrue(pack.all{it.type in enabled})
 }

 @Test fun packUsesAllEnabledTypesWhenEachHasAvailableQuestions(){
  val bank=buildList{
   repeat(12){add(question(it.toLong()+1,"Multiple choice concept number $it.","multiple_choice"))}
   repeat(12){add(question(it.toLong()+101,"True false concept number $it.","true_false"))}
   repeat(12){add(question(it.toLong()+201,"Fill blank concept number $it.","fill_blank"))}
  }
  val enabled=setOf("multiple_choice","true_false","fill_blank")
  val pack=QuestionSelector.makePack(bank,18,1_000_000L,enabled)
  assertEquals(18,pack.size)
  assertEquals(enabled,pack.map{it.type}.toSet())
 }

 @Test fun fallbackAddsMissingSlotsUsingAlreadyCoveredEnabledTypes(){
  val enabled=setOf("multiple_choice","true_false","fill_blank")
  val targets=QuestionSelector.typeTargets(20,enabled)
  val counts=mapOf("multiple_choice" to 5,"true_false" to 6,"fill_blank" to 7)
  assertEquals(setOf("true_false","fill_blank"),QuestionSelector.fallbackTypesForDeficits(targets,counts,enabled))
 }

 @Test fun fallbackUsesAnyAvailableEnabledTypeWhenNoTypeReachedItsQuota(){
  val enabled=setOf("multiple_choice","true_false")
  val targets=QuestionSelector.typeTargets(20,enabled)
  val counts=mapOf("multiple_choice" to 4,"true_false" to 3)
  assertEquals(enabled,QuestionSelector.fallbackTypesForDeficits(targets,counts,enabled))
 }

 @Test fun fallbackDoesNotUseAnEnabledTypeWithNoQuestionsYet(){
  val enabled=setOf("multiple_choice","true_false","fill_blank")
  val targets=QuestionSelector.typeTargets(20,enabled)
  val counts=mapOf("multiple_choice" to 7,"true_false" to 6,"fill_blank" to 0)
  assertEquals(setOf("multiple_choice","true_false"),QuestionSelector.fallbackTypesForDeficits(targets,counts,enabled))
 }

 @Test fun historicalPromptCanReturnInLaterRollingPacks(){
  val previous=question(2,"What is the purpose of the cooling system?","multiple_choice")
  val candidate="What is the purpose of the cooling system?"
  assertTrue(QuestionSelector.isCandidatePromptAllowed(candidate,emptyList(),listOf(previous),true))
  assertFalse(QuestionSelector.isCandidatePromptAllowed(candidate,listOf(previous),emptyList(),true))
 }

 @Test fun exactOrNearIdenticalPromptIsRejectedWithinCurrentPack(){
  val current=question(1,"What is the purpose of the cooling system?","multiple_choice")
  assertFalse(QuestionSelector.isCandidatePromptAllowed(
   "What is the purpose of the cooling system?",
   listOf(current),emptyList(),true
  ))
 }

 @Test fun nearIdenticalWordingIsRejectedButMinorTopicChangeIsAllowed(){
  assertTrue(QuestionSelector.isSimilarQuestion(
   "What is the main function of the cooling system?",
   "What is the main function of a cooling system?"
  ))
  assertFalse(QuestionSelector.isSimilarQuestion(
   "What is the main function of the cooling system?",
   "How does the cooling system remove heat from the engine?"
  ))
 }

 @Test fun differentAnglesOnSameFactAreAllowedAcrossHistoricalPacks(){
  val previous=question(1,"What is the main function of the cooling system?","multiple_choice")
  assertTrue(QuestionSelector.isCandidatePromptAllowed(
   "How does the cooling system remove heat from the engine?",
   emptyList(),listOf(previous),true
  ))
 }

 @Test fun sameShortMeaningfulPromptIsRejectedWithDifferentQuestionWords(){
  assertTrue(QuestionSelector.isSimilarQuestion(
   "What does an alternator do?",
   "Describe the alternator."
  ))
 }

 @Test fun partialPackCanStartWhenEveryEnabledFormatIsRepresented(){
  val bank=buildList{
   repeat(7){add(question(it.toLong()+1,"MCQ concept $it","multiple_choice"))}
   repeat(5){add(question(it.toLong()+101,"True false concept $it","true_false"))}
   repeat(6){add(question(it.toLong()+201,"Fill blank concept $it","fill_blank"))}
  }
  val enabled=setOf("multiple_choice","true_false","fill_blank")
  val partialPack=QuestionSelector.makePack(bank,20,1_000_000L,enabled)
  assertEquals(18,partialPack.size)
  assertTrue(QuestionSelector.hasEnabledTypeCoverage(partialPack,enabled))
 }

 @Test fun partialPackMustStillIncludeEveryEnabledFormat(){
  val pack=listOf(
   question(1,"What is an ECU?","multiple_choice"),
   question(2,"A thermostat regulates temperature.","true_false")
  )
  assertFalse(QuestionSelector.hasEnabledTypeCoverage(pack,setOf("multiple_choice","true_false","fill_blank")))
  assertFalse(QuestionSelector.hasEnabledTypeCoverage(emptyList(),setOf("multiple_choice")))
 }

 @Test fun historicalQuestionsAreNotEligibleForNewDailyPacks(){
  val previous=question(1,"Define compression ratio.")
   .copy(packDayKey="2026-12-18",packRevision=1)
  val generated=question(2,"Explain how the camshaft controls valve timing.")
   .copy(packDayKey="2026-12-19",packRevision=1)
  val eligible=QuestionSelector.freshPackQuestions(
   listOf(previous,generated),"2026-12-19",1,setOf("multiple_choice")
  )
  assertEquals(listOf(2L),eligible.map{it.id})
 }


 @Test fun typeTargetsSplitRequestedCountEvenly(){
  val targets=QuestionSelector.typeTargets(
   20,setOf("multiple_choice","true_false","fill_blank")
  )
  assertEquals(20,targets.values.sum())
  assertEquals(7,targets["multiple_choice"])
  assertEquals(7,targets["fill_blank"])
  assertEquals(6,targets["true_false"])
 }

 @Test fun generationBatchAddsOneCandidateBufferPerEnabledType(){
  val targets=QuestionSelector.oversampleTargets(
   mapOf("multiple_choice" to 2,"true_false" to 1,"fill_blank" to 1),1
  )
  assertEquals(7,targets.values.sum())
  assertEquals(3,targets["multiple_choice"])
  assertEquals(2,targets["true_false"])
  assertEquals(2,targets["fill_blank"])
 }

 @Test fun generationBatchCanDisableCandidateBuffer(){
  assertEquals(
   mapOf("multiple_choice" to 2),
   QuestionSelector.oversampleTargets(mapOf("multiple_choice" to 2),0)
  )
 }

 @Test fun batchTargetsNeverExceedMissingFormatCounts(){
  val deficits=mapOf("multiple_choice" to 5,"true_false" to 3,"fill_blank" to 2)
  val batch=QuestionSelector.batchTargets(deficits,6)
  assertEquals(6,batch.values.sum())
  batch.forEach{(type,count)->assertTrue(count<=deficits.getValue(type))}
 }

 @Test fun packBalancesFormatsWhenBankHasEnoughQuestions(){
  val bank=buildList{
   repeat(20){add(question(it.toLong()+1,"Multiple choice concept number $it.","multiple_choice"))}
   repeat(20){add(question(it.toLong()+101,"True false concept number $it.","true_false"))}
   repeat(20){add(question(it.toLong()+201,"Fill blank concept number $it.","fill_blank"))}
  }
  val enabled=setOf("multiple_choice","true_false","fill_blank")
  val pack=QuestionSelector.makePack(bank,20,1_000_000L,enabled)
  val counts=pack.groupingBy{it.type}.eachCount()
  assertEquals(20,pack.size)
  assertEquals(7,counts["multiple_choice"])
  assertEquals(7,counts["fill_blank"])
  assertEquals(6,counts["true_false"])
 }

 @Test fun missingFormatSlotsAreReallocatedWithoutShrinkingPack(){
  val bank=buildList{
   repeat(20){add(question(it.toLong()+1,"Multiple choice concept number $it.","multiple_choice"))}
   add(question(101,"A thermostat regulates coolant temperature.","true_false"))
  }
  val enabled=setOf("multiple_choice","true_false")
  val pack=QuestionSelector.makePack(bank,20,1_000_000L,enabled)
  assertEquals(20,pack.size)
  assertEquals(19,pack.count{it.type=="multiple_choice"})
  assertEquals(1,pack.count{it.type=="true_false"})
 }

 @Test fun batchTargetsReturnOnlyExistingDeficits(){
  val batch=QuestionSelector.batchTargets(
   mapOf("multiple_choice" to 2,"true_false" to 0,"fill_blank" to 1),6
  )
  assertEquals(3,batch.values.sum())
  assertEquals(2,batch["multiple_choice"])
  assertEquals(1,batch["fill_blank"])
  assertFalse(batch.containsKey("true_false"))
 }


 @Test fun freshPackSelectionNeverReusesQuestionsFromPreviousRevision(){
  val previous=question(1,"Define the compression ratio.")
   .copy(packDayKey="2026-12-16",packRevision=1)
  val fresh=question(2,"Explain how the camshaft controls valve timing.")
   .copy(packDayKey="2026-12-16",packRevision=2)
  val enabled=setOf("multiple_choice")
  val selected=QuestionSelector.freshPackQuestions(
   listOf(previous,fresh),"2026-12-16",2,enabled
  )
  assertEquals(1,selected.size)
  assertEquals(2L,selected.single().id)
 }

 @Test fun freshPackSelectionRejectsOtherDaysAndDisabledTypes(){
  val sameRevision=question(1,"What is an ECU?")
   .copy(packDayKey="2026-12-16",packRevision=2,type="multiple_choice")
  val oldDay=question(2,"What is a starter motor?")
   .copy(packDayKey="2026-12-15",packRevision=2,type="multiple_choice")
  val disabled=question(3,"A thermostat regulates temperature.")
   .copy(packDayKey="2026-12-16",packRevision=2,type="true_false")
  val selected=QuestionSelector.freshPackQuestions(
   listOf(sameRevision,oldDay,disabled),
   "2026-12-16",2,setOf("multiple_choice")
  )
  assertEquals(listOf(1L),selected.map{it.id})
 }

 @Test fun normalizeIgnoresCaseAndPunctuation(){
  assertEquals(
   QuestionSelector.normalize("What IS an ECU?"),
   QuestionSelector.normalize("what is an ecu")
  )
 }
}
