package br.com.lucasxa.askgemini;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Map;

public class ConfigManager {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path CONFIG_DIR = FabricLoader.getInstance().getConfigDir();
    private static final Path CONFIG_PATH = CONFIG_DIR.resolve("askgemini.json");
    private static final String DEFAULT_MODEL = "gemini-3.5-flash-lite";
    private static final GeminiIntegration.ThinkingLevel DEFAULT_THINKING_LEVEL =
            GeminiIntegration.ThinkingLevel.AUTO;

    // Automatically upgrade deprecated or shut-down model IDs found in existing configs.
    private static final Map<String, String> DEPRECATED_MODEL_MIGRATIONS = Map.of(
            "gemini-2.5-flash", "gemini-3.5-flash-lite",
            "gemini-2.5-flash-lite", "gemini-3.5-flash-lite",
            "gemini-2.5-pro", "gemini-helium",
            "gemini-3-flash-preview", "gemini-3.5-flash-lite",
            "gemini-3-pro-preview", "gemini-4-neon",
            "gemini-3.1-flash-lite-preview", "gemini-3.5-flash-lite",
            "gemini-4-argon", "gemini-4-carbon"
    );

    private static String currentModel = DEFAULT_MODEL;
    private static GeminiIntegration.ThinkingLevel currentThinkingLevel = DEFAULT_THINKING_LEVEL;
    private static String apiKey = "";

    public static void load() {
        if (!Files.exists(CONFIG_PATH)) {
            save();
            return;
        }

        boolean needsResave = false;

        try (Reader reader = Files.newBufferedReader(CONFIG_PATH, StandardCharsets.UTF_8)) {
            JsonObject json = GSON.fromJson(reader, JsonObject.class);
            if (json == null) {
                return;
            }

            if (json.has("apiKey") && json.get("apiKey").isJsonPrimitive()) {
                String encodedKey = json.get("apiKey").getAsString();
                if (encodedKey.isEmpty()) {
                    apiKey = "";
                } else {
                    try {
                        byte[] decodedBytes = Base64.getDecoder().decode(encodedKey);
                        apiKey = new String(decodedBytes, StandardCharsets.UTF_8);
                    } catch (IllegalArgumentException e) {
                        // Fallback to plain text to preserve compatibility with legacy unencoded configs.
                        AskGeminiClient.LOGGER.warn("API key in config was not Base64-encoded; re-saving encoded.");
                        apiKey = encodedKey;
                        needsResave = true;
                    }
                }
            }

            if (json.has("model") && json.get("model").isJsonPrimitive()) {
                String model = json.get("model").getAsString().trim();
                if (!model.isEmpty()) {
                    String replacement = DEPRECATED_MODEL_MIGRATIONS.get(model);
                    if (replacement != null) {
                        AskGeminiClient.LOGGER.warn("Deprecated model '{}' migrated to '{}'.", model, replacement);
                        currentModel = replacement;
                        needsResave = true;
                    } else {
                        currentModel = model;
                    }
                }
            }

            if (json.has("thinkingLevel") && json.get("thinkingLevel").isJsonPrimitive()) {
                String levelName = json.get("thinkingLevel").getAsString();
                currentThinkingLevel = GeminiIntegration.ThinkingLevel.fromName(levelName)
                        .orElse(DEFAULT_THINKING_LEVEL);
            }
        } catch (IOException | JsonParseException e) {
            AskGeminiClient.LOGGER.error("Failed to load config: {}", e.getMessage());
        }

        if (needsResave) {
            save();
        }
    }

    public static void save() {
        try {
            Files.createDirectories(CONFIG_DIR);
            try (Writer writer = Files.newBufferedWriter(CONFIG_PATH, StandardCharsets.UTF_8)) {
                JsonObject json = new JsonObject();

                // Base64 obfuscates the key against casual inspection; it is not encryption.
                if (apiKey != null && !apiKey.isEmpty()) {
                    String encodedKey = Base64.getEncoder().encodeToString(apiKey.getBytes(StandardCharsets.UTF_8));
                    json.addProperty("apiKey", encodedKey);
                } else {
                    json.addProperty("apiKey", "");
                }

                String modelToSave = (currentModel != null && !currentModel.isBlank()) ? currentModel : DEFAULT_MODEL;
                json.addProperty("model", modelToSave);

                GeminiIntegration.ThinkingLevel levelToSave =
                        (currentThinkingLevel != null) ? currentThinkingLevel : DEFAULT_THINKING_LEVEL;
                json.addProperty("thinkingLevel", levelToSave.configName());

                GSON.toJson(json, writer);
            }
        } catch (IOException e) {
            AskGeminiClient.LOGGER.error("Failed to save config: {}", e.getMessage());
        }
    }

    public static void setApiKey(String key) {
        apiKey = (key == null) ? "" : key.trim();
        save();
    }

    public static String getApiKey() {
        return apiKey;
    }

    public static boolean hasKey() {
        return apiKey != null && !apiKey.isBlank();
    }

    public static String getModel() {
        return currentModel;
    }

    public static void setModel(String model) {
        currentModel = (model == null || model.isBlank()) ? DEFAULT_MODEL : model.trim();
        save();
    }

    public static GeminiIntegration.ThinkingLevel getThinkingLevel() {
        return currentThinkingLevel;
    }

    public static void setThinkingLevel(GeminiIntegration.ThinkingLevel level) {
        currentThinkingLevel = (level != null) ? level : DEFAULT_THINKING_LEVEL;
        save();
    }
}
