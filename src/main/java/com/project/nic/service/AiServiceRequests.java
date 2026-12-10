package com.project.nic.service;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.multipart.MultipartFile;

import java.time.Duration;

final class AiServiceRequests {
    private AiServiceRequests() {}

    static RestClient client(RestClient.Builder builder, String serviceUrl, Duration readTimeout) {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(2));
        factory.setReadTimeout(readTimeout);
        return builder.baseUrl(serviceUrl).requestFactory(factory).build();
    }

    static MultiValueMap<String, Object> upload(MultipartFile file, String basename) {
        MediaType contentType = MediaType.parseMediaType(file.getContentType());
        String extension = switch (contentType.getSubtype()) {
            case "pdf" -> "pdf";
            case "png" -> "png";
            default -> "jpg";
        };
        var headers = new HttpHeaders();
        headers.setContentType(contentType);
        headers.setContentDisposition(ContentDisposition.formData()
                .name("file").filename(basename + "." + extension).build());
        var parts = new LinkedMultiValueMap<String, Object>();
        parts.add("file", new HttpEntity<>(file.getResource(), headers));
        return parts;
    }
}
