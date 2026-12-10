package com.project.nic.service;

import com.project.nic.model.ApplicationRiskEvidence;
import com.project.nic.repository.LostNicRepository;
import com.project.nic.repository.NewNicFormRepository;
import com.project.nic.repository.RenewNicRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.text.Normalizer;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.Period;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Service
public class AiFraudRiskService {
    private static final Duration RECENT_WINDOW = Duration.ofDays(30);
    private static final Duration REMOTE_BUDGET = Duration.ofSeconds(3);
    private static final String AI_MODEL = "isolation-forest-v1";
    private static final String LOCAL_MODEL = "local-rules-v1";
    private static final ZoneId COLOMBO = ZoneId.of("Asia/Colombo");

    private final NewNicFormRepository newRepository;
    private final RenewNicRepository renewRepository;
    private final LostNicRepository lostRepository;
    private final RestClient client;

    @Autowired
    public AiFraudRiskService(NewNicFormRepository newRepository, RenewNicRepository renewRepository,
                             LostNicRepository lostRepository, RestClient.Builder builder,
                             @Value("${ai.service.url:http://localhost:8000}") String serviceUrl) {
        this(newRepository, renewRepository, lostRepository,
                AiServiceRequests.client(builder, serviceUrl, Duration.ofSeconds(2)));
    }

    AiFraudRiskService(NewNicFormRepository newRepository, RenewNicRepository renewRepository,
                       LostNicRepository lostRepository, RestClient client) {
        this.newRepository = newRepository;
        this.renewRepository = renewRepository;
        this.lostRepository = lostRepository;
        this.client = client;
    }

    public RiskOverview overview() {
        Instant now = Instant.now();
        List<Application> applications = applications(LocalDate.ofInstant(now, COLOMBO));
        Map<String, Integer> contacts = new HashMap<>();
        Map<String, Integer> addresses = new HashMap<>();
        Map<Long, Integer> recentByUser = new HashMap<>();
        Instant cutoff = now.minus(RECENT_WINDOW);
        for (Application app : applications) {
            if (app.contact() != null) contacts.merge(app.contact(), 1, Integer::sum);
            if (app.address() != null) addresses.merge(app.address(), 1, Integer::sum);
            Instant submitted = app.evidence().getSubmittedAt();
            if (app.userId() != null && submitted != null && !submitted.isBefore(cutoff) && !submitted.isAfter(now)) {
                recentByUser.merge(app.userId(), 1, Integer::sum);
            }
        }

        List<Signals> signals = applications.stream().map(app -> new Signals(
                app.type(), app.age(), duplicates(contacts, app.contact()), duplicates(addresses, app.address()),
                recentByUser.getOrDefault(app.userId(), 0), app.evidence().getPhotoValid(), app.evidence().getOcrConfidence()
        )).toList();
        Map<Signals, Score> scores = new HashMap<>();
        String model = AI_MODEL;
        long startedAt = System.nanoTime();
        try {
            for (Signals item : signals) {
                if (System.nanoTime() - startedAt >= REMOTE_BUDGET.toNanos()) {
                    throw new RestClientException("Risk scoring budget exceeded");
                }
                scores.computeIfAbsent(item, this::remoteScore);
            }
        } catch (RestClientException ex) {
            model = LOCAL_MODEL;
            scores.clear();
            signals.forEach(item -> scores.computeIfAbsent(item, AiFraudRiskService::localScore));
        }

        List<ApplicationRisk> rows = new ArrayList<>();
        for (int i = 0; i < applications.size(); i++) {
            Application app = applications.get(i);
            Score score = scores.get(signals.get(i));
            rows.add(new ApplicationRisk(app.id(), app.type(), app.name(), app.status(),
                    score.riskScore(), score.riskLevel(), score.reasons()));
        }
        rows.sort(Comparator.comparingInt(ApplicationRisk::riskScore).reversed()
                .thenComparing(ApplicationRisk::type).thenComparing(ApplicationRisk::applicationId));
        var breakdown = new EnumMap<ApplicationType, RiskCounts>(ApplicationType.class);
        for (ApplicationType type : ApplicationType.values()) {
            breakdown.put(type, RiskCounts.of(rows.stream().filter(row -> row.type() == type).toList()));
        }
        return new RiskOverview(RiskCounts.of(rows), breakdown, rows, model);
    }

    private List<Application> applications(LocalDate today) {
        List<Application> rows = new ArrayList<>();
        newRepository.findAll().forEach(app -> rows.add(new Application(
                app.getId(), ApplicationType.NEW, app.getNameWithInitials(), app.getStatus(),
                contact(app.getContactNumber()), address(app.getAddress()), app.getUserId(),
                age(app.getBirthdate(), today, app.getAge()), app)));
        renewRepository.findAll().forEach(app -> rows.add(new Application(
                app.getId(), ApplicationType.RENEW, app.getName(), app.getStatus(),
                contact(app.getContactNumber()), address(app.getAddress()), app.getUserId(),
                age(app.getBirthdate(), today, null), app)));
        lostRepository.findAll().forEach(app -> rows.add(new Application(
                app.getId(), ApplicationType.LOST, app.getFullName(), app.getStatus(),
                contact(app.getContactNumber()), address(app.getAddress()), app.getUserId(), null, app)));
        rows.sort(Comparator.comparing(Application::type).thenComparing(Application::id));
        return rows;
    }

