# Changelog

## 2.0.0 — Android Roamies overhaul

### AI and vision
- Added configurable OpenAI-compatible and Gemini providers with vision support.
- Added bounded conversation history, local-first command routing, Wikipedia
  grounding, and provider-agnostic response parsing.
- Added HTTPS-only transport, timeouts, cancellation, bounded responses, and
  actionable provider errors.
- Reworked one-shot screen capture, region explanation, guided next-step
  grounding, and canvas-drawn numeric graphs.

### Android and privacy
- Split the original monolith into feature modules.
- Added event-driven, bounded accessibility reading and explicit UI actions.
- Replaced all-files access with SAF folder selection and media permissions.
- Removed cleartext traffic, broad file-provider paths, and backup of private
  settings.
- Rebuilt the floating sidekick lifecycle and dashboard UI.

### Quality and developer experience
- Added JVM tests for arithmetic, reminders, and command extraction.
- Added wrapper scripts/JAR, wrapper-based CI, release shrinking rules,
  README, CONTRIBUTING, REVIEW, and AGPL-3.0 license.
