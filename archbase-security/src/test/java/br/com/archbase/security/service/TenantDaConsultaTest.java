package br.com.archbase.security.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("Tenant da consulta nativa do login, em texto")
class TenantDaConsultaTest {

    @Test
    @DisplayName("coluna uuid do PostgreSQL: o driver devolve UUID, e o login recebe o texto (antes, ClassCastException e 500)")
    void uuid() {
        UUID tenant = UUID.fromString("00000000-0000-0000-0000-000000000001");
        assertThat(ArchbaseAuthenticationService.tenantDaConsulta(tenant)).isEqualTo("00000000-0000-0000-0000-000000000001");
    }

    @Test
    @DisplayName("coluna de texto: o valor passa como está")
    void texto() {
        assertThat(ArchbaseAuthenticationService.tenantDaConsulta("tenant-teste")).isEqualTo("tenant-teste");
    }

    @Test
    @DisplayName("sem valor: nulo")
    void nulo() {
        assertThat(ArchbaseAuthenticationService.tenantDaConsulta(null)).isNull();
    }
}
