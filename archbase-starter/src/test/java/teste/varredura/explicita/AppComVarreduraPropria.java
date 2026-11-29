package teste.varredura.explicita;

import br.com.archbase.ddd.infraestructure.persistence.jpa.repository.CommonArchbaseJpaRepository;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

/** A aplicação escolhe os pacotes: o subpacote "excluida" fica de fora e assim deve continuar. */
@SpringBootConfiguration
@EnableAutoConfiguration
@EntityScan(basePackages = {"teste.varredura.explicita.incluida", "br.com.archbase.security.persistence"})
@EnableJpaRepositories(basePackages = {"teste.varredura.explicita.incluida", "br.com.archbase.security.repository"},
        repositoryBaseClass = CommonArchbaseJpaRepository.class)
public class AppComVarreduraPropria {
}
