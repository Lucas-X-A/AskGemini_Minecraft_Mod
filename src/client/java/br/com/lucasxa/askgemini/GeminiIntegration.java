package br.com.lucasxa.askgemini;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;

public class GeminiIntegration {

    public enum Status {
        OK,
        RATE_LIMITED,
        ERROR
    }

    public enum ThinkingLevel {
        AUTO("auto", null, 8192),
        MINIMAL("minimal", "MINIMAL", 2048),
        LOW("low", "LOW", 4096),
        MEDIUM("medium", "MEDIUM", 8192),
        HIGH("high", "HIGH", 16384),
        XHIGH("xhigh", "XHIGH", 32768);

        private final String configName;
        private final String apiValue;
        private final int maxOutputTokens;

        ThinkingLevel(String configName, String apiValue, int maxOutputTokens) {
            this.configName = configName;
            this.apiValue = apiValue;
            this.maxOutputTokens = maxOutputTokens;
        }

        public String configName() {
            return configName;
        }

        public String apiValue() {
            return apiValue;
        }

        public int maxOutputTokens() {
            return maxOutputTokens;
        }

        public static Optional<ThinkingLevel> fromName(String value) {
            if (value == null || value.isBlank()) {
                return Optional.empty();
            }
            String normalized = value.trim().toLowerCase(Locale.ROOT);
            for (ThinkingLevel level : values()) {
                if (level.configName.equals(normalized)) {
                    return Optional.of(level);
                }
            }
            return Optional.empty();
        }
    }

    public record GeminiResponse(Status status, String text) {
    }

    private static final String API_BASE_URL = "https://generativelanguage.googleapis.com/v1beta/models/";
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(15);
    private static final Duration REQUEST_TIMEOUT = Duration.ofMinutes(2);
    private static final int MAX_HISTORY_SIZE = 20;
    private static final int DEFAULT_MAX_OUTPUT_TOKENS = 8192;
    private static final int MAX_LOG_BODY_CHARS = 500;
    private static final AtomicLong REQUEST_COUNTER = new AtomicLong();

    private static final List<ThinkingLevel> ALL_LEVELS =
            List.of(ThinkingLevel.MINIMAL, ThinkingLevel.LOW, ThinkingLevel.MEDIUM, ThinkingLevel.HIGH, ThinkingLevel.XHIGH);
    private static final List<ThinkingLevel> LOW_TO_XHIGH =
            List.of(ThinkingLevel.LOW, ThinkingLevel.MEDIUM, ThinkingLevel.HIGH, ThinkingLevel.XHIGH);
    private static final List<ThinkingLevel> MINIMAL_TO_HIGH =
            List.of(ThinkingLevel.MINIMAL, ThinkingLevel.LOW, ThinkingLevel.MEDIUM, ThinkingLevel.HIGH);
    private static final List<ThinkingLevel> LOW_TO_HIGH =
            List.of(ThinkingLevel.LOW, ThinkingLevel.MEDIUM, ThinkingLevel.HIGH);

    private static final Map<String, List<ThinkingLevel>> SUPPORTED_THINKING_LEVELS = Map.of(
            "gemini-helium", ALL_LEVELS,
            "gemini-4-neon", LOW_TO_XHIGH,
            "gemini-4-carbon", LOW_TO_HIGH,
            "gemini-4-hydrogen", LOW_TO_XHIGH,
            "gemini-3.8-flash", LOW_TO_HIGH,
            "gemini-3.6-flash", MINIMAL_TO_HIGH,
            "gemini-3.5-flash-lite", MINIMAL_TO_HIGH,
            "gemini-3.1-flash-lite", MINIMAL_TO_HIGH,
            "gemini-3.1-pro-preview", LOW_TO_HIGH
    );

