package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.accessibility.AccessibilityActionPerformer
import com.example.accessibility.AccessibilityActionResult
import com.example.accessibility.AccessibilitySnapshot
import com.example.accessibility.ScreenNodeInfo
import com.example.ai.AiCompletionResult
import com.example.ai.AiProviderGateway
import com.example.ai.ProviderHealthResult
import com.example.data.local.AiProviderEntity
import com.example.data.local.KaldaDatabase
import com.example.data.local.TaskRunEntity
import com.example.data.repository.KaldaRepository
import com.example.engine.AutonomousTaskEngine
import com.example.security.SecureCredentialVault
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AiGatewayAndTaskEngineTest {

  private lateinit var context: Context
  private lateinit var db: KaldaDatabase
  private lateinit var repository: KaldaRepository

  @Before
  fun setUp() {
    context = ApplicationProvider.getApplicationContext()
    db = Room.inMemoryDatabaseBuilder(context, KaldaDatabase::class.java).allowMainThreadQueries().build()
    repository =
        KaldaRepository(
            db.conversationDao(),
            db.taskDao(),
            db.aiProviderDao(),
            SecureCredentialVault(context),
        )
  }

  @After
  fun tearDown() {
    db.close()
  }

  @Test
  fun `gemini and openrouter clients parse responses, validate headers, and failover cleanly`() = runTest {
    repository.ensureSeededDefaults()
    repository.saveProvider(
        AiProviderEntity(
            id = "gemini_official",
            name = "Google Gemini",
            providerType = "GEMINI",
            baseUrl = "https://generativelanguage.googleapis.com/v1beta",
            defaultModel = "gemini-2.5-flash",
            availableModelsCsv = "gemini-2.5-flash",
            enabled = true,
            isDefault = true,
            isFallback = false,
            customHeaderName = "x-goog-api-key",
        ),
        newApiKey = "test-gemini-key-123456",
    )
    repository.saveProvider(
        AiProviderEntity(
            id = "openrouter_official",
            name = "OpenRouter",
            providerType = "OPENROUTER",
            baseUrl = "https://openrouter.ai/api/v1",
            defaultModel = "google/gemini-2.5-flash",
            availableModelsCsv = "google/gemini-2.5-flash",
            enabled = true,
            isDefault = false,
            isFallback = true,
            customHeaderName = "Authorization",
        ),
        newApiKey = "test-openrouter-key-7890",
    )

    var simulateGemini503 = false
    val mockHttp =
        OkHttpClient.Builder()
            .addInterceptor { chain ->
              val req = chain.request()
              val url = req.url.toString()
              val jsonMedia = "application/json".toMediaType()
              when {
                url.contains("generativelanguage.googleapis.com") &&
                    (url.endsWith("/models") || url.contains("/models?")) -> {
                  assertEquals("test-gemini-key-123456", req.header("x-goog-api-key"))
                  val body =
                      if (url.contains("pageToken=page2")) {
                        """{"models":[
                          {"name":"models/imagen-3.0-generate-002","displayName":"Imagen 3.0","supportedGenerationMethods":["predict"]},
                          {"name":"models/text-embedding-004","displayName":"Text Embedding 004","supportedGenerationMethods":["embedContent"]}
                        ],"nextPageToken":null}"""
                      } else {
                        """{"models":[
                          {"name":"models/gemini-2.5-flash","displayName":"Gemini 2.5 Flash","supportedGenerationMethods":["generateContent"]},
                          {"name":"models/gemini-2.5-pro","displayName":"Gemini 2.5 Pro","supportedGenerationMethods":["generateContent"]},
                          {"name":"models/gemini-3-flash-preview","displayName":"Gemini 3 Flash Preview","supportedGenerationMethods":["generateContent"]}
                        ],"nextPageToken":"page2"}"""
                      }
                  Response.Builder()
                      .request(req)
                      .protocol(Protocol.HTTP_1_1)
                      .code(200)
                      .message("OK")
                      .body(body.toResponseBody(jsonMedia))
                      .build()
                }
                url.contains("generativelanguage.googleapis.com") -> {
                  assertEquals("test-gemini-key-123456", req.header("x-goog-api-key"))
                  assertTrue(!url.contains("test-gemini-key-123456"))
                  if (simulateGemini503) {
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(503)
                        .message("Service Unavailable")
                        .body("""{"error":{"message":"Overloaded"}}""".toResponseBody(jsonMedia))
                        .build()
                  } else {
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(
                            """{"candidates":[{"content":{"parts":[{"text":"KALDA GEMINI CONNECTION SUCCESS."}]}}]}"""
                                .toResponseBody(jsonMedia)
                        )
                        .build()
                  }
                }
                url.contains("openrouter.ai/api/v1/models") -> {
                  val manyModels =
                      (1..520).joinToString(",") { idx ->
                        val id = if (idx == 1) "google/gemini-2.5-flash" else "vendor/model-$idx"
                        """{"id":"$id","name":"Model $idx"}"""
                      }
                  Response.Builder()
                      .request(req)
                      .protocol(Protocol.HTTP_1_1)
                      .code(200)
                      .message("OK")
                      .body("""{"data":[$manyModels]}""".toResponseBody(jsonMedia))
                      .build()
                }
                url.contains("openrouter.ai/api/v1/chat/completions") -> {
                  assertEquals("Bearer test-openrouter-key-7890", req.header("Authorization"))
                  assertEquals("KALDA AI", req.header("X-Title"))
                  Response.Builder()
                      .request(req)
                      .protocol(Protocol.HTTP_1_1)
                      .code(200)
                      .message("OK")
                      .body(
                          """{"choices":[{"message":{"content":"KALDA OPENROUTER CONNECTION SUCCESS."}}]}"""
                              .toResponseBody(jsonMedia)
                      )
                      .build()
                }
                else -> error("Unexpected URL: $url")
              }
            }
            .build()

    val gateway = AiProviderGateway(repository, httpClient = mockHttp)

    // 1. Live Gemini model discovery loads ALL pages & ALL models (even with quotes/spaces in key & missing /v1beta)
    val directGeminiRes =
        gateway.loadModelsForConfig(
            providerType = "GEMINI",
            baseUrl = "https://generativelanguage.googleapis.com",
            apiKey = " \"test-gemini-key-123456\n\" ",
        )
    assertTrue(directGeminiRes.isSuccess)
    assertEquals(5, directGeminiRes.getOrThrow().size)

    val geminiModelsRes = gateway.fetchRemoteModels("gemini_official")
    assertTrue(geminiModelsRes.isSuccess)
    val geminiModelIds = geminiModelsRes.getOrThrow().map { it.id }
    assertEquals(
        listOf(
            "gemini-2.5-flash",
            "gemini-2.5-pro",
            "gemini-3-flash-preview",
            "imagen-3.0-generate-002",
            "text-embedding-004",
        ),
        geminiModelIds,
    )

    val geminiHealth = gateway.testProviderConnection("gemini_official")
    assertTrue(geminiHealth is ProviderHealthResult.Healthy)
    assertEquals("KALDA GEMINI CONNECTION SUCCESS.", (geminiHealth as ProviderHealthResult.Healthy).message)

    // 2. OpenRouter models listing (>500 uncapped) & connection test
    val modelsRes = gateway.fetchRemoteModels("openrouter_official")
    assertTrue(modelsRes.isSuccess)
    assertEquals(520, modelsRes.getOrThrow().size)
    assertEquals("google/gemini-2.5-flash", modelsRes.getOrThrow().first().id)

    val orHealth = gateway.testProviderConnection("openrouter_official")
    assertTrue(orHealth is ProviderHealthResult.Healthy)
    assertEquals("KALDA OPENROUTER CONNECTION SUCCESS.", (orHealth as ProviderHealthResult.Healthy).message)

    // 3. Automatic failover when Gemini returns 503
    simulateGemini503 = true
    val failoverResult =
        gateway.completeWithFailover(
            messages = listOf(com.example.ai.AiChatMessage("user", "Ping")),
            systemPrompt = null,
            allowFallback = true,
            stream = false,
        )
    assertTrue(failoverResult is AiCompletionResult.Success)
    val ok = failoverResult as AiCompletionResult.Success
    assertTrue(ok.usedFallback)
    assertEquals("openrouter_official", ok.providerId)
  }

  @Test
  fun `task engine executes youtube and chrome plans and persists steps in room`() = runTest {
    repository.ensureSeededDefaults()
    val events = mutableListOf<String>()
    val fakePerformer =
        object : AccessibilityActionPerformer {
          override suspend fun clickElement(query: String): AccessibilityActionResult {
            events.add("click:$query")
            return AccessibilityActionResult.Success("Clicked $query")
          }

          override suspend fun longClickElement(query: String) =
              AccessibilityActionResult.Success("LongClicked $query")

          override suspend fun inputText(targetQuery: String, text: String): AccessibilityActionResult {
            events.add("input:$targetQuery=$text")
            return AccessibilityActionResult.Success("Entered $text")
          }

          override suspend fun scroll(direction: String): AccessibilityActionResult {
            events.add("scroll:$direction")
            return AccessibilityActionResult.Success("Scrolled $direction")
          }

          override suspend fun swipe(direction: String) =
              AccessibilityActionResult.Success("Swiped $direction")

          override suspend fun goBack(): AccessibilityActionResult {
            events.add("back")
            return AccessibilityActionResult.Success("Went back")
          }

          override suspend fun goHome() = AccessibilityActionResult.Success("Home")

          override suspend fun openApp(appNameOrPackage: String): AccessibilityActionResult {
            events.add("openApp:$appNameOrPackage")
            return AccessibilityActionResult.Success("Opened $appNameOrPackage")
          }

          override suspend fun openUrl(httpsUrl: String): AccessibilityActionResult {
            events.add("openUrl:$httpsUrl")
            return AccessibilityActionResult.Success("Visited $httpsUrl")
          }

          override suspend fun readScreen(): AccessibilitySnapshot {
            events.add("readScreen")
            return AccessibilitySnapshot(
                isServiceConnected = true,
                activePackage = "com.google.android.youtube",
                nodes =
                    listOf(
                        ScreenNodeInfo(
                            index = 1,
                            id = "result_1",
                            className = "TextView",
                            text = "The Weeknd - Official Video",
                            contentDescription = "",
                            clickable = true,
                            longClickable = false,
                            editable = false,
                            scrollable = false,
                            checkable = false,
                            checked = false,
                            boundsSummary = "0,0,700,120",
                        )
                    ),
            )
          }
        }

    val engine = AutonomousTaskEngine(context, repository)
    val ytOutcome =
        engine.executeUserCommand(
            command = "Open YouTube and search for The Weeknd",
            conversationId = "default_session",
            allowFallback = false,
            performerOverride = fakePerformer,
        )
    assertEquals("COMPLETED", ytOutcome.status)
    assertTrue(events.contains("openApp:youtube"))
    assertTrue(events.contains("input:Search=The Weeknd"))
    assertTrue(events.contains("readScreen"))

    val runs = repository.taskRuns.first()
    assertTrue(runs.isNotEmpty())

    // Verify "open google" direct launch works cleanly
    val googleOutcome =
        engine.executeUserCommand(
            command = "open google",
            conversationId = "default_session",
            allowFallback = false,
            performerOverride = fakePerformer,
        )
    assertEquals("COMPLETED", googleOutcome.status)
    assertTrue(events.contains("openApp:google"))

    // Verify interrupted task recovery
    repository.saveTaskRun(
        TaskRunEntity(id = "orphan_1", command = "Orphan", status = "EXECUTING")
    )
    val recovered = repository.recoverInterruptedTasks()
    assertEquals(1, recovered)
  }

  @Test
  fun `multi-step AI observe-act loop parses fenced JSON, injects custom instructions, opens app, reads screen, and clicks latest song`() =
      runTest {
        repository.ensureSeededDefaults()
        repository.saveProvider(
            AiProviderEntity(
                id = "gemini_official",
                name = "Google Gemini",
                providerType = "GEMINI",
                baseUrl = "https://generativelanguage.googleapis.com/v1beta",
                defaultModel = "gemini-2.5-flash",
                availableModelsCsv = "gemini-2.5-flash",
                enabled = true,
                isDefault = true,
                isFallback = false,
                customHeaderName = "x-goog-api-key",
            ),
            newApiKey = "test-gemini-key-loop",
        )

        var aiTurnCounter = 0
        var sawCustomInstruction = false
        var sawScreenNodeInTurn2 = false
        val mockHttp =
            OkHttpClient.Builder()
                .addInterceptor { chain ->
                  val req = chain.request()
                  val bodyStr =
                      req.body?.let { body ->
                        val buffer = okio.Buffer()
                        body.writeTo(buffer)
                        buffer.readUtf8()
                      }.orEmpty()
                  if (bodyStr.contains("Prefer YouTube Music over browser")) {
                    sawCustomInstruction = true
                  }
                  aiTurnCounter++
                  val replyPayload =
                      if (aiTurnCounter == 1) {
                        """```json
{"done":false,"reply":"Opening Chrome to search the latest song","actions":[{"tool":"open_app","target":"chrome"}]}
```"""
                      } else {
                        if (bodyStr.contains("Latest Song - Artist Official")) {
                          sawScreenNodeInTurn2 = true
                        }
                        """{"done":true,"reply":"Playing Latest Song - Artist Official","actions":[{"tool":"click_element","target":"Latest Song - Artist Official"}]}"""
                      }
                  val escaped = org.json.JSONObject.quote(replyPayload)
                  val responseJson =
                      """{"candidates":[{"content":{"parts":[{"text":$escaped}]}}]}"""
                  Response.Builder()
                      .request(req)
                      .protocol(Protocol.HTTP_1_1)
                      .code(200)
                      .message("OK")
                      .body(responseJson.toResponseBody("application/json".toMediaType()))
                      .build()
                }
                .build()

        val events = mutableListOf<String>()
        val fakePerformer =
            object : AccessibilityActionPerformer {
              override suspend fun clickElement(query: String): AccessibilityActionResult {
                events.add("click:$query")
                return AccessibilityActionResult.Success("Clicked $query")
              }

              override suspend fun longClickElement(query: String) =
                  AccessibilityActionResult.Success("LongClick")

              override suspend fun inputText(targetQuery: String, text: String) =
                  AccessibilityActionResult.Success("Input")

              override suspend fun scroll(direction: String) =
                  AccessibilityActionResult.Success("Scroll")

              override suspend fun swipe(direction: String) =
                  AccessibilityActionResult.Success("Swipe")

              override suspend fun goBack() = AccessibilityActionResult.Success("Back")

              override suspend fun goHome() = AccessibilityActionResult.Success("Home")

              override suspend fun openApp(appNameOrPackage: String): AccessibilityActionResult {
                events.add("openApp:$appNameOrPackage")
                return AccessibilityActionResult.Success("Launched $appNameOrPackage")
              }

              override suspend fun openUrl(httpsUrl: String) =
                  AccessibilityActionResult.Success("OpenUrl")

              override suspend fun readScreen(): AccessibilitySnapshot {
                events.add("readScreen")
                return AccessibilitySnapshot(
                    isServiceConnected = true,
                    activePackage = "com.android.chrome",
                    nodes =
                        listOf(
                            ScreenNodeInfo(
                                index = 1,
                                id = "song_1",
                                className = "TextView",
                                text = "Latest Song - Artist Official",
                                contentDescription = "",
                                clickable = true,
                                longClickable = false,
                                editable = false,
                                scrollable = false,
                                checkable = false,
                                checked = false,
                                boundsSummary = "0,100,720,240",
                            )
                        ),
                )
              }
            }

        val gateway = AiProviderGateway(repository, httpClient = mockHttp)
        val engine =
            AutonomousTaskEngine(context, repository, gateway) {
              "Prefer YouTube Music over browser"
            }

        val outcome =
            engine.executeUserCommand(
                command = "open chrome and open latest one artist song",
                conversationId = "default_session",
                allowFallback = false,
                performerOverride = fakePerformer,
            )

        assertEquals("COMPLETED", outcome.status)
        assertEquals(2, aiTurnCounter)
        assertTrue(sawCustomInstruction)
        assertTrue(sawScreenNodeInTurn2)
        assertTrue(events.contains("openApp:chrome"))
        assertTrue(events.contains("click:Latest Song - Artist Official"))
      }
}
