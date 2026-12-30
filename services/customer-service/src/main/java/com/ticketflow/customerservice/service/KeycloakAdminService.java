package com.ticketflow.customerservice.service;

import com.ticketflow.customerservice.dto.AdminAccountCreateRequest;
import com.ticketflow.customerservice.dto.AdminAccountResponse;
import com.ticketflow.customerservice.dto.CustomerRequest;
import com.ticketflow.customerservice.entities.Customer;
import com.ticketflow.customerservice.exceptions.CustomerConflictException;
import com.ticketflow.customerservice.repos.CustomerRepo;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

@Service
public class KeycloakAdminService {

    public static final Set<String> ALLOWED_ROLES =
            Set.of("CLIENT", "ORGANISATEUR", "STAFF", "SUPPORT", "ADMIN");

    private final RestClient restClient;
    private final String realm;
    private final String adminUsername;
    private final String adminPassword;
    private final CustomerService customerService;
    private final CustomerRepo customerRepo;

    @Autowired
    public KeycloakAdminService(
            @Value("${ticketflow.keycloak.base-url:http://localhost:8180}") String baseUrl,
            @Value("${ticketflow.keycloak.realm:ticketflow}") String realm,
            @Value("${ticketflow.keycloak.admin-username:admin}") String adminUsername,
            @Value("${ticketflow.keycloak.admin-password:}") String adminPassword,
            CustomerService customerService,
            CustomerRepo customerRepo) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(3));
        factory.setReadTimeout(Duration.ofSeconds(5));
        this.restClient = RestClient.builder()
                .baseUrl(baseUrl.replaceAll("/+$", ""))
                .requestFactory(factory)
                .build();
        this.realm = realm;
        this.adminUsername = adminUsername;
        this.adminPassword = adminPassword;
        this.customerService = customerService;
        this.customerRepo = customerRepo;
    }

    KeycloakAdminService(
            RestClient restClient,
            String realm,
            String adminUsername,
            String adminPassword,
            CustomerService customerService,
            CustomerRepo customerRepo) {
        this.restClient = restClient;
        this.realm = realm;
        this.adminUsername = adminUsername;
        this.adminPassword = adminPassword;
        this.customerService = customerService;
        this.customerRepo = customerRepo;
    }

    public List<AdminAccountResponse> listAccounts() {
        String token = obtainAdminToken();
        List<Map<String, Object>> users = restClient.get()
                .uri("/admin/realms/{realm}/users?max=100", realm)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .retrieve()
                .body(new ParameterizedTypeReference<>() {});

        if (users == null) {
            return List.of();
        }

        Map<String, Customer> customersBySubject = new HashMap<>();
        for (Customer c : customerRepo.findAll()) {
            if (c.getKeycloakSubject() != null && !c.getKeycloakSubject().isBlank()) {
                customersBySubject.put(c.getKeycloakSubject(), c);
            }
        }

        List<AdminAccountResponse> result = new ArrayList<>(users.size());
        for (Map<String, Object> user : users) {
            String id = asString(user.get("id"));
            if (id == null) {
                continue;
            }
            List<String> roles = fetchEffectiveTicketFlowRoles(token, id);
            Customer linked = customersBySubject.get(id);
            result.add(new AdminAccountResponse(
                    id,
                    asString(user.get("username")),
                    asString(user.get("firstName")),
                    asString(user.get("lastName")),
                    asString(user.get("email")),
                    Boolean.TRUE.equals(user.get("enabled")),
                    roles,
                    linked != null ? linked.getId() : null,
                    linked != null ? linked.getStatus().name() : null));
        }
        return result;
    }

    public AdminAccountResponse createAccount(AdminAccountCreateRequest request) {
        String normalizedRole = normalizeRole(request.role());
        String normalizedEmail = request.email().trim().toLowerCase(Locale.ROOT);

        if ("CLIENT".equals(normalizedRole) && customerRepo.existsByEmail(normalizedEmail)) {
            throw new CustomerConflictException("Un profil client utilise déjà l'adresse e-mail " + normalizedEmail);
        }

        String token = obtainAdminToken();
        Map<String, Object> targetRole = fetchRoleRepresentation(token, normalizedRole);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("username", request.username().trim());
        payload.put("firstName", request.firstName().trim());
        payload.put("lastName", request.lastName().trim());
        payload.put("email", normalizedEmail);
        payload.put("enabled", true);
        payload.put("emailVerified", true);
        payload.put("credentials", List.of(Map.of(
                "type", "password",
                "value", request.password(),
                "temporary", false)));

        if (request.ticketEvents() != null) {
            List<String> cleaned = request.ticketEvents().stream()
                    .filter(s -> s != null && !s.isBlank())
                    .map(String::trim)
                    .toList();
            if (!cleaned.isEmpty()) {
                payload.put("attributes", Map.of("ticket_events", cleaned));
            }
        }

        String userId = createKeycloakUser(token, payload);
        syncExclusiveRole(token, userId, normalizedRole, targetRole);

        Customer linked = null;
        if ("CLIENT".equals(normalizedRole)) {
            linked = customerService.create(
                    new CustomerRequest(
                            request.firstName().trim(),
                            request.lastName().trim(),
                            normalizedEmail,
                            request.phone()),
                    userId);
        }

        return new AdminAccountResponse(
                userId,
                request.username().trim(),
                request.firstName().trim(),
                request.lastName().trim(),
                normalizedEmail,
                true,
                List.of(normalizedRole),
                linked != null ? linked.getId() : null,
                linked != null ? linked.getStatus().name() : null);
    }

    public AdminAccountResponse updateAccountRole(String userId, String requestedRole) {
        String normalizedRole = normalizeRole(requestedRole);
        String token = obtainAdminToken();
        Map<String, Object> user = fetchKeycloakUser(token, userId);
        Map<String, Object> targetRole = fetchRoleRepresentation(token, normalizedRole);

        syncExclusiveRole(token, userId, normalizedRole, targetRole);

        Customer linked = customerRepo.findByKeycloakSubject(userId).orElse(null);
        if ("CLIENT".equals(normalizedRole) && linked == null) {
            String email = asString(user.get("email"));
            String firstName = asString(user.get("firstName"));
            String lastName = asString(user.get("lastName"));
            if (email != null && !email.isBlank() && !customerRepo.existsByEmail(email.toLowerCase(Locale.ROOT))) {
                linked = customerService.create(
                        new CustomerRequest(
                                firstName != null && !firstName.isBlank() ? firstName : asString(user.get("username")),
                                lastName != null && !lastName.isBlank() ? lastName : "Client",
                                email,
                                null),
                        userId);
            }
        }

        return new AdminAccountResponse(
                userId,
                asString(user.get("username")),
                asString(user.get("firstName")),
                asString(user.get("lastName")),
                asString(user.get("email")),
                Boolean.TRUE.equals(user.get("enabled")),
                fetchEffectiveTicketFlowRoles(token, userId),
                linked != null ? linked.getId() : null,
                linked != null ? linked.getStatus().name() : null);
    }

    private static String normalizeRole(String raw) {
        if (raw == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Le rôle est requis.");
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        if (!ALLOWED_ROLES.contains(normalized)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Rôle invalide : " + raw + ". Rôles autorisés : " + ALLOWED_ROLES);
        }
        return normalized;
    }

    private String obtainAdminToken() {
        if (adminPassword == null || adminPassword.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Identifiants d'administration Keycloak non configurés (KC_BOOTSTRAP_ADMIN_PASSWORD).");
        }
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "password");
        form.add("client_id", "admin-cli");
        form.add("username", adminUsername);
        form.add("password", adminPassword);

        try {
            Map<String, Object> tokenResponse = restClient.post()
                    .uri("/realms/master/protocol/openid-connect/token")
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form)
                    .retrieve()
                    .body(new ParameterizedTypeReference<>() {});
            String accessToken = tokenResponse != null ? asString(tokenResponse.get("access_token")) : null;
            if (accessToken == null || accessToken.isBlank()) {
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Jeton admin Keycloak vide.");
            }
            return accessToken;
        } catch (ResponseStatusException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Impossible de s'authentifier auprès de Keycloak Admin API.",
                    ex);
        }
    }

    private String createKeycloakUser(String token, Map<String, Object> payload) {
        try {
            ResponseEntity<Void> response = restClient.post()
                    .uri("/admin/realms/{realm}/users", realm)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(payload)
                    .retrieve()
                    .toBodilessEntity();
            URI location = response.getHeaders().getLocation();
            if (location == null) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Keycloak n'a pas retourné l'identifiant du compte créé.");
            }
            String path = location.getPath();
            return path.substring(path.lastIndexOf('/') + 1);
        } catch (HttpClientErrorException.Conflict ex) {
            throw new CustomerConflictException("Un compte Keycloak avec cet identifiant ou cet e-mail existe déjà.");
        } catch (HttpClientErrorException ex) {
            throw new ResponseStatusException(ex.getStatusCode(), "Création du compte refusée par Keycloak.");
        }
    }

    private Map<String, Object> fetchKeycloakUser(String token, String userId) {
        try {
            Map<String, Object> user = restClient.get()
                    .uri("/admin/realms/{realm}/users/{id}", realm, userId)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                    .retrieve()
                    .body(new ParameterizedTypeReference<>() {});
            if (user == null) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Compte Keycloak introuvable.");
            }
            return user;
        } catch (HttpClientErrorException.NotFound ex) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Compte Keycloak introuvable.");
        }
    }

    private Map<String, Object> fetchRoleRepresentation(String token, String roleName) {
        try {
            Map<String, Object> role = restClient.get()
                    .uri("/admin/realms/{realm}/roles/{role}", realm, roleName)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                    .retrieve()
                    .body(new ParameterizedTypeReference<>() {});
            if (role == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Rôle introuvable dans Keycloak : " + roleName);
            }
            return role;
        } catch (HttpClientErrorException.NotFound ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Rôle introuvable dans Keycloak : " + roleName);
        }
    }

    private void syncExclusiveRole(String token, String userId, String targetRoleName, Map<String, Object> targetRole) {
        List<Map<String, Object>> directRoles = restClient.get()
                .uri("/admin/realms/{realm}/users/{id}/role-mappings/realm", realm, userId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .retrieve()
                .body(new ParameterizedTypeReference<>() {});

        String defaultRealmRole = "default-roles-" + realm;
        if (directRoles != null) {
            List<Map<String, Object>> toRemove = directRoles.stream()
                    .filter(r -> {
                        String name = asString(r.get("name"));
                        if (name == null) {
                            return false;
                        }
                        if (ALLOWED_ROLES.contains(name) && !name.equals(targetRoleName)) {
                            return true;
                        }
                        return !"CLIENT".equals(targetRoleName) && defaultRealmRole.equalsIgnoreCase(name);
                    })
                    .toList();

            if (!toRemove.isEmpty()) {
                restClient.method(org.springframework.http.HttpMethod.DELETE)
                        .uri("/admin/realms/{realm}/users/{id}/role-mappings/realm", realm, userId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(toRemove)
                        .retrieve()
                        .toBodilessEntity();
            }
        }

        restClient.post()
                .uri("/admin/realms/{realm}/users/{id}/role-mappings/realm", realm, userId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .body(List.of(targetRole))
                .retrieve()
                .toBodilessEntity();
    }

    private List<String> fetchEffectiveTicketFlowRoles(String token, String userId) {
        try {
            List<Map<String, Object>> composite = restClient.get()
                    .uri("/admin/realms/{realm}/users/{id}/role-mappings/realm/composite", realm, userId)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                    .retrieve()
                    .body(new ParameterizedTypeReference<>() {});
            if (composite == null) {
                return List.of();
            }
            return composite.stream()
                    .map(r -> asString(r.get("name")))
                    .filter(name -> name != null && ALLOWED_ROLES.contains(name))
                    .sorted()
                    .toList();
        } catch (Exception ex) {
            return List.of();
        }
    }

    private static String asString(Object value) {
        return value != null ? String.valueOf(value) : null;
    }
}
