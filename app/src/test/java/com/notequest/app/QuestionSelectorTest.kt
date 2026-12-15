package com.notequest.app

import org.junit.Assert.*
import org.junit.Test

class QuestionSelectorTest {
 private fun question(id:Long,prompt:String,concept:String="unit",shown:Int=0,correct:Int=0)=StudyQuestion(
  id=id,collectionId=1,noteId=1,prompt=prompt,choicesJson="[\"A\",\"B\",\"C\"]",
  correctAnswer="A",explanation="Source explanation",concept=concept,difficulty="medium",type="multiple_choice",
  timesShown=shown,timesCorrect=correct
 )

 @Test fun packDoesNotRepeatNearDuplicateQuestions(){
  val bank=listOf(
   question(1,"What is the main function of a thermostat in an engine?"),
   question(2,"What is the primary function of the thermostat in an engine?"),
   question(3,"How does a radiator remove heat from coolant?"),
   question(4,"Why is engine oil used in a lubrication system?")
  )
  val pack=QuestionSelector.makePack(bank,20,1_000_000L)
  assertEquals(3,pack.size)
  assertEquals(pack.size,pack.map{QuestionSelector.normalize(it.prompt)}.distinct().size)
 }

 @Test fun requestedCountCannotExceedUniqueQuestionBank(){
  val bank=listOf(question(1,"Define compression ratio."),question(2,"Explain the purpose of a crankshaft."))
  assertEquals(2,QuestionSelector.makePack(bank,20,1_000_000L).size)
 }

 @Test fun questionsCanAppearAgainInLaterPacks(){
  val bank=listOf(question(1,"Define compression ratio."))
  assertEquals(1,QuestionSelector.makePack(bank,20,1_000_000L).size)
  assertEquals(1,QuestionSelector.makePack(bank,20,2_000_000L).size)
 }

 @Test fun normalizeIgnoresCaseAndPunctuation(){
  assertEquals(QuestionSelector.normalize("What IS an ECU?"),QuestionSelector.normalize("what is an ecu"))
 }
}
