package com.project.nic.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;

@Service
public class AiChatService {
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final String geminiApiKey;
    private final String geminiModel;
    private final String geminiEndpoint;

    public AiChatService(
            ObjectMapper objectMapper,
            @Value("${app.ai.gemini.api-key:}") String geminiApiKey,
            @Value("${app.ai.gemini.model:gemini-2.5-flash}") String geminiModel,
            @Value("${app.ai.gemini.endpoint:https://generativelanguage.googleapis.com/v1beta/models}") String geminiEndpoint
    ) {
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();
        this.geminiApiKey = geminiApiKey == null ? "" : geminiApiKey.trim();
        this.geminiModel = geminiModel;
        this.geminiEndpoint = geminiEndpoint;
    }

    public ChatAnswer reply(String message, String page) {
        if (geminiApiKey.isBlank()) {
            return new ChatAnswer(localNicReply(message), "local-faq", false);
        }

        try {
            return new ChatAnswer(callGemini(message, page), "gemini", true);
        } catch (Exception ex) {
            return new ChatAnswer(localNicReply(message), "local-faq", false);
        }
    }

    private String callGemini(String message, String page) throws Exception {
        String prompt = """
                You are an assistant for a Sri Lankan online NIC issuing system.
                Answer only questions about new NIC applications, NIC renewals, lost NIC requests,
                required documents, payments, application status, document/photo rules, and support.
                Reply in the same language style as the user: Sinhala, English, or Sinhala-English.
                Keep the answer short, practical, and friendly. If the question is outside NIC services,
                politely redirect the user to NIC-related help.
                Current page: %s
                User question: %s
                """.formatted(page == null || page.isBlank() ? "unknown" : page, message);

        Map<String, Object> body = Map.of(
                "contents", new Object[]{
                        Map.of("parts", new Object[]{Map.of("text", prompt)})
                }
        );

        String encodedModel = URLEncoder.encode(geminiModel, StandardCharsets.UTF_8);
        URI uri = URI.create("%s/%s:generateContent?key=%s".formatted(geminiEndpoint, encodedModel, geminiApiKey));
        HttpRequest request = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofSeconds(18))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
                .build();

        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IllegalStateException("Gemini request failed with status " + response.statusCode());
        }

        JsonNode root = objectMapper.readTree(response.body());
        JsonNode textNode = root.path("candidates").path(0).path("content").path("parts").path(0).path("text");
        String text = textNode.asText("").trim();
        if (text.isBlank()) {
            throw new IllegalStateException("Gemini returned an empty response");
        }
        return text;
    }

    private String localNicReply(String message) {
        String normalized = message == null ? "" : message.toLowerCase(Locale.ROOT);

        if (normalized.contains("new") || normalized.contains("aluth") || normalized.contains("පළමු") || normalized.contains("අලුත්")) {
            return "New NIC apply karanna birth certificate, passport size photo, address/contact details one. Form eka submit karala payment step ekata yanna.";
        }
        if (normalized.contains("renew") || normalized.contains("අලුත්") || normalized.contains("නවීකරණ")) {
            return "NIC renew karanna old NIC number, birthdate, address, reason for renewal, birth certificate/photo upload karanna.";
        }
        if (normalized.contains("lost") || normalized.contains("නැති") || normalized.contains("lost nic")) {
            return "Lost NIC request ekata NIC number, lost date, contact details, birth certificate saha police report upload karanna.";
        }
        if (normalized.contains("photo") || normalized.contains("image") || normalized.contains("ෆොටෝ")) {
            return "Photo eka clear JPEG/PNG file ekak wenna one. Face eka visible, front-facing, clean background, file size limit athule thiyenna.";
        }
        if (normalized.contains("payment") || normalized.contains("pay") || normalized.contains("ගෙව")) {
            return "Application submit kalata passe payment page ekata redirect wenawa. Payment complete unaama status tracking dashboard eken balanna puluwan.";
        }
        if (normalized.contains("status") || normalized.contains("track") || normalized.contains("තත්ව")) {
            return "Login wela dashboard ekata yanna. Oyage submitted NIC applications wala pending, processing, approved wage status pennanawa.";
        }
        if (normalized.contains("document") || normalized.contains("pdf") || normalized.contains("upload")) {
            return "Documents readable, correct type, saha size limit athule upload karanna. Birth certificate PDF ekak use karanna.";
        }

        return "Mata NIC application, renewal, lost NIC, documents, photo rules, payment, saha status tracking gena help karanna puluwan. Oyata mokakda danaganna one?";
    }

    public record ChatAnswer(String reply, String provider, boolean aiPowered) {
    }
}
