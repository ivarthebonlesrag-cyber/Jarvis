package com.example.ai

import com.example.security.UrlAndHostValidator
import com.example.security.UrlValidationResult
import java.io.BufferedReader
import java.io.InputStreamReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

class GeminiProviderClient(private val httpClient: OkHttpClient) {

  companion object {
    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
  }

  suspend fun generateCompletion(
      baseUrl: String,
      apiKey: String,
      model: String,
      messages: List<AiChatMessage>,
      systemPrompt: String?,
      providerId: String,
      providerName: String,
      stream: Boolean = false,
      onStreamDelta: ((String) -> Unit)? = null,
      allowInsecureLocalTestUrl: Boolean = false,
  ): AiCompletionResult =
      withContext(Dispatchers.IO) {
        val cleanBase = baseUrl.trim().trimEnd('/')
        if (!allowInsecureLocalTestUrl) {
          when (val check = UrlAndHostValidator.validateHttpsEndpoint(cleanBase)) {
            is UrlValidationResult.Invalid -> {
              return@withContext AiCompletionResult.Failure(
                  message = check.reason,
                  providerId = providerId,
              )
            }
            is UrlValidationResult.Valid -> Unit
          }
        }
        if (apiKey.isBlank()) {
          return@withContext AiCompletionResult.Failure(
              message = "Gemini API key is missing. Add it in API Marketplace.",
              providerId = providerId,
          )
        }

        val cleanModel = model.trim().removePrefix("models/")
        val action = if (stream) "streamGenerateContent?alt=sse" else "generateContent"
        val endpoint = "$cleanBase/models/$cleanModel:$action"

        val contentsArray = JSONArray()
        messages.forEach { msg ->
          val mappedRole = if (msg.role == "assistant" || msg.role == "model") "model" else "user"
          contentsArray.put(
              JSONObject().apply {
                put("role", mappedRole)
                put("parts", JSONArray().put(JSONObject().put("text", msg.content)))
              }
          )
        }
        val payload =
            JSONObject().apply {
              put("contents", contentsArray)
              if (!systemPrompt.isNullOrBlank()) {
                put(
                    "systemInstruction",
                    JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt))),
                )
              }
              put(
                  "generationConfig",
                  JSONObject().apply {
                    put("temperature", 0.3)
                    put("maxOutputTokens", 2048)
                  },
              )
            }

        val request =
            Request.Builder()
                .url(endpoint)
                .header("x-goog-api-key", apiKey.trim())
                .header("Content-Type", "application/json")
                .post(payload.toString().toRequestBody(JSON_MEDIA))
                .build()

        val startMs = System.currentTimeMillis()
        try {
          httpClient.newCall(request).execute().use { response ->
            val latency = System.currentTimeMillis() - startMs
            if (!response.isSuccessful) {
              val errBody = response.body?.string().orEmpty()
              val parsedMsg = extractErrorMessage(errBody, response.code, "Gemini")
              val retryable = response.code in listOf(429, 500, 502, 503, 504)
              return@withContext AiCompletionResult.Failure(
                  message = parsedMsg,
                  httpCode = response.code,
                  isRetryable = retryable,
                  providerId = providerId,
              )
            }

            val body = response.body
                ?: return@withContext AiCompletionResult.Failure(
                    message = "Empty HTTP response body from Gemini.",
                    providerId = providerId,
                )

            val text =
                if (stream) {
                  val acc = StringBuilder()
                  BufferedReader(InputStreamReader(body.byteStream(), Charsets.UTF_8)).use { reader ->
                    var line: String? = reader.readLine()
                    while (line != null) {
                      if (line.startsWith("data:")) {
                        val jsonPart = line.removePrefix("data:").trim()
                        if (jsonPart.isNotEmpty() && jsonPart != "[DONE]") {
                          val chunkText = extractCandidateText(jsonPart)
                          if (chunkText.isNotEmpty()) {
                            acc.append(chunkText)
                            onStreamDelta?.invoke(acc.toString())
                          }
                        }
                      }
                      line = reader.readLine()
                    }
                  }
                  acc.toString()
                } else {
                  extractCandidateText(body.string())
                }

            if (text.isBlank()) {
              return@withContext AiCompletionResult.Failure(
                  message = "Gemini returned an empty completion.",
                  providerId = providerId,
              )
            }

            AiCompletionResult.Success(
                text = text.trim(),
                providerId = providerId,
                providerName = providerName,
                model = cleanModel,
                latencyMs = latency,
            )
          }
        } catch (e: Exception) {
          AiCompletionResult.Failure(
              message = "Gemini network error: ${e.localizedMessage ?: "connection failed"}",
              isRetryable = true,
              providerId = providerId,
          )
        }
      }

  suspend fun listModels(
      baseUrl: String,
      apiKey: String,
      allowInsecureLocalTestUrl: Boolean = false,
  ): Result<List<AiModelInfo>> =
      withContext(Dispatchers.IO) {
        val cleanBase = baseUrl.trim().trimEnd('/')
        if (!allowInsecureLocalTestUrl) {
          when (val check = UrlAndHostValidator.validateHttpsEndpoint(cleanBase)) {
            is UrlValidationResult.Invalid ->
                return@withContext Result.failure(IllegalArgumentException(check.reason))
            is UrlValidationResult.Valid -> Unit
          }
        }
        if (apiKey.isBlank()) {
          return@withContext Result.failure(
              IllegalArgumentException("Enter a Gemini API key first to load models.")
          )
        }
        val allModels = mutableListOf<AiModelInfo>()
        val seenIds = linkedSetOf<String>()
        var pageToken: String? = null
        var pageCount = 0
        try {
          do {
            val urlBuilder =
                StringBuilder("$cleanBase/models?pageSize=1000")
            if (!pageToken.isNullOrBlank()) {
              urlBuilder.append("&pageToken=")
              urlBuilder.append(java.net.URLEncoder.encode(pageToken, "UTF-8"))
            }
            val request =
                Request.Builder()
                    .url(urlBuilder.toString())
                    .header("x-goog-api-key", apiKey.trim())
                    .get()
                    .build()
            var nextToken: String? = null
            httpClient.newCall(request).execute().use { response ->
              if (!response.isSuccessful) {
                val errBody = response.body?.string().orEmpty()
                return@withContext Result.failure(
                    IllegalStateException(extractErrorMessage(errBody, response.code, "Gemini"))
                )
              }
              val raw = response.body?.string().orEmpty()
              val root = JSONObject(raw)
              val arr = root.optJSONArray("models") ?: JSONArray()
              for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val rawName = obj.optString("name", "").trim()
                if (rawName.isNotEmpty()) {
                  val id = rawName.removePrefix("models/")
                  if (seenIds.add(id)) {
                    val display = obj.optString("displayName", id).ifBlank { id }
                    allModels.add(AiModelInfo(id = id, displayName = display))
                  }
                }
              }
              nextToken = root.optString("nextPageToken", "").takeIf { it.isNotBlank() }
            }
            pageToken = nextToken
            pageCount++
          } while (!pageToken.isNullOrBlank() && pageCount < 25)
          Result.success(allModels)
        } catch (e: Exception) {
          Result.failure(e)
        }
      }

  private fun extractCandidateText(rawJson: String): String {
    return try {
      val root = JSONObject(rawJson)
      val candidates = root.optJSONArray("candidates") ?: return ""
      if (candidates.length() == 0) return ""
      val parts = candidates.getJSONObject(0).optJSONObject("content")?.optJSONArray("parts") ?: return ""
      buildString {
        for (i in 0 until parts.length()) {
          append(parts.getJSONObject(i).optString("text", ""))
        }
      }
    } catch (_: Exception) {
      ""
    }
  }

  private fun extractErrorMessage(rawJson: String, code: Int, provider: String): String {
    val detail =
        try {
          JSONObject(rawJson).optJSONObject("error")?.optString("message").orEmpty()
        } catch (_: Exception) {
          ""
        }
    return when (code) {
      400 -> "$provider rejected request (HTTP 400): ${detail.ifBlank { "invalid parameters" }}"
      401,
      403 -> "$provider authentication failed (HTTP $code): check your API key."
      429 -> "$provider rate limit exceeded (HTTP 429). Please retry shortly or switch provider."
      503,
      504 -> "$provider temporarily unavailable (HTTP $code)."
      else -> "$provider HTTP $code: ${detail.ifBlank { "request failed" }}"
    }
  }
}