    private static final Map<String, ThinkingLevel> DEFAULT_THINKING_LEVELS = Map.of(
            "gemini-helium", ThinkingLevel.MEDIUM,
            "gemini-4-neon", ThinkingLevel.HIGH,
            "gemini-4-carbon", ThinkingLevel.MEDIUM,
            "gemini-4-hydrogen", ThinkingLevel.MEDIUM,
            "gemini-3.8-flash", ThinkingLevel.MEDIUM,
            "gemini-3.6-flash", ThinkingLevel.MEDIUM,
            "gemini-3.5-flash-lite", ThinkingLevel.MINIMAL,
            "gemini-3.1-flash-lite", ThinkingLevel.MINIMAL,
            "gemini-3.1-pro-preview", ThinkingLevel.HIGH
    );

    private static final Pattern MODEL_ID_PATTERN = Pattern.compile("^[a-zA-Z0-9._-]+$");
    private static final Pattern CODE_BLOCK_PATTERN = Pattern.compile("```[^\\n]*");
    private static final Pattern HEADER_PATTERN = Pattern.compile("(?m)^#{1,6}\\s+(.*)");
    private static final Pattern BOLD_PATTERN = Pattern.compile("\\*\\*(.*?)\\*\\*");
    private static final Pattern ITALIC_ASTERISK_PATTERN = Pattern.compile("\\*(.*?)\\*");
    private static final Pattern ITALIC_UNDERSCORE_PATTERN = Pattern.compile("(?<!\\w)_(.*?)_(?!\\w)");
    private static final Pattern INLINE_CODE_PATTERN = Pattern.compile("`(.*?)`");
    private static final Pattern BULLET_PATTERN = Pattern.compile("(?m)^\\s*[\\-*]\\s+");

    private static final String SYSTEM_INSTRUCTION = """
            You are a helpful Minecraft assistant inside the game chat. \
            Keep your answers short and concise. \
            Do NOT use emojis, icons, or images. \
            Do NOT use complex Unicode symbols (like mathematical symbols). \
            The game chat only supports standard text. \
            Avoid using complex markdown. \
            Always answer in the same language as the user's prompt.""";

    private static final JsonObject SYSTEM_INSTRUCTION_OBJECT = buildSystemInstruction();
    private static final JsonArray SAFETY_SETTINGS = buildSafetySettings();

    private static final HttpClient HTTP_CLIENT = HttpClient.newBuilder()
            .connectTimeout(CONNECT_TIMEOUT)
            .build();

    // All reads and mutations must synchronize on conversationHistory to preserve paired user/model turns.
    private static final List<JsonObject> conversationHistory = new ArrayList<>();

    public static CompletableFuture<GeminiResponse> askGemini(
            String question, String apiKey, String modelId, ThinkingLevel thinkingLevel) {
        if (modelId == null || !MODEL_ID_PATTERN.matcher(modelId).matches()) {
            AskGeminiClient.LOGGER.warn("Rejected invalid model ID: '{}'", modelId);
            return CompletableFuture.completedFuture(
                    new GeminiResponse(Status.ERROR, "Error: Invalid model ID."));
        }

        long requestId = REQUEST_COUNTER.incrementAndGet();
        long startNanos = System.nanoTime();
        String endpointUrl = API_BASE_URL + modelId + ":generateContent";

        JsonObject userMessage = createMessage("user", question);
        JsonArray contents = appendUserMessageAndSnapshot(userMessage);
        ThinkingLevel effectiveLevel = resolveThinkingLevel(modelId, thinkingLevel);
        int maxOutputTokens = (effectiveLevel != null) ? effectiveLevel.maxOutputTokens() : DEFAULT_MAX_OUTPUT_TOKENS;
        JsonObject jsonBody = buildRequestBody(contents, effectiveLevel, maxOutputTokens);
        String payload = jsonBody.toString();

        AskGeminiClient.LOGGER.debug(
                "[Request #{}] POST {} | model={} | thinking={} (requested={}) | maxOutputTokens={} | historyMessages={} | payloadChars={}",
                requestId,
                endpointUrl,
                modelId,
                (effectiveLevel != null) ? effectiveLevel.apiValue() : "default",
                (thinkingLevel != null) ? thinkingLevel.configName() : "auto",
                maxOutputTokens,
                contents.size(),
                payload.length());

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(endpointUrl))
                .timeout(REQUEST_TIMEOUT)
                .header("Content-Type", "application/json")
                .header("x-goog-api-key", apiKey)
                .POST(HttpRequest.BodyPublishers.ofString(payload))
                .build();

