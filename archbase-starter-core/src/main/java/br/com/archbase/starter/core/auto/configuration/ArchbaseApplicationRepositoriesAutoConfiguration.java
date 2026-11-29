package br.com.archbase.starter.core.auto.configuration;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Import;

/**
 * Repositórios JPA da aplicação ({@link ArchbaseDynamicJpaRepositoryConfigurer}). Ordenada depois da auto-configuração
 * de repositórios do Spring Boot e das do framework, para enxergar o que já foi registrado e não declarar nada duas
 * vezes. Como a varredura de pacotes do starter, só com {@code archbase.web.mvc.enabled} (padrão {@code true}).
 */
@AutoConfiguration(afterName = {
        "org.springframework.boot.data.jpa.autoconfigure.DataJpaRepositoriesAutoConfiguration",
        "br.com.archbase.starter.core.auto.configuration.ArchbaseCoreAutoConfiguration",
        "br.com.archbase.starter.security.auto.configuration.ArchbaseSecurityComponentsAutoConfiguration"
})
@ConditionalOnProperty(name = "archbase.web.mvc.enabled", havingValue = "true", matchIfMissing = true)
@Import(ArchbaseDynamicJpaRepositoryConfigurer.class)
public class ArchbaseApplicationRepositoriesAutoConfiguration {
}
