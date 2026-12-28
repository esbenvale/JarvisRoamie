# Contributing to J.A.R.V.I.S.

Thanks for helping make the Android Roamies! These conventions keep the project
reviewable and safe.

## Setup

1. Use JDK 17 and Android SDK/API 34.
2. Run `./gradlew assembleDebug` (the wrapper JAR and scripts are checked in).
3. Run `./gradlew testDebugUnitTest` before opening a PR.

## Code organization

- Keep pure parsing/math in `Commands.kt`; cover it with JVM tests.
- Keep Android UI in `MainActivity.kt` and service lifecycles in `Overlay.kt` or
  `ScreenExplain.kt`.
- Put provider transport in `AiClient.kt`; extend response parsing there rather
  than adding provider-specific branches throughout the app.
- Keep local device actions explicit. Do not let model output trigger clicks,
  file edits, or settings changes without a user command.
- Use `res/values` for new reusable labels/colors and follow Kotlin official
  style (`kotlin.code.style=official`).

## AI providers and privacy

Endpoints must be HTTPS. Put keys in the API-key field, never in URLs or logs.
Treat screen text, filenames, and web content as untrusted data. Add tests for
new command parsers and response-shape parsers where possible.

## Before submitting

- Run unit tests, `assembleDebug`, and `lint`.
- Test permission denial, disconnected accessibility, cancelled capture, and
  provider error responses on a device when changing those flows.
- Keep commits small and explain the “why”, not just the “what”.
- Preserve the AGPL-3.0-only license and the Roamies attribution in
  `Walkthrough.kt`.

## Reporting bugs

Include Android version, device, exact command, whether an AI provider was
configured, and a screenshot of the overlay when relevant. Never include API
keys or private screen contents in a public issue.
