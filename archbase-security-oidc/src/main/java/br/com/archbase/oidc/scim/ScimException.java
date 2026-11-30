package br.com.archbase.oidc.scim;

/**
 * Erro devolvido no formato SCIM ({@code urn:ietf:params:scim:api:messages:2.0:Error}, RFC 7644 §3.12).
 *
 * @since 4.1.0
 */
public class ScimException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final int status;
    private final String scimType;

    public ScimException(int status, String scimType, String detail) {
        super(detail);
        this.status = status;
        this.scimType = scimType;
    }

    public int status() {
        return status;
    }

    public String scimType() {
        return scimType;
    }

    static ScimException notFound() {
        return new ScimException(404, null, "Recurso não encontrado");
    }

    static ScimException invalidValue(String detail) {
        return new ScimException(400, "invalidValue", detail);
    }

    static ScimException uniqueness(String detail) {
        return new ScimException(409, "uniqueness", detail);
    }
}
