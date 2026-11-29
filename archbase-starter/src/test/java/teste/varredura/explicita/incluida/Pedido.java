package teste.varredura.explicita.incluida;

import br.com.archbase.ddd.domain.base.PersistenceEntityBase;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

@Entity
@Table(name = "VARREDURA_PEDIDO")
public class Pedido extends PersistenceEntityBase {
}
