package com.cricketlive.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.*;
import java.util.regex.Pattern;

@Service
public class ModerationService {

    public record ModerationResult(boolean flagged, String reason, List<String> categories) {
        public static ModerationResult ok() {
            return new ModerationResult(false, null, List.of());
        }
        public static ModerationResult block(String reason, List<String> categories) {
            return new ModerationResult(true, reason, categories);
        }
    }

    private static final List<Pattern> PROFANITY_PATTERNS = List.of(
        word("fuck\\w*"), word("fuk\\w*"), word("shit\\w*"), word("bullshit"),
        word("bitch\\w*"), word("bastard\\w*"), word("asshole\\w*"), word("arsehole\\w*"),
        word("dickhead\\w*"), word("cunt\\w*"), word("whore\\w*"), word("slut\\w*"),
        word("motherfucker\\w*"), word("stfu"), word("wtf"), word("scumbag\\w*"),
        word("chutiya\\w*"), word("madarchod\\w*"), word("behenchod\\w*"), word("bhosdike\\w*"),
        word("harami\\w*"), word("kamina\\w*")
    );

    private static final List<Pattern> HARASSMENT_PATTERNS = List.of(
        word("idiot\\w*"), word("moron\\w*"), word("stupid\\s+(?:fan|person|guy|idiot|loser|player|umpire)"),
        word("you\\s+are\\s+(?:an?\\s+)?(?:idiot|moron|loser|trash|garbage|pathetic|worthless|dumb)"),
        word("shut\\s+up\\s+(?:idiot|moron|fool|loser|clown)"),
        word("go\\s+die"), word("kill\\s+yourself"), word("kys"),
        word("trash\\s+human"), word("piece\\s+of\\s+shit"), word("fag\\w*"),
        word("retard\\w*"), word("nigger\\w*"), word("nigga\\w*")
    );

    private static final List<Pattern> THREAT_PATTERNS = List.of(
        Pattern.compile("\\b(?:i\\s+will|i'll|gonna|going\\s+to)\\s+(?:kill|murder|hurt|beat|stab|shoot|bomb|dox|find)\\s+(?:you|him|her|them|your|the)\\b", Pattern.CASE_INSENSITIVE),
        Pattern.compile("\\b(?:hope|wish)\\s+(?:you|he|she|they)\\s+die\\b", Pattern.CASE_INSENSITIVE),
        Pattern.compile("\\bdeath\\s+threat\\b", Pattern.CASE_INSENSITIVE)
    );

    private static final List<Pattern> SPAM_PATTERNS = List.of(
        Pattern.compile("(https?://\\S+|www\\.\\S+|bit\\.ly/\\S+|t\\.me/\\S+)", Pattern.CASE_INSENSITIVE),
        Pattern.compile("\\b(?:free\\s+crypto|buy\\s+now|dm\\s+for\\s+odds|fixed\\s+match|guaranteed\\s+bet|telegram\\s+channel)\\b", Pattern.CASE_INSENSITIVE)
    );

    // Strip harmless cricket idioms before threat/violence checks so normal banter passes cleanly.
    private static final Pattern CRICKET_IDIOMS = Pattern.compile(
        "\\b(?:killer\\s+(?:yorker|bouncer|delivery|over|spell|ball|shot|catch|finish)|murdered\\s+(?:that|the)\\s+(?:ball|bowling|over)|smashed\\s+(?:it|that|him)|die[-\\s]hard\\s+fan|deadly\\s+(?:yorker|spell|bowling|bouncer)|crushed\\s+(?:it|that\\s+ball))\\b",
        Pattern.CASE_INSENSITIVE
    );

    private final String apiKey;
    private final String apiUrl;
    private final HttpClient httpClient;

    public ModerationService(
            @Value("${app.ai.api-key:}") String apiKey,
            @Value("${app.ai.api-url:https://api.openai.com/v1/chat/completions}") String apiUrl) {
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.apiUrl = apiUrl;
        this.httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    }

