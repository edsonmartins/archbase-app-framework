package br.com.archbase.security.integration;

import br.com.archbase.ddd.context.ArchbaseTenantContext;
import br.com.archbase.security.persistence.ApiTokenEntity;
import br.com.archbase.security.persistence.UserEntity;
import br.com.archbase.security.repository.AccessTokenJpaRepository;
import br.com.archbase.security.repository.ApiTokenRepository;
import br.com.archbase.security.repository.UserJpaRepository;
import br.com.archbase.security.util.ApiTokenHasher;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Revogação de token de API pelo id.
 *
 * <p>Desde a 3.0.11 o token novo é gravado só como hash: a listagem devolve {@code token} nulo, e a tela de tokens
 * (archbase-react) revogava por {@code POST /revoke?token=<valor da linha>}. O serviço não achava nada, só registrava
 * "não encontrado" e o endpoint respondia 200: a tela dizia que revogou e o token continuava valendo.
 */
@SpringBootTest(classes = ArchbaseSecurityTestApplication.class)
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:archbase-revoga-token-api-it;DB_CLOSE_DELAY=-1",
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
@DisplayName("Token de API: revogação pelo id")
class RevogacaoDeTokenDeApiPorIdTest {

    private static final String TENANT = ArchbaseSecurityTestApplication.TENANT;
    private static final String EMAIL = "revoga@token.com.br";
    private static final String SENHA = "senha-de-teste";

    @Autowired
    MockMvc mockMvc;
    @Autowired
    UserJpaRepository userRepository;
    @Autowired
    AccessTokenJpaRepository accessTokenRepository;
    @Autowired
    ApiTokenRepository apiTokenRepository;
    @Autowired
    PasswordEncoder passwordEncoder;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private UserEntity usuario;

    @BeforeEach
    void preparar() {
        apiTokenRepository.deleteAll();
        accessTokenRepository.deleteAll();
        userRepository.deleteAll();
        usuario = salvarUsuario(EMAIL, TENANT);
    }

    private UserEntity salvarUsuario(String email, String tenant) {
        UserEntity user = UserEntity.builder()
                .id(UUID.randomUUID().toString())
                .createEntityDate(LocalDateTime.now())
                .name("Admin de Tokens")
                .description("Admin de Tokens")
                .email(email)
                .userName(email)
                .password(passwordEncoder.encode(SENHA))
                .isAdministrator(true)
                .accountDeactivated(false)
                .accountLocked(false)
                .changePasswordOnNextLogin(false)
                .passwordNeverExpires(true)
                .allowPasswordChange(true)
                .allowMultipleLogins(true)
                .unlimitedAccessHours(true)
                .build();
        user.setTenantId(tenant);
        ArchbaseTenantContext.setTenantId(tenant);
        try {
            return userRepository.save(user);
        } finally {
            ArchbaseTenantContext.clear();
        }
    }

    @AfterEach
    void limpar() {
        ArchbaseTenantContext.clear();
    }

    @Test
    @DisplayName("POST /{id}/revoke revoga o token e ele deixa de autenticar")
    void revogaPeloId() throws Exception {
        String valor = UUID.randomUUID().toString();
        String id = salvarToken(valor, TENANT, usuario);
        String sessao = login();

        mockMvc.perform(get("/api/v1/user/findAll?page=0&size=1").header("Authorization", "Bearer " + valor))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/apiToken/" + id + "/revoke").header("Authorization", "Bearer " + sessao))
                .andExpect(status().isNoContent());

        assertThat(apiTokenRepository.findById(id).orElseThrow().getRevoked()).isTrue();
        mockMvc.perform(get("/api/v1/user/findAll?page=0&size=1").header("Authorization", "Bearer " + valor))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("id inexistente responde 404, não 200")
    void idInexistente() throws Exception {
        mockMvc.perform(post("/api/v1/apiToken/" + UUID.randomUUID() + "/revoke")
                        .header("Authorization", "Bearer " + login()))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("token de outro tenant responde 404 e continua ativo")
    void outroTenant() throws Exception {
        UserEntity outro = salvarUsuario("outro@token.com.br", "outro-tenant");
        String id = salvarToken(UUID.randomUUID().toString(), "outro-tenant", outro);

        mockMvc.perform(post("/api/v1/apiToken/" + id + "/revoke").header("Authorization", "Bearer " + login()))
                .andExpect(status().isNotFound());

        ArchbaseTenantContext.setTenantId("outro-tenant");
        assertThat(apiTokenRepository.findById(id).orElseThrow().getRevoked()).isFalse();
    }

    private String salvarToken(String valor, String tenant, UserEntity dono) {
        ApiTokenEntity entidade = ApiTokenEntity.builder()
                .id(UUID.randomUUID().toString())
                .createEntityDate(LocalDateTime.now())
                .createdByUser(EMAIL)
                .tenantId(tenant)
                .name("integracao")
                .description("integracao")
                .user(dono)
                .tokenHash(ApiTokenHasher.hash(valor))
                .revoked(false)
                .activated(true)
                .expirationDate(LocalDateTime.now().plusDays(1))
                .build();
        ArchbaseTenantContext.setTenantId(tenant);
        try {
            return apiTokenRepository.save(entidade).getId();
        } finally {
            ArchbaseTenantContext.clear();
        }
    }

    private String login() throws Exception {
        var resposta = mockMvc.perform(post("/api/v1/auth/authenticate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("email", EMAIL, "password", SENHA))))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(resposta.getResponse().getContentAsString()).get("access_token").asText();
    }
}
