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
import java.util.Optional;

@Service
public class AiOcrService {
    private final RestClient client;

    @Autowired
    public AiOcrService(RestClient.Builder builder,
                        @Value("${ai.service.url:http://localhost:8000}") String serviceUrl) {
        this(AiServiceRequests.client(builder, serviceUrl, Duration.ofSeconds(25)));
    }

    AiOcrService(RestClient client) {
        this.client = client;
    }

    public Optional<OcrResult> extract(MultipartFile file) {
        try {
            OcrResult result = client.post()
                    .uri("/ocr/extract")
                    .contentType(MediaType.MULTIPART_FORM_DATA)
                    .body(AiServiceRequests.upload(file, "document"))
                    .retrieve()
                    .body(OcrResult.class);
            return Optional.ofNullable(result);
        } catch (RestClientResponseException ex) {
            if (switch (ex.getStatusCode().value()) {
                case 400, 413, 415, 422 -> true;
                default -> false;
            }) {
                throw new IllegalArgumentException("The document could not be read. Try a clear PDF, JPG, or PNG, or fill in the form manually.");
            }
            return Optional.empty();
        } catch (RestClientException ex) {
            return Optional.empty();
        }
    }

    public record OcrResult(String fullName, String dateOfBirth, String address, String oldNicNumber,
                            String rawText, double confidence) {}
}