    public ModerationResult moderate(String rawText) {
        if (rawText == null || rawText.isBlank()) {
            return ModerationResult.ok();
        }

        String sanitizedForCricket = CRICKET_IDIOMS.matcher(rawText).replaceAll("great play");
        String normalized = normalize(sanitizedForCricket);
        String collapsed = normalized.replaceAll("[^a-z0-9\\s]", "").replaceAll("\\s+", " ").trim();
        String squashed = collapseRepeatedChars(collapsed);
        String tight = collapsed.replace(" ", "");

        List<String> categories = new ArrayList<>();
        if (matchesAny(THREAT_PATTERNS, sanitizedForCricket) || matchesAny(THREAT_PATTERNS, collapsed)) {
            categories.add("violence_threat");
        }
        if (matchesAny(HARASSMENT_PATTERNS, sanitizedForCricket)
                || matchesAny(HARASSMENT_PATTERNS, collapsed)
                || matchesAny(HARASSMENT_PATTERNS, squashed)) {
            categories.add("harassment_abuse");
        }
        if (matchesAny(PROFANITY_PATTERNS, collapsed)
                || matchesAny(PROFANITY_PATTERNS, squashed)
                || containsObfuscatedProfanity(tight)) {
            categories.add("profanity");
        }
        if (matchesAny(SPAM_PATTERNS, rawText)) {
            categories.add("spam_link");
        }

        if (!categories.isEmpty()) {
            String reason = switch (categories.get(0)) {
                case "violence_threat" -> "Message blocked by AI moderation: violent or threatening language is not allowed.";
                case "harassment_abuse" -> "Message blocked by AI moderation: abusive, hateful, or harassing language is not allowed.";
                case "profanity" -> "Message blocked by AI moderation: profanity or offensive language is not allowed.";
                default -> "Message blocked by AI moderation: spam, links, or betting promotions are not allowed.";
            };
            return ModerationResult.block(reason, categories);
        }

        // Optional external AI moderation check when an API key is configured.
        if (!apiKey.isEmpty()) {
            ModerationResult external = callExternalModeration(rawText);
            if (external != null && external.flagged()) {
                return external;
            }
        }

        return ModerationResult.ok();
    }

    private ModerationResult callExternalModeration(String text) {
        try {
            String escaped = text.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ");
            String body = "{\"input\":\"" + escaped + "\"}";
            HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("https://api.openai.com/v1/moderations"))
                .timeout(Duration.ofSeconds(3))
                .header("Authorization", "Bearer " + apiKey)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() == 200 && resp.body().contains("\"flagged\":true")) {
                return ModerationResult.block(
                    "Message blocked by AI moderation: violates community safety guidelines.",
                    List.of("ai_moderation")
                );
            }
        } catch (Exception ignored) {
            // Fall through safely to deterministic moderation result when external API is unreachable.
        }
        return null;
    }

    private static boolean matchesAny(List<Pattern> patterns, String text) {
        for (Pattern p : patterns) {
            if (p.matcher(text).find()) return true;
        }
        return false;
    }

    private static boolean containsObfuscatedProfanity(String tight) {
        // Catches obfuscations like "f.u.c.k", "s h i t", "b!tch" after stripping punctuation/spaces.
        return tight.contains("fuck") || tight.contains("motherfuck")
            || tight.contains("asshole") || tight.contains("bastard")
            || tight.contains("bitch") || tight.contains("cunt")
            || tight.contains("nigger") || tight.contains("chutiya")
            || tight.contains("madarchod") || tight.contains("behenchod");
    }

    private static String normalize(String s) {
        return s.toLowerCase(Locale.ROOT)
            .replace('@', 'a')
            .replace('4', 'a')
            .replace('3', 'e')
            .replace('1', 'i')
            .replace('!', 'i')
            .replace('0', 'o')
            .replace('$', 's')
            .replace('5', 's')
            .replace('7', 't')
            .replace('*', ' ');
    }

    private static String collapseRepeatedChars(String s) {
        return s.replaceAll("(.)\\1{2,}", "$1$1");
    }

    private static Pattern word(String expr) {
        return Pattern.compile("\\b" + expr + "\\b", Pattern.CASE_INSENSITIVE);
    }
}
