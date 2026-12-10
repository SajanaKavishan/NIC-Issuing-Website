package com.project.nic.controller;

import com.project.nic.service.AiPhotoValidationService;
import com.project.nic.service.AuthAccessService;
import com.project.nic.util.FileUploadUtil;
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

import java.util.List;

@RestController
@RequestMapping("/api/ai/photo")
public class AiPhotoValidationController {
    private final AiPhotoValidationService validationService;
    private final AuthAccessService authAccessService;

    public AiPhotoValidationController(AiPhotoValidationService validationService, AuthAccessService authAccessService) {
        this.validationService = validationService;
        this.authAccessService = authAccessService;
    }

    @PostMapping(value = "/validate", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<?> validate(@RequestParam("file") MultipartFile photo,
                                      @RequestHeader(value = "X-Auth-Token", required = false) String token) {
        if (authAccessService.currentUser(token).isEmpty()) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body("Login required");
        }
        FileUploadUtil.validateImage(photo);
        var validation = validationService.validate(photo);
        var response = ResponseEntity.ok().cacheControl(CacheControl.noStore());
        if (validation.isPresent()) {
            return response.body(validation.get());
        }
        return response.body(new PhotoUnavailable("unavailable", true, List.of()));
    }

    private record PhotoUnavailable(String status, boolean valid, List<String> issues) {}
}
