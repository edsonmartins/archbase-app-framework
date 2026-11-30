# Proposta: provisionamento de usuários entre o Archbase e o IdP externo

> **Estado:** fase 1 (proposta A, entrada por SCIM) **implementada** no `archbase-security-oidc`; uso e propriedades no
> [README do módulo](README.md#entrada-de-usuários-por-scim). Proposta B (saída) não implementada. Decisões do §8
> tomadas em 2026-11-29: A antes de B; remoção desativa; `eventual`; token SCIM só o gerado pelo Archbase na fase 1
> (4 e 6 ficam para a fase B). Base da análise: framework `main` @ 50c955cc (4.0.0) e ArchGuard no repositório local.
> Detalhes das APIs de Keycloak, Entra ID, Auth0 e Okta vêm da documentação pública e precisam ser conferidos contra
> uma instância real na implementação da fase B (marcados **a conferir**).
>
> **O que a implementação da fase 1 mudou em relação ao texto abaixo:**
> - O vínculo do login (`SEGURANCA_IDENTIDADE_EXTERNA`) só é gravado com `scim.external-id-is-subject=true`. O
>   `externalId` padrão do Entra é o `mailNickname`, não o `oid` do token: gravá-lo como `sub` criaria vínculo errado.
>   Sem a opção, o primeiro login vincula pelo e-mail, como antes.
> - `POST` de usuário que o provedor já gerencia é `409 uniqueness` (RFC 7644 §3.3), não atualização idempotente. O
>   Entra e o Okta consultam pelo filtro antes de criar. `POST` de quem existe e não é gerenciado o assume (201).
> - Atributo que tentaria mudar administrador, perfil ou permissão é ignorado sem registro na trilha (só no log de
>   depuração); a trilha exigiria tipo novo no CHECK das bases existentes.
> - Sem limite de requisições próprio: o token tem 256 bits aleatórios e é conferido por hash.
> - Listagem sem filtro mostra só os usuários gerenciados pelo provedor, não o tenant inteiro.
> - `/Groups` (4.7) e o receptor de webhooks (4.8) continuam para depois.

## 1. Pergunta

Ao criar um usuário nas telas do archbase-react, com o Archbase usando um IdP externo (ArchGuard, Keycloak, Entra
ID, Auth0, Okta), o usuário passa a existir no IdP?

**Hoje, não.** `POST /api/v1/user` chega a `UserService.createUser` (`archbase-security/.../UserService.java:246`),
que só grava na base local. O `archbase-security-oidc` só **recebe** identidades: valida o token e acha o usuário
local por vínculo, e-mail ou `jit` (`OidcIdentityLinker`). A única chamada HTTP que ele faz ao IdP é a introspecção.

Para o usuário existir dos dois lados há dois sentidos possíveis. Este documento propõe os dois, para que se escolha
um (ou ambos, por provedor) antes de implementar.

| | A — Entrada (IdP → Archbase) | B — Saída (Archbase → IdP) |
|---|---|---|
| Fonte da verdade de **quem existe** | O IdP | O Archbase |
| Onde o admin cria o usuário | No IdP | Nas telas do archbase-react |
| Protocolo | SCIM 2.0 (servidor no Archbase) | API de administração de cada IdP (SCIM para o ArchGuard) |
| Credencial guardada pelo Archbase | Token que o IdP usa para chamar o Archbase | Credencial **administrativa** do IdP |
| Código por provedor | Nenhum para quem fala SCIM | Um adaptador por provedor |

## 2. Premissas (as mesmas do módulo)

- **P1, opt-in:** sem a propriedade, nenhum bean, nenhuma rota, nenhuma tabela. Quem não usa não muda nada.
- **P2, nada quebra:** o cadastro local, o login próprio, o `jit` e a migração de identidades continuam como estão.
- **P3, papel do IdP não vira permissão:** o que o usuário pode fazer continua decidido pelo Archbase (grupos,
  perfis, permissões). Nenhum dos dois sentidos cria administrador.
- **P4, senha não trafega:** o Archbase nunca envia senha ao IdP nem recebe senha dele.
- **P5, sem configuração errada silenciosa:** erro de configuração impede a subida, com todos os erros listados
  (como o `OidcStartupValidator` já faz).

## 3. Ponto de partida no código

| Peça | Onde | O que importa aqui |
|---|---|---|
| Criação de usuário | `UserService.createUser` | Único caminho de criação: o `/register` (`ArchbaseAuthenticationService.registerUser:180`) e o `createSimpleUser` passam por ele. O `jit` **não** passa (grava pelo repositório no `OidcIdentityLinker`) |
| Alteração / remoção | `UserService.updateUser`, `removeUser` | `removeUser` apaga o registro (`removerUser`) |
| Gancho | `UserServiceListener` (`onBefore/After Create/Update/Remove`) | **Um bean só**, `@ConditionalOnMissingBean`, chamado dentro da transação. A aplicação que já tem o seu perderia o dela se o módulo registrasse outro |
| Dados do usuário | `UserDto` | `userName`, `email`, `nickname`, `externalId`, `employeeId`, `accountDeactivated`, `accountLocked`, `isAdministrator`, `groups`, `profile` |
| Vínculo | `ExternalIdentityStore`, tabela `SEGURANCA_IDENTIDADE_EXTERNA` | `(provedor, tenant, sub) → usuário`; o login usa o vínculo antes do e-mail |
| Token de serviço | API tokens do `archbase-security` (`Bearer <uuid>`, gravado como hash) | Candidato para autenticar o IdP no sentido A |

No ArchGuard (repositório local):

| Peça | Onde | O que importa aqui |
|---|---|---|
| Servidor SCIM 2.0 | `/scim/*` (`controllers/scim.go`, `scim/`) | Recebe usuários e grupos; exige admin (`RequireAdmin`). Deduplica por e-mail (`DirectoryProvisioner`) |
| Syncers | `object/syncer_*.go` | Puxam usuários **de** outras fontes (Keycloak, Okta, Azure AD, SCIM etc.). O syncer SCIM é só leitura |
| Webhooks | `object/webhook*.go` | Avisos de eventos para fora. **Não** envia SCIM para aplicações |
| API legada | `POST /api/add-user`, `update-user`, `delete-user` | Aceita token `client_credentials` de aplicação (`app/<aplicação>`) |

## 4. Proposta A — entrada por SCIM (IdP → Archbase)

### 4.1 O que é

O Archbase expõe um servidor SCIM 2.0 (RFC 7643/7644) por tenant. O IdP cria, altera e desativa usuários nele.
O admin continua dando grupos e perfis nas telas do archbase-react.

### 4.2 Quem consegue usar

| IdP | Envia SCIM para aplicações? | Observação |
|---|---|---|
| Entra ID | Sim (serviço de provisionamento) | Bearer de longa duração ou OAuth client credentials; ciclo a cada ~40 min, **a conferir** |
| Okta | Sim (app SCIM 2.0) | Header, Basic ou OAuth, **a conferir** |
| Keycloak | Não nativo | Extensão de terceiros; fica fora do escopo |
| Auth0 | Não nativo | Fora do escopo |
| ArchGuard | Não (só recebe SCIM) | Sem push, o caminho do ArchGuard continua sendo vínculo por e-mail ou `jit` no primeiro login |

Para Keycloak, Auth0 e ArchGuard, o sentido A continua sendo o que já existe: o usuário nasce no IdP e o `jit` ou o
vínculo por e-mail o reconhece no primeiro login. O que falta para eles é desativar quem saiu (ver 4.8).

### 4.3 Endpoints

Base `/scim/v2`, fora da cadeia JWT, com autenticação própria (4.4).

| Endpoint | Suporte |
|---|---|
| `GET /ServiceProviderConfig`, `/ResourceTypes`, `/Schemas` | Sim (o Entra e o Okta consultam) |
| `POST /Users` | Cria ou vincula (4.5) |
| `GET /Users/{id}`, `GET /Users?filter=userName eq "x"` | `eq` em `userName`, `externalId`, `emails.value`; paginação `startIndex`/`count` |
| `PUT /Users/{id}`, `PATCH /Users/{id}` | `replace` de `active`, `name`, `emails`, `displayName`, `externalId` |
| `DELETE /Users/{id}` | Desativa (4.6) |
| `/Groups` | Fase 2, só com `groups.mode=map` (4.7) |
| Bulk, `sort`, filtros compostos, ETag | Não. `ServiceProviderConfig` declara que não |

### 4.4 Autenticação e tenant

- Cada credencial SCIM pertence a **um** tenant. O tenant vem da credencial, nunca da requisição; `X-TENANT-ID`
  divergente é `403 TENANT_MISMATCH`.
- Credencial: token gerado pelo admin do tenant em `POST /api/v1/security/scim/tokens`, mostrado uma vez e gravado
  como hash (mesmo modelo dos API tokens). Expiração obrigatória (padrão 365 dias), revogação, `last_used_at`.
- Opcional na fase 2: OAuth client credentials com token do próprio IdP configurado em `providers.<id>`, validado
  como o bearer do módulo e exigindo um escopo (`scim.write`).
- Rate limit próprio, separado do login.

### 4.5 Criação e casamento

1. Procura vínculo `(provedor, tenant, externalId SCIM)`; achou, é atualização idempotente (o Entra repete `POST`).
2. Procura usuário local pelo `userName`/e-mail no tenant. Achou e não tem vínculo com este provedor: vincula e
   devolve `201` com o id local (não duplica). Tem vínculo com **outro** `sub`: `409 uniqueness`.
3. Não achou: cria sem senha, sem grupo, sem perfil, `isAdministrator=false` sempre, `active` do SCIM vira
   `accountDeactivated`. Grava o vínculo. Passa por `UserService.createUser`, então o `UserServiceListener` da
   aplicação é chamado.
4. Campo SCIM que mudaria `isAdministrator`, `profile` ou permissões é ignorado e registrado na trilha.

Mapeamento: `userName → userName`, `emails[primary] → email`, `displayName`/`name.formatted → nickname`,
`externalId` e o `sub` → vínculo, enterprise `employeeNumber → employeeId`, `active → !accountDeactivated`.

### 4.6 Desativação

`active=false` ou `DELETE` marcam `accountDeactivated=true` e revogam os tokens locais do usuário (o mesmo caminho do
back-channel logout). **Nunca apagam**: o registro tem trilha, auditoria do Envers e chaves estrangeiras da aplicação.
`users.scim.delete=deactivate` é o único modo na fase 1.

### 4.7 Grupos

`groups.mode`: `off` (padrão, `/Groups` responde 404) ou `map`, em que só grupos listados em
`groups.map.<nome no IdP>=<grupo do Archbase>` viram participação, em grupos que já existem. Grupo do IdP nunca
cria grupo nem perfil, e nunca concede administração (mesma regra do `role-mapping`).

### 4.8 Desativação para IdPs sem SCIM (fase 3, opcional)

Webhooks do ArchGuard e Actions do Auth0 avisam a saída de um usuário. Um receptor por provedor
(`POST /api/v1/security/oidc/{provider}/user-events`), com assinatura conferida, desativaria o usuário local. Fica
para depois da fase 1 e só com confirmação de como cada IdP assina o evento (**a conferir**: não achei assinatura no
webhook do ArchGuard).

### 4.9 Propriedades

```properties
archbase.security.oidc.providers.entra.scim.enabled=false   # liga /scim/v2 para este provedor
archbase.security.oidc.providers.entra.scim.token-max-validity=365d
archbase.security.oidc.providers.entra.scim.groups.mode=off  # off | map
archbase.security.oidc.providers.entra.scim.groups.map.Financeiro=FINANCEIRO
archbase.security.oidc.providers.entra.scim.allow-link-existing=true
```

O `scim` fica dentro de `providers.<id>` porque o vínculo gravado precisa do id do provedor: o mesmo usuário que
chega por SCIM depois entra com o token desse provedor.

### 4.10 Erros

Formato SCIM (`urn:ietf:params:scim:api:messages:2.0:Error`), com `scimType`:

| Status | `scimType` | Quando |
|---|---|---|
| 401 | — | Sem credencial, credencial expirada ou revogada |
| 403 | — | `TENANT_MISMATCH`; tentativa de alterar administrador |
| 400 | `invalidValue`, `invalidFilter`, `invalidSyntax` | Campo ou filtro fora do suportado |
| 409 | `uniqueness` | E-mail ou `sub` já ligado a outro usuário |
| 404 | — | Usuário de outro tenant ou inexistente (não diz qual) |

### 4.11 Testes

- Contrato: as sequências que o Entra e o Okta mandam (`GET ?filter` → `POST` → `PATCH active=false`), com o JSON
  real da documentação de cada um, num `@SpringBootTest` com H2.
- Isolamento: token do tenant A não lê nem altera usuário do tenant B (os testes de segurança antigos verificavam quem acessa, nunca de qual tenant).
- `POST` repetido não duplica; usuário existente é vinculado; `isAdministrator` no corpo é ignorado.
- Sem a propriedade: `/scim/v2` responde como qualquer rota desconhecida e nenhuma tabela é criada.
- Convivência com Control Plane e com o login próprio (como no teste da 4.0.0).

## 5. Proposta B — saída para o IdP (Archbase → IdP)

### 5.1 O que é

Criar, alterar, desativar e remover usuário nas telas do archbase-react replica a operação no IdP configurado,
e o vínculo `(provedor, tenant, sub)` é gravado na hora, com o `sub` que o IdP devolve.

### 5.2 Gancho sem tirar o da aplicação

O `UserServiceListener` não serve: é um bean só. Mudança compatível no `archbase-security`:

- `UserService` publica `ArchbaseUserChangedEvent` (`CREATED`, `UPDATED`, `DEACTIVATED`, `REMOVED`, com o
  `UserDto` sem senha) pelo `ApplicationEventPublisher`, além de chamar o listener como hoje.
- Sem ninguém ouvindo, o evento não faz nada. Nada muda para quem não usa o módulo.

### 5.3 Entrega confiável (outbox)

Chamar o IdP dentro da transação do `createUser` acopla a tela à disponibilidade do IdP e não tem volta: se a
transação local falhar depois, o usuário fica só no IdP. Proposta:

1. Na mesma transação (`@TransactionalEventListener(BEFORE_COMMIT)`), grava uma linha em
   `SEGURANCA_PROVISIONAMENTO_PENDENTE` (provedor, tenant, usuário, operação, tentativas, próximo envio, erro).
2. Depois do commit, um worker envia ao IdP; sucesso grava o vínculo e apaga a pendência; falha reagenda com espera
   exponencial até `max-attempts`, e então fica `FAILED`, visível para o admin.
3. Operações do mesmo usuário são enviadas em ordem (criação antes da desativação).
4. `consistency=strict` (opcional) chama o IdP antes do commit e desfaz o cadastro local se ele recusar, para quem
   prefere a tela falhar a ter os dois lados divergentes.

### 5.4 Senha e ativação

Nenhuma senha vai ao IdP (P4). O usuário é criado no IdP sem senha e com o convite/ativação do próprio IdP:

| IdP | Criar | Ativação | Desativar | Credencial do Archbase |
|---|---|---|---|---|
| ArchGuard | `POST /scim/Users` (já existe); alternativa `POST /api/add-user` | E-mail do ArchGuard, **a conferir** | `PATCH active=false` | Aplicação com `client_credentials` e admin da organização; **a conferir** se `RequireAdmin` aceita `app/<aplicação>` |
| Keycloak | `POST /admin/realms/{realm}/users` (`sub` no `Location`) | `PUT .../users/{id}/execute-actions-email` com `UPDATE_PASSWORD` | `PUT enabled=false` | Client confidencial com papel `realm-management/manage-users` |
| Entra ID | Graph `POST /users` **exige** `passwordProfile`; alternativa `POST /invitations` (convidado B2B) | Convite, ou senha temporária gerada e nunca mostrada | `PATCH accountEnabled=false` | App com `User.ReadWrite.All` (ou `User.Invite.All`) |
| Auth0 | `POST /api/v2/users` (conexão de banco exige senha: gerada aleatória e descartada) | `POST /api/v2/tickets/password-change` | `PATCH blocked=true` | M2M com `create:users update:users` |
| Okta | `POST /api/v1/users?activate=true` (sem credencial) | E-mail de ativação do Okta | `POST .../lifecycle/deactivate` | Token OAuth com `okta.users.manage` |

Senha "gerada e descartada" (Entra, Auth0) é aleatória de 32 bytes, nunca gravada nem logada; o acesso real começa
pelo fluxo de redefinição do IdP.

### 5.5 Casamento no IdP

Antes de criar, procura pelo e-mail no IdP. Achou: só vincula (não duplica, e o ArchGuard já deduplica por e-mail).
Achou mais de um: `FAILED` com `AMBIGUOUS_EMAIL`, como na migração. O e-mail mudou no Archbase: atualiza no IdP
pelo vínculo, nunca procura de novo pelo e-mail.

### 5.6 O que não vai

- Administrador: `includeAdministrators=false` por padrão (mesma regra da migração de identidades).
- Grupos, perfis e permissões: são do Archbase (P3).
- Usuário criado por `jit` ou por SCIM: já veio do IdP; o evento sai marcado e o worker ignora (evita laço).
- Remoção: `on-remove=deactivate` por padrão; `delete` só se configurado.

### 5.7 SPI

```java
public interface ExternalUserProvisioner {
    String providerType();                              // "archguard", "keycloak", "entra", "auth0", "okta"
    Optional<String> findSubjectByEmail(String email);
    String create(ProvisionedUser user);                // devolve o sub
    void update(String subject, ProvisionedUser user);
    void setEnabled(String subject, boolean enabled);
    void delete(String subject);
}
```

`ProvisionedUser` tem só `userName`, `email`, `name`, `employeeId`, `enabled`. A aplicação pode registrar o seu
para um IdP fora da lista. Implementações em fases (5.10).

### 5.8 Propriedades

```properties
archbase.security.oidc.providers.archguard.provisioning.outbound.enabled=false
archbase.security.oidc.providers.archguard.provisioning.outbound.type=archguard  # archguard|keycloak|entra|auth0|okta
archbase.security.oidc.providers.archguard.provisioning.outbound.base-url=https://auth.exemplo.com
archbase.security.oidc.providers.archguard.provisioning.outbound.client-id=
archbase.security.oidc.providers.archguard.provisioning.outbound.client-secret=${ARCHGUARD_PROVISIONING_SECRET}
archbase.security.oidc.providers.archguard.provisioning.outbound.consistency=eventual   # eventual | strict
archbase.security.oidc.providers.archguard.provisioning.outbound.on-remove=deactivate    # deactivate | delete
archbase.security.oidc.providers.archguard.provisioning.outbound.include-administrators=false
archbase.security.oidc.providers.archguard.provisioning.outbound.max-attempts=10
```

Validação na subida (P5): segredo vazio, `base-url` sem `https://` (salvo `allow-insecure-http`), `type`
desconhecido, e `outbound` ligado junto com `scim` no mesmo provedor (laço) impedem a subida.

### 5.9 Erros e operação

- Tela: com `eventual`, a criação local responde como hoje; o estado no IdP aparece em
  `GET /api/v1/security/oidc/provisioning?status=FAILED` (admin), com `POST .../{id}/retry`.
- Trilha: `PROVISIONAMENTO_IDP` com provedor, operação e resultado. **Exige** acrescentar o tipo ao CHECK das
  bases existentes (a coluna do tipo tem CHECK com a lista de valores); sem isso o registro é recusado em silêncio.
- Métricas: pendentes, falhas e latência por provedor (Micrometer, se estiver no classpath).
- Segredo do cliente nunca no log; resposta de erro do IdP truncada e sem cabeçalhos.

### 5.10 Testes

- Por adaptador: servidor HTTP falso (MockWebServer/WireMock) com as respostas documentadas, incluindo 409, 429 e
  5xx.
- Outbox: transação local desfeita não envia nada; IdP fora do ar reagenda; ordem criação → desativação mantida;
  reinício do worker retoma.
- Laço: usuário vindo de `jit`/SCIM não volta para o IdP.
- Sem a propriedade: nenhum evento tem ouvinte, nenhuma tabela, `UserServiceListener` da aplicação continua sendo
  chamado.
- ArchGuard: um teste de ponta a ponta contra a imagem real (como o teste de Control Plane + OIDC).

## 6. Comparação

| Critério | A — SCIM entrada | B — saída |
|---|---|---|
| IdPs atendidos na fase 1 | Entra, Okta | ArchGuard, Keycloak |
| Credencial perigosa no Archbase | Não (só o token SCIM do tenant) | Sim (admin do IdP) |
| Falha do IdP afeta a tela | Não | Não com `eventual`; sim com `strict` |
| Saída de funcionário | O IdP desativa, o Archbase recebe | Tem de ser feita no Archbase |
| Esforço | Um servidor, testes de contrato | Outbox + um adaptador por IdP |

## 7. Recomendação e fases

As duas convivem por provedor, nunca no mesmo provedor.

1. **Fase 1 — A com Entra e Okta**: servidor SCIM de usuários, tokens por tenant, desativação. É o padrão do
   mercado para quem usa esses IdPs e não exige credencial administrativa.
2. **Fase 2 — B com ArchGuard e Keycloak**: evento no `UserService`, outbox, SPI e dois adaptadores. O ArchGuard
   entra primeiro porque é o IdP da casa e já recebe SCIM, o que deixa o adaptador fino.
3. **Fase 3 — sob demanda**: grupos por SCIM, adaptadores Entra/Auth0/Okta de saída, receptor de webhooks para
   desativação nos IdPs sem SCIM.

Cada fase em PR próprio, com teste que falha antes, build completo e README do módulo atualizado.

## 8. Decisões para o usuário

1. Ordem das fases: A antes de B (recomendado) ou B antes, por causa do ArchGuard?
2. Remoção na tela do archbase-react com saída ligada: desativar no IdP (recomendado) ou apagar?
3. `consistency` padrão: `eventual` (recomendado) ou `strict`?
4. Entra na saída: usuário membro com senha temporária descartada, ou convidado B2B? Muda o tipo de conta no
   diretório do cliente.
5. Token SCIM: só o token gerado pelo Archbase na fase 1 (recomendado), ou já aceitar OAuth do IdP?
6. Usuário multi-tenant (mesmo e-mail em dois tenants): uma identidade no IdP com dois vínculos (como o ArchGuard já
   deduplica) — confirmar que é o desejado.

