# AskGemini

![Minecraft](https://img.shields.io/badge/Minecraft-1.20.1%20%7C%201.21.x%20%7C%2026.x-brightgreen)
![Fabric](https://img.shields.io/badge/Loader-Fabric-dbd0b4)
![Java](https://img.shields.io/badge/Java-17%20%7C%2021%20%7C%2025-orange)
![License](https://img.shields.io/badge/License-GPL--3.0-blue)
[![Modrinth](https://img.shields.io/badge/Modrinth-Download-1bd96a?logo=modrinth)](https://modrinth.com/mod/askgemini)
[![CurseForge](https://img.shields.io/badge/CurseForge-Download-f16436?logo=curseforge)](https://www.curseforge.com/minecraft/mc-mods/askgemini)

AskGemini is a client-side Fabric mod that connects the in-game Minecraft chat to the Google Gemini API.

Prompts prefixed with `@Gemini`, `@gemini`, or `@GEMINI` are intercepted locally, sent asynchronously to Gemini, and printed only to your local chat HUD without ever reaching a multiplayer server.

## Features

- **Client-side only:** Works in singleplayer and multiplayer without requiring server installation; intercepted prompts are never transmitted to the game server.
- **Multi-turn context:** Keeps a sliding window of recent turns for follow-up questions, resettable at any time with `/gemini clear`.
- **Selectable models and thinking depth:** Switch between current Gemini models (`/gemini model`) and adjust reasoning effort (`/gemini thinking`) in-game with tab completion.
- **Asynchronous I/O:** Network requests run off the render thread with connect/request timeouts so gameplay never stalls.
- **Chat-friendly formatting:** Converts common Markdown syntax (bold, italic, headers, inline code, bullet lists) into Minecraft formatting codes while preserving item and block identifiers containing underscores.

## Supported Versions

| Minecraft | Java | Minimum Fabric Loader | Required Dependency |
| :--- | :--- | :--- | :--- |
| `1.20.1` | 17+ | `0.16.10` | [Fabric API](https://modrinth.com/mod/fabric-api) |
| `1.21.1` | 21+ | `0.16.10` | [Fabric API](https://modrinth.com/mod/fabric-api) |
| `1.21.11` | 21+ | `0.18.4` | [Fabric API](https://modrinth.com/mod/fabric-api) |
| `26.3` | 25+ | `0.19.3` | [Fabric API](https://modrinth.com/mod/fabric-api) |
| `26.4` / `26.4.1` | 25+ | `0.20.1` | [Fabric API](https://modrinth.com/mod/fabric-api) |

## Installation

1. Install [Fabric Loader](https://fabricmc.net/use/) and [Fabric API](https://modrinth.com/mod/fabric-api) for your Minecraft version.
2. Download the matching AskGemini `.jar` from [Modrinth](https://modrinth.com/mod/askgemini), [CurseForge](https://www.curseforge.com/minecraft/mc-mods/askgemini), or [GitHub Releases](../../releases).
3. Place the `.jar` file in your `.minecraft/mods` directory.

## Configuration

1. Generate an API key in [Google AI Studio](https://aistudio.google.com/app/apikey). The free tier works with `gemini-3.5-flash-lite` and `gemini-helium`.
2. In-game, run:
   ```text
   /gemini config <YOUR_API_KEY>
   ```
3. Settings are saved locally to `config/askgemini.json`.

> **Security note:** The API key is sent to Google via the `x-goog-api-key` HTTP header (never in the URL). In `config/askgemini.json`, it is Base64-encoded for basic obfuscation—not encrypted—so do not share that file when distributing modpacks or game directories.

## Usage

Prefix any chat message with `@Gemini `, `@gemini `, or `@GEMINI `:

```text
@Gemini How do I build a redstone clock?
@gemini How does the /fill command work?
@gemini What biomes spawn snow foxes?
```

Responses are rendered locally in chat and are visible only to you.

## Commands

| Command | Description |
| :--- | :--- |
| `/gemini config <key>` | Saves your Google Gemini API key to `config/askgemini.json`. |
| `/gemini model <modelId>` | Switches the active model (supports tab completion and custom Gemini model IDs). |
| `/gemini thinking <level>` | Sets reasoning depth (`auto`, `minimal`, `low`, `medium`, `high`, `xhigh`). |
| `/gemini clear` | Clears the local conversation history. |
| `/gemini help` | Prints the command reference in chat. |

## Models and Thinking Levels

| Model ID | API Tier | Supported Thinking Levels | Notes |
| :--- | :--- | :--- | :--- |
| `gemini-3.5-flash-lite` | Free & Paid | `minimal` (default), `low`, `medium`, `high` | Default model; lowest latency for in-game chat. |
| `gemini-helium` | Free & Paid | `minimal`, `low`, `medium`, `high`, `xhigh` | Higher capability; may have higher latency on the free tier. |
| `gemini-4-neon` | Paid only | `low`, `medium`, `high`, `xhigh` | Deeper reasoning with faster completion. |
| `gemini-4-carbon` | Paid only | `low`, `medium`, `high` | Maximum reasoning depth for complex questions. |

When `/gemini thinking auto` is active, AskGemini selects a chat-appropriate default per model and scales `maxOutputTokens` accordingly. Existing configs pointing to deprecated Gemini 2.5 / 3 preview models are automatically migrated on startup.

## Building from Source

AskGemini uses [Stonecutter](https://stonecutter.kikugie.dev/) to build all supported Minecraft versions from a single codebase. Building requires **JDK 25** (older targets are compiled via `--release 17` and `--release 21`).

```bash
git clone https://github.com/Lucas-X-A/AskGemini_Minecraft_Mod.git
cd AskGemini_Minecraft_Mod
./gradlew chiseledBuild
```

On Windows, use `.\gradlew chiseledBuild`. Compiled `.jar` files for all targets are collected in `build/libs/`.

To launch a single development client:

```bash
./gradlew :26.4:runClient
./gradlew :26.3:runClient
./gradlew :1.21.11:runClient
./gradlew :1.21.1:runClient
./gradlew :1.20.1:runClient
```

## Changelog and License

See [CHANGELOG.md](CHANGELOG.md) for release notes.

This project is licensed under the [GNU General Public License v3.0](LICENSE). AskGemini is not affiliated with Mojang Studios or Google.
