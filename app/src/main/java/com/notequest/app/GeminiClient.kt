package com.notequest.app
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit
class GeminiClient(private val apiKey:String) {
 private val http=OkHttpClient.Builder().callTimeout(60,TimeUnit.SECONDS).build()
 suspend fun listModels():Result<List<String>> = withContext(Dispatchers.IO) { runCatching {
  require(apiKey.isNotBlank()){ "Add your Gemini API key first." }
  val req=Request.Builder().url("https://generativelanguage.googleapis.com/v1beta/models?pageSize=1000").addHeader("x-goog-api-key",apiKey).build()
  http.newCall(req).execute().use { res ->
   val body=res.body?.string().orEmpty()
   if(!res.isSuccessful) error("Gemini API error ${res.code}: "+try{JSONObject(body).getJSONObject("error").optString("message")}catch(_:Exception){"Request failed"})
   val arr=JSONObject(body).optJSONArray("models") ?: org.json.JSONArray()
   (0 until arr.length()).mapNotNull { i -> val o=arr.getJSONObject(i);val methods=o.optJSONArray("supportedGenerationMethods")?:return@mapNotNull null
    if((0 until methods.length()).any{methods.optString(it)=="generateContent"}) o.optString("name").removePrefix("models/").takeIf{it.isNotBlank()} else null
   }.sorted()
  }
 }}
}