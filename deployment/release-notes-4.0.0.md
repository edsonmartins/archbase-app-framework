Archbase 4.0.0

**Antes de atualizar, leia o [Guia de migração para a 4.0](https://java.archbase.dev/docs/getting-started/migracao-4.0).**
A lista completa, item a item e com a versão de cada mudança, está em
[deployment/upgrade-3.x-para-4.0.md](https://github.com/edsonmartins/archbase-app-framework/blob/main/deployment/upgrade-3.x-para-4.0.md).

A plataforma não muda (Java 25, Spring Boot 4.1, Jackson 3). O número major vem das mudanças de comportamento: várias
respondem diferente sem nenhuma configuração.

### Segurança e identidade externa

- IdP externo (`archbase-security-oidc`, opt-in): tokens do ArchGuard, Keycloak, Entra ID, Auth0 e Okta, vínculo com o
  usuário local, troca de token, introspecção, logout, back-channel logout e migração de identidades entre IdPs.
  Convive com o login próprio e com o Control Plane no mesmo contexto (testado junto).
- Login fora do tenant padrão funciona sem `X-TENANT-ID`; `/login` e `/login-flexible` aceitam `tenantId` no corpo.
- Troca de senha recusada responde 400; a trilha grava `LOGOUT` e `SIMULACAO`.
- Proteções novas, desligadas por padrão: controle de acesso do RSQL em todos os segmentos do seletor
  (`archbase.rsql.strict-path-access-control`), mensagem de 500 escondida do cliente
  (`archbase.error.handling.hide-server-error-messages`) e chave própria para a cifra de atributos
  (`archbase.shared.crypto.key`, AES-GCM).

### Muda sem configuração

- Entidades e repositórios do pacote da aplicação são registrados sozinhos; `archbase.app.jpa.repositories` passa a
  funcionar (`archbase.app.jpa.include-application-package=false` mantém o comportamento anterior).
- O H2 deixa de vir no classpath: declare o driver do banco.
- ArchUnit 1.4.2: as regras de arquitetura passam a examinar as classes de verdade.
- Beans com `@ArchbaseInterceptor` passam a rodar; `@DomainEventListener(asynchronous = true)` roda fora da thread.
- Repositórios: `matching`, `howMany` e `containsAny` funcionam e traduzem cada operador certo.
- Erros: status da própria exceção, `@ResponseStatus` herdado, 4xx em WARN.
- `archbase-offline-sync`: lotes com `payload` voltam a ser aceitos no Boot 4; o script `V001` cria `user_id`.
- Correções em starter-messaging, starter-offline-sync, analytics (Jackson 3), event-driven, modular-monolith, mapper,
  test-utils, logging, resource-logger, codegen, hypersistence, shared-kernel e value-objects.

### Documentação

O site foi reescrito contra o código, com diagramas em SVG e páginas novas para IdP externo, Control Plane, hardening
de produção, modular-monolith, analytics, offline-sync e resource-logger.

<!-- Uso: git tag -a v4.0.0 --cleanup=verbatim -F deployment/release-notes-4.0.0.md (sem --cleanup=verbatim o git
     apaga as linhas que começam com #, os títulos). A mensagem da tag anotada é o corpo da release
     do GitHub (publish-maven-central.yml), seguida da instalação e da lista de PRs gerada. -->