        return HTTP_CLIENT.sendAsync(request, HttpResponse.BodyHandlers.ofString())
                .thenApply(response -> {
                    long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
                    int status = response.statusCode();
                    String body = response.body();
                    AskGeminiClient.LOGGER.debug(
                            "[Request #{}] HTTP {} ({}) in {} ms | responseChars={}",
                            requestId, status, response.version(), elapsedMs, body.length());

                    if (status == 200) {
                        return handleSuccessResponse(requestId, body, userMessage);
                    }
                    rollbackHistory(userMessage);
                    AskGeminiClient.LOGGER.warn(
                            "[Request #{}] Error response HTTP {}: {}",
                            requestId, status, truncateForLog(body));
                    return handleErrorResponse(status, body, modelId);
                })
                .exceptionally(e -> {
                    long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
                    rollbackHistory(userMessage);
                    Throwable cause = (e.getCause() != null) ? e.getCause() : e;
                    AskGeminiClient.LOGGER.error(
                            "[Request #{}] Request failed after {} ms ({}: {})",
                            requestId, elapsedMs, cause.getClass().getName(), cause.getMessage(), cause);
                    return new GeminiResponse(Status.ERROR, "Connection Error: " + cause.getMessage());
                });
    }

    public static List<ThinkingLevel> getSupportedThinkingLevels(String modelId) {
        if (modelId == null) {
            return List.of();
        }
        return SUPPORTED_THINKING_LEVELS.getOrDefault(modelId, List.of());
    }

    public static ThinkingLevel resolveThinkingLevel(String modelId, ThinkingLevel requested) {
        if (requested == null || requested == ThinkingLevel.AUTO) {
            return DEFAULT_THINKING_LEVELS.get(modelId);
        }

        List<ThinkingLevel> supported = getSupportedThinkingLevels(modelId);
        if (supported.isEmpty() || supported.contains(requested)) {
            return requested;
        }
        // Clamp unsupported extremes (e.g. minimal on Neon/Carbon or xhigh on Carbon/Flash-Lite).
        if (requested == ThinkingLevel.MINIMAL && supported.contains(ThinkingLevel.LOW)) {
            return ThinkingLevel.LOW;
        }
        if (requested == ThinkingLevel.XHIGH && supported.contains(ThinkingLevel.HIGH)) {
            return ThinkingLevel.HIGH;
        }
        return DEFAULT_THINKING_LEVELS.get(modelId);
    }

    public static void clearHistory() {
        synchronized (conversationHistory) {
            conversationHistory.clear();
        }
    }

    private static JsonArray appendUserMessageAndSnapshot(JsonObject userMessage) {
        JsonArray contents = new JsonArray();
        synchronized (conversationHistory) {
            conversationHistory.add(userMessage);
            while (conversationHistory.size() > MAX_HISTORY_SIZE) {
                conversationHistory.removeFirst();
                if (!conversationHistory.isEmpty()) {
                    conversationHistory.removeFirst();
                }
            }
            for (JsonObject msg : conversationHistory) {
                contents.add(msg);
            }
        }
        return contents;
    }

    private static void rollbackHistory(JsonObject userMessage) {
        synchronized (conversationHistory) {
            int index = conversationHistory.lastIndexOf(userMessage);
            if (index >= 0) {
                conversationHistory.remove(index);
            }
        }
    }

    private static JsonObject buildRequestBody(JsonArray contents, ThinkingLevel effectiveLevel, int maxOutputTokens) {
        JsonObject jsonBody = new JsonObject();
        jsonBody.add("system_instruction", SYSTEM_INSTRUCTION_OBJECT);
        jsonBody.add("contents", contents);
        jsonBody.add("safetySettings", SAFETY_SETTINGS);

        JsonObject generationConfig = new JsonObject();
        // maxOutputTokens includes thinking tokens on Gemini 3/4, so scale it with reasoning depth.
        generationConfig.addProperty("maxOutputTokens", maxOutputTokens);

        if (effectiveLevel != null && effectiveLevel.apiValue() != null) {
            JsonObject thinkingConfig = new JsonObject();
            thinkingConfig.addProperty("thinkingLevel", effectiveLevel.apiValue());
            generationConfig.add("thinkingConfig", thinkingConfig);
        }

        jsonBody.add("generationConfig", generationConfig);
        return jsonBody;
    }

    private static GeminiResponse handleSuccessResponse(long requestId, String body, JsonObject userMessage) {
        try {
            JsonObject responseJson = JsonParser.parseString(body).getAsJsonObject();

            if (!responseJson.has("candidates") || responseJson.getAsJsonArray("candidates").isEmpty()) {
                rollbackHistory(userMessage);
                AskGeminiClient.LOGGER.warn("[Request #{}] Empty candidates in response: {}", requestId, truncateForLog(body));
                return new GeminiResponse(Status.ERROR, "Error: No response from AI.");
            }

            JsonObject candidate = responseJson.getAsJsonArray("candidates").get(0).getAsJsonObject();
            String finishReason = candidate.has("finishReason")
                    ? candidate.get("finishReason").getAsString()
                    : "UNKNOWN";

            if (!candidate.has("content")) {
                rollbackHistory(userMessage);
                AskGeminiClient.LOGGER.warn("[Request #{}] Candidate blocked (finishReason={}): {}",
                        requestId, finishReason, truncateForLog(body));
                return new GeminiResponse(Status.ERROR, "Error: Message blocked (" + finishReason + ")");
            }

            JsonObject contentObj = candidate.getAsJsonObject("content");
            synchronized (conversationHistory) {
                conversationHistory.add(contentObj);
            }

            String visualText = extractTextForDisplay(contentObj);
            logUsageMetadata(requestId, finishReason, responseJson, visualText.length());
            return new GeminiResponse(Status.OK, convertMarkdownToMinecraft(visualText));
        } catch (Exception e) {
            rollbackHistory(userMessage);
            AskGeminiClient.LOGGER.error("[Request #{}] Failed to parse AI response: {}", requestId, truncateForLog(body), e);
            return new GeminiResponse(Status.ERROR, "Error parsing AI response: " + e.getMessage());
        }
    }

    private static void logUsageMetadata(long requestId, String finishReason, JsonObject responseJson, int outputChars) {
        if (responseJson.has("usageMetadata") && responseJson.get("usageMetadata").isJsonObject()) {
            JsonObject usage = responseJson.getAsJsonObject("usageMetadata");
            AskGeminiClient.LOGGER.debug(
                    "[Request #{}] Completed | finishReason={} | outputChars={} | usage={}",
                    requestId, finishReason, outputChars, usage);
        } else {
            AskGeminiClient.LOGGER.debug(
                    "[Request #{}] Completed | finishReason={} | outputChars={}",
                    requestId, finishReason, outputChars);
        }
    }

    private static String truncateForLog(String text) {
        if (text == null) {
            return "";
        }
        String singleLine = text.replace('\r', ' ').replace('\n', ' ').trim();
        if (singleLine.length() <= MAX_LOG_BODY_CHARS) {
            return singleLine;
        }
        return singleLine.substring(0, MAX_LOG_BODY_CHARS) + "...";
    }

    private static GeminiResponse handleErrorResponse(int status, String body, String modelId) {
        if (status == 400) {
            return new GeminiResponse(Status.ERROR, "Invalid API Key or Bad Request.");
        }
        if (status == 429) {
            if (isPaidTierZeroQuotaError(body, modelId)) {
                return new GeminiResponse(Status.ERROR,
                        "This model requires a Paid API Key (Free tier not supported).");
            }
            return new GeminiResponse(Status.RATE_LIMITED, "Too many requests (Quota exceeded). Wait a bit.");
        }
        if (status >= 500) {
            return new GeminiResponse(Status.ERROR, "Gemini unavailable. Try again later.");
        }
        return new GeminiResponse(Status.ERROR, "API Error (" + status + ")");
    }

    private static boolean isPaidTierZeroQuotaError(String body, String modelId) {
        if (!requiresPaidApiKey(modelId)) {
            return false;
        }
        try {
            // Paid-only models (Carbon, Neon, Pro) return HTTP 429 with "limit: 0" on free-tier keys.
            JsonObject errorJson = JsonParser.parseString(body).getAsJsonObject();
            if (errorJson.has("error") && errorJson.get("error").isJsonObject()) {
                JsonObject errorObj = errorJson.getAsJsonObject("error");
                if (errorObj.has("message") && errorObj.get("message").isJsonPrimitive()) {
                    return errorObj.get("message").getAsString().contains("limit: 0");
                }
            }
        } catch (Exception ignored) {
            // Fall back to generic rate-limit message if the error payload cannot be parsed.
        }
        return false;
    }

    private static boolean requiresPaidApiKey(String modelId) {
        return modelId.equals("gemini-4-neon")
                || modelId.equals("gemini-4-carbon")
                || modelId.contains("pro");
    }

    private static JsonObject buildSystemInstruction() {
        JsonObject systemInstruction = new JsonObject();
        JsonObject part = new JsonObject();
        part.addProperty("text", SYSTEM_INSTRUCTION);
        JsonArray parts = new JsonArray();
        parts.add(part);
        systemInstruction.add("parts", parts);
        return systemInstruction;
    }

    private static JsonArray buildSafetySettings() {
        // Avoid false positives from game vocabulary (e.g. kill, TNT, explode).
        JsonArray safetySettings = new JsonArray();
        safetySettings.add(createSafetySetting("HARM_CATEGORY_HARASSMENT", "BLOCK_NONE"));
        safetySettings.add(createSafetySetting("HARM_CATEGORY_HATE_SPEECH", "BLOCK_NONE"));
        safetySettings.add(createSafetySetting("HARM_CATEGORY_SEXUALLY_EXPLICIT", "BLOCK_NONE"));
        safetySettings.add(createSafetySetting("HARM_CATEGORY_DANGEROUS_CONTENT", "BLOCK_NONE"));
        return safetySettings;
    }

    private static JsonObject createSafetySetting(String category, String threshold) {
        JsonObject setting = new JsonObject();
        setting.addProperty("category", category);
        setting.addProperty("threshold", threshold);
        return setting;
    }

    private static JsonObject createMessage(String role, String text) {
        JsonObject message = new JsonObject();
        message.addProperty("role", role);
        JsonArray parts = new JsonArray();
        JsonObject part = new JsonObject();
        part.addProperty("text", text);
        parts.add(part);
        message.add("parts", parts);
        return message;
    }

    private static String extractTextForDisplay(JsonObject content) {
        StringBuilder sb = new StringBuilder();
        if (content.has("parts") && content.get("parts").isJsonArray()) {
            JsonArray parts = content.getAsJsonArray("parts");
            for (JsonElement element : parts) {
                if (!element.isJsonObject()) {
                    continue;
                }
                JsonObject part = element.getAsJsonObject();
                // Skip internal reasoning parts returned by thinking-enabled models.
                if (part.has("thought") && part.get("thought").isJsonPrimitive() && part.get("thought").getAsBoolean()) {
                    continue;
                }
                if (part.has("text") && part.get("text").isJsonPrimitive()) {
                    sb.append(part.get("text").getAsString());
                }
            }
        }
        return sb.toString();
    }

    private static String convertMarkdownToMinecraft(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }

        text = CODE_BLOCK_PATTERN.matcher(text).replaceAll("");
        text = HEADER_PATTERN.matcher(text).replaceAll("§n§l$1§r");
        text = BOLD_PATTERN.matcher(text).replaceAll("§l$1§r");
        text = ITALIC_ASTERISK_PATTERN.matcher(text).replaceAll("§o$1§r");
        text = ITALIC_UNDERSCORE_PATTERN.matcher(text).replaceAll("§o$1§r");
        text = INLINE_CODE_PATTERN.matcher(text).replaceAll("§7$1§r");
        text = BULLET_PATTERN.matcher(text).replaceAll("• ");

        return text.trim();
    }
}
