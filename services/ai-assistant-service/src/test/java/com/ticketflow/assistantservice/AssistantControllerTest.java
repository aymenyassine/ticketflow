package com.ticketflow.assistantservice;

import com.ticketflow.assistantservice.dto.AssistantRequest;
import com.ticketflow.assistantservice.dto.AssistantResponse;
import com.ticketflow.assistantservice.dto.Recommendations;
import com.ticketflow.assistantservice.service.AssistantService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.cloud.config.enabled=false",
        "eureka.client.enabled=false",
        "spring.datasource.url=jdbc:h2:mem:assistant-mvc-test;DB_CLOSE_DELAY=-1",
        "ticketflow.assistant.llm.provider=stub",
        "ticketflow.assistant.requests-per-minute=2"
})
@AutoConfigureMockMvc
class AssistantControllerTest {

    private static final String CHAT = "/api/v1/assistant/chat";
    private static final String RECOMMENDATIONS = "/api/v1/assistant/recommendations";

    @Autowired
    private MockMvc mvc;
    @MockitoBean
    private AssistantService assistantService;
    @MockitoBean
    private JwtDecoder jwtDecoder;

    @Test
    void chatKeepsItsContract() throws Exception {
        when(assistantService.chat(eq(new AssistantRequest("Bonjour", "s1")), eq("chat-user"), any(), any()))
                .thenReturn(AssistantResponse.of("s1", "Bonjour !", true, "search_public_events"));

        mvc.perform(post(CHAT).with(client("chat-user")).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"Bonjour\",\"sessionId\":\"s1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sessionId").value("s1"))
                .andExpect(jsonPath("$.reply").value("Bonjour !"))
                .andExpect(jsonPath("$.toolUsed").value(true))
                .andExpect(jsonPath("$.toolName").value("search_public_events"))
                .andExpect(jsonPath("$.generatedAt").exists());
    }

    @Test
    void recommendationsReturnPicks() throws Exception {
        UUID eventId = UUID.randomUUID();
        when(assistantService.recommend(eq("du jazz"), eq("reco-user"), any(), any()))
                .thenReturn(new Recommendations(List.of(new Recommendations.Pick(eventId, "Jazz", "Vous aimez"))));

        mvc.perform(post(RECOMMENDATIONS).with(client("reco-user")).contentType(MediaType.APPLICATION_JSON)
                        .content(message("du jazz")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.picks[0].eventId").value(eventId.toString()))
                .andExpect(jsonPath("$.picks[0].title").value("Jazz"));
    }

    @Test
    void unavailableModelIsReportedAs503() throws Exception {
        when(assistantService.recommend(any(), any(), any(), any()))
                .thenThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "indisponible"));

        mvc.perform(post(RECOMMENDATIONS).with(client("unlucky-user")).contentType(MediaType.APPLICATION_JSON)
                        .content(message("du jazz")))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.detail").value("indisponible"));
    }

    @Test
    void requiresAuthenticatedClient() throws Exception {
        for (String path : List.of(CHAT, RECOMMENDATIONS)) {
            mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(message("Bonjour")))
                    .andExpect(status().isUnauthorized());
            mvc.perform(post(path).with(jwt().authorities(new SimpleGrantedAuthority("ROLE_SUPPORT")))
                            .contentType(MediaType.APPLICATION_JSON).content(message("Bonjour")))
                    .andExpect(status().isForbidden());
        }
        mvc.perform(get("/other").with(client("alice"))).andExpect(status().isForbidden());
        verifyNoInteractions(assistantService);
    }

    @Test
    void rejectsBlankTooLongOrMalformedMessagesWithoutUsingTheQuota() throws Exception {
        for (String path : List.of(CHAT, RECOMMENDATIONS)) {
            for (String body : List.of(message(" "), message("x".repeat(1001)), "{}", "{")) {
                mvc.perform(post(path).with(client("invalid-user")).contentType(MediaType.APPLICATION_JSON)
                                .content(body))
                        .andExpect(status().isBadRequest());
            }
        }
        verifyNoInteractions(assistantService);

        mvc.perform(post(CHAT).with(client("invalid-user")).contentType(MediaType.APPLICATION_JSON)
                .content(message("x".repeat(1000)))).andExpect(status().isOk());
    }

    @Test
    void quotaIsSharedByModelEndpointsAndSeparateForEachUser() throws Exception {
        mvc.perform(post(CHAT).with(client("busy")).contentType(MediaType.APPLICATION_JSON)
                .content(message("1"))).andExpect(status().isOk());
        mvc.perform(post(RECOMMENDATIONS).with(client("busy")).contentType(MediaType.APPLICATION_JSON)
                .content(message("2"))).andExpect(status().isOk());
        mvc.perform(post(CHAT).with(client("busy")).contentType(MediaType.APPLICATION_JSON)
                .content(message("3"))).andExpect(status().isTooManyRequests());
        verify(assistantService, times(1)).chat(any(), eq("busy"), any(), any());

        mvc.perform(post(CHAT).with(client("other")).contentType(MediaType.APPLICATION_JSON)
                .content(message("1"))).andExpect(status().isOk());
    }

    @Test
    void deletingASessionReturns204() throws Exception {
        mvc.perform(delete("/api/v1/assistant/sessions/s1").with(client("alice"))).andExpect(status().isNoContent());
        verify(assistantService).resetSession("s1", "alice");
    }

    private static RequestPostProcessor client(String subject) {
        return jwt().jwt(token -> token.subject(subject)).authorities(new SimpleGrantedAuthority("ROLE_CLIENT"));
    }

    private static String message(String text) {
        return "{\"message\":\"" + text + "\"}";
    }
}
