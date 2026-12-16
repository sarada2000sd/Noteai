package com.notequest.app

import org.junit.Assert.*
import org.junit.Test

class NoteSetFingerprintTest {
 private fun note(id:Long,title:String,text:String,createdAt:Long=id)=StudyNote(
  id=id,
  collectionId=1,
  title=title,
  rawText=text,
  fullText=text,
  summary="",
  pageCount=1,
  analysisComplete=true,
  createdAt=createdAt
 )

 @Test fun fingerprintIsIndependentOfNoteListOrder(){
  val first=note(1,"Engine basics","Four-stroke engine cycle")
  val second=note(2,"Cooling system","The radiator transfers heat")
  assertEquals(
   noteSetFingerprint(listOf(first,second)),
   noteSetFingerprint(listOf(second,first))
  )
 }

 @Test fun addingOrChangingANoteChangesTheFingerprint(){
  val first=note(1,"Engine basics","Four-stroke engine cycle")
  val second=note(2,"Cooling system","The radiator transfers heat")
  val original=noteSetFingerprint(listOf(first))
  assertNotEquals(original,noteSetFingerprint(listOf(first,second)))
  assertNotEquals(original,noteSetFingerprint(listOf(first.copy(fullText="Updated engine notes"))))
 }


 @Test fun dailyPackFingerprintIncludesQuestionFormatsAndRequestedCount(){
  val notes=listOf(note(1,"Engine basics","Four-stroke engine cycle"))
  val types=setOf("multiple_choice","true_false")
  val base=dailyPackFingerprint(notes,types,20)
  assertNotEquals(base,dailyPackFingerprint(notes,types+ "word_order",20))
  assertNotEquals(base,dailyPackFingerprint(notes,types,25))
 }

 @Test fun incompleteNotesDoNotChangeReadySourceFingerprint(){
  val first=note(1,"Engine basics","Four-stroke engine cycle")
  val pending=note(2,"Pending note","Raw scan only").copy(analysisComplete=false)
  assertEquals(noteSetFingerprint(listOf(first)),noteSetFingerprint(listOf(first,pending)))
 }
}
