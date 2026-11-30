package br.com.archbase.oidc.scim;

import org.springframework.security.authentication.AbstractAuthenticationToken;

import java.util.List;

/**
 * Quem chama o {@code /scim/v2}: um IdP, com um token SCIM de um provedor e de um tenant. Não é um usuário do
 * Archbase e não tem autoridade nenhuma; só o {@link ScimController} o aceita.
 *
 * @since 4.1.0
 */
public class ScimAuthentication extends AbstractAuthenticationToken {

    private static final long serialVersionUID = 1L;

    private final String providerId;
    private final String tenantId;
    private final String tokenId;

    public ScimAuthentication(String providerId, String tenantId, String tokenId) {
        super(List.of());
        this.providerId = providerId;
        this.tenantId = tenantId;
        this.tokenId = tokenId;
        setAuthenticated(true);
    }

    public String providerId() {
        return providerId;
    }

    public String tenantId() {
        return tenantId;
    }

    public String tokenId() {
        return tokenId;
    }

    /** Vai para a coluna de quem alterou o usuário. */
    public String actor() {
        return "scim:" + providerId;
    }

    @Override
    public Object getCredentials() {
        return "";
    }

    @Override
    public Object getPrincipal() {
        return actor();
    }
}
