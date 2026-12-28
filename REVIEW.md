# Prioritized repository review

Highest-value findings first. “Fixed” refers to this overhaul; device/Play
validation items remain explicitly listed at the end.

1. **`app/src/main/java/com/example/jarvisroamie/MainActivity.kt` — monolithic
   implementation.** The original file was about 4,500 lines and combined data,
   networking, accessibility, drawing, services, and UI. That made brace/import
   errors likely and made logic difficult to test. **Fixed:** split into focused
   modules for memory, commands, AI, device actions, accessibility, overlay,
   capture, and views; `MainActivity.kt` is now a thin dashboard.

2. **`ScreenExplain.kt` and the original AI brain — hard-coded provider/model
   assumptions.** Vision and chat were tied to one response shape and one model
   ID, so provider changes or model retirement broke features. **Fixed:**
   `AiClient.kt` supports OpenAI-compatible and Gemini payloads/responses,
   configurable endpoints/models, vision, timeouts, cancellation, bounded
   responses, and HTTPS-only endpoints. The current default Gemini ID is
   `gemini-3.8-flash`; it is configurable rather than assumed permanent.

3. **No test suite (`app/src/test` and `app/src/androidTest` were absent).**
   Command parsing and math had no regression protection. **Fixed:** added
   `app/src/test/java/com/example/jarvisroamie/CommandsTest.kt` and wired
   `testDebugUnitTest` into `.github/workflows/build.yml`.

4. **`app/src/main/AndroidManifest.xml` and `res/xml/file_paths.xml` — risky
   storage/network configuration.** `MANAGE_EXTERNAL_STORAGE`, cleartext
   traffic, and a broad external-file provider increased Play/privacy risk.
   **Fixed:** removed all-files access and the broad provider, disabled
   cleartext and backup, and moved file access to SAF plus media permissions in
   `FileFinder.kt`.

5. **`Accessibility.kt` (originally in `MainActivity.kt`) — event-blind and
   potentially unbounded screen traversal.** `onAccessibilityEvent` did nothing,
   and click/scroll recursion had no node budget. **Fixed:** event-driven cache
   refresh, bounded traversal, safer label matching, and explicit click/scroll
   actions.

6. **Network error handling in the original `AiBrain`/`ScreenExplain`.** Calls
   lacked consistent cancellation, response-shape handling, and useful errors;
   API keys could be placed in URLs. **Fixed:** centralized transport in
   `AiClient.kt`, with header-based keys, timeout limits, response limits, and
   provider error propagation.

7. **Dashboard and floating UI were difficult to use and maintain.** **Fixed:**
   added a chat-centered dashboard, quick actions, permission status, AI and
   appearance settings, voice/camera flows, and a cleaner draggable overlay.

8. **Documentation and developer experience were incomplete.** `README.md` was
   only a title and the wrapper JAR/scripts were absent. **Fixed:** added setup,
   architecture, safety, AI configuration, testing, `CONTRIBUTING.md`,
   `CHANGELOG.md`, `LICENSE`, wrapper scripts/JAR, and wrapper-based CI.

9. **File search depended on broad storage access and recursive filesystem
   scans.** **Fixed:** `FileFinder.kt` now searches only a user-selected SAF tree
   and granted media collections, with bounded results and URI grants.

10. **Lower-priority follow-ups:** move the remaining inline dashboard labels
    into a complete string-resource/i18n pass; add instrumentation tests for
    accessibility, MediaProjection, and overlay behavior on real devices; verify
    release shrinking and Play’s special-use foreground-service declaration;
    evaluate grounding accuracy with real vision models.
