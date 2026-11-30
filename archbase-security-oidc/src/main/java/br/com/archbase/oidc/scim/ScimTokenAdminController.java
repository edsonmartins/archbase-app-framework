package br.com.archbase.oidc.scim;

import br.com.archbase.ddd.context.ArchbaseTenantContext;
import br.com.archbase.oidc.config.ArchbaseOidcProperties;
import br.com.archbase.security.auth.ArchbaseCurrentUser;
import br.com.archbase.security.persistence.UserEntity;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Tokens SCIM do tenant da requisição: o administrador gera o token e o cola na configuração de provisionamento do
 * IdP (Entra ID: "Token secreto"; Okta: "API Token" com "HTTP Header").
 *
 * <ul>
 * <li>{@code POST /api/v1/security/scim/tokens} — {@code {providerId, description?, validityDays?}}; devolve o token
 * uma única vez;</li>
 * <li>{@code GET} — tokens do tenant, sem o valor;</li>
 * <li>{@code DELETE /{id}} — revoga.</li>
 * </ul>
 *
 * <b>Exige {@code isAdministrator}</b>, conferido aqui, como nos outros endpoints administrativos do módulo.
 *
 * @since 4.1.0
 */
@RestController
@RequestMapping("/api/v1/security/scim/tokens")
public class ScimTokenAdminController {

    private final ScimTokenStore tokens;
    private final ArchbaseOidcProperties properties;

    public ScimTokenAdminController(ScimTokenStore tokens, ArchbaseOidcProperties properties) {
        this.tokens = tokens;
        this.properties = properties;
    }

    public record CreateRequest(String providerId, String description, Integer validityDays) {
    }

    @PostMapping
    public ResponseEntity<?> create(@RequestBody(required = false) CreateRequest request) {
        Optional<UserEntity> admin = administrator();
        if (admin.isEmpty()) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        String tenant = ArchbaseTenantContext.getTenantId();
        if (tenant == null || tenant.isBlank()) {
            return error(HttpStatus.BAD_REQUEST, "TENANT_REQUIRED", "A requisição não identifica o tenant");
        }
        if (request == null || request.providerId() == null || request.providerId().isBlank()) {
            return error(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "providerId é obrigatório");
        }
        ArchbaseOidcProperties.Provider provider = properties.getProviders().get(request.providerId());
        if (provider == null) {
            return error(HttpStatus.BAD_REQUEST, "UNKNOWN_PROVIDER", "Provedor não configurado: " + request.providerId());
        }
        if (!provider.getScim().isEnabled()) {
            return error(HttpStatus.BAD_REQUEST, "SCIM_DISABLED",
                    "SCIM desligado para o provedor " + request.providerId() + " (scim.enabled)");
        }
        Duration max = provider.getScim().getTokenMaxValidity();
        Duration validity = request.validityDays() == null ? max : Duration.ofDays(request.validityDays());
        if (validity.isNegative() || validity.isZero() || validity.compareTo(max) > 0) {
            return error(HttpStatus.BAD_REQUEST, "INVALID_REQUEST",
                    "validityDays entre 1 e " + max.toDays() + " (scim.token-max-validity)");
        }
        String description = request.description() == null ? null
                : request.description().substring(0, Math.min(200, request.description().length()));
        ScimTokenStore.CreatedToken created = tokens.create(request.providerId(), tenant, description, validity,
                admin.get().getId());
        Map<String, Object> body = new LinkedHashMap<>(view(created.info()));
        body.put("token", created.token());
        return ResponseEntity.status(HttpStatus.CREATED).body(body);
    }

    @GetMapping
    public ResponseEntity<?> list() {
        if (administrator().isEmpty()) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        return ResponseEntity.ok(tokens.list(ArchbaseTenantContext.getTenantId()).stream()
                .map(ScimTokenAdminController::view).toList());
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<?> revoke(@PathVariable String id) {
        if (administrator().isEmpty()) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        return tokens.revoke(id, ArchbaseTenantContext.getTenantId())
                ? ResponseEntity.noContent().build()
                : error(HttpStatus.NOT_FOUND, "TOKEN_NOT_FOUND", "Token não encontrado ou já revogado");
    }

    private static Map<String, Object> view(ScimTokenStore.TokenInfo info) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", info.id());
        m.put("providerId", info.providerId());
        m.put("tenantId", info.tenantId());
        m.put("description", info.description());
        m.put("createdBy", info.createdBy());
        m.put("createdAt", info.createdAt());
        m.put("expiresAt", info.expiresAt());
        m.put("revokedAt", info.revokedAt());
        m.put("lastUsedAt", info.lastUsedAt());
        return m;
    }

    private static Optional<UserEntity> administrator() {
        return ArchbaseCurrentUser.of(SecurityContextHolder.getContext().getAuthentication())
                .filter(u -> Boolean.TRUE.equals(u.getIsAdministrator()) && u.isEnabled());
    }

    private static ResponseEntity<Map<String, Object>> error(HttpStatus status, String code, String message) {
        return ResponseEntity.status(status).body(Map.of("status", status.value(), "code", code, "message", message));
    }
}
