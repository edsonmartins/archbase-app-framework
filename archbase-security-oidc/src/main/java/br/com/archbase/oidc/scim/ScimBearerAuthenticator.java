package br.com.archbase.oidc.scim;

import br.com.archbase.oidc.config.ArchbaseOidcProperties;
import br.com.archbase.security.auth.external.ExternalBearerAuthenticator;
import br.com.archbase.security.auth.external.ExternalTokenCheck;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;

/**
 * Autentica o IdP no {@code /scim/v2} pelo token SCIM ({@code scim_...}).
 *
 * <p>O token só vale nas rotas SCIM: em qualquer outra é recusado, para que um token vazado do IdP não sirva de
 * credencial no resto da API. O tenant vem do token; o filtro recusa {@code X-TENANT-ID} diferente
 * ({@code TENANT_MISMATCH}).
 *
 * @since 4.1.0
 */
public class ScimBearerAuthenticator implements ExternalBearerAuthenticator {

    public static final String BASE_PATH = "/scim/v2";

    /** Antes do OIDC. O prefixo não colide com JWT, que sempre começa com {@code eyJ}. */
    public static final int ORDER = ExternalBearerAuthenticator.ORDER_OIDC - 50;

    private static final Logger log = LoggerFactory.getLogger(ScimBearerAuthenticator.class);

    private final ScimTokenStore tokens;
    private final ArchbaseOidcProperties properties;

    public ScimBearerAuthenticator(ScimTokenStore tokens, ArchbaseOidcProperties properties) {
        this.tokens = tokens;
        this.properties = properties;
    }

    @Override
    public boolean supports(String token) {
        return token != null && token.startsWith(ScimTokenStore.PREFIX);
    }

    @Override
    public ExternalTokenCheck check(String token, HttpServletRequest request) {
        if (!isScimPath(request)) {
            return ExternalTokenCheck.rejected(401, "INVALID_TOKEN", "Token SCIM só vale em " + BASE_PATH);
        }
        ScimTokenStore.TokenInfo info = tokens.findActive(token).orElse(null);
        if (info == null) {
            return ExternalTokenCheck.rejected(401, "INVALID_TOKEN", "Token SCIM inválido, expirado ou revogado");
        }
        ArchbaseOidcProperties.Provider provider = properties.getProviders().get(info.providerId());
        if (provider == null || !provider.getScim().isEnabled()) {
            log.warn("scim.token.provider_disabled id={} provider={}", info.id(), info.providerId());
            return ExternalTokenCheck.rejected(401, "INVALID_TOKEN", "Token SCIM inválido, expirado ou revogado");
        }
        return ExternalTokenCheck.accepted(info.tenantId(), info);
    }

    @Override
    public Authentication authenticate(ExternalTokenCheck check, HttpServletRequest request) {
        ScimTokenStore.TokenInfo info = (ScimTokenStore.TokenInfo) check.claims();
        try {
            tokens.touch(info.id());
        } catch (RuntimeException e) {
            log.debug("scim.token.touch_failed id={} cause={}", info.id(), e.getMessage());
        }
        return new ScimAuthentication(info.providerId(), info.tenantId(), info.id());
    }

    @Override
    public void onRejected(String code, HttpServletRequest request) {
        log.info("scim.auth.rejected code={} {} {}", code, request.getMethod(), request.getRequestURI());
    }

    static boolean isScimPath(HttpServletRequest request) {
        String path = request.getRequestURI();
        String context = request.getContextPath();
        if (context != null && !context.isEmpty() && path.startsWith(context)) {
            path = path.substring(context.length());
        }
        return path.equals(BASE_PATH) || path.startsWith(BASE_PATH + "/");
    }
}
