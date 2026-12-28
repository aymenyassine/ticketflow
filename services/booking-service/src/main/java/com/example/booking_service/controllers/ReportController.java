package com.example.booking_service.controllers;

import com.example.booking_service.dto.CapacityReportResponse;
import com.example.booking_service.dto.SalesReportResponse;
import com.example.booking_service.service.ReportService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

/**
 * TF-031 — Routes de rapports réservées aux rôles ORGANISATEUR et ADMIN.
 *
 * <p>Règles de sécurité :
 * <ul>
 *   <li>ADMIN → voit toutes les réservations / tous les événements.</li>
 *   <li>ORGANISATEUR → voit uniquement ses événements (filtrés par sub JWT).</li>
 *   <li>L'API vérifie le scope et la propriété côté serveur,
 *       même si le frontend masque les vues non permises.</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v1/reports")
public class ReportController {

    private final ReportService reportService;

    public ReportController(ReportService reportService) {
        this.reportService = reportService;
    }

    // -------------------------------------------------------------------------
    // Rapport de ventes
    // -------------------------------------------------------------------------

    /**
     * GET /api/v1/reports/sales?from=YYYY-MM-DD&to=YYYY-MM-DD
     */
    @GetMapping("/sales")
    public SalesReportResponse sales(
            JwtAuthenticationToken auth,
            @AuthenticationPrincipal Jwt jwt,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {

        if (isAdmin(auth)) {
            return reportService.salesReportAdmin(from, to);
        }
        return reportService.salesReportOrganizer(from, to, "Bearer " + jwt.getTokenValue());
    }

    // -------------------------------------------------------------------------
    // Rapport de capacité
    // -------------------------------------------------------------------------

    /**
     * GET /api/v1/reports/capacity?from=YYYY-MM-DD&to=YYYY-MM-DD
     */
    @GetMapping("/capacity")
    public CapacityReportResponse capacity(
            JwtAuthenticationToken auth,
            @AuthenticationPrincipal Jwt jwt,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {

        String bearerToken = "Bearer " + jwt.getTokenValue();
        if (isAdmin(auth)) {
            return reportService.capacityReportAdmin(from, to, bearerToken);
        }
        return reportService.capacityReportOrganizer(from, to, bearerToken);
    }

    // -------------------------------------------------------------------------

    private static boolean isAdmin(JwtAuthenticationToken auth) {
        return auth.getAuthorities().contains(new SimpleGrantedAuthority("ROLE_ADMIN"));
    }
}
