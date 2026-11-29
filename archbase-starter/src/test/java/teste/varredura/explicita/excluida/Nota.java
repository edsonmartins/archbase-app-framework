package teste.varredura.explicita.excluida;

import br.com.archbase.ddd.domain.base.PersistenceEntityBase;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** Fora do @EntityScan da aplicação de propósito (outra unidade de persistência, por exemplo). */
@Entity
@Table(name = "VARREDURA_NOTA")
public class Nota extends PersistenceEntityBase {
}
