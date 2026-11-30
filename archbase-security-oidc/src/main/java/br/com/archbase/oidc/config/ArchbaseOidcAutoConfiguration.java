package br.com.archbase.oidc.config;

import br.com.archbase.oidc.admin.ExternalIdentityAdminController;
import br.com.archbase.oidc.auth.OidcBearerAuthenticator;
import br.com.archbase.oidc.exchange.OidcTokenExchangeController;
import br.com.archbase.oidc.provider.OidcIntrospector;
import br.com.archbase.oidc.provider.OidcProviderRegistry;
import br.com.archbase.oidc.exchange.OidcBackchannelLogoutController;
import br.com.archbase.oidc.migration.IdentityMigrationController;
import br.com.archbase.oidc.migration.IdentityMigrationJournal;
import br.com.archbase.oidc.migration.IdentityMigrationService;
import br.com.archbase.oidc.user.ExternalIdentityStore;
import br.com.archbase.oidc.user.ExternalLogoutStore;
import br.com.archbase.security.repository.AccessTokenJpaRepository;
import br.com.archbase.oidc.user.OidcIdentityLinker;
import br.com.archbase.oidc.user.OidcLocalCredentialPolicy;
import br.com.archbase.oidc.user.OidcRoleSynchronizer;
import br.com.archbase.oidc.user.RevokedTokenStore;
import br.com.archbase.oidc.exchange.OidcLogoutController;
import br.com.archbase.oidc.scim.ScimBearerAuthenticator;
import br.com.archbase.oidc.scim.ScimController;
import br.com.archbase.oidc.scim.ScimTokenAdminController;
import br.com.archbase.oidc.scim.ScimTokenStore;
import br.com.archbase.oidc.scim.ScimUserService;
import br.com.archbase.oidc.scim.ScimUserStore;
import br.com.archbase.security.service.UserServiceListener;
import org.springframework.context.annotation.Configuration;
import jakarta.persistence.EntityManagerFactory;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import br.com.archbase.security.auth.external.ExternalBearerAuthenticator;
import br.com.archbase.security.repository.UserJpaRepository;
import br.com.archbase.security.usecase.UserUseCase;
import br.com.archbase.security.schema.ArchbaseSecuritySchemaProperties;
import br.com.archbase.security.service.ArchbaseAuthenticationService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.core.annotation.Order;

import javax.sql.DataSource;
import java.time.Clock;

/**
 * Liga o IdP externo quando o jar está no classpath <b>e</b> há ao menos um provedor configurado. Sem provedor,
 * nenhum bean é criado (ver {@link Inert}).
 *
 * @since 3.5.0
 */
@AutoConfiguration
@Conditional(OidcProvidersConfiguredCondition.class)
@EnableConfigurationProperties(ArchbaseOidcProperties.class)
public class ArchbaseOidcAutoConfiguration {

    private static final Logger log = LoggerFactory.getLogger(ArchbaseOidcAutoConfiguration.class);

    @Bean
    public OidcProviderRegistry oidcProviderRegistry(ArchbaseOidcProperties properties) {
        OidcStartupValidator.validate(properties);
        log.info("oidc.providers.enabled ids={}", properties.getProviders().keySet());
        return new OidcProviderRegistry(properties, Clock.systemUTC());
    }

    @Bean
    public ExternalIdentityStore oidcExternalIdentityStore(DataSource dataSource) {
        return new ExternalIdentityStore(dataSource);
    }

    /** Segue {@code archbase.security.schema.mode}, como as tabelas do próprio módulo de segurança. */
    @Bean
    public SmartInitializingSingleton oidcSchemaInitializer(ExternalIdentityStore store,
                                                            RevokedTokenStore revokedTokens,
                                                            ExternalLogoutStore logouts,
                                                            IdentityMigrationJournal migrations,
                                                            ArchbaseOidcProperties properties,
                                                            ObjectProvider<ArchbaseSecuritySchemaProperties> schema) {
        return () -> {
            ArchbaseSecuritySchemaProperties.Mode mode = schema.getIfAvailable(ArchbaseSecuritySchemaProperties::new)
                    .getMode();
            if (mode == ArchbaseSecuritySchemaProperties.Mode.OFF) {
                return;
            }
            if (!store.tableExists()) {
                if (mode == ArchbaseSecuritySchemaProperties.Mode.REPORT) {
                    log.warn("oidc.schema.missing table={} — crie com:\n{};\n{};", ExternalIdentityStore.TABLE,
                            ExternalIdentityStore.DDL, ExternalIdentityStore.INDEX_DDL);
                } else {
                    store.createTableIfMissing();
                }
            }
            if (!revokedTokens.tableExists()) {
                if (mode == ArchbaseSecuritySchemaProperties.Mode.REPORT) {
                    log.warn("oidc.schema.missing table={} — crie com:\n{};", RevokedTokenStore.TABLE,
                            RevokedTokenStore.DDL);
                } else {
                    revokedTokens.createTableIfMissing();
                }
            }
            // Só quem liga o back-channel ganha a tabela de cortes.
            boolean backchannel = properties.getProviders().values().stream()
                    .anyMatch(p -> p.getLogout().getBackchannel().isEnabled());
            if (backchannel && !logouts.tableExists()) {
                if (mode == ArchbaseSecuritySchemaProperties.Mode.REPORT) {
                    log.warn("oidc.schema.missing table={} — crie com:\n{};", ExternalLogoutStore.TABLE,
                            ExternalLogoutStore.DDL);
                } else {
                    logouts.createTableIfMissing();
                }
            }
            if (!migrations.tableExists()) {
                if (mode == ArchbaseSecuritySchemaProperties.Mode.REPORT) {
                    log.warn("oidc.schema.missing table={} — crie com:\n{};", IdentityMigrationJournal.TABLE,
                            IdentityMigrationJournal.DDL);
                } else {
                    migrations.createTableIfMissing();
                }
            }
        };
    }

