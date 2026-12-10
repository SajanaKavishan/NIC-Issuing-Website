package com.project.nic.service;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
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
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(2));
        factory.setReadTimeout(Duration.ofSeconds(25));
        this.client = builder.baseUrl(serviceUrl).requestFactory(factory).build();
    }

    AiOcrService(RestClient client) {
        this.client = client;
    }

    public Optional<OcrResult> extract(MultipartFile file) {
        MediaType contentType = MediaType.parseMediaType(file.getContentType());
        String extension = switch (contentType.getSubtype()) {
            case "pdf" -> "pdf";
            case "png" -> "png";
            default -> "jpg";
        };
        var partHeaders = new HttpHeaders();
        partHeaders.setContentType(contentType);
        partHeaders.setContentDisposition(ContentDisposition.formData()
                .name("file").filename("document." + extension).build());
        var parts = new LinkedMultiValueMap<String, Object>();
        parts.add("file", new HttpEntity<>(file.getResource(), partHeaders));

        try {
            OcrResult result = client.post()
                    .uri("/ocr/extract")
                    .contentType(MediaType.MULTIPART_FORM_DATA)
                    .body(parts)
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
