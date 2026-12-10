package com.project.nic.controller;

import com.project.nic.service.AiFraudRiskService;
import com.project.nic.service.AuthAccessService;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/ai/admin")
public class AiAdminInsightsController {
    private final AiFraudRiskService riskService;
    private final AuthAccessService authAccessService;

    public AiAdminInsightsController(AiFraudRiskService riskService, AuthAccessService authAccessService) {
        this.riskService = riskService;
        this.authAccessService = authAccessService;
    }

    @GetMapping("/risk-overview")
    public ResponseEntity<?> riskOverview(@RequestHeader(value = "X-Auth-Token", required = false) String token) {
        if (!authAccessService.canManageApplications(token)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body("Application review access required");
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(riskService.overview());
    }
}
