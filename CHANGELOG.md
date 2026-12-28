# Changelog

## 1.3.0

### Highlights
- **Multi-version unified support:** Single Fabric codebase building for Minecraft `1.20.1` (Java 17), `1.21.1` & `1.21.11` (Java 21), and `26.3` & `26.4 / 26.4.1` (Java 25, unobfuscated).
- **Updated Gemini models:** Replaced deprecated Gemini 2.5 / 3 preview models with `gemini-3.5-flash-lite` (new default), `gemini-helium`, `gemini-4-neon`, and `gemini-4-carbon`, with automatic migration for existing configs.
- **Configurable thinking levels:** Added `/gemini thinking <level>` supporting `auto`, `minimal`, `low`, `medium`, `high`, and `xhigh` with per-model validation, clamping, and scaled `maxOutputTokens`.

### Security & Reliability
- Send the Gemini API key via the `x-goog-api-key` HTTP header instead of the URL query string.
- Added HTTP connect (15s) and request (2m) timeouts plus structured SLF4J logging (`DEBUG` for normal flow, `WARN`/`ERROR` for failures).
- Fixed conversation history concurrency, rollback on error responses, internal `thought` part filtering, Markdown underscore handling for Minecraft item IDs, and long-word chat wrapping.
- Removed unused template mixins and marked the mod client-only (`"environment": "client"`).
