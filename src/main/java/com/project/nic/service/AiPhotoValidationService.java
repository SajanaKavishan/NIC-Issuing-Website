package com.project.nic.service;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.multipart.MultipartFile;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

@Service
public class AiPhotoValidationService {
    private final RestClient client;

    @Autowired
    public AiPhotoValidationService(RestClient.Builder builder,
                                    @Value("${ai.service.url:http://localhost:8000}") String serviceUrl) {
        this(AiServiceRequests.client(builder, serviceUrl, Duration.ofSeconds(8)));
    }

    AiPhotoValidationService(RestClient client) {
        this.client = client;
    }

    public Optional<PhotoValidation> validate(MultipartFile photo) {
        try {
            return Optional.ofNullable(client.post()
                            .uri("/photo/validate")
                            .contentType(MediaType.MULTIPART_FORM_DATA)
                            .body(AiServiceRequests.upload(photo, "photo"))
                            .retrieve()
                            .body(PhotoValidation.class))
                    .filter(result -> result.valid() != null && result.checks() != null && result.issues() != null
                            && result.score() != null && result.score() >= 0 && result.score() <= 1);
        } catch (RestClientResponseException ex) {
            if (switch (ex.getStatusCode().value()) {
                case 400, 413, 415, 422 -> true;
                default -> false;
            }) {
                throw new IllegalArgumentException("The photo could not be read. Choose a clear JPG or PNG up to 5 MB.");
            }
            return Optional.empty();
        } catch (RestClientException ex) {
            return Optional.empty();
        }
    }

    public record PhotoValidation(Boolean valid, Double score, PhotoChecks checks, List<String> issues) {}

    public record PhotoChecks(boolean singleFace, boolean eyesVisible, boolean centered,
                              boolean sharp, boolean plainBackground) {}
}
