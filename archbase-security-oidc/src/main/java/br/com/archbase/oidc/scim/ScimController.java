package br.com.archbase.oidc.scim;

import br.com.archbase.validation.exception.ArchbaseValidationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Servidor SCIM 2.0 (RFC 7643/7644) de usuários, para Entra ID, Okta e qualquer IdP que provisione por SCIM.
 *
 * <p>Só aceita {@link ScimAuthentication}: um JWT do Archbase ou um token de IdP que chegue aqui recebe {@code 403}.
 * Não há {@code /Groups}, bulk, ordenação nem filtros compostos — {@code /ServiceProviderConfig} declara isso, e os
 * IdPs se ajustam.
 *
 * @since 4.1.0
 */
@RestController
@RequestMapping(value = ScimBearerAuthenticator.BASE_PATH,
        produces = {ScimController.SCIM_JSON, MediaType.APPLICATION_JSON_VALUE})
public class ScimController {

    public static final String SCIM_JSON = "application/scim+json";
    static final String ERROR = "urn:ietf:params:scim:api:messages:2.0:Error";

    private static final Logger log = LoggerFactory.getLogger(ScimController.class);
    private static final MediaType SCIM = MediaType.parseMediaType(SCIM_JSON);

    private final ScimUserService service;

    public ScimController(ScimUserService service) {
        this.service = service;
    }

    @GetMapping("/Users")
    public ResponseEntity<Map<String, Object>> list(@RequestParam(required = false) String filter,
                                                    @RequestParam(required = false) Integer startIndex,
                                                    @RequestParam(required = false) Integer count) {
        ScimUserService.Page page = service.list(caller(), filter, startIndex, count);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("schemas", List.of(ScimUserService.LIST_RESPONSE));
        body.put("totalResults", page.totalResults());
        body.put("startIndex", page.startIndex());
        body.put("itemsPerPage", page.resources().size());
        body.put("Resources", page.resources().stream()
                .map(u -> ScimUserService.toResource(u, location(u.user().getId()))).toList());
        return ok(body);
    }

    @GetMapping("/Users/{id}")
    public ResponseEntity<Map<String, Object>> get(@PathVariable String id) {
        return ok(resource(service.get(caller(), id)));
    }

    @PostMapping("/Users")
    public ResponseEntity<Map<String, Object>> create(@RequestBody Map<String, Object> body) {
        ScimUserService.ScimUser user = service.create(caller(), body);
        return ResponseEntity.status(HttpStatus.CREATED).contentType(SCIM)
                .header("Location", location(user.user().getId())).body(resource(user));
    }

    @PutMapping("/Users/{id}")
    public ResponseEntity<Map<String, Object>> replace(@PathVariable String id, @RequestBody Map<String, Object> body) {
        return ok(resource(service.replace(caller(), id, body)));
    }

    @PatchMapping("/Users/{id}")
    public ResponseEntity<Map<String, Object>> patch(@PathVariable String id, @RequestBody Map<String, Object> body) {
        return ok(resource(service.patch(caller(), id, body)));
    }

