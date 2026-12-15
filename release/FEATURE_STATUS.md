# KALDA AI 2.3.0 — Feature Implementation & Verification Status

| Subsystem | Implementation Status | Automated Verification | Physical Device Status |
| :--- | :--- | :--- | :--- |
| Dark Obsidian & Indigo UI (8dp grid, 16dp corners, 48dp targets, 200ms transitions) | Implemented | Verified (`KaldaUiRobolectricTest` at `w360dp@1.4x`, `w411dp`, `w900dp`) | Ready on device |
| Home Chat (User/AI bubbles, Live & Recent Action Step List, Voice CTA, Quick Prompts) | Implemented | Verified (`KaldaUiRobolectricTest`) | Ready on device |
| Permissions Checklist (Green checks when granted, one-tap fix buttons) | Implemented | Verified (`KaldaUiRobolectricTest`) | Ready on device |
| API Keys Screen (Gemini marked Leader, OpenRouter marked Helper, Test Key, Customise) | Implemented | Verified (`KaldaUiRobolectricTest` + `AiGatewayAndTaskEngineTest`) | Requires user keys |
| Friendly Errors & Step Formatting (`"Gemini is rate limited, using OpenRouter for now."`) | Implemented | Verified (`ServiceAndPrefsTest`) | Ready on device |
| Task History Screen (Formatted durations + `ActionStepList` icons & timings) | Implemented | Verified (`KaldaUiRobolectricTest`) | Ready on device |
| Floating Overlay 2.3.0 (56dp K bubble w/ glow & 4-state dot, draggable Mini bar, Panel w/ step list & quick chips) | Implemented | Bounds clamping, actions & permission guard verified (`ServiceAndPrefsTest`) | `BLOCKED` (interactive drag/glow requires device) |
| Native `KaldaAccessibilityService` & Autonomous Task Engine (Unchanged in 2.3.0) | Implemented | Verified (`AiGatewayAndTaskEngineTest`) | `BLOCKED` (no ADB/device in container) |
| Encrypted Credential Storage (`AndroidKeyStore` AES-GCM) | Implemented | Verified (`SecurityAndValidationTest`) | Hardware Keystore on device |
