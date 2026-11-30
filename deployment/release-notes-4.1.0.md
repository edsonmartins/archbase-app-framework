Archbase 4.1.0

Versão de recurso novo, sem mudança de comportamento: quem atualiza da 4.0.0 não precisa alterar nada. Vindo da 3.x,
leia antes o [Guia de migração para a 4.0](https://java.archbase.dev/docs/getting-started/migracao-4.0).

### Entrada de usuários por SCIM 2.0 (`archbase-security-oidc`, opt-in)

O IdP externo passa a criar, alterar e desativar usuários do Archbase. Serve para IdP que envia SCIM para aplicações:
Entra ID (provisionamento de aplicativo empresarial) e Okta (app SCIM 2.0).

- Liga por provedor: `archbase.security.oidc.providers.<id>.scim.enabled=true`. Sem isso, nenhuma rota, bean ou tabela.
- O administrador do tenant gera o token SCIM em `POST /api/v1/security/scim/tokens` e o cola no IdP. O token é de um
  provedor e de um tenant, aparece uma vez, fica gravado como SHA-256 e só vale em `/scim/v2`.
- `/scim/v2/Users`: filtro `eq` (`userName`, `externalId`, `emails.value`, `id`), `POST`, `PUT`, `PATCH` (formatos do
  Entra e do Okta) e `DELETE`.
- Nunca cria nem assume administrador; remoção e `active=false` desativam o usuário e revogam as sessões locais, sem
  apagar nada. A criação chama o `UserServiceListener` da aplicação.
- Com `scim.external-id-is-subject` (Okta), o `externalId` vira o vínculo usado no login.
- Tabelas novas, criadas conforme `archbase.security.schema.mode`: `SEGURANCA_SCIM_TOKEN` e `SEGURANCA_SCIM_USUARIO`.

Uso completo no [README do módulo](https://github.com/edsonmartins/archbase-app-framework/blob/main/archbase-security-oidc/README.md#entrada-de-usuários-por-scim)
e na [documentação](https://java.archbase.dev/docs/modulos/security-oidc). O sentido inverso (usuário criado no
archbase-react ir para o IdP) está desenhado na
[proposta de provisionamento](https://github.com/edsonmartins/archbase-app-framework/blob/main/archbase-security-oidc/PROPOSTA_PROVISIONAMENTO_DE_USUARIOS.md)
e ainda não foi implementado.

### Outros

- Deploy da documentação: o workflow "Deploy Docs to VPS" passa a só atualizar a imagem do serviço oficial
  (`archbase_java-docs`), sem a stack paralela que derrubava o site.

<!-- Uso: git tag -a v4.1.0 --cleanup=verbatim -F deployment/release-notes-4.1.0.md (sem --cleanup=verbatim o git
     apaga as linhas que começam com #, os títulos). A mensagem da tag anotada é o corpo da release
     do GitHub (publish-maven-central.yml), seguida da instalação e da lista de PRs gerada. -->
