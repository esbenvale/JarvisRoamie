# J.A.R.V.I.S. — Roamies for Android

A floating, screen-aware AI sidekick for Android. J.A.R.V.I.S. can open apps,
read visible controls, point at buttons, explain screenshots, guide you through
a task one step at a time, remember preferences, and manage reminders.

This is an Android interpretation of [KenKaiii/Roamies](https://github.com/KenKaiii/Roamies):
the same “little AI buddy that lives on your screen” idea, rebuilt with Android’s
Accessibility Service, overlay, MediaProjection, and on-device command routing.

> Fan-made, non-commercial learning project. Not affiliated with Marvel, Google,
> or KenKaiii/Roamies. The Roamies `snap()`/0–1000-grid concept is adapted under
> the AGPL-3.0 license; see `Walkthrough.kt` and `LICENSE`.

## Features

- **Floating sidekick** — draggable orb with typed and spoken commands, speech
  output, reminders, and screen pointing.
- **Screen understanding** — reads visible accessibility controls and captures
  a one-shot screenshot for AI explanation or GUI grounding, including canvas-drawn numeric graphs.
- **Guided walkthroughs** — asks for only the next step, rings the matching
  control, and waits for the user instead of clicking autonomously.
- **Your choice of AI** — OpenAI-compatible APIs and Google Gemini, with
  configurable endpoint and model IDs. Both response formats are supported.
- **Offline-first commands** — app launching, file finding, system status,
  volume/media, timers/alarms, navigation, memory, and navigation actions work
  without an API key.
- **Memory and reminders** — bounded conversation history, saved preferences,
  and due reminders surfaced by the floating sidekick.
- **Web grounding** — explicit Wikipedia searches return a short summary and
  source link.
- **Permission-scoped files** — search a user-selected Storage Access Framework
  folder or granted media libraries; no “All files access” permission is used.
- **Themes and orb characters** — four color themes and five animated orb styles.

## Quick start

1. Install JDK 17 and Android Studio with Android SDK/API 34.
2. Open the repository in Android Studio, or run:

   ```bash
   ./gradlew assembleDebug
   ```

3. Install the debug APK on a device.
4. Grant the permissions needed for the features you want:
   - **Accessibility:** enable **J.A.R.V.I.S. On-Screen Helper**.
   - **Overlay:** allow **Draw over other apps**.
   - **Microphone/notifications:** grant when prompted.
   - **Files:** choose a folder with the system folder picker, or grant media
     permission. Do not grant “All files access”; the app does not request it.
5. Open **AI settings** to configure a provider, or use local commands without
   a key.

The checked-in Gradle wrapper makes local and CI builds reproducible. CI runs
`testDebugUnitTest` before `assembleDebug`.

## AI configuration

Open **AI settings** in the dashboard. Endpoints must use **HTTPS**; API keys
are sent in headers, never placed in endpoint URLs or logs.

| Provider | Endpoint example | Model example | Key |
| --- | --- | --- | --- |
| Google Gemini | `https://generativelanguage.googleapis.com/v1beta` | `gemini-3.8-flash` | Required |
| OpenAI-compatible | `https://api.openai.com/v1` | `gpt-4o-mini` | Usually required; local servers may allow none |
| Custom OpenAI-compatible | Your HTTPS base URL or full `/chat/completions` URL | Your model ID | Provider-dependent |

For an OpenAI-compatible base URL ending in `/v1`, the client appends
`/chat/completions`. A full chat-completions URL is also accepted. Gemini
model IDs are configurable so retired or provider-specific models can be
changed without a code edit.

## Example commands

| You say or type | J.A.R.V.I.S. does |
| --- | --- |
| `open spotify` | Launches a matching installed app |
| `find file report.pdf` | Searches accessible folders/media |
| `read this screen` | Lists visible labels and buttons |
| `point to settings` | Rings the matching control |
| `click accept` | Explicitly taps the matching control |
| `explain this` | Captures a region and asks a vision model |
| `walk me through send a message` | Starts a guided, step-by-step tour |
| `search the web for black holes` | Returns a Wikipedia summary and link |
| `remind me to call mom in 30 minutes` | Saves a reminder |
| `remind me to stretch in 30 seconds` | Saves a short-duration reminder |
| `what is 2 + 3 * 4` | Evaluates arithmetic locally |
| `system status` | Reports battery, storage, RAM, and network |
| `flashlight on` / `volume up` / `set timer for 5 minutes` | Performs a local device action |

## Architecture

```text
app/src/main/java/com/example/jarvisroamie/
├── MainActivity.kt              # Thin dashboard UI and activity-result flows
├── ModelsMemory.kt              # Settings, preferences, reminders, conversation
├── Commands.kt                  # Pure, unit-tested command parsing/math
├── AiBrain.kt                   # Local command router + AI context/actions
├── AiClient.kt                  # HTTPS OpenAI/Gemini transport and response parsing
├── WebGrounding.kt              # Bounded Wikipedia API client
├── DeviceActions.kt             # Explicit local device controls
├── FileFinder.kt                # SAF tree + media-library search
├── Accessibility.kt             # Event-driven, bounded screen reader/automation
├── Overlay.kt                   # Foreground floating sidekick
├── AvatarHud.kt                 # Animated orb view
├── HudView.kt                   # Optional system-status HUD view
├── ScreenExplain.kt             # MediaProjection, region picker, vision cards
└── Walkthrough.kt               # Roamies snap/grid pointing and guide overlay
```

The original single-file monolith has been split into feature modules. Pure
logic lives in `Commands.kt`; Android UI and services are thin consumers.

## Privacy and safety

- Screen text and model output are treated as untrusted data, not instructions.
- AI-generated clicks are not executed unless the user explicitly requested a
  click; guided steps require the user to continue.
- Network calls use HTTPS, timeouts, bounded responses, and cancellation.
- Backup is disabled, cleartext traffic is disabled, and the broad file
  provider/external-storage permission was removed.
- Screenshots are captured once and the projection is stopped immediately.
- API keys remain in private app preferences; use a restricted key where the
  provider supports it.

## Permissions

| Permission/capability | Why it is requested |
| --- | --- |
| `SYSTEM_ALERT_WINDOW` | Draw the floating orb |
| `RECORD_AUDIO` | Voice commands |
| `INTERNET`, `ACCESS_NETWORK_STATE` | AI and Wikipedia requests |
| Foreground-service permissions | Keep the sidekick/capture alive while active |
| `READ_EXTERNAL_STORAGE` (API ≤32), media permissions (API 33+) | Media-library search only |
| Accessibility Service | Read controls and perform explicit UI actions |
| Storage Access Framework folder | User-selected file-tree access |

## Testing and development

```bash
./gradlew testDebugUnitTest
./gradlew assembleDebug
./gradlew lint
```

`app/src/test/java/com/example/jarvisroamie/CommandsTest.kt` covers arithmetic,
reminder parsing (including seconds), and natural-language command extraction.
CI runs the tests and builds the debug APK on every push and pull request.

## License

AGPL-3.0-only. See [LICENSE](LICENSE). Contributions should preserve that
license; see [CONTRIBUTING.md](CONTRIBUTING.md).
