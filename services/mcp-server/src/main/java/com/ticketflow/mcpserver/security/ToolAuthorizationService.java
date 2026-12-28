package com.ticketflow.mcpserver.security;

import com.ticketflow.mcpserver.exception.McpForbiddenException;
import com.ticketflow.mcpserver.exception.McpUnauthorizedException;
import com.ticketflow.mcpserver.tool.ToolSchemaRegistry.ToolDescriptor;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;

/**
 * Enforces public vs. personal MCP tool separation.
 * Personal tools require a verified JWT with ROLE_CLIENT and a delegated scope
 * (SCOPE_customer:self or SCOPE_mcp:read). Identity is derived solely from the JWT.
 */
@Service
public class ToolAuthorizationService {

    public static final String REQUIRED_ROLE = "ROLE_CLIENT";
    public static final Set<String> ALLOWED_PERSONAL_SCOPES = Set.of("SCOPE_customer:self", "SCOPE_mcp:read");

    public Optional<DelegatedIdentity> authorize(ToolDescriptor tool, Authentication authentication) {
        if (!tool.requiresDelegatedIdentity()) {
            return extractIfJwt(authentication);
        }
        DelegatedIdentity identity = extractIfJwt(authentication)
                .orElseThrow(() -> new McpUnauthorizedException(
                        "Personal tool '" + tool.name() + "' requires a verified delegated JWT"));

        if (!identity.roles().contains(REQUIRED_ROLE)) {
            throw new McpForbiddenException("Personal tool '" + tool.name() + "' requires ROLE_CLIENT");
        }
        boolean hasDelegatedScope = identity.scopes().stream().anyMatch(ALLOWED_PERSONAL_SCOPES::contains);
        if (!hasDelegatedScope) {
            throw new McpForbiddenException(
                    "Personal tool '" + tool.name() + "' requires delegated scope customer:self or mcp:read");
        }
        return Optional.of(identity);
    }

    public String actorName(Authentication authentication) {
        if (authentication != null && authentication.getPrincipal() instanceof Jwt jwt
                && jwt.getSubject() != null && !jwt.getSubject().isBlank()) {
            return jwt.getSubject();
        }
        return "anonymous";
    }

    private Optional<DelegatedIdentity> extractIfJwt(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof Jwt jwt)) {
            return Optional.empty();
        }
        String subject = jwt.getSubject();
        if (subject == null || subject.isBlank()) {
            throw new McpUnauthorizedException("JWT is missing subject claim");
        }
        Set<String> roles = new LinkedHashSet<>();
        Set<String> scopes = new LinkedHashSet<>();
        for (GrantedAuthority authority : authentication.getAuthorities()) {
            String auth = authority.getAuthority();
            if (auth == null) {
                continue;
            }
            if (auth.startsWith("ROLE_")) {
                roles.add(auth);
            } else if (auth.startsWith("SCOPE_")) {
                scopes.add(auth);
            }
        }
        String azp = jwt.getClaimAsString("azp");
        return Optional.of(new DelegatedIdentity(
                subject,
                azp,
                Set.copyOf(roles),
                Set.copyOf(scopes),
                "Bearer " + jwt.getTokenValue()));
    }
}