    @Bean
    public OidcIdentityLinker oidcIdentityLinker(UserJpaRepository users, ExternalIdentityStore store,
                                                 ArchbaseOidcProperties properties, UserUseCase userService) {
        return new OidcIdentityLinker(users, store, properties, userService);
    }

    @Bean
    @Order(ExternalBearerAuthenticator.ORDER_OIDC)
    public OidcBearerAuthenticator oidcBearerAuthenticator(OidcProviderRegistry registry, OidcIdentityLinker linker,
                                                           OidcRoleSynchronizer roles,
                                                           OidcIntrospector introspector,
                                                           RevokedTokenStore revokedTokens,
                                                           ExternalLogoutStore logouts) {
        return new OidcBearerAuthenticator(registry, linker, roles, introspector, revokedTokens, logouts);
    }

    @Bean
    public ExternalLogoutStore oidcExternalLogoutStore(DataSource dataSource) {
        return new ExternalLogoutStore(dataSource, Clock.systemUTC());
    }

    /** Sempre registrado com o módulo ativo; recusa aviso de provedor sem {@code logout.backchannel.enabled}. */
    @Bean
    public OidcBackchannelLogoutController oidcBackchannelLogoutController(OidcProviderRegistry registry,
                                                                           ExternalLogoutStore logouts,
                                                                           ExternalIdentityStore links,
                                                                           AccessTokenJpaRepository localTokens,
                                                                           PlatformTransactionManager transactionManager) {
        return new OidcBackchannelLogoutController(registry, logouts, links, localTokens,
                new TransactionTemplate(transactionManager));
    }

    @Bean
    public RevokedTokenStore oidcRevokedTokenStore(DataSource dataSource) {
        return new RevokedTokenStore(dataSource, Clock.systemUTC());
    }

    @Bean
    public OidcLogoutController oidcLogoutController(RevokedTokenStore revokedTokens,
                                                     ArchbaseOidcProperties properties) {
        return new OidcLogoutController(revokedTokens, properties);
    }

    @Bean
    public OidcIntrospector oidcIntrospector(ArchbaseOidcProperties properties) {
        return new OidcIntrospector(properties, Clock.systemUTC());
    }

    @Bean
    public OidcRoleSynchronizer oidcRoleSynchronizer(ArchbaseOidcProperties properties, UserJpaRepository users,
                                                     EntityManagerFactory entityManagerFactory,
                                                     PlatformTransactionManager transactionManager) {
        return new OidcRoleSynchronizer(properties, users,
                SharedEntityManagerCreator.createSharedEntityManager(entityManagerFactory),
                new TransactionTemplate(transactionManager));
    }

    @Bean
    public OidcLocalCredentialPolicy oidcLocalCredentialPolicy(ExternalIdentityStore store,
                                                               ArchbaseOidcProperties properties) {
        return new OidcLocalCredentialPolicy(store, properties);
    }

    @Bean
    public ExternalIdentityAdminController oidcExternalIdentityAdminController(ExternalIdentityStore store,
                                                                               UserJpaRepository users,
                                                                               ArchbaseOidcProperties properties) {
        return new ExternalIdentityAdminController(store, users, properties);
    }

    @Bean
    public IdentityMigrationJournal oidcIdentityMigrationJournal(DataSource dataSource) {
        return new IdentityMigrationJournal(dataSource);
    }

    @Bean
    public IdentityMigrationService oidcIdentityMigrationService(UserJpaRepository users, ExternalIdentityStore store,
                                                                 IdentityMigrationJournal journal,
                                                                 ArchbaseOidcProperties properties,
                                                                 PlatformTransactionManager transactionManager) {
        return new IdentityMigrationService(users, store, journal, properties,
                new TransactionTemplate(transactionManager));
    }

