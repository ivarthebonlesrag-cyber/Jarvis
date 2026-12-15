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

/**
 * Supports OpenRouter (/chat/completions and /models) as well as any Custom OpenAI-compatible
 * HTTPS endpoint.
 */
class OpenAiCompatibleProviderClient(private val httpClient: OkHttpClient) {

  companion object {
    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
  }

  private fun sanitizeKey(raw: String): String =
      raw.trim().trim('"', '\'').filter { it.code in 0x21..0x7E }

  private fun normalizeBaseUrl(rawBase: String): String {
    var clean = rawBase.trim().trimEnd('/')
    if (clean.endsWith("/chat/completions")) {
      clean = clean.removeSuffix("/chat/completions").trimEnd('/')
    }
    if (clean.endsWith("/models")) {
      clean = clean.removeSuffix("/models").trimEnd('/')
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
      customHeaderName: String = "Authorization",
      isOpenRouter: Boolean = false,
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
              message = "$providerName API key is missing. Configure it in APIs.",
              providerId = providerId,
          )
        }

        val endpoint = "$cleanBase/chat/completions"

        val msgArray = JSONArray()
        if (!systemPrompt.isNullOrBlank()) {
          msgArray.put(
              JSONObject().apply {
                put("role", "system")
                put("content", systemPrompt)
              }
          )
        }
        messages.forEach { msg ->
          msgArray.put(
              JSONObject().apply {
                put("role", if (msg.role == "model") "assistant" else msg.role)
                if (!msg.imageBase64.isNullOrBlank()) {
                  put(
                      "content",
                      JSONArray().apply {
                        put(
                            JSONObject().apply {
                              put("type", "text")
                              put("text", msg.content)
                            }
                        )
                        put(
                            JSONObject().apply {
                              put("type", "image_url")
                              put(
                                  "image_url",
                                  JSONObject().put("url", "data:image/jpeg;base64,${msg.imageBase64}"),
                              )
                            }
                        )
                      },
                  )
                } else {
                  put("content", msg.content)
                }
              }
          )
        }

        val payload =
            JSONObject().apply {
              put("model", model.trim())
              put("messages", msgArray)
              put("temperature", 0.3)
              put("max_tokens", 2048)
              if (stream) {
                put("stream", true)
              }
            }

        val headerName = customHeaderName.trim().ifBlank { "Authorization" }
        val headerValue =
            if (headerName.equals("Authorization", ignoreCase = true)) {
              "Bearer $cleanKey"
            } else {
              cleanKey
            }

        val reqBuilder =
            Request.Builder()
                .url(endpoint)
                .header(headerName, headerValue)
                .header("Content-Type", "application/json")
        if (isOpenRouter) {
          reqBuilder.header("HTTP-Referer", "https://kalda.ai")
          reqBuilder.header("X-Title", "KALDA AI")
        }

