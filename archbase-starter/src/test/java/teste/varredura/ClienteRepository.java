package teste.varredura;

import br.com.archbase.ddd.infraestructure.persistence.jpa.repository.ArchbaseCommonJpaRepository;

public interface ClienteRepository extends ArchbaseCommonJpaRepository<Cliente, String, Long> {
}
