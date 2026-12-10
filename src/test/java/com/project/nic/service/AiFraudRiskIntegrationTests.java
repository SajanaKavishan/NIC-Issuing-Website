package com.project.nic.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.project.nic.config.ApiResponseBodyAdvice;
import com.project.nic.controller.AiAdminInsightsController;
import com.project.nic.exception.GlobalExceptionHandler;
import com.project.nic.model.LostNic;
import com.project.nic.model.NewNicForm;
import com.project.nic.model.RenewNic;
import com.project.nic.model.User;
import com.project.nic.repository.LostNicRepository;
import com.project.nic.repository.NewNicFormRepository;
import com.project.nic.repository.RenewNicRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.client.RestClient;

import java.net.ConnectException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@DataJpaTest
class AiFraudRiskIntegrationTests {
    private static final String ENDPOINT = "/api/ai/admin/risk-overview";
    private static final String UPSTREAM = "http://ai.example.invalid";

    @Autowired
    private NewNicFormRepository newRepository;
    @Autowired
    private RenewNicRepository renewRepository;
    @Autowired
    private LostNicRepository lostRepository;

    private AuthSessionService sessions;
    private MockRestServiceServer python;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        var mapper = new ObjectMapper().findAndRegisterModules();
        sessions = new AuthSessionService(mapper, "fraud-test-secret");
        var builder = RestClient.builder().baseUrl(UPSTREAM);
        python = MockRestServiceServer.bindTo(builder).build();
        var service = new AiFraudRiskService(newRepository, renewRepository, lostRepository, builder.build());
        var controller = new AiAdminInsightsController(service, new AuthAccessService(sessions));
        mvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new ApiResponseBodyAdvice(mapper), new GlobalExceptionHandler())
                .build();
    }

    @Test
    void authorizesOnlyApplicationReviewRoles() throws Exception {
        mvc.perform(get(ENDPOINT)).andExpect(status().isForbidden());
        mvc.perform(get(ENDPOINT).header("X-Auth-Token", token("CITIZEN"))).andExpect(status().isForbidden());
        for (String role : new String[]{"ADMIN", "PRO", "RECOVERY"}) {
            mvc.perform(get(ENDPOINT).header("X-Auth-Token", token(role)))
                    .andExpect(status().isOk())
                    .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                            .jsonPath("$.data.summary.totalApplications").value(0));
        }
        python.verify();
    }

    @Test
    void usesRepositoryCountsAcrossTypesAndScoresLocallyWhenOffline() throws Exception {
        saveNew("Repeated New 1", 5L, "077 123 4567", "12 A, Example Road");
        saveNew("Repeated New 2", 5L, "0771234567", "12 A Example Road");
        var renew = new RenewNic();
        renew.setName("Repeated Renew");
        renew.setUserId(5L);
        renew.setContactNumber("+94 77 123 4567");
        renew.setAddress("12 A EXAMPLE ROAD");
        renewRepository.saveAndFlush(renew);
        var lost = new LostNic();
        lost.setFullName("Repeated Lost");
        lost.setUserId(5L);
        lost.setContactNumber("0094 77 123 4567");
        lost.setAddress("12 A   Example Road");
        lostRepository.saveAndFlush(lost);
        var clean = saveNew("Clean", 20L, "0719999999", "125 Other Place");

        python.expect(requestTo(UPSTREAM + "/fraud/score"))
                .andExpect(jsonPath("$.duplicateContactCount").value(3))
                .andExpect(jsonPath("$.duplicateAddressCount").value(3))
                .andExpect(jsonPath("$.recentSubmissionsByUser").value(4))
                .andExpect(jsonPath("$.applicantName").doesNotExist())
                .andRespond(withException(new ConnectException("Connection refused")));

        var result = mvc.perform(get(ENDPOINT).header("X-Auth-Token", token("ADMIN")))
                .andExpect(status().isOk()).andReturn().getResponse();
        var data = new ObjectMapper().readTree(result.getContentAsString()).path("data");
        assertThat(data.path("model").asText()).isEqualTo("local-rules-v1");
        assertThat(data.path("summary").path("highRiskCount").asInt()).isEqualTo(4);
        assertThat(data.path("summary").path("lowRiskCount").asInt()).isEqualTo(1);
        assertThat(data.path("serviceBreakdown").path("NEW").path("totalApplications").asInt()).isEqualTo(3);
        assertThat(data.at("/applications/0/reasons/0").asText()).contains("Shared contact number");
        assertThat(data.at("/applications/4/applicationId").asLong()).isEqualTo(clean.getId());
        assertThat(data.at("/applications/4/riskScore").asInt()).isZero();
        python.verify();
    }

    @Test
    void forwardsOnlySignalsAndExcludesOlderSubmissionsFromAccountCount() throws Exception {
        var old = new NewNicForm();
        old.setUserId(8L);
        ReflectionTestUtils.setField(old, "submittedAt", Instant.now().minus(31, ChronoUnit.DAYS));
        newRepository.saveAndFlush(old);
        var app = new NewNicForm();
        app.setNameWithInitials("Current applicant");
        app.setUserId(8L);
        app.recordDocumentChecks(false, 0.42);
        newRepository.saveAndFlush(app);
        String low = """
                {"riskScore":0,"riskLevel":"LOW","reasons":["No elevated signals."],"model":"isolation-forest-v1"}
                """;
        python.expect(requestTo(UPSTREAM + "/fraud/score"))
                .andExpect(jsonPath("$.recentSubmissionsByUser").value(1))
                .andExpect(jsonPath("$.contactNumber").doesNotExist())
                .andRespond(withSuccess(low, MediaType.APPLICATION_JSON));
        python.expect(requestTo(UPSTREAM + "/fraud/score"))
                .andExpect(jsonPath("$.recentSubmissionsByUser").value(1))
                .andExpect(jsonPath("$.photoValid").value(false))
                .andExpect(jsonPath("$.ocrConfidence").value(0.42))
                .andRespond(withSuccess("""
                        {"riskScore":20,"riskLevel":"LOW","reasons":["Review the uploaded documents."],
                         "model":"isolation-forest-v1"}
                        """, MediaType.APPLICATION_JSON));

        mvc.perform(get(ENDPOINT).header("X-Auth-Token", token("PRO")))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .jsonPath("$.data.applications[0].reasons[0]").value(containsString("uploaded documents")));
        python.verify();
    }

    @Test
    void documentEvidenceMatchesTheSameAccountAndExactFile() {
        var evidence = new AiApplicationEvidence();
        var certificate = new MockMultipartFile("file", "cert.pdf", "application/pdf", new byte[]{1, 2});
        var photo = new MockMultipartFile("file", "photo.png", "image/png", new byte[]{3, 4});
        evidence.rememberOcr(1L, certificate, 0.82);
        evidence.rememberPhoto(1L, photo, false);

        var matching = new NewNicForm();
        evidence.attach(matching, 1L, certificate, photo);
        assertThat(matching.getPhotoValid()).isFalse();
        assertThat(matching.getOcrConfidence()).isEqualTo(0.82);

        var changed = new NewNicForm();
        evidence.attach(changed, 1L, certificate, certificate);
        assertThat(changed.getPhotoValid()).isNull();
        var differentUser = new NewNicForm();
        evidence.attach(differentUser, 2L, certificate, photo);
        assertThat(differentUser.getPhotoValid()).isNull();
        assertThat(differentUser.getOcrConfidence()).isNull();
    }

    private NewNicForm saveNew(String name, Long owner, String contact, String address) {
        var row = new NewNicForm();
        row.setNameWithInitials(name);
        row.setUserId(owner);
        row.setContactNumber(contact);
        row.setAddress(address);
        return newRepository.saveAndFlush(row);
    }

    private String token(String role) {
        var user = new User();
        user.setId(99L);
        user.setEmail("staff@example.test");
        user.setRole(role);
        return sessions.createSession(user);
    }
}
