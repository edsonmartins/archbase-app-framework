package br.com.archbase.starter.core.auto.configuration;

import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.annotation.AnnotatedBeanDefinition;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.boot.autoconfigure.AutoConfigurationPackages;
import org.springframework.core.env.Environment;

import java.util.List;

/**
 * Pacote da aplicação para o entity scan e o repository scan quando ela não diz quais são.
 *
 * <p>O starter declara {@code @EntityScan} e repositórios para os pacotes do framework, e com isso o Spring Boot deixa
 * de procurar entidades e repositórios no pacote da aplicação. Até a 3.5.0, sem {@code archbase.app.jpa.entities} e
 * {@code archbase.app.jpa.repositories}, a entidade e o repositório da aplicação simplesmente não existiam. Agora, sem
 * a propriedade, entra o pacote que o Boot usaria ({@link AutoConfigurationPackages}, o da classe com
 * {@code @SpringBootApplication}).
 *
 * <p>Não entra quando a aplicação já decide: propriedade informada, ou {@code @EntityScan}/{@code @EnableJpaRepositories}
 * numa classe dela (quem tem mais de uma unidade de persistência escolhe os pacotes de cada uma). Desliga-se com
 * {@code archbase.app.jpa.include-application-package=false}.
 */
final class PacotesDaAplicacao {

    static final String PROPRIEDADE = "archbase.app.jpa.include-application-package";

    private static final String PACOTE_DO_FRAMEWORK = "br.com.archbase.";

    private PacotesDaAplicacao() {
    }

    /**
     * Pacotes da aplicação, ou lista vazia se ela já declarou a anotação, desligou o recurso ou não há
     * {@code @EnableAutoConfiguration}.
     */
    static List<String> paraVarrer(BeanDefinitionRegistry registry, Environment environment, String anotacaoDaAplicacao) {
        if (!environment.getProperty(PROPRIEDADE, Boolean.class, true)) {
            return List.of();
        }
        if (!(registry instanceof BeanFactory beanFactory) || !AutoConfigurationPackages.has(beanFactory)) {
            return List.of();
        }
        if (aplicacaoDeclara(registry, anotacaoDaAplicacao)) {
            return List.of();
        }
        return AutoConfigurationPackages.get(beanFactory);
    }

    /** Alguma classe de configuração fora do framework traz a anotação. */
    private static boolean aplicacaoDeclara(BeanDefinitionRegistry registry, String anotacao) {
        for (String nome : registry.getBeanDefinitionNames()) {
            BeanDefinition definicao = registry.getBeanDefinition(nome);
            if (definicao instanceof AnnotatedBeanDefinition anotada) {
                String classe = anotada.getMetadata().getClassName();
                if (!classe.startsWith(PACOTE_DO_FRAMEWORK) && anotada.getMetadata().hasAnnotation(anotacao)) {
                    return true;
                }
            }
        }
        return false;
    }
}
