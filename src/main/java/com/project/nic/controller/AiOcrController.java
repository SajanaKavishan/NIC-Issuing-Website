package com.project.nic.controller;

import com.project.nic.dto.ApiResponse;
import com.project.nic.service.AiApplicationEvidence;
import com.project.nic.service.AiOcrService;
import com.project.nic.service.AuthAccessService;
import com.project.nic.util.FileUploadUtil;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDateTime;
import java.util.List;

@RestController
@RequestMapping("/api/ai/ocr")
public class AiOcrController {
    private final AiOcrService ocrService;
    private final AuthAccessService authAccessService;
    private final AiApplicationEvidence evidence;

    public AiOcrController(AiOcrService ocrService, AuthAccessService authAccessService, AiApplicationEvidence evidence) {
        this.ocrService = ocrService;
        this.authAccessService = authAccessService;
        this.evidence = evidence;
    }

    @PostMapping(value = "/extract", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<?> extract(
            @RequestParam("file") MultipartFile file,
            @RequestHeader(value = "X-Auth-Token", required = false) String token,
            HttpServletRequest request
    ) {
        var citizen = authAccessService.currentUser(token);
        if (citizen.isEmpty()) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body("Login required");
        }
        FileUploadUtil.validateDocument(file);

        var result = ocrService.extract(file);
        if (result.isPresent()) {
            evidence.rememberOcr(citizen.get().userId(), file, result.get().confidence());
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result.get());
        }
        var unavailable = new ApiResponse<>(false, "Document scanning is unavailable. You can still fill in the form manually.",
                new OcrStatus("unavailable"), List.of(), LocalDateTime.now(), request.getRequestURI());
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(unavailable);
    }

    private record OcrStatus(String status) {}
}
