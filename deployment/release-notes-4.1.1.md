Archbase 4.1.1

Correção, sem mudança de comportamento: quem atualiza da 4.1.0 não precisa alterar nada. Vindo da 3.x,
leia antes o [Guia de migração para a 4.0](https://java.archbase.dev/docs/getting-started/migracao-4.0).

### Token de API revogado pelo id (`archbase-security`)

Desde a 3.0.11 o token de API é gravado só como hash (`archbase.security.api-token.hash-enabled=true`, o padrão), e a
listagem devolve `token` nulo. Uma tela que revogava por `POST /api/v1/apiToken/revoke?token=<valor da linha>`, como a
do archbase-react, não revogava nada: o serviço não achava o token e o endpoint respondia 200.

- Novo `POST /api/v1/apiToken/{id}/revoke`: `204`, ou `404` se não há token com esse id no tenant de quem chama.
- `ApiTokenUseCase.revokeTokenById`, método `default`: implementação própria da interface continua compilando.
- `/revoke?token=` não muda. Revogue pelo id; o valor do token só existe na resposta da criação.

O archbase-react passa a usar o id na tela de tokens de API.

<!-- Uso: git tag -a v4.1.1 --cleanup=verbatim -F deployment/release-notes-4.1.1.md (sem --cleanup=verbatim o git
     apaga as linhas que começam com #, os títulos). A mensagem da tag anotada é o corpo da release
     do GitHub (publish-maven-central.yml), seguida da instalação e da lista de PRs gerada. -->
