package br.com.archbase.oidc.scim;

import br.com.archbase.oidc.config.ArchbaseOidcProperties;
import br.com.archbase.oidc.user.ExternalIdentityStore;
import br.com.archbase.security.domain.dto.UserDto;
import br.com.archbase.security.persistence.UserEntity;
import br.com.archbase.security.repository.AccessTokenJpaRepository;
import br.com.archbase.security.repository.UserJpaRepository;
import br.com.archbase.security.service.UserServiceListener;
import br.com.archbase.security.usecase.UserUseCase;
import jakarta.persistence.EntityManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Usuários do {@code /scim/v2}: o que o IdP pode ver e mudar, e como cada atributo SCIM vira campo do usuário.
 *
 * <h2>O que o IdP enxerga</h2>
 * Um usuário do tenant do token é visível para o provedor quando é gerenciado por ele (e não foi removido), ou, com
 * {@code scim.allow-link-existing}, quando não é gerenciado por ninguém e não é administrador — é o que permite ao
 * IdP achar pelo filtro quem já existia e assumi-lo. Administradores nunca são assumidos; um administrador já
 * gerenciado continua visível, mas não pode ser alterado ({@code 403}).
 *
 * <h2>O que o IdP muda</h2>
 * Só identificação e situação: {@code userName}, e-mail, nome, apelido, {@code employeeNumber} e {@code active}.
 * Grupos, perfil, permissões e {@code isAdministrator} são do Archbase; atributos fora da lista são ignorados (o
 * Entra ID manda cargo, endereço, telefone conforme o mapeamento). Senha nunca.
 *
 * <h2>Remoção</h2>
 * {@code DELETE} e {@code active=false} desativam o usuário e revogam as sessões locais dele; o registro nunca é
 * apagado (trilha, Envers e chaves da aplicação apontam para ele).
 *
 * <p>Criação passa por {@link UserUseCase#createUser} — o {@code UserServiceListener} da aplicação é chamado, como no
 * cadastro pela tela. A alteração grava direto (o {@code updateUser} do serviço exige um usuário logado, e quem chama
 * é o IdP) e chama o mesmo listener.
 *
 * @since 4.1.0
 */
public class ScimUserService {

    static final String CORE_USER = "urn:ietf:params:scim:schemas:core:2.0:User";
    static final String ENTERPRISE_USER = "urn:ietf:params:scim:schemas:extension:enterprise:2.0:User";
    static final String LIST_RESPONSE = "urn:ietf:params:scim:api:messages:2.0:ListResponse";

    static final int DEFAULT_COUNT = 100;
    static final int MAX_COUNT = 200;

    private static final Logger log = LoggerFactory.getLogger(ScimUserService.class);

    /** {@code atributo eq "valor"}: o único filtro que Entra ID e Okta mandam. */
    private static final Pattern EQ_FILTER = Pattern.compile(
            "^\\s*([A-Za-z0-9.:_]+)\\s+eq\\s+\"((?:[^\"\\\\]|\\\\.)*)\"\\s*$", Pattern.CASE_INSENSITIVE);

    /** {@code emails[type eq "work"].value} e semelhantes. */
    private static final Pattern EMAIL_VALUE_PATH = Pattern.compile("^emails(\\[.*])?\\.value$");

    private final UserJpaRepository users;
    private final UserUseCase userService;
    private final UserServiceListener listener;
    private final AccessTokenJpaRepository localTokens;
    private final ScimUserStore managed;
    private final ExternalIdentityStore links;
    private final ArchbaseOidcProperties properties;
    private final EntityManager entityManager;
    private final TransactionTemplate transaction;

    public ScimUserService(UserJpaRepository users, UserUseCase userService, UserServiceListener listener,
                           AccessTokenJpaRepository localTokens, ScimUserStore managed, ExternalIdentityStore links,
                           ArchbaseOidcProperties properties, EntityManager entityManager,
                           TransactionTemplate transaction) {
        this.users = users;
        this.userService = userService;
        this.listener = listener;
        this.localTokens = localTokens;
        this.managed = managed;
        this.links = links;
        this.properties = properties;
        this.entityManager = entityManager;
        this.transaction = transaction;
    }

    /** Usuário e o {@code externalId} que o provedor deu a ele. */
    public record ScimUser(UserEntity user, String externalId) {
    }

    public record Page(List<ScimUser> resources, int totalResults, int startIndex) {
    }

    // ------------------------------------------------------------------ leitura

    public ScimUser get(ScimAuthentication caller, String id) {
        return transaction.execute(tx -> visible(caller, id).orElseThrow(ScimException::notFound));
    }

    public Page list(ScimAuthentication caller, String filter, Integer startIndex, Integer count) {
        int start = startIndex == null || startIndex < 1 ? 1 : startIndex;
        int size = count == null ? DEFAULT_COUNT : Math.max(0, Math.min(count, MAX_COUNT));
        return transaction.execute(tx -> {
            if (filter == null || filter.isBlank()) {
                int total = managed.count(caller.providerId(), caller.tenantId());
                List<ScimUser> page = new ArrayList<>();
                for (String userId : managed.listUserIds(caller.providerId(), caller.tenantId(), start - 1, size)) {
                    visible(caller, userId).ifPresent(page::add);
                }
                return new Page(page, total, start);
            }
            List<ScimUser> found = filtered(caller, filter);
            List<ScimUser> page = found.stream().skip(start - 1L).limit(size).toList();
            return new Page(page, found.size(), start);
        });
    }

    private List<ScimUser> filtered(ScimAuthentication caller, String filter) {
        Matcher m = EQ_FILTER.matcher(filter);
        if (!m.matches()) {
            throw new ScimException(400, "invalidFilter", "Só é aceito o filtro: atributo eq \"valor\"");
        }
        String attribute = m.group(1).toLowerCase(Locale.ROOT);
        String value = m.group(2).replace("\\\"", "\"").replace("\\\\", "\\");
        List<String> ids = switch (attribute) {
            case "username" -> entityManager.createQuery(
                            "select u.id from UserEntity u where lower(u.userName) = lower(:v)", String.class)
                    .setParameter("v", value).getResultList();
            case "emails", "emails.value" -> users.findByEmail(value).map(UserEntity::getId).stream().toList();
            case "externalid" -> managed.findByExternalId(caller.providerId(), caller.tenantId(), value)
                    .map(ScimUserStore.Managed::userId).stream().toList();
            case "id" -> List.of(value);
            default -> throw new ScimException(400, "invalidFilter",
                    "Atributo não filtrável: " + m.group(1) + " (aceitos: userName, externalId, emails.value, id)");
        };
        List<ScimUser> result = new ArrayList<>();
        for (String id : ids) {
            visible(caller, id).ifPresent(result::add);
        }
        return result;
    }

    // ------------------------------------------------------------------ escrita

    public ScimUser create(ScimAuthentication caller, Map<String, Object> body) {
        Draft draft = Draft.empty();
        draft.apply(body);
        draft.requireIdentity();
        return transaction.execute(tx -> {
            Optional<UserEntity> existing = users.findByEmail(draft.email());
            if (existing.isPresent()) {
                return adopt(caller, existing.get(), draft);
            }
            if (draft.externalId != null
                    && managed.findByExternalId(caller.providerId(), caller.tenantId(), draft.externalId).isPresent()) {
                throw ScimException.uniqueness("externalId já usado por outro usuário deste provedor");
            }
            UserEntity novo = UserEntity.builder()
                    .id(UUID.randomUUID().toString())
                    .createEntityDate(LocalDateTime.now())
                    .createdByUser(caller.actor())
                    .name(draft.name())
                    .description("Criado por SCIM pelo provedor " + caller.providerId())
                    .userName(draft.userName)
                    .email(draft.email())
                    .nickname(draft.nickName)
                    .employeeId(draft.employeeNumber)
                    // A porta de entrada é o IdP: sem senha local e sem poder criar uma por redefinição.
                    .password(null)
                    .allowPasswordChange(false)
                    .changePasswordOnNextLogin(false)
                    .passwordNeverExpires(true)
                    .isAdministrator(false)
                    .accountDeactivated(!draft.activeOrDefault())
                    .accountLocked(false)
                    .allowMultipleLogins(true)
                    .unlimitedAccessHours(true)
                    .build();
            String userId = userService.createUser(novo.toDto()).getId();
            managed.manage(caller.providerId(), caller.tenantId(), userId, draft.externalId);
            linkSubject(caller, draft.externalId, userId);
            log.info("scim.user.created provider={} tenant={} userId={} active={}", caller.providerId(),
                    caller.tenantId(), userId, draft.activeOrDefault());
            return load(caller, userId);
        });
    }

    /** {@code POST} de alguém que já existe no tenant: assume, se puder, em vez de duplicar. */
    private ScimUser adopt(ScimAuthentication caller, UserEntity user, Draft draft) {
        Optional<ScimUserStore.Managed> current = managed.find(caller.tenantId(), user.getId());
        boolean ours = current.map(c -> c.providerId().equals(caller.providerId())).orElse(false);
        if (ours && !current.get().removed()) {
            throw ScimException.uniqueness("Usuário já provisionado por este provedor: " + draft.email());
        }
        if (current.isPresent() && !ours) {
            throw ScimException.uniqueness("Usuário gerenciado por outro provedor: " + draft.email());
        }
        if (Boolean.TRUE.equals(user.getIsAdministrator())) {
            throw ScimException.uniqueness("Administrador não é gerenciado por SCIM: " + draft.email());
        }
        if (!ours && !scim(caller).isAllowLinkExisting()) {
            throw ScimException.uniqueness("Usuário já existe no tenant: " + draft.email());
        }
        // Volta a ser gerenciado (ou passa a ser): os atributos do POST valem, inclusive active.
        Draft full = Draft.from(user);
        full.overwriteWith(draft);
        save(caller, user, full);
        log.info("scim.user.adopted provider={} tenant={} userId={} reactivated={}", caller.providerId(),
                caller.tenantId(), user.getId(), ours);
        return load(caller, user.getId());
    }

    public ScimUser replace(ScimAuthentication caller, String id, Map<String, Object> body) {
        Draft draft = Draft.empty();
        draft.apply(body);
        draft.requireIdentity();
        return transaction.execute(tx -> {
            UserEntity user = writable(caller, id);
            save(caller, user, draft);
            return load(caller, id);
        });
    }

    @SuppressWarnings("unchecked")
    public ScimUser patch(ScimAuthentication caller, String id, Map<String, Object> body) {
        Object ops = body == null ? null : caseInsensitive(body, "Operations");
        if (!(ops instanceof List<?> operations) || operations.isEmpty()) {
            throw new ScimException(400, "invalidSyntax", "PatchOp sem Operations");
        }
        return transaction.execute(tx -> {
            UserEntity user = writable(caller, id);
            Draft draft = Draft.from(user);
            draft.externalId = managed.find(caller.tenantId(), id).map(ScimUserStore.Managed::externalId).orElse(null);
            for (Object o : operations) {
                if (!(o instanceof Map<?, ?> op)) {
                    throw new ScimException(400, "invalidSyntax", "Operação inválida");
                }
                draft.patch((Map<String, Object>) op);
            }
            draft.requireIdentity();
            save(caller, user, draft);
            return load(caller, id);
        });
    }

    public void delete(ScimAuthentication caller, String id) {
        transaction.executeWithoutResult(tx -> {
            UserEntity user = writable(caller, id);
            Draft draft = Draft.from(user);
            draft.externalId = managed.find(caller.tenantId(), id).map(ScimUserStore.Managed::externalId).orElse(null);
            draft.active = false;
            save(caller, user, draft);
            managed.markRemoved(caller.tenantId(), id);
            log.info("scim.user.removed provider={} tenant={} userId={} (desativado, não apagado)",
                    caller.providerId(), caller.tenantId(), id);
        });
    }

    // ------------------------------------------------------------------ internos

    private UserEntity writable(ScimAuthentication caller, String id) {
        ScimUser found = visible(caller, id).orElseThrow(ScimException::notFound);
        if (Boolean.TRUE.equals(found.user().getIsAdministrator())) {
            throw new ScimException(403, null, "Administrador não é alterado por SCIM");
        }
        return found.user();
    }

    private void save(ScimAuthentication caller, UserEntity user, Draft draft) {
        if (!draft.email().equalsIgnoreCase(String.valueOf(user.getEmail()))) {
            users.findByEmail(draft.email()).filter(other -> !other.getId().equals(user.getId())).ifPresent(other -> {
                throw ScimException.uniqueness("E-mail já usado por outro usuário: " + draft.email());
            });
        }
        if (draft.externalId != null) {
            managed.findByExternalId(caller.providerId(), caller.tenantId(), draft.externalId)
                    .filter(other -> !other.userId().equals(user.getId())).ifPresent(other -> {
                        throw ScimException.uniqueness("externalId já usado por outro usuário deste provedor");
                    });
        }
        UserDto before = withoutPassword(user.toDto());
        boolean wasActive = !Boolean.TRUE.equals(user.getAccountDeactivated());

        user.setUserName(draft.userName);
        user.setEmail(draft.email());
        user.setName(draft.name());
        user.setNickname(draft.nickName);
        user.setEmployeeId(draft.employeeNumber);
        user.setAccountDeactivated(!draft.activeOrDefault());
        user.setUpdateEntityDate(LocalDateTime.now());
        user.setLastModifiedByUser(caller.actor());

        UserDto received = withoutPassword(user.toDto());
        listener.onBeforeUpdate(received);
        UserEntity saved = users.saveAndFlush(user);
        managed.manage(caller.providerId(), caller.tenantId(), user.getId(), draft.externalId);
        linkSubject(caller, draft.externalId, user.getId());
        if (wasActive && !draft.activeOrDefault()) {
            int revoked = localTokens.revokeAllTokensOfUser(user.getId());
            log.info("scim.user.deactivated provider={} tenant={} userId={} localSessionsRevoked={}",
                    caller.providerId(), caller.tenantId(), user.getId(), revoked);
        }
        listener.onAfterUpdate(received, before, withoutPassword(saved.toDto()));
    }

    private void linkSubject(ScimAuthentication caller, String externalId, String userId) {
        if (externalId != null && scim(caller).isExternalIdIsSubject()) {
            links.link(caller.providerId(), caller.tenantId(), externalId, userId);
        }
    }

    private Optional<ScimUser> visible(ScimAuthentication caller, String id) {
        Optional<UserEntity> user = users.findByIdWithGroupsAndProfile(id);
        if (user.isEmpty()) {
            return Optional.empty();
        }
        Optional<ScimUserStore.Managed> m = managed.find(caller.tenantId(), id);
        if (m.isPresent()) {
            boolean ours = m.get().providerId().equals(caller.providerId()) && !m.get().removed();
            return ours ? Optional.of(new ScimUser(user.get(), m.get().externalId())) : Optional.empty();
        }
        if (scim(caller).isAllowLinkExisting() && !Boolean.TRUE.equals(user.get().getIsAdministrator())) {
            return Optional.of(new ScimUser(user.get(), null));
        }
        return Optional.empty();
    }

    private ScimUser load(ScimAuthentication caller, String id) {
        UserEntity user = users.findByIdWithGroupsAndProfile(id).orElseThrow(ScimException::notFound);
        return new ScimUser(user, managed.find(caller.tenantId(), id).map(ScimUserStore.Managed::externalId)
                .orElse(null));
    }

    private ArchbaseOidcProperties.Scim scim(ScimAuthentication caller) {
        return properties.getProviders().get(caller.providerId()).getScim();
    }

    private static UserDto withoutPassword(UserDto dto) {
        dto.setPassword(null);
        return dto;
    }

    static Object caseInsensitive(Map<String, Object> map, String key) {
        for (Map.Entry<String, Object> e : map.entrySet()) {
            if (e.getKey().equalsIgnoreCase(key)) {
                return e.getValue();
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ atributos

    /**
     * Os atributos SCIM que o Archbase guarda. Nome do usuário: {@code displayName}, senão {@code name.formatted},
     * senão {@code givenName familyName}, senão o {@code userName}.
     */
    static final class Draft {
        String userName;
        String email;
        String displayName;
        String formatted;
        String givenName;
        String familyName;
        String nickName;
        String externalId;
        String employeeNumber;
        Boolean active;

        static Draft empty() {
            return new Draft();
        }

        static Draft from(UserEntity user) {
            Draft d = new Draft();
            d.userName = user.getUsername();
            d.email = user.getEmail();
            d.displayName = user.getName();
            d.nickName = user.getNickname();
            d.employeeNumber = user.getEmployeeId();
            d.active = !Boolean.TRUE.equals(user.getAccountDeactivated());
            return d;
        }

        /** Campos que o POST trouxe valem sobre os atuais. */
        void overwriteWith(Draft other) {
            userName = other.userName;
            email = other.email;
            if (other.displayName != null || other.formatted != null || other.givenName != null
                    || other.familyName != null) {
                displayName = other.displayName;
                formatted = other.formatted;
                givenName = other.givenName;
                familyName = other.familyName;
            }
            if (other.nickName != null) {
                nickName = other.nickName;
            }
            if (other.employeeNumber != null) {
                employeeNumber = other.employeeNumber;
            }
            externalId = other.externalId;
            active = other.active;
        }

        String email() {
            if (email != null && !email.isBlank()) {
                return email.trim();
            }
            return userName != null && userName.contains("@") ? userName.trim() : null;
        }

        String name() {
            if (displayName != null && !displayName.isBlank()) {
                return displayName.trim();
            }
            if (formatted != null && !formatted.isBlank()) {
                return formatted.trim();
            }
            String combined = ((givenName == null ? "" : givenName) + " " + (familyName == null ? "" : familyName))
                    .trim();
            return combined.isEmpty() ? userName : combined;
        }

        boolean activeOrDefault() {
            return active == null || active;
        }

        void requireIdentity() {
            if (userName == null || userName.isBlank()) {
                throw ScimException.invalidValue("userName é obrigatório");
            }
            if (email() == null) {
                throw ScimException.invalidValue("E-mail obrigatório: envie emails ou um userName que seja e-mail");
            }
        }

        /** Corpo de POST/PUT, ou o valor-objeto de uma operação PATCH sem {@code path}. */
        @SuppressWarnings("unchecked")
        void apply(Map<String, Object> attributes) {
            if (attributes == null) {
                return;
            }
            for (Map.Entry<String, Object> e : attributes.entrySet()) {
                String key = e.getKey().toLowerCase(Locale.ROOT);
                Object value = e.getValue();
                switch (key) {
                    case "username" -> userName = text(value);
                    case "externalid" -> externalId = text(value);
                    case "displayname" -> displayName = text(value);
                    case "nickname" -> nickName = text(value);
                    case "active" -> active = bool(value);
                    case "emails" -> email = primaryEmail(value);
                    case "name" -> {
                        if (value instanceof Map<?, ?> name) {
                            Map<String, Object> n = (Map<String, Object>) name;
                            formatted = text(caseInsensitive(n, "formatted"));
                            givenName = text(caseInsensitive(n, "givenName"));
                            familyName = text(caseInsensitive(n, "familyName"));
                        }
                    }
                    default -> {
                        if (key.equals(ENTERPRISE_USER.toLowerCase(Locale.ROOT)) && value instanceof Map<?, ?> ext) {
                            employeeNumber = text(caseInsensitive((Map<String, Object>) ext, "employeeNumber"));
                        } else if (key.equals(ENTERPRISE_USER.toLowerCase(Locale.ROOT) + ":employeenumber")) {
                            employeeNumber = text(value);
                        }
                        // Os demais atributos (cargo, endereço, telefone...) não têm onde ficar: ignorados.
                    }
                }
            }
        }

        @SuppressWarnings("unchecked")
        void patch(Map<String, Object> op) {
            String kind = String.valueOf(caseInsensitive(op, "op")).toLowerCase(Locale.ROOT);
            Object rawPath = caseInsensitive(op, "path");
            Object value = caseInsensitive(op, "value");
            if (!kind.equals("add") && !kind.equals("replace") && !kind.equals("remove")) {
                throw new ScimException(400, "invalidSyntax", "op inválido: " + kind);
            }
            if (rawPath == null || String.valueOf(rawPath).isBlank()) {
                if (kind.equals("remove")) {
                    throw new ScimException(400, "noTarget", "remove exige path");
                }
                if (!(value instanceof Map<?, ?> map)) {
                    throw new ScimException(400, "invalidValue", "Sem path, value precisa ser um objeto");
                }
                apply((Map<String, Object>) map);
                return;
            }
            String path = String.valueOf(rawPath).trim().toLowerCase(Locale.ROOT);
            boolean remove = kind.equals("remove");
            Object single = unwrap(value);
            switch (path) {
                case "active" -> active = remove ? active : bool(single);
                case "username" -> userName = remove ? userName : text(single);
                case "displayname" -> displayName = remove ? null : text(single);
                case "nickname" -> nickName = remove ? null : text(single);
                case "externalid" -> externalId = remove ? null : text(single);
                case "name.formatted" -> formatted = remove ? null : text(single);
                case "name.givenname" -> givenName = remove ? null : text(single);
                case "name.familyname" -> familyName = remove ? null : text(single);
                case "name" -> {
                    if (!remove && value instanceof Map<?, ?>) {
                        apply(Map.of("name", value));
                    }
                }
                case "emails" -> {
                    if (!remove) {
                        email = primaryEmail(value);
                    }
                }
                default -> {
                    if (EMAIL_VALUE_PATH.matcher(path).matches()) {
                        if (!remove) {
                            email = text(single);
                        }
                    } else if (path.equals(ENTERPRISE_USER.toLowerCase(Locale.ROOT) + ":employeenumber")) {
                        employeeNumber = remove ? null : text(single);
                    } else if (path.equals(ENTERPRISE_USER.toLowerCase(Locale.ROOT)) && value instanceof Map<?, ?>) {
                        apply(Map.of(ENTERPRISE_USER, value));
                    } else {
                        log.debug("scim.patch.ignored path={}", path);
                    }
                }
            }
            if (displayName == null && formatted == null && givenName == null && familyName == null) {
                displayName = userName;
            }
        }

        /** {@code [{"value": "x"}]} → {@code "x"}: o Entra às vezes manda atributo simples assim. */
        private static Object unwrap(Object value) {
            if (value instanceof List<?> list && list.size() == 1) {
                Object first = list.get(0);
                if (first instanceof Map<?, ?> m && m.containsKey("value")) {
                    return m.get("value");
                }
                return first;
            }
            return value;
        }

        @SuppressWarnings("unchecked")
        private static String primaryEmail(Object value) {
            if (!(value instanceof List<?> list) || list.isEmpty()) {
                return null;
            }
            Map<String, Object> chosen = null;
            for (Object o : list) {
                if (o instanceof Map<?, ?> m) {
                    Map<String, Object> e = (Map<String, Object>) m;
                    if (Boolean.TRUE.equals(bool(caseInsensitive(e, "primary")))) {
                        chosen = e;
                        break;
                    }
                    if (chosen == null || "work".equalsIgnoreCase(String.valueOf(caseInsensitive(e, "type")))) {
                        chosen = e;
                    }
                }
            }
            return chosen == null ? null : text(caseInsensitive(chosen, "value"));
        }

        private static String text(Object value) {
            if (value == null) {
                return null;
            }
            String s = String.valueOf(value).trim();
            return s.isEmpty() ? null : s;
        }

        /** Aceita booleano e texto ({@code "False"}, como o Entra manda). */
        private static Boolean bool(Object value) {
            if (value instanceof Boolean b) {
                return b;
            }
            if (value instanceof String s) {
                if (s.equalsIgnoreCase("true")) {
                    return true;
                }
                if (s.equalsIgnoreCase("false")) {
                    return false;
                }
            }
            if (value == null) {
                return null;
            }
            throw ScimException.invalidValue("Valor booleano inválido: " + value);
        }
    }

    /** Representação SCIM do usuário. */
    static Map<String, Object> toResource(ScimUser scimUser, String location) {
        UserEntity user = scimUser.user();
        Map<String, Object> r = new LinkedHashMap<>();
        boolean enterprise = user.getEmployeeId() != null && !user.getEmployeeId().isBlank();
        r.put("schemas", enterprise ? List.of(CORE_USER, ENTERPRISE_USER) : List.of(CORE_USER));
        r.put("id", user.getId());
        if (scimUser.externalId() != null) {
            r.put("externalId", scimUser.externalId());
        }
        r.put("userName", user.getUsername());
        if (user.getName() != null) {
            r.put("name", Map.of("formatted", user.getName()));
            r.put("displayName", user.getName());
        }
        if (user.getNickname() != null) {
            r.put("nickName", user.getNickname());
        }
        if (user.getEmail() != null) {
            r.put("emails", List.of(Map.of("value", user.getEmail(), "type", "work", "primary", true)));
        }
        r.put("active", !Boolean.TRUE.equals(user.getAccountDeactivated()));
        if (enterprise) {
            r.put(ENTERPRISE_USER, Map.of("employeeNumber", user.getEmployeeId()));
        }
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("resourceType", "User");
        if (user.getCreateEntityDate() != null) {
            meta.put("created", iso(user.getCreateEntityDate()));
        }
        LocalDateTime modified = user.getUpdateEntityDate() != null ? user.getUpdateEntityDate()
                : user.getCreateEntityDate();
        if (modified != null) {
            meta.put("lastModified", iso(modified));
        }
        meta.put("location", location);
        r.put("meta", meta);
        return r;
    }

    private static String iso(LocalDateTime t) {
        return t.atZone(java.time.ZoneId.systemDefault()).toInstant().toString();
    }
}
