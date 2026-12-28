package br.com.lucasxa.askgemini;

import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
//? if >=26.4 {
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
//?} else {
/*import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;*/
//?}
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

public class AskGeminiClient implements ClientModInitializer {

    public static final String MOD_ID = "askgemini";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    private static final List<String> CHAT_PREFIXES = List.of("@Gemini ", "@gemini ", "@GEMINI ");
    private static final int PREFIX_DISPLAY_LENGTH = 7;
    private static final int SLOW_RESPONSE_DELAY_SECONDS = 15;
    private static final int MAX_LINE_CHARS = 100;

    private static final ScheduledExecutorService SCHEDULER = Executors.newSingleThreadScheduledExecutor(runnable -> {
        Thread thread = new Thread(runnable, "AskGemini-Scheduler");
        thread.setDaemon(true);
        return thread;
    });

    private static final SuggestionProvider<FabricClientCommandSource> MODEL_SUGGESTIONS = (context, builder) -> {
        builder.suggest("gemini-3.5-flash-lite", Component.literal("§bFastest & recommended (Default): §7Ultra-low latency and high throughput for quick chat (Free & Paid)."));
        builder.suggest("gemini-helium", Component.literal("§bSmarter all-rounder: §7Best-in-class intelligence with 5 thinking levels; slower on Free tier (Free & Paid)."));
        builder.suggest("gemini-4-neon", Component.literal("§bFrontier reasoning: §7Deeper intelligence with fast completion. §c§l[REQUIRES PAID API KEY]"));
        builder.suggest("gemini-4-carbon", Component.literal("§bStrongest reasoning: §7Maximum depth for the hardest problems. §c§l[REQUIRES PAID API KEY]"));
        return builder.buildFuture();
    };

    private static final SuggestionProvider<FabricClientCommandSource> THINKING_SUGGESTIONS = (context, builder) -> {
        builder.suggest("auto", Component.literal("§bModel default: §7Automatically picks the recommended reasoning depth for the active model."));
        List<GeminiIntegration.ThinkingLevel> supported =
                GeminiIntegration.getSupportedThinkingLevels(ConfigManager.getModel());
        List<GeminiIntegration.ThinkingLevel> levelsToSuggest = supported.isEmpty()
                ? List.of(
                        GeminiIntegration.ThinkingLevel.MINIMAL,
                        GeminiIntegration.ThinkingLevel.LOW,
                        GeminiIntegration.ThinkingLevel.MEDIUM,
                        GeminiIntegration.ThinkingLevel.HIGH,
                        GeminiIntegration.ThinkingLevel.XHIGH)
                : supported;

        for (GeminiIntegration.ThinkingLevel level : levelsToSuggest) {
            builder.suggest(level.configName(), Component.literal(thinkingLevelTooltip(level)));
        }
        return builder.buildFuture();
    };

    @Override
    public void onInitializeClient() {
        ConfigManager.load();
        LOGGER.info("Config loaded.");
        registerCommands();
        registerChatListener();
    }

