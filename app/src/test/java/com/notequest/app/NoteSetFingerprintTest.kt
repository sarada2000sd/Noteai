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

 @Test fun matchingChatPackIsNotRebuiltButOnlyChangedChatBecomesCandidate(){
  val first=note(1,"Engine basics","Four-stroke engine cycle")
  val later=note(2,"Cooling system","The radiator transfers heat")
  val types=setOf("multiple_choice","true_false")
  val unchangedFingerprint=dailyPackFingerprint(listOf(first),types,20)
  val unchangedPack=DailyQuizPack(
   collectionId=1,dayKey="2026-12-17",status="READY",
   requestedCount=20,sourceFingerprint=unchangedFingerprint,revision=1
  )
  assertFalse(isDailyPackCandidate(unchangedPack,unchangedFingerprint))
  val changedFingerprint=dailyPackFingerprint(listOf(first,later),types,20)
  assertTrue(isDailyPackCandidate(unchangedPack,changedFingerprint))
  val otherChatPack=unchangedPack.copy(collectionId=2)
  assertFalse(isDailyPackCandidate(otherChatPack,unchangedFingerprint))
 }

 @Test fun queuedOrWorkingChatPackIsNotQueuedAgain(){
  val running=DailyQuizPack(
   collectionId=1,dayKey="2026-12-17",status="WORKING",
   sourceFingerprint="old-fingerprint",revision=1
  )
  assertFalse(isDailyPackCandidate(running,"new-fingerprint"))
 }

 @Test fun failedOrStalePackCanBeRetriedEvenWhenItsFingerprintMatches(){
  val failed=DailyQuizPack(collectionId=1,dayKey="2026-12-17",status="FAILED",sourceFingerprint="same")
  val stale=failed.copy(status="STALE")
  assertTrue(isDailyPackCandidate(failed,"same"))
  assertTrue(isDailyPackCandidate(stale,"same"))
 }

 @Test fun finalWorkerCheckUsesFullDailyPackFingerprint(){
  val original=listOf(note(1,"Engine basics","Four-stroke engine cycle"))
  val changed=original+note(2,"Cooling system","The radiator transfers heat")
  val types=setOf("multiple_choice","word_order")
  val expected=dailyPackFingerprint(original,types,20)
  assertTrue(dailyPackSourceMatches(expected,original,types,20))
  assertFalse(dailyPackSourceMatches(expected,changed,types,20))
  assertFalse(dailyPackSourceMatches(expected,original,types,25))
  assertFalse(dailyPackSourceMatches(expected,original,types+"true_false",20))
 }

 @Test fun incompleteNotesDoNotChangeReadySourceFingerprint(){
  val first=note(1,"Engine basics","Four-stroke engine cycle")
  val pending=note(2,"Pending note","Raw scan only").copy(analysisComplete=false)
  assertEquals(noteSetFingerprint(listOf(first)),noteSetFingerprint(listOf(first,pending)))
 }
}
