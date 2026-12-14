# KALDA AI — Device Compatibility & Performance Profile

## Target Reference Device
- **Model**: Samsung Galaxy A05 (SM-A055F/DS)
- **OS Target**: Android 15 (API 35) / compiled against SDK 36.1
- **RAM**: 4 GB LPDDR4X
- **Display**: 720 × 1600 px (~262 dpi, ~411 × 914 dp compact width class)

## SDK & Architecture Compatibility
| Attribute | Value | Notes |
| :--- | :--- | :--- |
| `applicationId` | `com.kalda.ai` | Unique release package identifier |
| `minSdk` | `24` (Android 7.0) | Covers `AccessibilityService.dispatchGesture` natively (API 24+) |
| `targetSdk` | `36` (Android 16 / 15+ compat) | Full edge-to-edge, foreground service type `specialUse`, `POST_NOTIFICATIONS` |
| `compileSdk` | `36.1` | Latest Android SDK toolchain |
| Supported ABIs | Pure Kotlin / JVM + AndroidX | No native `.so` bloat; installs on `arm64-v8a` and `armeabi-v7a` |

## 4 GB RAM & Low-End SoC Optimizations
1. **Bounded Conversation & History Window**: Room queries paginate/limit active UI context (max 40 recent messages loaded per chat session; full archive queried lazily via `LazyColumn`).
2. **Zero Continuous Polling**: `KaldaAccessibilityService` updates snapshot state strictly on `AccessibilityEvent` callbacks (`TYPE_WINDOW_STATE_CHANGED`, `TYPE_WINDOW_CONTENT_CHANGED`) debounced at 180ms—no background timer loops or continuous screen capture.
3. **Node Tree Depth & Count Caps**: `AccessibilityNodeInfo` traversal enforces `MAX_DEPTH = 14` and `MAX_NODES = 160`, recycling/avoiding retained node references to prevent binder memory leaks.
4. **720 × 1600 Display & Gesture Bar Safety**:
   - All screens use `WindowInsets` (`enableEdgeToEdge()`, `Scaffold` contentWindowInsets) and `LazyColumn`/`verticalScroll` so no text or controls clip at 360dp–411dp width or up to 2.0x font scale.
   - `KaldaOverlayService` clamps bubble `(x, y)` coordinates dynamically using `WindowManager.currentWindowMetrics` (API 30+) / `DisplayMetrics` (API 24–29) and re-clamps on `onConfigurationChanged`.
5. **Responsive Wide Layout**: `BoxWithConstraints` switches from `NavigationBar` (`< 600.dp`) to `NavigationRail` (`>= 600.dp`) for tablets, foldables, and desktop preview.

## Device Matrix Status
| Device / Form Factor | Screen Metrics | Build / Automated Check | Physical / Emulator Verification |
| :--- | :--- | :--- | :--- |
| Samsung Galaxy A05 (Android 15, 4 GB) | 720 × 1600 px | Layout & overlay clamping verified in Robolectric (`411dp x 914dp`) | Pending physical device install (`BLOCKED` in headless CI) |
| Generic Compact Phone (Android 14/15) | 360 × 800 dp | Robolectric Compose UI test verified | Pending physical device |
| Tablet / Desktop Preview (`Expanded`) | 840 × 900 dp | Robolectric Compose `NavigationRail` verified | Verified via responsive layout tests |
