package teste.varredura;

import br.com.archbase.ddd.domain.base.PersistenceEntityBase;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

@Entity
@Table(name = "VARREDURA_CLIENTE")
public class Cliente extends PersistenceEntityBase {
    public String nome;
}
