package br.com.archbase.oidc.scim;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Tokens que o IdP usa para chamar o {@code /scim/v2}. Cada token é de um provedor e de um tenant; o valor só é
 * mostrado na criação e fica gravado como SHA-256, como os tokens de API do {@code archbase-security}.
 *
 * <p>JDBC puro, sem tenant do Hibernate: o filtro consulta a tabela antes de saber o tenant (é o token que diz qual é),
 * e toda consulta por tenant aqui o recebe explicitamente.
 *
 * @since 4.1.0
 */
public class ScimTokenStore {

    public static final String TABLE = "SEGURANCA_SCIM_TOKEN";

    /** Prefixo do token: é por ele que o autenticador reconhece o token sem consultar banco. */
    public static final String PREFIX = "scim_";

    public static final String DDL = "CREATE TABLE " + TABLE + " ("
            + "ID VARCHAR(40) NOT NULL PRIMARY KEY, "
            + "PROVIDER_ID VARCHAR(40) NOT NULL, "
            + "TENANT_ID VARCHAR(100) NOT NULL, "
            + "TOKEN_HASH VARCHAR(64) NOT NULL, "
            + "DESCRICAO VARCHAR(200), "
            + "CRIADO_POR VARCHAR(40), "
            + "DH_CRIACAO TIMESTAMP NOT NULL, "
            + "DH_EXPIRACAO TIMESTAMP NOT NULL, "
            + "DH_REVOGACAO TIMESTAMP, "
            + "DH_ULTIMO_USO TIMESTAMP)";

    public static final String INDEX_DDL = "CREATE UNIQUE INDEX UX_SEG_SCIM_TOKEN_HASH ON " + TABLE + " (TOKEN_HASH)";

    private static final Logger log = LoggerFactory.getLogger(ScimTokenStore.class);
    private static final SecureRandom RANDOM = new SecureRandom();

    private final DataSource dataSource;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    public ScimTokenStore(DataSource dataSource, Clock clock) {
        this.dataSource = dataSource;
        this.jdbc = new JdbcTemplate(dataSource);
        this.clock = clock;
    }

    /** Um token, sem o valor. */
    public record TokenInfo(String id, String providerId, String tenantId, String description, String createdBy,
                            Instant createdAt, Instant expiresAt, Instant revokedAt, Instant lastUsedAt) {
    }

    /** Resultado da criação: o único momento em que o valor existe fora do IdP. */
    public record CreatedToken(TokenInfo info, String token) {
    }

    public CreatedToken create(String providerId, String tenantId, String description, Duration validity,
                               String createdBy) {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String token = PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        String id = UUID.randomUUID().toString();
        Instant now = clock.instant();
        Instant expires = now.plus(validity);
        jdbc.update("INSERT INTO " + TABLE + " (ID, PROVIDER_ID, TENANT_ID, TOKEN_HASH, DESCRICAO, CRIADO_POR, "
                        + "DH_CRIACAO, DH_EXPIRACAO) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                id, providerId, tenantId, hash(token), description, createdBy, Timestamp.from(now),
                Timestamp.from(expires));
        log.info("scim.token.created id={} provider={} tenant={} expiresAt={}", id, providerId, tenantId, expires);
        return new CreatedToken(new TokenInfo(id, providerId, tenantId, description, createdBy, now, expires, null,
                null), token);
    }

    /** O token vigente com esse valor: existe, não foi revogado e não expirou. */
    public Optional<TokenInfo> findActive(String token) {
        Timestamp now = Timestamp.from(clock.instant());
        return jdbc.query("SELECT * FROM " + TABLE
                        + " WHERE TOKEN_HASH = ? AND DH_REVOGACAO IS NULL AND DH_EXPIRACAO > ?",
                (rs, i) -> map(rs), hash(token), now).stream().findFirst();
    }

    public List<TokenInfo> list(String tenantId) {
        return jdbc.query("SELECT * FROM " + TABLE + " WHERE TENANT_ID = ? ORDER BY DH_CRIACAO DESC",
                (rs, i) -> map(rs), tenantId);
    }

    /** @return {@code false} se o token não existe neste tenant ou já estava revogado */
    public boolean revoke(String id, String tenantId) {
        int changed = jdbc.update("UPDATE " + TABLE + " SET DH_REVOGACAO = ? "
                        + "WHERE ID = ? AND TENANT_ID = ? AND DH_REVOGACAO IS NULL",
                Timestamp.from(clock.instant()), id, tenantId);
        if (changed > 0) {
            log.info("scim.token.revoked id={} tenant={}", id, tenantId);
        }
        return changed > 0;
    }

    public void touch(String id) {
        jdbc.update("UPDATE " + TABLE + " SET DH_ULTIMO_USO = ? WHERE ID = ?", Timestamp.from(clock.instant()), id);
    }

    public void createTableIfMissing() {
        if (tableExists()) {
            return;
        }
        jdbc.execute(DDL);
        jdbc.execute(INDEX_DDL);
        log.info("oidc.schema.created table={}", TABLE);
    }

    public boolean tableExists() {
        return ScimSchema.tableExists(dataSource, TABLE);
    }

    static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static TokenInfo map(ResultSet rs) throws SQLException {
        return new TokenInfo(rs.getString("ID"), rs.getString("PROVIDER_ID"), rs.getString("TENANT_ID"),
                rs.getString("DESCRICAO"), rs.getString("CRIADO_POR"), instant(rs, "DH_CRIACAO"),
                instant(rs, "DH_EXPIRACAO"), instant(rs, "DH_REVOGACAO"), instant(rs, "DH_ULTIMO_USO"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp ts = rs.getTimestamp(column);
        return ts != null ? ts.toInstant() : null;
    }

    /** Compartilhado pelas duas tabelas do SCIM. */
    static final class ScimSchema {
        private ScimSchema() {
        }

        static boolean tableExists(DataSource dataSource, String table) {
            try (Connection connection = dataSource.getConnection()) {
                DatabaseMetaData meta = connection.getMetaData();
                for (String name : List.of(table, table.toLowerCase())) {
                    try (ResultSet rs = meta.getTables(connection.getCatalog(), null, name, new String[]{"TABLE"})) {
                        if (rs.next()) {
                            return true;
                        }
                    }
                }
                return false;
            } catch (SQLException e) {
                throw new IllegalStateException("Não foi possível verificar a tabela " + table, e);
            }
        }
    }
}
