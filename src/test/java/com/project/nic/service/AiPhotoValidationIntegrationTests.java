package com.project.nic.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.project.nic.config.ApiResponseBodyAdvice;
import com.project.nic.controller.AiPhotoValidationController;
import com.project.nic.exception.GlobalExceptionHandler;
import com.project.nic.model.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.client.RestClient;

import java.net.ConnectException;
import java.util.List;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AiPhotoValidationIntegrationTests {
    private static final String BASE_URL = "http://photo.example.invalid";
    private static final String ENDPOINT = "/api/ai/photo/validate";
    private MockRestServiceServer python;
    private MockMvc mvc;
    private String token;

    @BeforeEach
    void setUp() {
        var mapper = new ObjectMapper().findAndRegisterModules();
        var sessions = new AuthSessionService(mapper, "photo-test-secret");
        var citizen = new User();
        citizen.setId(1L);
        citizen.setEmail("citizen@example.test");
        token = sessions.createSession(citizen);

        var builder = RestClient.builder().baseUrl(BASE_URL);
        python = MockRestServiceServer.bindTo(builder).build();
        var controller = new AiPhotoValidationController(
                new AiPhotoValidationService(builder.build()), new AuthAccessService(sessions), new AiApplicationEvidence());
        mvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new ApiResponseBodyAdvice(mapper), new GlobalExceptionHandler())
                .build();
    }

    @Test
    void forwardsThePhotoAndReturnsPassedChecks() throws Exception {
        python.expect(requestTo(BASE_URL + "/photo/validate"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().contentTypeCompatibleWith(MediaType.MULTIPART_FORM_DATA))
                .andExpect(content().string(containsString("name=\"file\"; filename=\"photo.png\"")))
                .andRespond(withSuccess("""
                        {"valid":true,"score":1.0,"checks":{"singleFace":true,"eyesVisible":true,
                         "centered":true,"sharp":true,"plainBackground":true},"issues":[]}
                        """, MediaType.APPLICATION_JSON));

        mvc.perform(multipart(ENDPOINT).file(photo()).header("X-Auth-Token", token))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(jsonPath("$.data.valid").value(true))
                .andExpect(jsonPath("$.data.score").value(1.0))
                .andExpect(jsonPath("$.data.checks.singleFace").value(true))
                .andExpect(jsonPath("$.data.issues").isEmpty());
        python.verify();
    }

    @Test
    void returnsDetectedIssuesForAnInvalidPhoto() throws Exception {
        python.expect(requestTo(BASE_URL + "/photo/validate"))
                .andRespond(withSuccess("""
                        {"valid":false,"score":0.6,"checks":{"singleFace":true,"eyesVisible":true,
                         "centered":true,"sharp":false,"plainBackground":false},
                         "issues":["Hold the camera steady.","Use a plain light background."]}
                        """, MediaType.APPLICATION_JSON));

        mvc.perform(multipart(ENDPOINT).file(photo()).header("X-Auth-Token", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.valid").value(false))
                .andExpect(jsonPath("$.data.checks.sharp").value(false))
                .andExpect(jsonPath("$.data.issues[1]").value("Use a plain light background."));
        python.verify();
    }

    @Test
    void rejectsNonImagesAndOversizedUploadsWithoutForwardingThem() throws Exception {
        var pdf = new MockMultipartFile("file", "not-a-photo.pdf", "application/pdf", new byte[]{1});
        var oversized = new MockMultipartFile("file", "large.png", "image/png", new byte[5 * 1024 * 1024 + 1]);
        for (var file : List.of(pdf, oversized)) {
            mvc.perform(multipart(ENDPOINT).file(file).header("X-Auth-Token", token))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.success").value(false));
        }
        python.verify();
    }

    @Test
    void returnsAnUnreadablePhotoAsBadInput() throws Exception {
        python.expect(requestTo(BASE_URL + "/photo/validate"))
                .andRespond(withStatus(HttpStatus.UNPROCESSABLE_ENTITY));

        mvc.perform(multipart(ENDPOINT).file(photo()).header("X-Auth-Token", token))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("could not be read")));
        python.verify();
    }

    @Test
    void allowsTheApplicationToContinueIfPythonIsOffline() throws Exception {
        python.expect(requestTo(BASE_URL + "/photo/validate"))
                .andRespond(withException(new ConnectException("Connection refused")));

        mvc.perform(multipart(ENDPOINT).file(photo()).header("X-Auth-Token", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("unavailable"))
                .andExpect(jsonPath("$.data.valid").value(true))
                .andExpect(jsonPath("$.data.issues").isEmpty());
        python.verify();
    }

    @Test
    void requiresLoginBeforeForwardingAPhoto() throws Exception {
        mvc.perform(multipart(ENDPOINT).file(photo())).andExpect(status().isForbidden());
        python.verify();
    }

    private MockMultipartFile photo() {
        return new MockMultipartFile("file", "example.png", "image/png", new byte[]{1, 2, 3});
    }
}
