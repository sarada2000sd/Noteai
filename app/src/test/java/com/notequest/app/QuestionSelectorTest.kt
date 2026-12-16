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

 @Test fun questionsCanAppearAgainInLaterPacks(){
  val bank=listOf(question(1,"Define compression ratio."))
  assertEquals(1,QuestionSelector.makePack(bank,20,1_000_000L).size)
  assertEquals(1,QuestionSelector.makePack(bank,20,2_000_000L).size)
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

 @Test fun normalizeIgnoresCaseAndPunctuation(){
  assertEquals(
   QuestionSelector.normalize("What IS an ECU?"),
   QuestionSelector.normalize("what is an ecu")
  )
 }
}