    @Bean
    public IdentityMigrationController oidcIdentityMigrationController(IdentityMigrationService service,
                                                                       IdentityMigrationJournal journal,
                                                                       ArchbaseOidcProperties properties) {
        return new IdentityMigrationController(service, journal, properties);
    }

    /** Troca de token por sessão local — só com {@code archbase.security.oidc.exchange.enabled=true}. */
    @Bean
    @ConditionalOnProperty(prefix = "archbase.security.oidc.exchange", name = "enabled", havingValue = "true")
    public OidcTokenExchangeController oidcTokenExchangeController(OidcBearerAuthenticator authenticator,
                                                                   ArchbaseAuthenticationService authenticationService,
                                                                   ArchbaseOidcProperties properties) {
        log.info("oidc.exchange.enabled path=/api/v1/auth/oidc/exchange ttl={}",
                properties.getExchange().getLocalTokenTtl());
        return new OidcTokenExchangeController(authenticator, authenticationService,
                properties.getExchange().getLocalTokenTtl());
    }

    /**
     * Servidor SCIM ({@code /scim/v2}) e tokens SCIM — só com {@code scim.enabled=true} em algum provedor.
     *
     * @since 4.1.0
     */
    @Configuration(proxyBeanMethods = false)
    @Conditional(ScimEnabledCondition.class)
    public static class ScimConfiguration {

        @Bean
        public ScimTokenStore oidcScimTokenStore(DataSource dataSource) {
            return new ScimTokenStore(dataSource, Clock.systemUTC());
        }

        @Bean
        public ScimUserStore oidcScimUserStore(DataSource dataSource) {
            return new ScimUserStore(dataSource, Clock.systemUTC());
        }

        /** Segue {@code archbase.security.schema.mode}, como as demais tabelas do módulo. */
        @Bean
        public SmartInitializingSingleton oidcScimSchemaInitializer(ScimTokenStore tokens, ScimUserStore users,
                                                                    ObjectProvider<ArchbaseSecuritySchemaProperties> schema) {
            return () -> {
                ArchbaseSecuritySchemaProperties.Mode mode = schema.getIfAvailable(ArchbaseSecuritySchemaProperties::new)
                        .getMode();
                if (mode == ArchbaseSecuritySchemaProperties.Mode.OFF) {
                    return;
                }
                if (!tokens.tableExists()) {
                    if (mode == ArchbaseSecuritySchemaProperties.Mode.REPORT) {
                        log.warn("oidc.schema.missing table={} — crie com:\n{};\n{};", ScimTokenStore.TABLE,
                                ScimTokenStore.DDL, ScimTokenStore.INDEX_DDL);
                    } else {
                        tokens.createTableIfMissing();
                    }
                }
                if (!users.tableExists()) {
                    if (mode == ArchbaseSecuritySchemaProperties.Mode.REPORT) {
                        log.warn("oidc.schema.missing table={} — crie com:\n{};\n{};", ScimUserStore.TABLE,
                                ScimUserStore.DDL, ScimUserStore.INDEX_DDL);
                    } else {
                        users.createTableIfMissing();
                    }
                }
            };
        }

        @Bean
        @Order(ScimBearerAuthenticator.ORDER)
        public ScimBearerAuthenticator oidcScimBearerAuthenticator(ScimTokenStore tokens,
                                                                   ArchbaseOidcProperties properties) {
            return new ScimBearerAuthenticator(tokens, properties);
        }

        @Bean
        public ScimUserService oidcScimUserService(UserJpaRepository users, UserUseCase userService,
                                                   UserServiceListener listener, AccessTokenJpaRepository localTokens,
                                                   ScimUserStore managed, ExternalIdentityStore links,
                                                   ArchbaseOidcProperties properties,
                                                   EntityManagerFactory entityManagerFactory,
                                                   PlatformTransactionManager transactionManager) {
            return new ScimUserService(users, userService, listener, localTokens, managed, links, properties,
                    SharedEntityManagerCreator.createSharedEntityManager(entityManagerFactory),
                    new TransactionTemplate(transactionManager));
        }

        @Bean
        public ScimController oidcScimController(ScimUserService service) {
            log.info("oidc.scim.enabled path={} providers={}", ScimBearerAuthenticator.BASE_PATH, "scim.enabled=true");
            return new ScimController(service);
        }

        @Bean
        public ScimTokenAdminController oidcScimTokenAdminController(ScimTokenStore tokens,
                                                                     ArchbaseOidcProperties properties) {
            return new ScimTokenAdminController(tokens, properties);
        }
    }

    /** Jar presente, nenhum provedor: avisa e não cria nada. */
    @AutoConfiguration
    @Conditional(OidcProvidersConfiguredCondition.Not.class)
    public static class Inert {
        @Bean
        public SmartInitializingSingleton oidcInertWarning() {
            return () -> log.warn("archbase-security-oidc está no classpath, mas nenhum provedor foi configurado em "
                    + "archbase.security.oidc.providers — o módulo está inerte.");
        }
    }
}