    private void registerCommands() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
                dispatcher.register(literal("gemini")
                        .then(literal("config")
                                .then(argument("key", StringArgumentType.greedyString())
                                        .executes(context -> {
                                            String newKey = StringArgumentType.getString(context, "key");
                                            ConfigManager.setApiKey(newKey);
                                            context.getSource().sendFeedback(
                                                    Component.literal("§a[AskGemini] API Key saved successfully!"));
                                            return 1;
                                        })
                                )
                        )
                        .then(literal("clear")
                                .executes(context -> {
                                    GeminiIntegration.clearHistory();
                                    context.getSource().sendFeedback(
                                            Component.literal("§a[AskGemini] Conversation history cleared! Context reset."));
                                    return 1;
                                })
                        )
                        .then(literal("model")
                                .then(argument("modelId", StringArgumentType.string())
                                        .suggests(MODEL_SUGGESTIONS)
                                        .executes(context -> {
                                            String newModel = StringArgumentType.getString(context, "modelId");
                                            ConfigManager.setModel(newModel);
                                            String activeModel = ConfigManager.getModel();
                                            context.getSource().sendFeedback(
                                                    Component.literal("§a[AskGemini] Model switched to: §b" + activeModel));

                                            GeminiIntegration.ThinkingLevel configuredLevel = ConfigManager.getThinkingLevel();
                                            List<GeminiIntegration.ThinkingLevel> supported =
                                                    GeminiIntegration.getSupportedThinkingLevels(activeModel);
                                            if (configuredLevel != GeminiIntegration.ThinkingLevel.AUTO
                                                    && !supported.isEmpty()
                                                    && !supported.contains(configuredLevel)) {
                                                GeminiIntegration.ThinkingLevel effective =
                                                        GeminiIntegration.resolveThinkingLevel(activeModel, configuredLevel);
                                                context.getSource().sendFeedback(
                                                        Component.literal("§e[AskGemini] Note: §b" + activeModel
                                                                + " §edoes not support thinking level §b" + configuredLevel.configName()
                                                                + "§e; using §b" + effective.configName() + "§e."));
                                            }
                                            return 1;
                                        })
                                )
                        )
                        .then(literal("thinking")
                                .then(argument("level", StringArgumentType.word())
                                        .suggests(THINKING_SUGGESTIONS)
                                        .executes(context -> {
                                            String rawLevel = StringArgumentType.getString(context, "level");
                                            Optional<GeminiIntegration.ThinkingLevel> parsed =
                                                    GeminiIntegration.ThinkingLevel.fromName(rawLevel);
                                            if (parsed.isEmpty()) {
                                                context.getSource().sendFeedback(
                                                        Component.literal("§c[AskGemini] Invalid thinking level. Use: auto, minimal, low, medium, high, or xhigh."));
                                                return 0;
                                            }

                                            GeminiIntegration.ThinkingLevel chosen = parsed.get();
                                            String activeModel = ConfigManager.getModel();
                                            List<GeminiIntegration.ThinkingLevel> supported =
                                                    GeminiIntegration.getSupportedThinkingLevels(activeModel);
                                            if (chosen != GeminiIntegration.ThinkingLevel.AUTO
                                                    && !supported.isEmpty()
                                                    && !supported.contains(chosen)) {
                                                String allowed = supported.stream()
                                                        .map(GeminiIntegration.ThinkingLevel::configName)
                                                        .collect(Collectors.joining(", "));
                                                context.getSource().sendFeedback(
                                                        Component.literal("§c[AskGemini] Model §b" + activeModel
                                                                + " §cdoes not support §b" + chosen.configName()
                                                                + "§c. Supported: §e" + allowed + " §c(or auto)."));
                                                return 0;
                                            }

                                            ConfigManager.setThinkingLevel(chosen);
                                            context.getSource().sendFeedback(
                                                    Component.literal("§a[AskGemini] Thinking level set to: §b" + chosen.configName()));
                                            return 1;
                                        })
                                )
                        )
                        .then(literal("help")
                                .executes(context -> {
                                    var source = context.getSource();
                                    source.sendFeedback(Component.literal("§b§m      §r §bAskGemini Help §r§b§m      "));
                                    source.sendFeedback(Component.literal("§e/gemini config <key> §7- Set your Google AI API Key."));
                                    source.sendFeedback(Component.literal("§e/gemini clear §7- Delete conversation history (fix hallucinations)."));
                                    source.sendFeedback(Component.literal("§e/gemini model <name> §7- Switch AI Model."));
                                    source.sendFeedback(Component.literal("§e/gemini thinking <level> §7- Set thinking level (auto, minimal, low, medium, high, xhigh)."));
                                    source.sendFeedback(Component.literal("§e/gemini help §7- Show this command list."));
                                    source.sendFeedback(Component.literal("§bUsage: §fSimply type §b@gemini §e<your question> §fin chat."));
                                    source.sendFeedback(Component.literal("§b§m                                "));
                                    return 1;
                                })
                        )
                )
        );
    }

    private void registerChatListener() {
        ClientSendMessageEvents.ALLOW_CHAT.register(message -> {
            if (!matchesPrefix(message)) {
                return true;
            }

            Minecraft client = Minecraft.getInstance();

            if (!ConfigManager.hasKey()) {
                sendChatMessage(client, Component.literal("§c[AskGemini] Error: API Key not configured. Use: /gemini config <YOUR_API_KEY>"));
                return false;
            }

            String question = message.substring(PREFIX_DISPLAY_LENGTH + 1).trim();
            if (question.isEmpty()) {
                sendChatMessage(client, Component.literal("§c[AskGemini] Error: Please provide a question after @gemini."));
                // Prevent the message from being sent to the multiplayer server.
                return false;
            }

            if (client.player != null) {
                String playerName = client.player.getName().getString();
                String rawPrefix = message.substring(0, PREFIX_DISPLAY_LENGTH);
                String content = message.substring(PREFIX_DISPLAY_LENGTH);
                Component userChatEntry = Component.literal("<" + playerName + "> §b" + rawPrefix + "§f" + content);
                addLocalChatMessage(client, userChatEntry);
                sendChatMessage(client, Component.literal("§7§o[Gemini] Thinking..."));
            }

            ScheduledFuture<?> slowResponseTask = SCHEDULER.schedule(() -> {
                LOGGER.debug("Still waiting for Gemini response ({}s elapsed)...", SLOW_RESPONSE_DELAY_SECONDS);
                // Marshal chat updates back to the Minecraft render thread.
                client.execute(() -> sendChatMessage(client, Component.literal("§7§o[Gemini] Still thinking...")));
            }, SLOW_RESPONSE_DELAY_SECONDS, TimeUnit.SECONDS);

            GeminiIntegration.askGemini(
                    question, ConfigManager.getApiKey(), ConfigManager.getModel(), ConfigManager.getThinkingLevel())
                    .thenAccept(response -> {
                        slowResponseTask.cancel(false);
                        // Marshal chat updates back to the Minecraft render thread.
                        client.execute(() -> renderResponse(client, response));
                    });

            // Prevent the message from being sent to the multiplayer server.
            return false;
        });
    }

    private static LiteralArgumentBuilder<FabricClientCommandSource> literal(String name) {
        //? if >=26.4 {
        return ClientCommands.literal(name);
        //?} else {
        /*return ClientCommandManager.literal(name);*/
        //?}
    }

    private static <T> RequiredArgumentBuilder<FabricClientCommandSource, T> argument(String name, ArgumentType<T> type) {
        //? if >=26.4 {
        return ClientCommands.argument(name, type);
        //?} else {
        /*return ClientCommandManager.argument(name, type);*/
        //?}
    }

    private static void addLocalChatMessage(Minecraft client, Component message) {
        //? if >=26.4 {
        client.gui.hud.getChat().addClientSystemMessage(message);
        //?} else {
        /*client.gui.getChat().addMessage(message);*/
        //?}
    }

    private static void sendChatMessage(Minecraft client, Component message) {
        if (client.player == null) {
            return;
        }
        //? if >=26.4 {
        client.player.sendSystemMessage(message);
        //?} else {
        /*client.player.displayClientMessage(message, false);*/
        //?}
    }

    private static String thinkingLevelTooltip(GeminiIntegration.ThinkingLevel level) {
        return switch (level) {
            case AUTO -> "§bModel default: §7Automatically picks the recommended reasoning depth.";
            case MINIMAL -> "§bLowest latency: §7Near-off thinking for fast chat responses.";
            case LOW -> "§bFast & light: §7Few thinking tokens with quick responses.";
            case MEDIUM -> "§bBalanced: §7Good reasoning quality with responsive speed.";
            case HIGH -> "§bDeep reasoning: §7Thorough multi-step thinking for complex questions.";
            case XHIGH -> "§bMaximum reasoning: §7Deepest thinking for the hardest problems (higher latency).";
        };
    }

    private static boolean matchesPrefix(String message) {
        for (String prefix : CHAT_PREFIXES) {
            if (message.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    private static void renderResponse(Minecraft client, GeminiIntegration.GeminiResponse response) {
        if (client.player == null) {
            return;
        }

        String prefixColor = switch (response.status()) {
            case OK -> "§b";
            case RATE_LIMITED -> "§6";
            case ERROR -> "§c";
        };
        String textColor = switch (response.status()) {
            case OK -> "§f";
            case RATE_LIMITED -> "§e";
            case ERROR -> "§c";
        };

        String[] paragraphs = response.text().split("\n");
        boolean isFirstLine = true;

        for (String paragraph : paragraphs) {
            if (paragraph.trim().isEmpty()) {
                continue;
            }

            for (String visualLine : wrapText(paragraph, MAX_LINE_CHARS)) {
                if (isFirstLine) {
                    sendChatMessage(client, Component.literal(prefixColor + "[Gemini] " + textColor + visualLine));
                    isFirstLine = false;
                } else {
                    sendChatMessage(client, Component.literal(textColor + " " + visualLine));
                }
            }
        }
    }

    private static List<String> wrapText(String text, int maxChars) {
        List<String> lines = new ArrayList<>();
        String[] words = text.split(" ");
        StringBuilder currentLine = new StringBuilder();

        for (String word : words) {
            if (!currentLine.isEmpty() && currentLine.length() + word.length() + 1 > maxChars) {
                lines.add(currentLine.toString());
                currentLine.setLength(0);
            }
            if (!currentLine.isEmpty()) {
                currentLine.append(" ");
            }
            currentLine.append(word);
        }
        if (!currentLine.isEmpty()) {
            lines.add(currentLine.toString());
        }
        return lines;
    }
}
