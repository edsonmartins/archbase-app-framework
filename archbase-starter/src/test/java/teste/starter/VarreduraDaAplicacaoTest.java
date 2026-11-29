package teste.starter;

import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.ConfigurableApplicationContext;
import teste.varredura.AppSemPropriedade;
import teste.varredura.Cliente;
import teste.varredura.ClienteRepository;
import teste.varredura.RepositorioBase;
import teste.varredura.explicita.AppComVarreduraPropria;
import teste.varredura.explicita.excluida.Nota;
import teste.varredura.explicita.excluida.NotaRepository;
import teste.varredura.explicita.incluida.Pedido;
import teste.varredura.explicita.incluida.PedidoRepository;

import static org.assertj.core.api.Assertions.assertThat;
import static teste.starter.SubidaDoStarterCompletoTest.subir;

/**
 * O starter-core declara @EntityScan e repositórios para os pacotes do framework, e o Spring Boot deixa de varrer o
 * pacote da aplicação. Até a 3.5.0, sem archbase.app.jpa.entities/repositories, a entidade e o repositório da
 * aplicação não existiam. Agora entra o pacote da aplicação — a não ser que ela já decida os pacotes.
 */
@DisplayName("varredura do pacote da aplicação com o archbase-starter")
class VarreduraDaAplicacaoTest {

    @Test
    @DisplayName("sem archbase.app.jpa.*, a entidade e o repositório da aplicação existem e gravam")
    void semPropriedade() {
        try (ConfigurableApplicationContext ctx = subir(AppSemPropriedade.class)) {
            assertThat(entidade(ctx, Cliente.class)).isTrue();
            ClienteRepository clientes = ctx.getBean(ClienteRepository.class);
            Cliente c = new Cliente();
            c.nome = "Ana";
            clientes.save(c);
            assertThat(clientes.count()).isEqualTo(1);
            assertThat(ctx.getBeanNamesForType(RepositorioBase.class))
                    .as("@NoRepositoryBean não vira repositório").isEmpty();
        }
    }

    @Test
    @DisplayName("com archbase.app.jpa.* informadas, sobe como antes, sem repositório duplicado")
    void comPropriedade() {
        try (ConfigurableApplicationContext ctx = subir(AppSemPropriedade.class,
                "--archbase.app.jpa.entities=teste.varredura",
                "--archbase.app.jpa.repositories=teste.varredura")) {
            assertThat(entidade(ctx, Cliente.class)).isTrue();
            assertThat(ctx.getBeanNamesForType(ClienteRepository.class)).hasSize(1);
        }
    }

    @Test
    @DisplayName("com @EntityScan e @EnableJpaRepositories próprios, o que a aplicação deixou de fora continua de fora")
    void varreduraPropria() {
        try (ConfigurableApplicationContext ctx = subir(AppComVarreduraPropria.class)) {
            assertThat(entidade(ctx, Pedido.class)).isTrue();
            assertThat(ctx.getBeanNamesForType(PedidoRepository.class)).hasSize(1);
            assertThat(entidade(ctx, Nota.class)).isFalse();
            assertThat(ctx.getBeanNamesForType(NotaRepository.class)).isEmpty();
        }
    }

    @Test
    @DisplayName("propriedade e @EnableJpaRepositories próprio no mesmo pacote: sobe, sem repositório duplicado")
    void propriedadeEAnotacaoJuntas() {
        try (ConfigurableApplicationContext ctx = subir(AppComVarreduraPropria.class,
                "--archbase.app.jpa.entities=teste.varredura.explicita.incluida",
                "--archbase.app.jpa.repositories=teste.varredura.explicita.incluida")) {
            assertThat(ctx.getBeanNamesForType(PedidoRepository.class)).hasSize(1);
            assertThat(entidade(ctx, Nota.class)).isFalse();
        }
    }

    @Test
    @DisplayName("archbase.app.jpa.include-application-package=false volta ao comportamento anterior")
    void desligado() {
        try (ConfigurableApplicationContext ctx = subir(AppSemPropriedade.class,
                "--archbase.app.jpa.include-application-package=false")) {
            assertThat(entidade(ctx, Cliente.class)).isFalse();
            assertThat(ctx.getBeanNamesForType(ClienteRepository.class)).isEmpty();
        }
    }

    private static boolean entidade(ConfigurableApplicationContext ctx, Class<?> tipo) {
        return ctx.getBean(EntityManagerFactory.class).getMetamodel().getEntities().stream()
                .anyMatch(e -> e.getJavaType() == tipo);
    }
}