    private Score remoteScore(Signals signals) {
        Score result = client.post().uri("/fraud/score").contentType(MediaType.APPLICATION_JSON)
                .body(signals).retrieve().body(Score.class);
        if (result == null || result.riskScore() == null || result.riskScore() < 0 || result.riskScore() > 100
                || result.riskLevel() != riskLevel(result.riskScore())
                || result.reasons() == null || result.reasons().isEmpty() || !AI_MODEL.equals(result.model())) {
            throw new RestClientException("Invalid risk score response");
        }
        return result;
    }

    static Score localScore(Signals signals) {
        List<String> reasons = new ArrayList<>();
        int points = 0;
        int contacts = signals.duplicateContactCount();
        int addresses = signals.duplicateAddressCount();
        int submissions = signals.recentSubmissionsByUser();
        if (contacts > 0) {
            points += Math.min(contacts, 3) * 12;
            reasons.add("Shared contact number on " + contacts + " other application(s).");
        }
        if (addresses > 1) {
            points += Math.min(addresses - 1, 3) * 8;
            reasons.add("Shared address on " + addresses + " other applications.");
        }
        if (submissions > 2) {
            points += Math.min(submissions - 2, 3) * 12;
            reasons.add("Account has " + submissions + " submissions in the last 30 days.");
        }
        if (Boolean.FALSE.equals(signals.photoValid())) {
            points += 12;
            reasons.add("Photo check flagged a quality or framing issue.");
        }
        if (signals.ocrConfidence() != null && signals.ocrConfidence() < 0.55) {
            points += 8;
            reasons.add("Document OCR confidence was below 55%.");
        }
        if (reasons.isEmpty()) reasons.add("No elevated signals in the available data.");
        int score = Math.min(points, 100);
        return new Score(score, riskLevel(score), reasons, LOCAL_MODEL);
    }

    private static RiskLevel riskLevel(int score) {
        if (score >= 65) return RiskLevel.HIGH;
        return score >= 30 ? RiskLevel.MEDIUM : RiskLevel.LOW;
    }

    private static Integer age(LocalDate birthdate, LocalDate today, Integer recordedAge) {
        Integer value = birthdate == null ? recordedAge : Integer.valueOf(Period.between(birthdate, today).getYears());
        return value != null && value > 0 && value <= 130 ? value : null;
    }

    private static int duplicates(Map<String, Integer> counts, String key) {
        return key == null ? 0 : counts.get(key) - 1;
    }

    private static String contact(String raw) {
        if (raw == null) return null;
        String digits = raw.replaceAll("[^0-9]", "");
        if (digits.length() == 11 && digits.startsWith("94")) return "0" + digits.substring(2);
        if (digits.length() == 13 && digits.startsWith("0094")) return "0" + digits.substring(4);
        return digits.isEmpty() ? null : digits;
    }

    private static String address(String raw) {
        if (raw == null) return null;
        String normalized = Normalizer.normalize(raw, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{M}\\p{N}]+", " ").strip();
        return normalized.isEmpty() ? null : normalized;
    }

    private record Application(Long id, ApplicationType type, String name, String status, String contact,
                               String address, Long userId, Integer age, ApplicationRiskEvidence evidence) {}

    public enum ApplicationType { NEW, RENEW, LOST }
    public enum RiskLevel { LOW, MEDIUM, HIGH }
    public record Signals(ApplicationType applicationType, Integer age, int duplicateContactCount,
                          int duplicateAddressCount, int recentSubmissionsByUser, Boolean photoValid,
                          Double ocrConfidence) {}
    public record Score(Integer riskScore, RiskLevel riskLevel, List<String> reasons, String model) {}
    public record ApplicationRisk(Long applicationId, ApplicationType type, String applicantName, String status,
                                  int riskScore, RiskLevel riskLevel, List<String> reasons) {}
    public record RiskCounts(long totalApplications, long highRiskCount, long mediumRiskCount, long lowRiskCount) {
        private static RiskCounts of(List<ApplicationRisk> applications) {
            long high = 0;
            long medium = 0;
            for (ApplicationRisk app : applications) {
                if (app.riskLevel() == RiskLevel.HIGH) high++;
                if (app.riskLevel() == RiskLevel.MEDIUM) medium++;
            }
            return new RiskCounts(applications.size(), high, medium, applications.size() - high - medium);
        }
    }
    public record RiskOverview(RiskCounts summary, Map<ApplicationType, RiskCounts> serviceBreakdown,
                               List<ApplicationRisk> applications, String model) {}
}
