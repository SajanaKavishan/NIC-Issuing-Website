package com.project.nic.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.project.nic.dto.ApiDtos.AiChatTurn;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AiChatServiceTests {
    private static final String ENDPOINT = "https://example.invalid/v1beta/models";
    private final ObjectMapper mapper = spy(new ObjectMapper());

    @Mock
    private HttpClient client;

    @Mock
    private HttpResponse<String> response;

    @ParameterizedTest
    @CsvSource({
            "New NIC documents?, age 15",
            "Can I apply for one at age 15?, age 15",
            "NIC renew karanna monawada one?, parana",
            "Lost NIC process, police report",
            "How much is the renewal fee?, processing fee",
            "What files can I upload?, 5 MB",
            "අයදුම්පතේ තත්ත්වය බලන්නේ කොහොමද?, පුරවැසි ගිණුමට"
    })
    void offlineFaqCoversTopicsAndLanguages(String message, String expectedReply) {
        var answer = service(" ").reply(message, List.of());

        assertThat(answer.source()).isEqualTo("fallback");
        assertThat(answer.reply()).contains(expectedReply);
        verifyNoInteractions(client);
    }

    @Test
    void geminiFailureUsesLocalFaq() throws Exception {
        when(client.<String>send(any(HttpRequest.class), any())).thenReturn(response);
        when(response.statusCode()).thenReturn(503);

        var answer = service("test-key").reply("Lost NIC process", List.of());

        assertThat(answer.source()).isEqualTo("fallback");
        assertThat(answer.reply()).contains("police report");
    }

    @Test
    void sendsSystemInstructionAndConversationAndParsesReply() throws Exception {
        when(client.<String>send(any(HttpRequest.class), any())).thenReturn(response);
        when(response.statusCode()).thenReturn(200);
        when(response.body()).thenReturn("""
                {"candidates":[{"content":{"parts":[
                  {"thought":true,"text":"Internal reasoning"},
                  {"text":"Open the Citizen Dashboard."}
                ]}}]}
                """);

        var answer = service("test-key").reply("Where can I track it?", List.of(
                new AiChatTurn("user", "I submitted my NIC application."),
                new AiChatTurn("assistant", "Your next step is payment.")));

        assertThat(answer.source()).isEqualTo("ai");
        assertThat(answer.reply()).isEqualTo("Open the Citizen Dashboard.");

        var request = ArgumentCaptor.forClass(HttpRequest.class);
        verify(client).<String>send(request.capture(), any());
        assertThat(request.getValue().uri().toString()).isEqualTo(ENDPOINT + "/test-model:generateContent");
        assertThat(request.getValue().headers().firstValue("x-goog-api-key")).contains("test-key");

        var body = ArgumentCaptor.forClass(Object.class);
        verify(mapper).writeValueAsString(body.capture());
        JsonNode json = mapper.valueToTree(body.getValue());
        assertThat(json.at("/systemInstruction/parts/0/text").asText()).contains("Singlish", "age 15");
        assertThat(json.at("/contents/0/role").asText()).isEqualTo("user");
        assertThat(json.at("/contents/1/role").asText()).isEqualTo("model");
        assertThat(json.at("/contents/2/parts/0/text").asText()).isEqualTo("Where can I track it?");
    }

    private AiChatService service(String key) {
        return new AiChatService(mapper, client, key, "test-model", ENDPOINT);
    }
}
