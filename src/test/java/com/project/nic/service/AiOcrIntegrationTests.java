package com.project.nic.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.project.nic.config.ApiResponseBodyAdvice;
import com.project.nic.controller.AiOcrController;
import com.project.nic.exception.GlobalExceptionHandler;
import com.project.nic.model.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.client.RestClient;

import java.net.ConnectException;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withBadRequest;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AiOcrIntegrationTests {
    private static final String PYTHON_BASE_URL = "http://ocr.example.invalid";
    private MockRestServiceServer python;
    private MockMvc mvc;
    private String token;

    @BeforeEach
    void setUp() {
        var mapper = new ObjectMapper().findAndRegisterModules();
        var sessions = new AuthSessionService(mapper, "ocr-test-secret");
        var citizen = new User();
        citizen.setId(1L);
        citizen.setEmail("citizen@example.test");
        token = sessions.createSession(citizen);

        var builder = RestClient.builder().baseUrl(PYTHON_BASE_URL);
        python = MockRestServiceServer.bindTo(builder).build();
        var controller = new AiOcrController(new AiOcrService(builder.build()), new AuthAccessService(sessions), new AiApplicationEvidence());
        mvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new ApiResponseBodyAdvice(mapper), new GlobalExceptionHandler())
                .build();
    }

    @Test
    void forwardsMultipartAndReturnsExtractedFields() throws Exception {
        python.expect(requestTo(PYTHON_BASE_URL + "/ocr/extract"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().contentTypeCompatibleWith(MediaType.MULTIPART_FORM_DATA))
                .andExpect(content().string(containsString("name=\"file\"; filename=\"document.pdf\"")))
                .andRespond(withSuccess("""
                        {"fullName":"Example Citizen","dateOfBirth":"1995-03-12","address":"12 Example Road",
                         "oldNicNumber":"950721234V","rawText":"Name: Example Citizen","confidence":0.92}
                        """, MediaType.APPLICATION_JSON));

        mvc.perform(multipart("/api/ai/ocr/extract").file(document()).header("X-Auth-Token", token))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(jsonPath("$.data.fullName").value("Example Citizen"))
                .andExpect(jsonPath("$.data.dateOfBirth").value("1995-03-12"))
                .andExpect(jsonPath("$.data.address").value("12 Example Road"))
                .andExpect(jsonPath("$.data.oldNicNumber").value("950721234V"))
                .andExpect(jsonPath("$.data.rawText").value("Name: Example Citizen"))
                .andExpect(jsonPath("$.data.confidence").value(0.92));
        python.verify();
    }

    @Test
    void rejectsUnsupportedEmptyAndOversizedFilesBeforeContactingPython() throws Exception {
        var unsupported = new MockMultipartFile("file", "document.txt", "text/plain", new byte[]{1});
        var empty = new MockMultipartFile("file", "document.png", "image/png", new byte[0]);
        var oversized = new MockMultipartFile("file", "document.pdf", "application/pdf", new byte[5 * 1024 * 1024 + 1]);
        for (MockMultipartFile file : new MockMultipartFile[]{unsupported, empty, oversized}) {
            mvc.perform(multipart("/api/ai/ocr/extract").file(file).header("X-Auth-Token", token))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.success").value(false));
        }
        python.verify();
    }

    @Test
    void reportsUnavailableWhenPythonIsOffline() throws Exception {
        python.expect(requestTo(PYTHON_BASE_URL + "/ocr/extract"))
                .andRespond(withException(new ConnectException("Connection refused")));

        mvc.perform(multipart("/api/ai/ocr/extract").file(document()).header("X-Auth-Token", token))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.data.status").value("unavailable"))
                .andExpect(jsonPath("$.message").value(containsString("manually")));
        python.verify();
    }

    @Test
    void mapsUnreadableDocumentToManualFallback() throws Exception {
        python.expect(requestTo(PYTHON_BASE_URL + "/ocr/extract")).andRespond(withBadRequest());

        mvc.perform(multipart("/api/ai/ocr/extract").file(document()).header("X-Auth-Token", token))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("could not be read")));
        python.verify();
    }

    @Test
    void requiresLoginBeforeForwardingIdentityDocuments() throws Exception {
        mvc.perform(multipart("/api/ai/ocr/extract").file(document()))
                .andExpect(status().isForbidden());
        python.verify();
    }

    private MockMultipartFile document() {
        return new MockMultipartFile("file", "certificate.pdf", "application/pdf", "%PDF-1.4 example".getBytes());
    }
}
