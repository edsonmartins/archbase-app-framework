package br.com.archbase.oidc.scim;

import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Quais usuários cada provedor gerencia por SCIM, e o {@code externalId} que o IdP deu a cada um.
 *
 * <p>Um usuário é gerenciado por no máximo um provedor em cada tenant (chave {@code TENANT_ID + USER_ID}). O
 * {@code externalId} fica aqui, e não no {@code externalId} do usuário, porque aquela coluna é da aplicação (código
 * do ERP, por exemplo) e o IdP a sobrescreveria. A remoção pelo SCIM só marca {@code DH_REMOCAO}: o usuário local é
 * desativado, nunca apagado.
 *
 * @since 4.1.0
 */
public class ScimUserStore {

    public static final String TABLE = "SEGURANCA_SCIM_USUARIO";

    public static final String DDL = "CREATE TABLE " + TABLE + " ("
            + "TENANT_ID VARCHAR(100) NOT NULL, "
            + "USER_ID VARCHAR(40) NOT NULL, "
            + "PROVIDER_ID VARCHAR(40) NOT NULL, "
            + "EXTERNAL_ID VARCHAR(255), "
            + "DH_CRIACAO TIMESTAMP NOT NULL, "
            + "DH_REMOCAO TIMESTAMP, "
            + "PRIMARY KEY (TENANT_ID, USER_ID))";

    public static final String INDEX_DDL = "CREATE INDEX IX_SEG_SCIM_USUARIO_EXT ON " + TABLE
            + " (PROVIDER_ID, TENANT_ID, EXTERNAL_ID)";

    private final DataSource dataSource;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    public ScimUserStore(DataSource dataSource, Clock clock) {
        this.dataSource = dataSource;
        this.jdbc = new JdbcTemplate(dataSource);
        this.clock = clock;
    }

    /** Um usuário gerenciado. {@code removedAt} preenchido: o IdP o removeu (e ele está desativado). */
    public record Managed(String providerId, String tenantId, String userId, String externalId, Instant removedAt) {
        public boolean removed() {
            return removedAt != null;
        }
    }

    public Optional<Managed> find(String tenantId, String userId) {
        return jdbc.query("SELECT * FROM " + TABLE + " WHERE TENANT_ID = ? AND USER_ID = ?",
                (rs, i) -> map(rs), tenantId, userId).stream().findFirst();
    }

    public Optional<Managed> findByExternalId(String providerId, String tenantId, String externalId) {
        return jdbc.query("SELECT * FROM " + TABLE
                        + " WHERE PROVIDER_ID = ? AND TENANT_ID = ? AND EXTERNAL_ID = ? AND DH_REMOCAO IS NULL",
                (rs, i) -> map(rs), providerId, tenantId, externalId).stream().findFirst();
    }

    /** Usuários não removidos do provedor, em ordem estável, para a listagem sem filtro. */
    public List<String> listUserIds(String providerId, String tenantId, int offset, int limit) {
        return jdbc.queryForList("SELECT USER_ID FROM " + TABLE
                        + " WHERE PROVIDER_ID = ? AND TENANT_ID = ? AND DH_REMOCAO IS NULL ORDER BY DH_CRIACAO, USER_ID",
                String.class, providerId, tenantId).stream().skip(offset).limit(limit).toList();
    }

    public int count(String providerId, String tenantId) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM " + TABLE
                + " WHERE PROVIDER_ID = ? AND TENANT_ID = ? AND DH_REMOCAO IS NULL", Integer.class, providerId, tenantId);
        return n != null ? n : 0;
    }

    /** Passa a gerenciar o usuário (ou volta a, depois de removido), com o {@code externalId} dado. */
    public void manage(String providerId, String tenantId, String userId, String externalId) {
        int changed = jdbc.update("UPDATE " + TABLE + " SET EXTERNAL_ID = ?, DH_REMOCAO = NULL "
                + "WHERE TENANT_ID = ? AND USER_ID = ? AND PROVIDER_ID = ?", externalId, tenantId, userId, providerId);
        if (changed == 0) {
            jdbc.update("INSERT INTO " + TABLE + " (TENANT_ID, USER_ID, PROVIDER_ID, EXTERNAL_ID, DH_CRIACAO) "
                    + "VALUES (?, ?, ?, ?, ?)", tenantId, userId, providerId, externalId, Timestamp.from(clock.instant()));
        }
    }

    public void markRemoved(String tenantId, String userId) {
        jdbc.update("UPDATE " + TABLE + " SET DH_REMOCAO = ? WHERE TENANT_ID = ? AND USER_ID = ?",
                Timestamp.from(clock.instant()), tenantId, userId);
    }

    public void createTableIfMissing() {
        if (tableExists()) {
            return;
        }
        jdbc.execute(DDL);
        jdbc.execute(INDEX_DDL);
    }

    public boolean tableExists() {
        return ScimTokenStore.ScimSchema.tableExists(dataSource, TABLE);
    }

    private static Managed map(java.sql.ResultSet rs) throws java.sql.SQLException {
        Timestamp removed = rs.getTimestamp("DH_REMOCAO");
        return new Managed(rs.getString("PROVIDER_ID"), rs.getString("TENANT_ID"), rs.getString("USER_ID"),
                rs.getString("EXTERNAL_ID"), removed != null ? removed.toInstant() : null);
    }
}