    @DeleteMapping("/Users/{id}")
    public ResponseEntity<Void> delete(@PathVariable String id) {
        service.delete(caller(), id);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/ServiceProviderConfig")
    public ResponseEntity<Map<String, Object>> serviceProviderConfig() {
        caller();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("schemas", List.of("urn:ietf:params:scim:schemas:core:2.0:ServiceProviderConfig"));
        body.put("patch", Map.of("supported", true));
        body.put("bulk", Map.of("supported", false, "maxOperations", 0, "maxPayloadSize", 0));
        body.put("filter", Map.of("supported", true, "maxResults", ScimUserService.MAX_COUNT));
        body.put("changePassword", Map.of("supported", false));
        body.put("sort", Map.of("supported", false));
        body.put("etag", Map.of("supported", false));
        body.put("authenticationSchemes", List.of(Map.of("type", "oauthbearertoken", "name", "Token SCIM",
                "description", "Token gerado pelo administrador do tenant em /api/v1/security/scim/tokens")));
        return ok(body);
    }

    @GetMapping("/ResourceTypes")
    public ResponseEntity<Map<String, Object>> resourceTypes() {
        caller();
        Map<String, Object> user = new LinkedHashMap<>();
        user.put("schemas", List.of("urn:ietf:params:scim:schemas:core:2.0:ResourceType"));
        user.put("id", "User");
        user.put("name", "User");
        user.put("endpoint", "/Users");
        user.put("schema", ScimUserService.CORE_USER);
        user.put("schemaExtensions", List.of(Map.of("schema", ScimUserService.ENTERPRISE_USER, "required", false)));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("schemas", List.of(ScimUserService.LIST_RESPONSE));
        body.put("totalResults", 1);
        body.put("Resources", List.of(user));
        return ok(body);
    }

    @GetMapping("/Schemas")
    public ResponseEntity<Map<String, Object>> schemas() {
        caller();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("schemas", List.of(ScimUserService.LIST_RESPONSE));
        body.put("totalResults", 2);
        body.put("Resources", List.of(
                Map.of("id", ScimUserService.CORE_USER, "name", "User", "attributes", List.of(
                        attribute("userName", true), attribute("displayName", false), attribute("nickName", false),
                        attribute("externalId", false), attribute("active", false), attribute("emails", false),
                        attribute("name", false))),
                Map.of("id", ScimUserService.ENTERPRISE_USER, "name", "EnterpriseUser", "attributes",
                        List.of(attribute("employeeNumber", false)))));
        return ok(body);
    }

    // ------------------------------------------------------------------ erros

    @ExceptionHandler(ScimException.class)
    public ResponseEntity<Map<String, Object>> scimError(ScimException e) {
        return error(e.status(), e.scimType(), e.getMessage());
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, Object>> unreadable(HttpMessageNotReadableException e) {
        return error(400, "invalidSyntax", "Corpo JSON inválido");
    }

    /** Corrida entre dois provisionamentos do mesmo usuário, ou e-mail repetido que o banco recusou. */
    @ExceptionHandler({DataIntegrityViolationException.class, ArchbaseValidationException.class})
    public ResponseEntity<Map<String, Object>> conflict(RuntimeException e) {
        log.info("scim.conflict cause={}", e.getMessage());
        return error(409, "uniqueness", "Conflito com um usuário existente");
    }

    private static ResponseEntity<Map<String, Object>> error(int status, String scimType, String detail) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("schemas", List.of(ERROR));
        body.put("status", String.valueOf(status));
        if (scimType != null) {
            body.put("scimType", scimType);
        }
        body.put("detail", detail);
        return ResponseEntity.status(status).contentType(SCIM).body(body);
    }

    // ------------------------------------------------------------------ internos

    private static ScimAuthentication caller() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication instanceof ScimAuthentication scim) {
            return scim;
        }
        throw new ScimException(403, null, "O /scim/v2 só aceita token SCIM");
    }

    private Map<String, Object> resource(ScimUserService.ScimUser user) {
        return ScimUserService.toResource(user, location(user.user().getId()));
    }

    private static String location(String id) {
        String path = ScimBearerAuthenticator.BASE_PATH + "/Users/" + id;
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            jakarta.servlet.http.HttpServletRequest request = attributes.getRequest();
            StringBuffer url = request.getRequestURL();
            String base = url.substring(0, url.length() - request.getRequestURI().length());
            return base + request.getContextPath() + path;
        }
        return path;
    }

    private static ResponseEntity<Map<String, Object>> ok(Map<String, Object> body) {
        return ResponseEntity.ok().contentType(SCIM).body(body);
    }

    private static Map<String, Object> attribute(String name, boolean required) {
        return Map.of("name", name, "required", required, "mutability", "readWrite");
    }
}
