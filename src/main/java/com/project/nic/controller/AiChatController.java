package com.project.nic.controller;

import com.project.nic.dto.ApiDtos.AiChatRequest;
import com.project.nic.dto.ApiDtos.AiChatResponse;
import com.project.nic.service.AiChatService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/ai")
public class AiChatController {
    private final AiChatService aiChatService;

    public AiChatController(AiChatService aiChatService) {
        this.aiChatService = aiChatService;
    }

    @PostMapping("/chat")
    public ResponseEntity<AiChatResponse> chat(@Valid @RequestBody AiChatRequest request) {
        AiChatService.ChatAnswer answer = aiChatService.reply(request.message, request.page);
        return ResponseEntity.ok(new AiChatResponse(answer.reply(), answer.provider(), answer.aiPowered()));
    }
}
