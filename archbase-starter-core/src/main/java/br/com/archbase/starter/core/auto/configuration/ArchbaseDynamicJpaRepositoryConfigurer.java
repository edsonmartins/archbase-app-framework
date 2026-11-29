package br.com.archbase.starter.core.auto.configuration;

import br.com.archbase.ddd.infraestructure.persistence.jpa.repository.CommonArchbaseJpaRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.beans.factory.support.BeanNameGenerator;
import org.springframework.boot.autoconfigure.data.AbstractRepositoryConfigurationSourceSupport;
import org.springframework.core.env.Environment;
import org.springframework.core.type.AnnotationMetadata;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.data.jpa.repository.config.JpaRepositoryConfigExtension;
import org.springframework.data.repository.config.RepositoryConfigurationExtension;
import org.springframework.data.util.Streamable;
import org.springframework.util.StringUtils;

import java.lang.annotation.Annotation;
import java.util.ArrayList;
import java.util.List;

/**
 * Registra os repositórios JPA da aplicação: os pacotes de {@code archbase.app.jpa.repositories} ou, sem a
 * propriedade, o pacote da aplicação ({@link PacotesDaAplicacao}).
 *
 * <p>O framework declara repositórios próprios e, com isso, a auto-configuração de repositórios do Spring Boot recua e
 * não varre o pacote da aplicação. Até a 3.5.1 esta classe montava cada {@code JpaRepositoryFactoryBean} à mão a
 * partir de um scanner que descartava interfaces: {@code archbase.app.jpa.repositories} não registrava nada. Agora usa
 * o mesmo mecanismo do Spring Boot ({@link AbstractRepositoryConfigurationSourceSupport}) — modo estrito do Spring
 * Data, {@code @NoRepositoryBean}, contexto de mapeamento — só trocando os pacotes de base.
 *
 * <p>Roda depois da auto-configuração de repositórios do Boot. Se algum repositório de um desses pacotes já estiver
 * registrado — pelo Boot, por {@code @EnableJpaRepositories} da aplicação ou por outra configuração — não registra
 * nada: quem registrou decide, e nada é declarado duas vezes.
 */
public class ArchbaseDynamicJpaRepositoryConfigurer extends AbstractRepositoryConfigurationSourceSupport {

    private static final Logger logger = LoggerFactory.getLogger(ArchbaseDynamicJpaRepositoryConfigurer.class);

    private static final String PACOTE_DO_FRAMEWORK = "br.com.archbase.";

    private Environment environment;
    private List<String> pacotes = List.of();

    @Override
    public void setEnvironment(Environment environment) {
        super.setEnvironment(environment);
        this.environment = environment;
    }

    @Override
    public void registerBeanDefinitions(AnnotationMetadata metadata, BeanDefinitionRegistry registry,
                                        BeanNameGenerator generator) {
        this.pacotes = pacotes(registry);
        if (pacotes.isEmpty()) {
            return;
        }
        if (algumRepositorioJaRegistrado(registry, pacotes)) {
            logger.debug("Archbase: repositórios de {} já registrados; nada a acrescentar", pacotes);
            return;
        }
        logger.info("Archbase: repositórios JPA registrados nos pacotes {}", pacotes);
        super.registerBeanDefinitions(metadata, registry, generator);
    }

    private List<String> pacotes(BeanDefinitionRegistry registry) {
        String propriedade = environment.getProperty("archbase.app.jpa.repositories");
        List<String> lista = new ArrayList<>();
        if (StringUtils.hasText(propriedade)) {
            for (String p : StringUtils.commaDelimitedListToStringArray(propriedade)) {
                if (StringUtils.hasText(p.trim())) {
                    lista.add(p.trim());
                }
            }
        } else {
            lista.addAll(PacotesDaAplicacao.paraVarrer(registry, environment,
                    "org.springframework.data.jpa.repository.config.EnableJpaRepositories"));
        }
        // Um pacote que contém os do framework (aplicação em "br.com", por exemplo) registraria de novo os repositórios
        // que o framework já declara.
        if (lista.stream().anyMatch(p -> PACOTE_DO_FRAMEWORK.startsWith(p + "."))) {
            logger.warn("Archbase: pacotes {} contêm os do framework; repositórios não registrados automaticamente — "
                    + "use archbase.app.jpa.repositories com os pacotes da aplicação", lista);
            return List.of();
        }
        return lista;
    }

    private static boolean algumRepositorioJaRegistrado(BeanDefinitionRegistry registry, List<String> pacotes) {
        for (String nome : registry.getBeanDefinitionNames()) {
            BeanDefinition definicao = registry.getBeanDefinition(nome);
            Object interfaceDoRepositorio = definicao.getConstructorArgumentValues().getArgumentCount() > 0
                    ? definicao.getConstructorArgumentValues().getIndexedArgumentValues().values().stream()
                    .map(v -> v.getValue()).findFirst().orElse(null)
                    : null;
            String tipo = interfaceDoRepositorio instanceof Class<?> c ? c.getName()
                    : interfaceDoRepositorio instanceof String s ? s : null;
            if (tipo != null && pacotes.stream().anyMatch(p -> tipo.startsWith(p + "."))) {
                return true;
            }
        }
        return false;
    }

    @Override
    protected Streamable<String> getBasePackages() {
        return Streamable.of(pacotes);
    }

    @Override
    protected Class<? extends Annotation> getAnnotation() {
        return EnableJpaRepositories.class;
    }

    @Override
    protected Class<?> getConfiguration() {
        return Configuracao.class;
    }

    @Override
    protected RepositoryConfigurationExtension getRepositoryConfigurationExtension() {
        return new JpaRepositoryConfigExtension();
    }

    @EnableJpaRepositories(repositoryBaseClass = CommonArchbaseJpaRepository.class)
    private static final class Configuracao {
    }
}
