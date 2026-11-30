package br.com.archbase.oidc.it;

import br.com.archbase.oidc.scim.ScimTokenStore;
import br.com.archbase.oidc.scim.ScimUserStore;
import br.com.archbase.oidc.user.ExternalIdentityStore;
import br.com.archbase.security.persistence.UserEntity;
import br.com.archbase.security.repository.AccessTokenJpaRepository;
import br.com.archbase.security.repository.UserJpaRepository;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * Entrada de usuários por SCIM 2.0 de ponta a ponta: token SCIM gerado pelo administrador → filtro → {@code /scim/v2}
 * → usuário local. Os corpos são os que Entra ID e Okta mandam (incluindo o {@code "False"} em texto do Entra).
 */
@SpringBootTest(classes = OidcTestApplication.class)
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:archbase-oidc-scim;DB_CLOSE_DELAY=-1",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "archbase.security.jwt.secret-key=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=",
        "archbase.security.jwt.token-expiration=3600000",
        "archbase.security.jwt.refresh-expiration=86400000",
        "archbase.security.whitelist=",
        "archbase.security.cors.allowed-origins=*",
        "archbase.security.cors.allowed-methods=*",
        "archbase.security.cors.allowed-headers=*",
        "archbase.security.cors.allow-credentials=false",
        "archbase.app.tenant.default.id=tenant-teste"
})
@DisplayName("SCIM 2.0: o IdP cria, altera e desativa usuários do Archbase")
class ScimIntegrationTest {

    static final FakeOidcProvider IDP = new FakeOidcProvider();

    static final String TENANT = OidcTestApplication.TENANT;
    static final String SENHA = "senha-local";
    static final String EMAIL_ANA = "ana@empresa.com.br";
    static final String EMAIL_ADMIN = "admin@empresa.com.br";
    static final String USERS = "/scim/v2/Users";

    @DynamicPropertySource
    static void provedores(DynamicPropertyRegistry r) {
        String p = "archbase.security.oidc.providers.";
        provedor(r, "entra", "api://archbase");
        r.add(p + "entra.claims.subject", () -> "oid");
        r.add(p + "entra.scim.enabled", () -> "true");

        provedor(r, "okta", "api://okta");
        r.add(p + "okta.users.link-by-email", () -> "never");
        r.add(p + "okta.scim.enabled", () -> "true");
        r.add(p + "okta.scim.external-id-is-subject", () -> "true");

        provedor(r, "fechado", "api://fechado");
        r.add(p + "fechado.scim.enabled", () -> "true");
        r.add(p + "fechado.scim.allow-link-existing", () -> "false");

        provedor(r, "semscim", "api://semscim");
    }

    private static void provedor(DynamicPropertyRegistry r, String id, String audience) {
        String p = "archbase.security.oidc.providers." + id + ".";
        r.add(p + "issuer", () -> IDP.issuer(id));
        r.add(p + "jwks-uri", () -> IDP.jwksUri(id));
        r.add(p + "audiences[0]", () -> audience);
        r.add(p + "allow-insecure-http", () -> "true");
        r.add(p + "tenant.fixed", () -> TENANT);
    }

    @AfterAll
    static void desligar() {
        IDP.close();
    }

    @Autowired
    MockMvc mockMvc;
    @Autowired
    UserJpaRepository userRepository;
    @Autowired
    AccessTokenJpaRepository tokenRepository;
    @Autowired
    PasswordEncoder passwordEncoder;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    ExternalIdentityStore links;

    private final ObjectMapper json = new ObjectMapper();
    private UserEntity ana;
    private String admin;

    @BeforeEach
    void preparar() throws Exception {
        jdbc.update("DELETE FROM " + ScimTokenStore.TABLE);
        jdbc.update("DELETE FROM " + ScimUserStore.TABLE);
        jdbc.update("DELETE FROM " + ExternalIdentityStore.TABLE);
        tokenRepository.deleteAll();
        userRepository.deleteAll();
        ana = userRepository.save(usuario(EMAIL_ANA, false));
        userRepository.save(usuario(EMAIL_ADMIN, true));
        IDP.publish("rsa-1", true);
        admin = accessToken(EMAIL_ADMIN);
    }

    // ═══════════════════════════ tokens SCIM ═══════════════════════════

    @Nested
    @DisplayName("tokens SCIM: /api/v1/security/scim/tokens")
    class Tokens {

