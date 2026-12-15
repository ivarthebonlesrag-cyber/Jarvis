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

          override suspend fun pressEnter(targetQuery: String): AccessibilityActionResult {
            events.add("enter")
            return AccessibilityActionResult.Success("Pressed Enter")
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
                  val isSse = req.url.toString().contains("alt=sse")
                  val wireBody = if (isSse) "data: $responseJson\n\n" else responseJson
                  val wireMedia =
                      (if (isSse) "text/event-stream" else "application/json").toMediaType()
                  Response.Builder()
                      .request(req)
                      .protocol(Protocol.HTTP_1_1)
                      .code(200)
                      .message("OK")
                      .body(wireBody.toResponseBody(wireMedia))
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

  @Test
  fun `entering openrouter key after gemini preserves gemini leader and smart routing uses fast then strong when stuck`() =
      runTest {
        repository.ensureSeededDefaults()
        // Save Gemini first, then save OpenRouter preserving existing isDefault (like MarketplaceScreen does)
        val gemini = repository.getProviderById("gemini_official")!!
        repository.saveProvider(gemini.copy(defaultModel = "gemini-2.5-pro"), newApiKey = "gem-key-1")
        val openRouter = repository.getProviderById("openrouter_official")!!
        repository.saveProvider(openRouter.copy(isDefault = false), newApiKey = "or-key-2")

        val requestedUrls = mutableListOf<String>()
        val mockHttp =
            OkHttpClient.Builder()
                .addInterceptor { chain ->
                  val url = chain.request().url.toString()
                  requestedUrls.add(url)
                  val replyPayload =
                      if (requestedUrls.size == 1) {
                        // Fail first click so turn 2 detects stuck & escalates to pro
                        """{"done":false,"reply":"Clicking missing target","actions":[{"tool":"click_element","target":"#99"}]}"""
                      } else {
                        """{"done":true,"reply":"Done after escalation","actions":[]}"""
                      }
                  val escaped = org.json.JSONObject.quote(replyPayload)
                  val responseJson =
                      """{"candidates":[{"content":{"parts":[{"text":$escaped}]}}]}"""
                  val isSse = url.contains("alt=sse")
                  val wireBody = if (isSse) "data: $responseJson\n\n" else responseJson
                  val wireMedia =
                      (if (isSse) "text/event-stream" else "application/json").toMediaType()
                  Response.Builder()
                      .request(chain.request())
                      .protocol(Protocol.HTTP_1_1)
                      .code(200)
                      .message("OK")
                      .body(wireBody.toResponseBody(wireMedia))
                      .build()
                }
                .build()

        val failingPerformer =
            object : AccessibilityActionPerformer {
              override suspend fun clickElement(query: String) =
                  AccessibilityActionResult.Failed("Element '$query' not found")
              override suspend fun longClickElement(query: String) = AccessibilityActionResult.Failed("no")
              override suspend fun inputText(targetQuery: String, text: String) = AccessibilityActionResult.Failed("no")
              override suspend fun scroll(direction: String) = AccessibilityActionResult.Success("Scrolled")
              override suspend fun swipe(direction: String) = AccessibilityActionResult.Success("Swiped")
              override suspend fun goBack() = AccessibilityActionResult.Success("Back")
              override suspend fun goHome() = AccessibilityActionResult.Success("Home")
              override suspend fun openApp(appNameOrPackage: String) = AccessibilityActionResult.Success("Opened")
              override suspend fun openUrl(httpsUrl: String) = AccessibilityActionResult.Success("Opened")
              override suspend fun readScreen() =
                  AccessibilitySnapshot(
                      isServiceConnected = true,
                      activePackage = "com.android.settings",
                      windowTitle = "Settings",
                      nodes = emptyList(),
                      annotatedScreenshotBase64 = "ZmFrZV9qcGVn",
                  )
            }

        val gateway = AiProviderGateway(repository, httpClient = mockHttp)
        val engine = AutonomousTaskEngine(context, repository, gateway)
        val outcome =
            engine.executeUserCommand(
                command = "find hidden setting",
                conversationId = "default_session",
                allowFallback = true,
                leaderProviderId = "gemini_official",
                smartSpeedRouting = true,
                performerOverride = failingPerformer,
            )

        assertEquals("COMPLETED", outcome.status)
        // Both turns went to Gemini (not OpenRouter!) even though OpenRouter key was saved after Gemini
        assertTrue(requestedUrls.all { it.contains("generativelanguage.googleapis.com") })
        // Turn 1 used fast model (gemini-2.5-flash), Turn 2 escalated to strong model (gemini-2.5-pro)
        assertTrue(requestedUrls[0].contains("gemini-2.5-flash"))
        assertTrue(requestedUrls[1].contains("gemini-2.5-pro"))
      }

  @Test
  fun `scenarios suite - open chrome search, play youtube song, toggle settings switch, and scroll until found`() =
      runTest {
        repository.ensureSeededDefaults()
        val gemini = repository.getProviderById("gemini_official")!!
        repository.saveProvider(gemini, newApiKey = "gem-suite-key")

        var currentAppPkg = "com.kalda.ai"
        var currentTitle = "KALDA AI"
        var currentUrl = ""
        var wifiChecked = false
        var scrollSteps = 0
        val events = mutableListOf<String>()

        val suitePerformer =
            object : AccessibilityActionPerformer {
              override suspend fun clickElement(query: String): AccessibilityActionResult {
                events.add("click:$query")
                return when {
                  query == "#1" || query.contains("Wi-Fi", true) -> {
                    wifiChecked = !wifiChecked
                    AccessibilityActionResult.Success("Toggled Wi-Fi to $wifiChecked")
                  }
                  query.contains("Blinding Lights", true) -> {
                    currentTitle = "Playing: Blinding Lights"
                    AccessibilityActionResult.Success("Started playing Blinding Lights")
                  }
                  else -> AccessibilityActionResult.Success("Clicked $query")
                }
              }

              override suspend fun longClickElement(query: String) = AccessibilityActionResult.Success("LongClick")
              override suspend fun inputText(targetQuery: String, text: String): AccessibilityActionResult {
                events.add("input:$targetQuery=$text")
                return AccessibilityActionResult.Success("Typed $text")
              }

              override suspend fun pressEnter(targetQuery: String): AccessibilityActionResult {
                events.add("enter")
                return AccessibilityActionResult.Success("Pressed Enter")
              }

              override suspend fun scroll(direction: String): AccessibilityActionResult {
                scrollSteps++
                events.add("scroll:$direction")
                return AccessibilityActionResult.Success("Scrolled $direction")
              }

              override suspend fun scrollUntilFound(direction: String, targetQuery: String): AccessibilityActionResult {
                scrollSteps = 3
                events.add("scrollUntil:$direction:$targetQuery")
                return AccessibilityActionResult.Success("Found '$targetQuery' after 3 scroll(s).")
              }

              override suspend fun swipe(direction: String) = AccessibilityActionResult.Success("Swiped")
              override suspend fun goBack() = AccessibilityActionResult.Success("Back")
              override suspend fun goHome() = AccessibilityActionResult.Success("Home")

              override suspend fun openApp(appNameOrPackage: String): AccessibilityActionResult {
                events.add("openApp:$appNameOrPackage")
                when (appNameOrPackage.lowercase()) {
                  "youtube" -> {
                    currentAppPkg = "com.google.android.youtube"
                    currentTitle = "YouTube"
                  }
                  "settings" -> {
                    currentAppPkg = "com.android.settings"
                    currentTitle = "Network & internet"
                  }
                }
                return AccessibilityActionResult.Success("Opened $appNameOrPackage")
              }

              override suspend fun openUrl(httpsUrl: String): AccessibilityActionResult {
                events.add("openUrl:$httpsUrl")
                currentAppPkg = "com.android.chrome"
                currentUrl = httpsUrl
                currentTitle = "Chrome Search"
                return AccessibilityActionResult.Success("Opened $httpsUrl")
              }

              override suspend fun readScreen(): AccessibilitySnapshot {
                val nodes =
                    when (currentAppPkg) {
                      "com.android.settings" ->
                          listOf(
                              ScreenNodeInfo(1, "wifi_switch", "Switch", "Wi-Fi", "", true, false, false, false, true, wifiChecked, "40,120,680,220")
                          )
                      "com.google.android.youtube" ->
                          listOf(
                              ScreenNodeInfo(1, "yt_search", "EditText", "Search", "", true, false, true, false, false, false, "40,80,680,150"),
                              ScreenNodeInfo(2, "yt_song", "TextView", "Blinding Lights - Audio", "", true, false, false, false, false, false, "40,240,680,360"),
                          )
                      else ->
                          listOf(
                              ScreenNodeInfo(1, "url_bar", "EditText", currentUrl, "", true, false, true, false, false, false, "40,60,680,130")
                          )
                    }
                return AccessibilitySnapshot(
                    isServiceConnected = true,
                    activePackage = currentAppPkg,
                    windowTitle = currentTitle,
                    currentUrl = currentUrl,
                    nodes = nodes,
                )
              }
            }

        var scenarioCall = 0
        val mockHttp =
            OkHttpClient.Builder()
                .addInterceptor { chain ->
                  scenarioCall++
                  val bodyStr = okio.Buffer().also { chain.request().body?.writeTo(it) }.readUtf8()
                  val replyPayload =
                      when {
                        bodyStr.contains("play a song", true) && !bodyStr.contains("Turn 1 result") ->
                            """{"done":false,"reply":"Opening YouTube, searching and tapping song","actions":[{"tool":"open_app","target":"youtube"},{"tool":"input_text","target":"Search","text":"Blinding Lights"},{"tool":"press_enter"},{"tool":"click_element","target":"Blinding Lights - Audio"}]}"""
                        bodyStr.contains("play a song", true) ->
                            """{"done":true,"reply":"Playing Blinding Lights on YouTube","actions":[]}"""
                        bodyStr.contains("toggle Wi-Fi", true) && !bodyStr.contains("Turn 1 result") ->
                            """{"done":false,"reply":"Opening Settings and toggling Wi-Fi switch","actions":[{"tool":"open_app","target":"settings"},{"tool":"click_element","target":"#1"}]}"""
                        bodyStr.contains("toggle Wi-Fi", true) -> {
                          assertTrue(bodyStr.contains("checked"))
                          """{"done":true,"reply":"Wi-Fi switch toggled on","actions":[]}"""
                        }
                        bodyStr.contains("scroll down until Privacy", true) && !bodyStr.contains("Turn 1 result") ->
                            """{"done":false,"reply":"Scrolling until Privacy appears","actions":[{"tool":"scroll","direction":"down","target":"Privacy"}]}"""
                        else ->
                            """{"done":true,"reply":"Found Privacy section","actions":[]}"""
                      }
                  val escaped = org.json.JSONObject.quote(replyPayload)
                  val responseJson =
                      """{"candidates":[{"content":{"parts":[{"text":$escaped}]}}]}"""
                  val isSse = chain.request().url.toString().contains("alt=sse")
                  val wireBody = if (isSse) "data: $responseJson\n\n" else responseJson
                  val wireMedia =
                      (if (isSse) "text/event-stream" else "application/json").toMediaType()
                  Response.Builder()
                      .request(chain.request())
                      .protocol(Protocol.HTTP_1_1)
                      .code(200)
                      .message("OK")
                      .body(wireBody.toResponseBody(wireMedia))
                      .build()
                }
                .build()

        val engine = AutonomousTaskEngine(context, repository, AiProviderGateway(repository, mockHttp))

        // 1. Open Chrome and search
        val chromeOutcome =
            engine.executeUserCommand(
                command = "open chrome and search for Android Accessibility",
                conversationId = "default_session",
                allowFallback = false,
                performerOverride = suitePerformer,
            )
        assertEquals("COMPLETED", chromeOutcome.status)
        assertTrue(events.any { it.startsWith("openUrl:https://www.google.com/search") })
        assertTrue((chromeOutcome.latencyMs ?: 0L) > 0L)

        // 2. Open YouTube and play a song (batched 4 actions in 1 AI call!)
        val ytOutcome =
            engine.executeUserCommand(
                command = "open YouTube and play a song",
                conversationId = "default_session",
                allowFallback = false,
                performerOverride = suitePerformer,
            )
        assertEquals("COMPLETED", ytOutcome.status)
        assertTrue(events.contains("click:Blinding Lights - Audio"))

        // 3. Toggle a Settings switch and verify state change
        val settingsOutcome =
            engine.executeUserCommand(
                command = "open Settings and toggle Wi-Fi switch",
                conversationId = "default_session",
                allowFallback = false,
                performerOverride = suitePerformer,
            )
        assertEquals("COMPLETED", settingsOutcome.status)
        assertTrue(wifiChecked)

        // 4. Scroll a long page until target found
        val scrollOutcome =
            engine.executeUserCommand(
                command = "scroll down until Privacy is visible",
                conversationId = "default_session",
                allowFallback = false,
                performerOverride = suitePerformer,
            )
        assertEquals("COMPLETED", scrollOutcome.status)
        assertEquals(3, scrollSteps)
        assertTrue(events.contains("scrollUntil:down:Privacy"))
      }
}
