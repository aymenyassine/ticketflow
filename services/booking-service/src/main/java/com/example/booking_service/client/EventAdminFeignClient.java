package com.example.booking_service.client;

import com.example.booking_service.client.dto.OrganizerEventView;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;

import java.util.List;

/**
 * TF-031 — Client Feign vers event-service pour les routes admin/organisateur.
 * Utilisé par ReportService pour récupérer les événements d'un organisateur.
 */
@FeignClient(name = "event-service", contextId = "eventAdminClient")
public interface EventAdminFeignClient {

    /**
     * Liste les événements de l'organisateur identifié par le JWT transmis.
     * L'event-service filtre par organizerSubject extrait du token.
     */
    @GetMapping("/api/v1/admin/events")
    List<OrganizerEventView> listMyEvents(@RequestHeader("Authorization") String authorization);
}
