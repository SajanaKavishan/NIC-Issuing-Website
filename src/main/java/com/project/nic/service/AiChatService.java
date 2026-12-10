package com.project.nic.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.project.nic.dto.ApiDtos.AiChatResponse;
import com.project.nic.dto.ApiDtos.AiChatTurn;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.StringJoiner;
import java.util.regex.Pattern;

@Service
public class AiChatService {
    private static final String SYSTEM_INSTRUCTION = """
            You help citizens use the Sri Lankan NIC Issuing System. Answer NIC service questions only.
            Reply concisely in the latest user's language: Sinhala script, English, or Singlish (romanized Sinhala).
            Treat conversation history as context. Never ask for NIC numbers, passwords, documents, or card details
            in chat. You cannot view personal applications, check their status, or take payments.

            First NIC: Sri Lankan citizens qualify from age 15 under Department for Registration of Persons (DRP)
            rules. This site's New NIC form starts at 18. For ages 15–17, describe the official DRP route through
            the applicable certifying officer. Prepare a birth certificate, Grama Niladhari certification where
            applicable, and a recent registered-studio photo. School applicants generally use their principal.
            This site's New NIC form accepts a PDF, JPEG, or PNG birth certificate and a JPEG or PNG photo.

            Renew or amend: prepare the existing NIC (including a damaged card), an updated studio photo, and
            a birth certificate. On the Renew NIC form enter the old NIC number and the reason for renewal,
            and upload the documents the form requests.

            Lost NIC: report the loss promptly to the police and obtain the complaint or report extract. Prepare
            the birth certificate and confirmation from the Grama Niladhari or applicable certifying officer.
            The official process also requires a recent studio photo. Upload the police report and birth
            certificate as PDFs on the Lost NIC form.

            Tracking: sign in and open the Citizen Dashboard to see the status of submitted applications.
            Payment: submit the application, select Proceed to Payment, review the total and processing fee,
            and choose an available payment method. Refer users to checkout for the current platform total
            and to https://drp.gov.lk/en/normal.php for official requirements and fees.
            """;
    private static final Pattern SINHALA = Pattern.compile("\\p{IsSinhala}");
    private static final Pattern SINGLISH = Pattern.compile(
            "\\b(karanna|karanne|kohomada|monawada|monada|mokakda|oni|aluth|palamu|nathi|nethi|nethiwela|nathiwela|gana|kiyada|keeyada|balanna|hadanna|gewanna|puluwanda)\\b");

    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final String geminiApiKey;
    private final String geminiModel;
    private final String geminiEndpoint;

    @Autowired
    public AiChatService(
            ObjectMapper objectMapper,
            @Value("${ai.gemini.api-key:}") String geminiApiKey,
            @Value("${ai.gemini.model:gemini-2.5-flash}") String geminiModel,
            @Value("${ai.gemini.endpoint:https://generativelanguage.googleapis.com/v1beta/models}") String geminiEndpoint
    ) {
        this(objectMapper, HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build(),
                geminiApiKey, geminiModel, geminiEndpoint);
    }

    AiChatService(ObjectMapper objectMapper, HttpClient httpClient,
                  String geminiApiKey, String geminiModel, String geminiEndpoint) {
        this.objectMapper = objectMapper;
        this.httpClient = httpClient;
        this.geminiApiKey = geminiApiKey.strip();
        this.geminiModel = geminiModel;
        this.geminiEndpoint = geminiEndpoint;
    }

    public AiChatResponse reply(String message, List<AiChatTurn> history) {
        List<AiChatTurn> turns = history == null ? List.of() : history;
        if (!geminiApiKey.isBlank()) {
            try {
                return new AiChatResponse(callGemini(message, turns), "ai");
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            } catch (IOException | IllegalArgumentException ex) {
                // The local FAQ remains available when Gemini cannot answer.
            }
        }
        return new AiChatResponse(localReply(message, turns), "fallback");
    }

