package com.example.ai

import com.example.security.UrlAndHostValidator
import com.example.security.UrlValidationResult
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.URI
import java.net.URLEncoder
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

  private fun sanitizeKey(raw: String): String =
      raw.trim().trim('"', '\'').filter { it.code in 0x21..0x7E }

  private fun normalizeBaseUrl(rawBase: String): String {
    var clean = rawBase.trim().trimEnd('/')
    if (clean.endsWith("/models")) {
      clean = clean.removeSuffix("/models").trimEnd('/')
    }
    try {
      val uri = URI(clean)
      if (uri.host.equals("generativelanguage.googleapis.com", ignoreCase = true) &&
          (uri.path.isNullOrBlank() || uri.path == "/")) {
        clean = "$clean/v1beta"
      }
    } catch (_: Exception) {
      // Validator will report invalid URI
    }
    return clean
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
        val cleanBase = normalizeBaseUrl(baseUrl)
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
        val cleanKey = sanitizeKey(apiKey)
        if (cleanKey.isBlank()) {
          return@withContext AiCompletionResult.Failure(
              message = "Gemini API key is missing. Add it in APIs.",
              providerId = providerId,
          )
        }

        val cleanModel = model.trim().removePrefix("models/")
        val action = if (stream) "streamGenerateContent?alt=sse" else "generateContent"
        val endpoint = "$cleanBase/models/$cleanModel:$action"

        val contentsArray = JSONArray()
        messages.forEach { msg ->
          val mappedRole = if (msg.role == "assistant" || msg.role == "model") "model" else "user"
          val parts = JSONArray().apply {
            put(JSONObject().put("text", msg.content))
            if (!msg.imageBase64.isNullOrBlank()) {
              put(
                  JSONObject().put(
                      "inlineData",
                      JSONObject().apply {
                        put("mimeType", "image/jpeg")
                        put("data", msg.imageBase64)
                      },
                  )
              )
            }
          }
          contentsArray.put(
              JSONObject().apply {
                put("role", mappedRole)
                put("parts", parts)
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
                .header("x-goog-api-key", cleanKey)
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
              message = "Gemini network error (${e.javaClass.simpleName}): ${e.localizedMessage ?: "connection failed"}",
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
        val cleanBase = normalizeBaseUrl(baseUrl)
        if (!allowInsecureLocalTestUrl) {
          when (val check = UrlAndHostValidator.validateHttpsEndpoint(cleanBase)) {
            is UrlValidationResult.Invalid ->
                return@withContext Result.failure(IllegalArgumentException(check.reason))
            is UrlValidationResult.Valid -> Unit
          }
        }
        val cleanKey = sanitizeKey(apiKey)
        if (cleanKey.isBlank()) {
          return@withContext Result.failure(
              IllegalArgumentException("Enter a valid Gemini API key first to load models.")
          )
        }

        val withPageSize = fetchAllPages(cleanBase, cleanKey, includePageSize = true)
        if (withPageSize.isSuccess) return@withContext withPageSize

        // Fallback without pageSize query param for custom Gemini-compatible proxies that reject pageSize
        val withoutPageSize = fetchAllPages(cleanBase, cleanKey, includePageSize = false)
        if (withoutPageSize.isSuccess) return@withContext withoutPageSize

        withPageSize
      }

  private fun fetchAllPages(
      cleanBase: String,
      cleanKey: String,
      includePageSize: Boolean,
  ): Result<List<AiModelInfo>> {
    val allModels = mutableListOf<AiModelInfo>()
    val seenIds = linkedSetOf<String>()
    var pageToken: String? = null
    var pageCount = 0
    return try {
      do {
        val urlBuilder = StringBuilder("$cleanBase/models")
        val hasQuery =
            if (includePageSize) {
              urlBuilder.append("?pageSize=100")
              true
            } else {
              false
            }
        if (!pageToken.isNullOrBlank()) {
          urlBuilder.append(if (hasQuery) "&" else "?")
          urlBuilder.append("pageToken=")
          urlBuilder.append(URLEncoder.encode(pageToken, "UTF-8"))
        }

        val request =
            Request.Builder()
                .url(urlBuilder.toString())
                .header("x-goog-api-key", cleanKey)
                .get()
                .build()

        var nextToken: String? = null
        httpClient.newCall(request).execute().use { response ->
          if (!response.isSuccessful) {
            val errBody = response.body?.string().orEmpty()
            return Result.failure(
                IllegalStateException(extractErrorMessage(errBody, response.code, "Gemini"))
            )
          }
          val raw = response.body?.string().orEmpty().trim()
          val (arr, nextPageRaw) =
              if (raw.startsWith("[")) {
                JSONArray(raw) to null
              } else {
                val root = JSONObject(raw)
                val items = root.optJSONArray("models") ?: root.optJSONArray("data") ?: JSONArray()
                val next =
                    if (root.isNull("nextPageToken")) null
                    else root.optString("nextPageToken", "").trim().takeIf { it.isNotEmpty() && it != "null" }
                items to next
              }
          for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val rawName =
                if (!obj.isNull("name")) obj.optString("name", "").trim()
                else if (!obj.isNull("id")) obj.optString("id", "").trim()
                else ""
            if (rawName.isNotEmpty()) {
              val id = rawName.removePrefix("models/")
              if (seenIds.add(id)) {
                val display =
                    if (!obj.isNull("displayName")) obj.optString("displayName", id).ifBlank { id }
                    else id
                allModels.add(AiModelInfo(id = id, displayName = display))
              }
            }
          }
          nextToken = nextPageRaw
        }
        pageToken = nextToken
        pageCount++
      } while (!pageToken.isNullOrBlank() && pageCount < 50)
      Result.success(allModels)
    } catch (e: Exception) {
      Result.failure(
          IllegalStateException("${e.javaClass.simpleName}: ${e.localizedMessage ?: "Failed to load models"}")
      )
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
      400 -> "$provider rejected request (HTTP 400): ${detail.ifBlank { "invalid parameters or API key format" }}"
      401,
      403 -> "$provider auth failed (HTTP $code): ${detail.ifBlank { "check your API key and API permissions" }}"
      404 -> "$provider endpoint not found (HTTP 404): verify Base URL ends with /v1beta."
      429 -> "$provider rate limit exceeded (HTTP 429). Please retry shortly or switch provider."
      503,
      504 -> "$provider temporarily unavailable (HTTP $code)."
      else -> "$provider HTTP $code: ${detail.ifBlank { "request failed" }}"
    }
  }
}