        @Test
        @DisplayName("administrador gera; o valor aparece uma vez e só o hash fica gravado")
        void geraUmaVez() throws Exception {
            MockHttpServletResponse r = criarToken(admin, "entra", null);
            assertThat(r.getStatus()).isEqualTo(201);
            JsonNode corpo = json.readTree(r.getContentAsString());
            String token = corpo.get("token").asString();
            assertThat(token).startsWith("scim_");
            assertThat(corpo.get("tenantId").asString()).isEqualTo(TENANT);

            JsonNode lista = json.readTree(mockMvc.perform(get("/api/v1/security/scim/tokens")
                    .header("Authorization", "Bearer " + admin)).andReturn().getResponse().getContentAsString());
            assertThat(lista).hasSize(1);
            assertThat(lista.get(0).has("token")).isFalse();
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM " + ScimTokenStore.TABLE + " WHERE TOKEN_HASH = ?",
                    Integer.class, token)).isZero();
        }

        @Test
        @DisplayName("quem não é administrador recebe 403")
        void soAdministrador() throws Exception {
            assertThat(criarToken(accessToken(EMAIL_ANA), "entra", null).getStatus()).isEqualTo(403);
        }

        @Test
        @DisplayName("provedor sem scim.enabled: 400 SCIM_DISABLED; validade acima do máximo: 400")
        void regras() throws Exception {
            assertCodigo(criarToken(admin, "semscim", null), 400, "SCIM_DISABLED");
            assertCodigo(criarToken(admin, "naoexiste", null), 400, "UNKNOWN_PROVIDER");
            assertCodigo(criarToken(admin, "entra", 366), 400, "INVALID_REQUEST");
        }

        @Test
        @DisplayName("revogado, o token deixa de entrar")
        void revoga() throws Exception {
            JsonNode corpo = json.readTree(criarToken(admin, "entra", null).getContentAsString());
            String token = corpo.get("token").asString();
            assertThat(scim(get(USERS), token).getStatus()).isEqualTo(200);

            assertThat(mockMvc.perform(delete("/api/v1/security/scim/tokens/" + corpo.get("id").asString())
                    .header("Authorization", "Bearer " + admin)).andReturn().getResponse().getStatus()).isEqualTo(204);

            assertThat(scim(get(USERS), token).getStatus()).isEqualTo(401);
        }

        @Test
        @DisplayName("token SCIM fora do /scim/v2 é recusado; JWT do Archbase no /scim/v2 também")
        void soNoScim() throws Exception {
            String token = tokenScim("entra");
            assertCodigo(mockMvc.perform(get("/teste/eu").header("Authorization", "Bearer " + token))
                    .andReturn().getResponse(), 401, "INVALID_TOKEN");
            assertCodigo(mockMvc.perform(get("/api/v1/security/scim/tokens").header("Authorization", "Bearer " + token))
                    .andReturn().getResponse(), 401, "INVALID_TOKEN");

            assertThat(scim(get(USERS), admin).getStatus()).isEqualTo(403);
        }

        @Test
        @DisplayName("o tenant vem do token: X-TENANT-ID diferente é 403 TENANT_MISMATCH")
        void tenantDoToken() throws Exception {
            MockHttpServletResponse r = mockMvc.perform(get(USERS).header("Authorization", "Bearer " + tokenScim("entra"))
                    .header("X-TENANT-ID", "outro-tenant")).andReturn().getResponse();
            assertCodigo(r, 403, "TENANT_MISMATCH");
        }
    }

    // ═══════════════════════════ sequência do Entra ID ═══════════════════════════

    @Nested
    @DisplayName("Entra ID: GET ?filter → POST → PATCH active=False → DELETE")
    class Entra {

        private String token;

        @BeforeEach
        void token() throws Exception {
            token = tokenScim("entra");
        }

        @Test
        @DisplayName("cria sem senha, sem admin (mesmo pedindo) e com o filtro achando depois")
        void cria() throws Exception {
            assertThat(lista(token, "userName eq \"carla@empresa.com.br\"").get("totalResults").asInt()).isZero();

            MockHttpServletResponse r = scim(post(USERS).contentType("application/scim+json").content(json.writeValueAsString(
                    usuarioEntra("carla@empresa.com.br", "Carla Dias", "obj-carla"))), token);

            assertThat(r.getStatus()).isEqualTo(201);
            assertThat(r.getContentType()).startsWith("application/scim+json");
            JsonNode criado = json.readTree(r.getContentAsString());
            String id = criado.get("id").asString();
            assertThat(r.getHeader("Location")).endsWith("/scim/v2/Users/" + id);
            assertThat(criado.get("externalId").asString()).isEqualTo("obj-carla");
            assertThat(criado.get("active").asBoolean()).isTrue();
            assertThat(criado.get("displayName").asString()).isEqualTo("Carla Dias");

            UserEntity carla = userRepository.findById(id).orElseThrow();
            assertThat(carla.getEmail()).isEqualTo("carla@empresa.com.br");
            assertThat(carla.getPassword()).isNull();
            assertThat(carla.getIsAdministrator()).isFalse();
            assertThat(carla.getAllowPasswordChange()).isFalse();
            assertThat(carla.getEmployeeId()).isEqualTo("E-42");
            assertThat(carla.getExternalId()).as("externalId da aplicação não é tocado").isNull();

            JsonNode achado = lista(token, "userName eq \"CARLA@empresa.com.br\"");
            assertThat(achado.get("totalResults").asInt()).isEqualTo(1);
            assertThat(achado.get("Resources").get(0).get("id").asString()).isEqualTo(id);
            assertThat(lista(token, "externalId eq \"obj-carla\"").get("totalResults").asInt()).isEqualTo(1);
        }

        @Test
        @DisplayName("POST repetido do mesmo usuário: 409 uniqueness, nada duplicado")
        void repetido() throws Exception {
            String corpo = json.writeValueAsString(usuarioEntra("carla@empresa.com.br", "Carla", "obj-carla"));
            assertThat(scim(post(USERS).contentType("application/scim+json").content(corpo), token).getStatus())
                    .isEqualTo(201);

            MockHttpServletResponse r = scim(post(USERS).contentType("application/scim+json").content(corpo), token);

            assertThat(r.getStatus()).isEqualTo(409);
            JsonNode erro = json.readTree(r.getContentAsString());
            assertThat(erro.get("scimType").asString()).isEqualTo("uniqueness");
            assertThat(erro.get("schemas").get(0).asString()).isEqualTo("urn:ietf:params:scim:api:messages:2.0:Error");
            assertThat(userRepository.findAll()).hasSize(3);
        }

        @Test
        @DisplayName("PATCH Replace active \"False\": desativa e derruba as sessões locais")
        void desativa() throws Exception {
            String sessao = accessToken(EMAIL_ANA);
            assertThat(mockMvc.perform(get("/teste/eu").header("Authorization", "Bearer " + sessao))
                    .andReturn().getResponse().getStatus()).isEqualTo(200);

            MockHttpServletResponse r = scim(patch(USERS + "/" + ana.getId()).contentType("application/scim+json")
                    .content("""
                            {"schemas":["urn:ietf:params:scim:api:messages:2.0:PatchOp"],
                             "Operations":[{"op":"Replace","path":"active","value":"False"}]}
                            """), token);

            assertThat(r.getStatus()).isEqualTo(200);
            assertThat(json.readTree(r.getContentAsString()).get("active").asBoolean()).isFalse();
            assertThat(userRepository.findById(ana.getId()).orElseThrow().getAccountDeactivated()).isTrue();
            assertThat(mockMvc.perform(get("/teste/eu").header("Authorization", "Bearer " + sessao))
                    .andReturn().getResponse().getStatus()).isEqualTo(401);
        }

        @Test
        @DisplayName("PATCH com path de e-mail filtrado e atributo desconhecido: aplica um, ignora o outro")
        void patchCaminhos() throws Exception {
            MockHttpServletResponse r = scim(patch(USERS + "/" + ana.getId()).contentType("application/scim+json")
                    .content("""
                            {"Operations":[
                              {"op":"Add","path":"emails[type eq \\"work\\"].value","value":"ana.souza@empresa.com.br"},
                              {"op":"Replace","path":"displayName","value":"Ana Souza"},
                              {"op":"Add","path":"title","value":"Gerente"},
                              {"op":"Replace","path":"urn:ietf:params:scim:schemas:extension:enterprise:2.0:User:employeeNumber","value":"E-7"}
                            ]}
                            """), token);

            assertThat(r.getStatus()).isEqualTo(200);
            UserEntity depois = userRepository.findById(ana.getId()).orElseThrow();
            assertThat(depois.getEmail()).isEqualTo("ana.souza@empresa.com.br");
            assertThat(depois.getName()).isEqualTo("Ana Souza");
            assertThat(depois.getEmployeeId()).isEqualTo("E-7");
            assertThat(depois.getLastModifiedByUser()).isEqualTo("scim:entra");
            assertThat(passwordEncoder.matches(SENHA, depois.getPassword())).as("senha local intocada").isTrue();
        }

        @Test
        @DisplayName("quem já existia é achado pelo filtro e assumido pelo POST, sem duplicar")
        void assumeExistente() throws Exception {
            JsonNode achado = lista(token, "userName eq \"" + EMAIL_ANA + "\"");
            assertThat(achado.get("totalResults").asInt()).isEqualTo(1);

            MockHttpServletResponse r = scim(post(USERS).contentType("application/scim+json").content(
                    json.writeValueAsString(usuarioEntra(EMAIL_ANA, "Ana", "obj-ana"))), token);

            assertThat(r.getStatus()).isEqualTo(201);
            assertThat(json.readTree(r.getContentAsString()).get("id").asString()).isEqualTo(ana.getId());
            assertThat(userRepository.findAll()).hasSize(2);
            assertThat(lista(token, null).get("totalResults").asInt()).isEqualTo(1);
        }

        @Test
        @DisplayName("administrador: invisível ao filtro, POST com o e-mail dele é 409")
        void administradorFicaDeFora() throws Exception {
            assertThat(lista(token, "userName eq \"" + EMAIL_ADMIN + "\"").get("totalResults").asInt()).isZero();

            MockHttpServletResponse r = scim(post(USERS).contentType("application/scim+json").content(
                    json.writeValueAsString(usuarioEntra(EMAIL_ADMIN, "Invasor", "obj-x"))), token);

            assertThat(r.getStatus()).isEqualTo(409);
            UserEntity adm = userRepository.findByEmail(EMAIL_ADMIN).orElseThrow();
            assertThat(adm.getName()).isEqualTo(EMAIL_ADMIN);
            assertThat(adm.getAccountDeactivated()).isFalse();
        }

        @Test
        @DisplayName("PUT substitui os atributos: nome muda, apelido some")
        void substitui() throws Exception {
            scim(patch(USERS + "/" + ana.getId()).contentType("application/scim+json").content("""
                    {"Operations":[{"op":"replace","value":{"nickName":"aninha"}}]}"""), token);
            assertThat(userRepository.findById(ana.getId()).orElseThrow().getNickname()).isEqualTo("aninha");

            MockHttpServletResponse r = scim(put(USERS + "/" + ana.getId()).contentType("application/scim+json")
                    .content(json.writeValueAsString(Map.of("userName", EMAIL_ANA, "displayName", "Ana Paula",
                            "active", true))), token);

            assertThat(r.getStatus()).isEqualTo(200);
            UserEntity depois = userRepository.findById(ana.getId()).orElseThrow();
            assertThat(depois.getName()).isEqualTo("Ana Paula");
            assertThat(depois.getNickname()).isNull();
            assertThat(depois.getEmail()).isEqualTo(EMAIL_ANA);
        }

        @Test
        @DisplayName("DELETE desativa sem apagar; depois o recurso é 404 e o POST reativa")
        void remove() throws Exception {
            assertThat(scim(delete(USERS + "/" + ana.getId()), token).getStatus()).isEqualTo(204);

            assertThat(userRepository.findById(ana.getId())).get()
                    .extracting(UserEntity::getAccountDeactivated).isEqualTo(true);
            assertThat(scim(get(USERS + "/" + ana.getId()), token).getStatus()).isEqualTo(404);

            MockHttpServletResponse r = scim(post(USERS).contentType("application/scim+json").content(
                    json.writeValueAsString(usuarioEntra(EMAIL_ANA, "Ana", "obj-ana"))), token);
            assertThat(r.getStatus()).isEqualTo(201);
            assertThat(userRepository.findById(ana.getId()).orElseThrow().getAccountDeactivated()).isFalse();
        }

        @Test
        @DisplayName("usuário de outro tenant não existe para este token")
        void outroTenant() throws Exception {
            UserEntity deFora = usuario("zeca@outro.com.br", false);
            deFora.setTenantId("outro-tenant");
            salvarNoTenant(deFora);

            assertThat(scim(get(USERS + "/" + deFora.getId()), token).getStatus()).isEqualTo(404);
            assertThat(lista(token, "userName eq \"zeca@outro.com.br\"").get("totalResults").asInt()).isZero();
            assertThat(scim(delete(USERS + "/" + deFora.getId()), token).getStatus()).isEqualTo(404);
        }

        @Test
        @DisplayName("filtro fora do suportado: 400 invalidFilter")
        void filtroInvalido() throws Exception {
            MockHttpServletResponse r = scim(get(USERS).param("filter", "title co \"x\""), token);
            assertThat(r.getStatus()).isEqualTo(400);
            assertThat(json.readTree(r.getContentAsString()).get("scimType").asString()).isEqualTo("invalidFilter");
        }

        @Test
        @DisplayName("ServiceProviderConfig declara o que não há (bulk, sort, etag)")
        void descoberta() throws Exception {
            JsonNode cfg = json.readTree(scim(get("/scim/v2/ServiceProviderConfig"), token).getContentAsString());
            assertThat(cfg.get("patch").get("supported").asBoolean()).isTrue();
            assertThat(cfg.get("bulk").get("supported").asBoolean()).isFalse();
            assertThat(scim(get("/scim/v2/ResourceTypes"), token).getStatus()).isEqualTo(200);
            assertThat(scim(get("/scim/v2/Schemas"), token).getStatus()).isEqualTo(200);
        }
    }

    // ═══════════════════════════ Okta e entre provedores ═══════════════════════════

    @Nested
    @DisplayName("Okta (externalId = sub) e regras entre provedores")
    class Okta {

        @Test
        @DisplayName("externalId vira o vínculo do login: o usuário provisionado entra com o token do IdP")
        void provisionaELoga() throws Exception {
            String token = tokenScim("okta");
            MockHttpServletResponse r = scim(post(USERS).contentType("application/scim+json").content("""
                    {"schemas":["urn:ietf:params:scim:schemas:core:2.0:User"],
                     "userName":"dani@empresa.com.br","externalId":"00u123",
                     "name":{"givenName":"Dani","familyName":"Lima"},
                     "emails":[{"primary":true,"value":"dani@empresa.com.br","type":"work"}],
                     "active":true}
                    """), token);
            assertThat(r.getStatus()).isEqualTo(201);
            String id = json.readTree(r.getContentAsString()).get("id").asString();
            assertThat(userRepository.findById(id).orElseThrow().getName()).isEqualTo("Dani Lima");
            assertThat(links.findUserId("okta", TENANT, "00u123")).contains(id);

            String oidc = IDP.token(IDP.issuer("okta")).aud("api://okta").claim("sub", "00u123")
                    .claim("email", "dani@empresa.com.br").claim("email_verified", true).sign();
            assertThat(mockMvc.perform(get("/teste/eu").header("Authorization", "Bearer " + oidc))
                    .andReturn().getResponse().getStatus()).isEqualTo(200);

            // Okta desativa com PATCH sem path.
            scim(patch(USERS + "/" + id).contentType("application/scim+json").content("""
                    {"Operations":[{"op":"replace","value":{"active":false}}]}"""), token);
            String deNovo = IDP.token(IDP.issuer("okta")).aud("api://okta").claim("sub", "00u123")
                    .claim("email", "dani@empresa.com.br").claim("email_verified", true).sign();
            MockHttpServletResponse recusa = mockMvc.perform(get("/teste/eu").header("Authorization", "Bearer " + deNovo))
                    .andReturn().getResponse();
            assertCodigo(recusa, 403, "USER_DISABLED");
        }

        @Test
        @DisplayName("usuário gerenciado por um provedor não é assumido por outro")
        void umProvedorPorUsuario() throws Exception {
            String entra = tokenScim("entra");
            scim(post(USERS).contentType("application/scim+json").content(
                    json.writeValueAsString(usuarioEntra(EMAIL_ANA, "Ana", "obj-ana"))), entra);

            String okta = tokenScim("okta");
            assertThat(scim(get(USERS + "/" + ana.getId()), okta).getStatus()).isEqualTo(404);
            assertThat(scim(post(USERS).contentType("application/scim+json").content(
                    json.writeValueAsString(usuarioEntra(EMAIL_ANA, "Ana", "00u9"))), okta).getStatus()).isEqualTo(409);
        }

        @Test
        @DisplayName("allow-link-existing=false: quem já existia não aparece e o POST é 409")
        void semAssumir() throws Exception {
            String token = tokenScim("fechado");
            assertThat(lista(token, "userName eq \"" + EMAIL_ANA + "\"").get("totalResults").asInt()).isZero();
            assertThat(scim(post(USERS).contentType("application/scim+json").content(
                    json.writeValueAsString(usuarioEntra(EMAIL_ANA, "Ana", "x"))), token).getStatus()).isEqualTo(409);
        }
    }

    // ═══════════════════════════ apoio ═══════════════════════════

    private Map<String, Object> usuarioEntra(String email, String nome, String externalId) {
        return Map.of(
                "schemas", List.of("urn:ietf:params:scim:schemas:core:2.0:User",
                        "urn:ietf:params:scim:schemas:extension:enterprise:2.0:User"),
                "externalId", externalId,
                "userName", email,
                "active", true,
                "displayName", nome,
                "emails", List.of(Map.of("primary", true, "type", "work", "value", email)),
                "isAdministrator", true,
                "title", "Analista",
                "urn:ietf:params:scim:schemas:extension:enterprise:2.0:User", Map.of("employeeNumber", "E-42"));
    }

    private MockHttpServletResponse criarToken(String bearer, String provider, Integer days) throws Exception {
        Map<String, Object> body = days == null ? Map.of("providerId", provider, "description", "teste")
                : Map.of("providerId", provider, "validityDays", days);
        return mockMvc.perform(post("/api/v1/security/scim/tokens").header("Authorization", "Bearer " + bearer)
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body))).andReturn().getResponse();
    }

    private String tokenScim(String provider) throws Exception {
        MockHttpServletResponse r = criarToken(admin, provider, null);
        assertThat(r.getStatus()).as("token SCIM de " + provider).isEqualTo(201);
        return json.readTree(r.getContentAsString()).get("token").asString();
    }

    private MockHttpServletResponse scim(MockHttpServletRequestBuilder request, String bearer) throws Exception {
        return mockMvc.perform(request.header("Authorization", "Bearer " + bearer)).andReturn().getResponse();
    }

    private JsonNode lista(String token, String filter) throws Exception {
        MockHttpServletRequestBuilder req = get(USERS);
        if (filter != null) {
            req.param("filter", filter);
        }
        MockHttpServletResponse r = scim(req, token);
        assertThat(r.getStatus()).as(r.getContentAsString()).isEqualTo(200);
        return json.readTree(r.getContentAsString());
    }

    private String accessToken(String email) throws Exception {
        MockHttpServletResponse r = mockMvc.perform(post("/api/v1/auth/authenticate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("email", email, "password", SENHA))))
                .andReturn().getResponse();
        assertThat(r.getStatus()).as("login local de " + email).isEqualTo(200);
        return json.readTree(r.getContentAsString()).get("access_token").asString();
    }

    private void assertCodigo(MockHttpServletResponse r, int status, String code) throws Exception {
        assertThat(r.getStatus()).as(r.getContentAsString()).isEqualTo(status);
        assertThat(json.readTree(r.getContentAsString()).get("code").asString()).isEqualTo(code);
    }

    /** Grava no tenant do próprio usuário: o resolvedor do Hibernate usa o tenant do contexto. */
    private void salvarNoTenant(UserEntity user) {
        br.com.archbase.ddd.context.ArchbaseTenantContext.setTenantId(user.getTenantId());
        try {
            userRepository.save(user);
        } finally {
            br.com.archbase.ddd.context.ArchbaseTenantContext.clear();
        }
    }

    private UserEntity usuario(String email, boolean administrador) {
        UserEntity user = UserEntity.builder()
                .id(UUID.randomUUID().toString())
                .createEntityDate(LocalDateTime.now())
                .name(email).description(email)
                .email(email).userName(email)
                .password(passwordEncoder.encode(SENHA))
                .isAdministrator(administrador).accountDeactivated(false).accountLocked(false)
                .changePasswordOnNextLogin(false).passwordNeverExpires(true).allowPasswordChange(true)
                .allowMultipleLogins(true).unlimitedAccessHours(true)
                .build();
        user.setTenantId(TENANT);
        return user;
    }
}