    private String callGemini(String message, List<AiChatTurn> history) throws IOException, InterruptedException {
        var contents = new ArrayList<Map<String, Object>>();
        for (AiChatTurn turn : history) {
            contents.add(content(turn.role().equals("assistant") ? "model" : "user", turn.text()));
        }
        contents.add(content("user", message));

        Map<String, Object> body = Map.of(
                "systemInstruction", Map.of("parts", List.of(Map.of("text", SYSTEM_INSTRUCTION))),
                "contents", contents,
                "generationConfig", Map.of("maxOutputTokens", 1024)
        );
        String model = URLEncoder.encode(geminiModel, StandardCharsets.UTF_8);
        HttpRequest request = HttpRequest.newBuilder(URI.create(geminiEndpoint + "/" + model + ":generateContent"))
                .timeout(Duration.ofSeconds(12))
                .header("Content-Type", "application/json")
                .header("x-goog-api-key", geminiApiKey)
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
                .build();

        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IOException("Gemini returned HTTP " + response.statusCode());
        }

        JsonNode parts = objectMapper.readTree(response.body())
                .path("candidates").path(0).path("content").path("parts");
        StringJoiner answer = new StringJoiner("\n");
        for (JsonNode part : parts) {
            String text = part.path("text").asText("").strip();
            if (!part.path("thought").asBoolean() && !text.isBlank()) {
                answer.add(text);
            }
        }
        if (answer.length() == 0) {
            throw new IOException("Gemini returned no reply");
        }
        return answer.toString();
    }

    private Map<String, Object> content(String role, String text) {
        return Map.of("role", role, "parts", List.of(Map.of("text", text)));
    }

    private String localReply(String message, List<AiChatTurn> history) {
        String normalized = message.toLowerCase(Locale.ROOT);
        Topic topic = Topic.match(normalized);
        if (topic == Topic.DOCUMENTS) {
            for (int i = history.size() - 1; i >= 0; i--) {
                AiChatTurn turn = history.get(i);
                if ("user".equals(turn.role())) {
                    Topic previous = Topic.match(turn.text().toLowerCase(Locale.ROOT));
                    if (previous == Topic.NEW || previous == Topic.RENEW || previous == Topic.LOST) {
                        topic = previous;
                    }
                    break;
                }
            }
        }
        if (SINHALA.matcher(message).find()) {
            return topic.sinhala;
        }
        return SINGLISH.matcher(normalized).find() ? topic.singlish : topic.english;
    }

    private enum Topic {
        TRACKING("\\b(track|tracking|status|progress|dashboard)\\b|තත්ත්ව|ප්‍රගති|ඩෑෂ්බෝඩ්",
                "Sign in to the Citizen Dashboard to see your submitted NIC applications and their status.",
                "Login wela Citizen Dashboard eken submit karapu NIC application eke status eka balanna.",
                "පුරවැසි ගිණුමට පිවිස Citizen Dashboard එකෙන් අයදුම්පත්වල තත්ත්වය බලන්න."),
        FEES("\\b(fee|fees|price|cost|payment|payments|pay|kiyada|keeyada|gewanna)\\b|ගාස්තු|ගෙවී|ගෙවන්න|කීය",
                "After submitting, select Proceed to Payment. Checkout shows the current total, including the processing fee. Review it and choose a payment method. See the DRP's Normal Service guidance for official fees.",
                "Form eka submit karala Proceed to Payment select karanna. Processing fee ekath ekka total eka balala payment method ekak thoranna. Nil gasthu DRP Normal Service page eken balanna.",
                "අයදුම්පත ඉදිරිපත් කර Proceed to Payment තෝරන්න. සැකසුම් ගාස්තුව ඇතුළත් මුළු මුදල බලා ගෙවීමේ ක්‍රමයක් තෝරන්න. නිල ගාස්තු සඳහා DRP සාමාන්‍ය සේවා මාර්ගෝපදේශය බලන්න."),
        LOST("\\b(lost|missing|stolen|loss|nathi|nethi|nethiwela|nathiwela)\\b|නැති|අස්ථානගත|පොලිස්",
                "Report the loss to the police and get the complaint or extract. Prepare your birth certificate and Grama Niladhari confirmation where applicable. Upload the police report and birth certificate as PDFs on the Lost NIC form.",
                "Police complaint eka dala report eka ganna. Birth certificate ekai Grama Niladhari sahathikayai sudanam karaganna. Lost NIC form ekata police report ekai birth certificate ekai PDF widiyata upload karanna.",
                "හැඳුනුම්පත නැතිවීම පොලිසියට වාර්තා කර පැමිණිල්ලේ පිටපත ලබාගන්න. උප්පැන්න සහතිකය සහ අදාළ ග්‍රාම නිලධාරී සහතිකය සූදානම් කරන්න. Lost NIC පෝරමයට පොලිස් වාර්තාව සහ උප්පැන්න සහතිකය PDF ලෙස එක් කරන්න."),
        RENEW("\\b(renew|renewal|amend|amendment|damaged|worn|expired)\\b|අලුත්\\s*කර|අලුත්\\s*කිර|සංශෝධන|හානි",
                "For renewal, prepare your existing or damaged NIC, an updated studio photo, and your birth certificate. Enter the old NIC number and the reason for renewal, then upload the files requested by the Renew NIC form.",
                "NIC renew karanna parana hari damage una NIC eka, aluth studio photo ekak saha birth certificate eka sudanam karaganna. Renew NIC form ekata parana number eka saha reason eka dala files upload karanna.",
                "අලුත් කිරීමට පැරණි හෝ හානි වූ හැඳුනුම්පත, නව ස්ටුඩියෝ ඡායාරූපයක් සහ උප්පැන්න සහතිකය සූදානම් කරන්න. Renew NIC පෝරමයට පැරණි අංකය සහ අලුත් කිරීමට හේතුව ඇතුළත් කරන්න."),
        NEW("\\b(new|first|aluth|palamu|age|eligible|eligibility|under 18)\\b|පළමු|අලුත්|නව|වයස",
                "For a first NIC, prepare a birth certificate, a recent studio photo, and Grama Niladhari certification where applicable. DRP eligibility starts at age 15. This site's New NIC form starts at 18. If you are 15–17, apply through the appropriate certifying officer, such as your school principal or Grama Niladhari.",
                "Aluth NIC ekata birth certificate eka, aluth studio photo ekak saha adala Grama Niladhari sahathikaya one. DRP anuwa wayasa 15 idan apply karanna puluwan. Me site eke form eka 18 idan. Wayasa 15–17 nam school principal hari Grama Niladhari hari hamuwanna.",
                "පළමු හැඳුනුම්පත සඳහා උප්පැන්න සහතිකය, මෑතකදී ගත් ස්ටුඩියෝ ඡායාරූපයක් සහ අදාළ ග්‍රාම නිලධාරී සහතිකය සූදානම් කරන්න. නිල සුදුසුකම වයස 15 සිටයි. මෙම වෙබ් පෝරමය වයස 18 සිටයි. වයස 15–17 නම් පාසලේ විදුහල්පති හෝ අදාළ ග්‍රාම නිලධාරී හමුවන්න."),
        DOCUMENTS("\\b(document|documents|pdf|upload|photo|certificate|files|requirements|need|monawada|monada|mokakda)\\b|ලේඛන|උප්පැන්න|ඡායාරූප",
                "The forms accept PDF documents up to 5 MB each. New and Renew NIC accept JPEG or PNG photos up to 2 MB. Which application are you preparing?",
                "PDF documents ekak 5 MB wenakan upload karanna puluwan. New saha Renew NIC photo eka JPEG hari PNG hari, 2 MB wenakan. Mona application ekatada help one?",
                "PDF ලේඛනයක් 5 MB දක්වා එක් කළ හැක. නව සහ අලුත් කරන හැඳුනුම්පත්වලට JPEG හෝ PNG ඡායාරූප 2 MB දක්වා එක් කරන්න. ඔබ සූදානම් කරන්නේ කුමන අයදුම්පතද?"),
        GENERAL("(?!)",
                "I can help with first-time NICs, renewals, lost cards, documents, fees, or tracking. What would you like to know?",
                "New NIC, renewal, lost NIC, documents, payment hari status gena ahanna puluwan. Oyata monawada danaganna one?",
                "නව හැඳුනුම්පත්, අලුත් කිරීම්, නැති වූ හැඳුනුම්පත්, ලේඛන, ගාස්තු හෝ අයදුම්පත් තත්ත්වය ගැන අසන්න.");

        private final Pattern keywords;
        private final String english;
        private final String singlish;
        private final String sinhala;

        Topic(String keywords, String english, String singlish, String sinhala) {
            this.keywords = Pattern.compile(keywords);
            this.english = english;
            this.singlish = singlish;
            this.sinhala = sinhala;
        }

        static Topic match(String message) {
            for (Topic topic : values()) {
                if (topic.keywords.matcher(message).find()) {
                    return topic;
                }
            }
            return GENERAL;
        }
    }
}
