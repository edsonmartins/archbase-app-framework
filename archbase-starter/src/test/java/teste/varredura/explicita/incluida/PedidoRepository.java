package teste.varredura.explicita.incluida;

import br.com.archbase.ddd.infraestructure.persistence.jpa.repository.ArchbaseCommonJpaRepository;

public interface PedidoRepository extends ArchbaseCommonJpaRepository<Pedido, String, Long> {
}