        val startMs = System.currentTimeMillis()
        try {
          httpClient.newCall(reqBuilder.post(payload.toString().toRequestBody(JSON_MEDIA)).build())
              .execute()
              .use { response ->
                val latency = System.currentTimeMillis() - startMs
                if (!response.isSuccessful) {
                  val errBody = response.body?.string().orEmpty()
                  val msg = extractError(errBody, response.code, providerName)
                  val retryable = response.code in listOf(429, 500, 502, 503, 504)
                  return@withContext AiCompletionResult.Failure(
                      message = msg,
                      httpCode = response.code,
                      isRetryable = retryable,
                      providerId = providerId,
                  )
                }

                val body = response.body
                    ?: return@withContext AiCompletionResult.Failure(
                        message = "Empty response body from $providerName.",
                        providerId = providerId,
                    )

                val text =
                    if (stream) {
                      val acc = StringBuilder()
                      BufferedReader(InputStreamReader(body.byteStream(), Charsets.UTF_8)).use {
                          reader ->
                        var line = reader.readLine()
                        while (line != null) {
                          if (line.startsWith("data:")) {
                            val jsonPart = line.removePrefix("data:").trim()
                            if (jsonPart.isNotEmpty() && jsonPart != "[DONE]") {
                              val delta = extractDeltaText(jsonPart)
                              if (delta.isNotEmpty()) {
                                acc.append(delta)
                                onStreamDelta?.invoke(acc.toString())
                              }
                            }
                          }
                          line = reader.readLine()
                        }
                      }
                      acc.toString()
                    } else {
                      extractChoiceText(body.string())
                    }

                if (text.isBlank()) {
                  return@withContext AiCompletionResult.Failure(
                      message = "$providerName returned an empty response.",
                      providerId = providerId,
                  )
                }

                AiCompletionResult.Success(
                    text = text.trim(),
                    providerId = providerId,
                    providerName = providerName,
                    model = model.trim(),
                    latencyMs = latency,
                )
              }
        } catch (e: Exception) {
          AiCompletionResult.Failure(
              message = "$providerName network error (${e.javaClass.simpleName}): ${e.localizedMessage ?: "connection failed"}",
              isRetryable = true,
              providerId = providerId,
          )
        }
      }

  suspend fun listModels(
      baseUrl: String,
      apiKey: String,
      customHeaderName: String = "Authorization",
      allowInsecureLocalTestUrl: Boolean = false,
  ): Result<List<AiModelInfo>> =
      withContext(Dispatchers.IO) {
        val cleanBase = normalizeBaseUrl(baseUrl)
        if (!allowInsecureLocalTestUrl) {
          when (val check = UrlAndHostValidator.validateHttpsEndpoint(cleanBase)) {
            is UrlValidationResult.Invalid -> return@withContext Result.failure(IllegalArgumentException(check.reason))
            is UrlValidationResult.Valid -> Unit
          }
        }
        val cleanKey = sanitizeKey(apiKey)
        val endpoint = "$cleanBase/models"
        val headerName = customHeaderName.trim().ifBlank { "Authorization" }
        val reqBuilder = Request.Builder().url(endpoint).get()
        if (cleanKey.isNotEmpty()) {
          val value =
              if (headerName.equals("Authorization", ignoreCase = true)) "Bearer $cleanKey"
              else cleanKey
          reqBuilder.header(headerName, value)
        }
        try {
          httpClient.newCall(reqBuilder.build()).execute().use { response ->
            if (!response.isSuccessful) {
              val errBody = response.body?.string().orEmpty()
              return@withContext Result.failure(
                  IllegalStateException(extractError(errBody, response.code, "Provider"))
              )
            }
            val raw = response.body?.string().orEmpty().trim()
            val data =
                when {
                  raw.startsWith("[") -> JSONArray(raw)
                  else -> {
                    val root = JSONObject(raw)
                    root.optJSONArray("data") ?: root.optJSONArray("models") ?: JSONArray()
                  }
                }
            val list = buildList {
              val seen = linkedSetOf<String>()
              for (i in 0 until data.length()) {
                val entry = data.opt(i)
                val obj = entry as? JSONObject
                val rawId =
                    when {
                      obj != null -> {
                        if (!obj.isNull("id")) obj.optString("id", "").trim()
                        else if (!obj.isNull("name")) obj.optString("name", "").trim()
                        else ""
                      }
                      entry is String -> entry.trim()
                      else -> ""
                    }
                val id = rawId.removePrefix("models/")
                if (id.isNotEmpty() && seen.add(id)) {
                  val name =
                      if (obj != null && !obj.isNull("name")) obj.optString("name", id).ifBlank { id }
                      else id
                  add(AiModelInfo(id = id, displayName = name))
                }
              }
            }
            Result.success(list)
          }
        } catch (e: Exception) {
          Result.failure(
              IllegalStateException("${e.javaClass.simpleName}: ${e.localizedMessage ?: "Failed to load models"}")
          )
        }
      }

  private fun extractChoiceText(rawJson: String): String {
    return try {
      val root = JSONObject(rawJson)
      val choices = root.optJSONArray("choices") ?: return ""
      if (choices.length() == 0) return ""
      choices.getJSONObject(0).optJSONObject("message")?.optString("content", "").orEmpty()
    } catch (_: Exception) {
      ""
    }
  }

  private fun extractDeltaText(rawJson: String): String {
    return try {
      val root = JSONObject(rawJson)
      val choices = root.optJSONArray("choices") ?: return ""
      if (choices.length() == 0) return ""
      choices.getJSONObject(0).optJSONObject("delta")?.optString("content", "").orEmpty()
    } catch (_: Exception) {
      ""
    }
  }

  private fun extractError(rawJson: String, code: Int, provider: String): String {
    val detail =
        try {
          JSONObject(rawJson).optJSONObject("error")?.optString("message").orEmpty()
        } catch (_: Exception) {
          ""
        }
    return when (code) {
      400 -> "$provider invalid request (HTTP 400): ${detail.ifBlank { "check model ID/format" }}"
      401,
      403 -> "$provider auth failed (HTTP $code): ${detail.ifBlank { "verify API key" }}"
      404 -> "$provider endpoint not found (HTTP 404): verify Base URL."
      429 -> "$provider rate limit exceeded (HTTP 429)."
      503,
      504 -> "$provider service unavailable (HTTP $code)."
      else -> "$provider HTTP $code: ${detail.ifBlank { "request failed" }}"
    }
  }
}
