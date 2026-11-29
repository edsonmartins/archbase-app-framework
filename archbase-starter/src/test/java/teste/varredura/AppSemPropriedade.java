package teste.varredura;

import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;

/** Aplicação comum: entidade e repositório no próprio pacote, sem archbase.app.jpa.* nem @EntityScan. */
@SpringBootConfiguration
@EnableAutoConfiguration
public class AppSemPropriedade {
}
