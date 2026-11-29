package teste.varredura.explicita.excluida;

import br.com.archbase.ddd.infraestructure.persistence.jpa.repository.ArchbaseCommonJpaRepository;

public interface NotaRepository extends ArchbaseCommonJpaRepository<Nota, String, Long> {
}
