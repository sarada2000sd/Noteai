package com.notequest.app
import android.content.Context
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
class LocalVault(context:Context) {
 private val prefs=context.getSharedPreferences("secure_settings",Context.MODE_PRIVATE)
 private val alias="notequest_gemini_key"
 private fun key():java.security.Key {
  val ks=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
  (ks.getKey(alias,null) as? java.security.Key)?.let{return it}
  val gen=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore")
  gen.init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
  return gen.generateKey()
 }
 fun save(value:String) {
  if(value.isBlank()){prefs.edit().remove("iv").remove("data").apply();return}
  val c=Cipher.getInstance("AES/GCM/NoPadding");c.init(Cipher.ENCRYPT_MODE,key())
  prefs.edit().putString("iv",Base64.encodeToString(c.iv,Base64.NO_WRAP)).putString("data",Base64.encodeToString(c.doFinal(value.toByteArray()),Base64.NO_WRAP)).apply()
 }
 fun read():String=try{
  val iv=Base64.decode(prefs.getString("iv",null),Base64.NO_WRAP);val data=Base64.decode(prefs.getString("data",null),Base64.NO_WRAP)
  val c=Cipher.getInstance("AES/GCM/NoPadding");c.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,iv));String(c.doFinal(data))
 }catch(_:Exception){""}
}