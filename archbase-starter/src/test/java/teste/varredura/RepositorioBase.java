package teste.varredura;

import br.com.archbase.ddd.infraestructure.persistence.jpa.repository.ArchbaseCommonJpaRepository;
import org.springframework.data.repository.NoRepositoryBean;

/** Interface intermediária: não pode virar repositório. */
@NoRepositoryBean
public interface RepositorioBase<T> extends ArchbaseCommonJpaRepository<T, String, Long> {
}
