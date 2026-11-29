[← Anterior: Exemplos de Código](code-examples.md) | [Voltar ao Índice](../README.md) | [Próximo: Troubleshooting →](troubleshooting.md)

---

# Melhores Práticas - archbase-security

## Introdução

Este guia apresenta as melhores práticas para utilização do módulo `archbase-security`, cobrindo design de permissões, configuração de segurança, multi-tenancy e gerenciamento de tokens. Seguir estas recomendações garante uma implementação segura, escalável e de fácil manutenção.

---

## 1. Design de Permissões

### 1.1 Nomenclatura de Recursos e Ações

#### Recursos

**Padrão**: Nomes claros, específicos, singular, em UPPER_SNAKE_CASE.

**Exemplos Corretos**:
```
USER
PRODUCT
SALES_ORDER
FINANCIAL_REPORT
INVOICE
CUSTOMER
PAYMENT
```

**Exemplos Incorretos**:
```
Users              // Plural
user               // Lowercase
sales-order        // Kebab-case
sls_ord            // Abreviação não clara
```

**Regras**:
- Use substantivos no singular
- Seja específico e descritivo
- Evite abreviações pouco claras
- Mantenha consistência com o domínio de negócio
- Use underscores para separar palavras

#### Ações

**Ações Padrão CRUD**:
```
VIEW      // Visualizar/Listar
CREATE    // Criar novo
UPDATE    // Modificar existente
DELETE    // Remover
```

**Ações Especiais** (claras e específicas):
```
EXPORT         // Exportar dados
IMPORT         // Importar dados
EXECUTE        // Executar operação/processo
APPROVE        // Aprovar documento/solicitação
REJECT         // Rejeitar documento/solicitação
CANCEL         // Cancelar operação
ARCHIVE        // Arquivar registro
RESTORE        // Restaurar registro arquivado
PRINT          // Imprimir documento
DOWNLOAD       // Baixar arquivo
UPLOAD         // Enviar arquivo
```

**Ações a Evitar** (muito genéricas):
```
MANAGE         // Muito amplo
ACCESS         // Vago
DO             // Não descritivo
PROCESS        // Use EXECUTE ao invés
```

**Exemplo de Modelagem Completa**:
```java
// Recursos do domínio
public static final String CUSTOMER = "CUSTOMER";
public static final String SALES_ORDER = "SALES_ORDER";
public static final String INVOICE = "INVOICE";

// Ações CRUD
public static final String VIEW = "VIEW";
public static final String CREATE = "CREATE";
public static final String UPDATE = "UPDATE";
public static final String DELETE = "DELETE";

// Ações especiais
public static final String APPROVE = "APPROVE";
public static final String EXPORT = "EXPORT";

// Uso (um @HasPermission por método; description é obrigatório)
@HasPermission(action = VIEW, resource = CUSTOMER, description = "Consultar clientes")
@HasPermission(action = APPROVE, resource = SALES_ORDER, description = "Aprovar pedido de venda")
@HasPermission(action = EXPORT, resource = INVOICE, description = "Exportar faturas")
```

---

### 1.2 Granularidade de Permissões

A granularidade ideal equilibra segurança, flexibilidade e simplicidade de manutenção.

#### Muito Granular (Não Recomendado)

**Problema**: Dificulta manutenção e cria complexidade desnecessária.

```java
// ❌ Muito granular
VIEW_USER_EMAIL
VIEW_USER_PHONE
VIEW_USER_ADDRESS
VIEW_USER_NAME
UPDATE_USER_EMAIL
UPDATE_USER_PHONE
UPDATE_USER_ADDRESS

// Resultado: 50+ permissões para gerenciar usuários
```

**Desvantagens**:
- Difícil de atribuir corretamente
- Muitas permissões para gerenciar
- Usuários confusos sobre o que precisam
- Matriz de permissões complexa

#### Equilíbrio Adequado (Recomendado)

**Solução**: Agrupe campos relacionados por sensibilidade ou contexto de negócio.

```java
// ✓ Granularidade equilibrada
VIEW_USER                    // Dados básicos
VIEW_USER_SENSITIVE_DATA     // Dados pessoais sensíveis (CPF, RG)
VIEW_USER_FINANCIAL_DATA     // Dados financeiros (salário)
UPDATE_USER                  // Atualização geral
UPDATE_USER_CREDENTIALS      // Senha, autenticação
```

**Vantagens**:
- Fácil de entender
- Simples de atribuir
- Protege dados sensíveis
- Escalável

**Exemplo de Implementação**:
```java
@RestController
@RequestMapping("/api/v1/users")
public class UserController {

    // Dados básicos
    @GetMapping("/{id}")
    @HasPermission(action = VIEW, resource = USER, description = "Consultar usuário")
    public UserBasicDTO getUser(@PathVariable String id) {
        return userService.getBasicInfo(id);
    }

    // Dados sensíveis
    @GetMapping("/{id}/sensitive")
    @HasPermission(action = VIEW, resource = USER_SENSITIVE_DATA, description = "Consultar dados sensíveis do usuário")
    public UserSensitiveDTO getSensitiveData(@PathVariable String id) {
        return userService.getSensitiveData(id);
    }

    // Dados financeiros
    @GetMapping("/{id}/financial")
    @HasPermission(action = VIEW, resource = USER_FINANCIAL_DATA, description = "Consultar dados financeiros do usuário")
    public UserFinancialDTO getFinancialData(@PathVariable String id) {
        return userService.getFinancialData(id);
    }
}
```

#### Muito Genérico (Não Recomendado)

**Problema**: Não fornece segurança adequada e viola princípio de menor privilégio.

```java
// ❌ Muito genérico
MANAGE_EVERYTHING
ADMIN_ACCESS
FULL_CONTROL
SUPER_USER
```

**Desvantagens**:
- Viola princípio de menor privilégio
- Dificulta auditoria
- Impossível rastrear quem pode fazer o quê
- Risco de segurança elevado

---

### 1.3 Composição de Permissões

Perfis e grupos agrupam permissões para formar papéis de negócio. O modelo do framework é este:

- o usuário tem **no máximo um perfil** (`UserEntity.profile`) e participa de **vários grupos**
  (`UserGroupEntity`);
- uma permissão (`SEGURANCA_PERMISSAO`) é concedida a **um** usuário, grupo ou perfil, sobre **uma** ação
  de um recurso, com efeito `GRANT` ou `DENY`;
- o efetivo do usuário é a união do perfil, dos grupos e das permissões diretas; uma negação explícita
  (`DENY`) que alcance a requisição vence qualquer concessão.

Grupo **não contém perfil**, e perfil não herda de outro perfil: não existe hierarquia além dessa união.

![Composição das permissões de um usuário](../img/composicao-permissoes.svg)

#### Como montar

- **Perfil** para o cargo (um por usuário): "Gerente de Vendas" com `SALES_ORDER:APPROVE` e
  `SALES_REPORT:EXPORT`.
- **Grupos** para equipes e departamentos que se sobrepõem: "Equipe de Vendas" com `CUSTOMER:VIEW` e
  `SALES_ORDER:CREATE`; "Financeiro" com `INVOICE:VIEW`.
- **Direto no usuário** só para a exceção, inclusive para tirar algo que o time inteiro tem (`DENY`),
  sem criar um grupo paralelo.

A concessão é por **id da ação**, não por nome: `GET /api/v1/resource/permissions` lista o catálogo com os
ids, e `POST /api/v1/resource/permissions` grava `{ "securityId", "actionId", "type", "effect" }`, com `type`
`USER`, `GROUP` ou `PROFILE` (detalhes em [ARQUITETURA.md](../../ARQUITETURA.md#concessão)). São endpoints
administrativos: seguem `archbase.security.admin-endpoints.policy`.

---

### 1.4 Permissões Contextuais

Use os parâmetros `tenantId`, `companyId` e `projectId` para permissões contextuais.

Os valores da anotação são **literais**: `"#context.companyId"` não é SpEL, é comparado como texto e
nunca casa. O uso normal é deixar `companyId` vazio — a verificação usa a empresa do contexto
(`X-COMPANY-ID`) e casa com permissões cujo `COMPANY_ID` é aquela empresa ou nulo. O estreitamento fica na
**permissão concedida**, não na anotação.

#### Cenário: Multi-Empresa

```java
// Gerente aprova pedidos só na empresa para a qual recebeu a permissão:
// conceda APPROVE em SALES_ORDER com COMPANY_ID = <empresa do gerente>
@HasPermission(action = "APPROVE", resource = "SALES_ORDER", description = "Aprovar pedido de venda")
public void approveSalesOrder(String orderId) {
    // Implementação
}
```

Isso só protege com `archbase.security.company.validation=enforce` e um `ArchbaseCompanyAccessResolver` (ver 3.1).

#### Cenário: Multi-Projeto

Não há projeto no contexto. `projectId` na anotação é um valor fixo, útil apenas quando o método é de um
projeto conhecido em tempo de compilação. Para "o projeto da URL", use `@PreAuthorize` com um bean que
consulte o domínio.

---

## 2. Configuração de Segurança

### 2.1 Secrets e Chaves

#### Nunca Faça Isso

```java
// ❌ NUNCA hardcode secrets
@Configuration
public class SecurityConfig {
    private static final String JWT_SECRET = "my-secret-key";  // NUNCA!
}
```

```properties
# ❌ NUNCA commite secrets no repositório
archbase.security.jwt.secret-key=hardcoded-secret-12345
```

```java
// ❌ NUNCA use a mesma chave em todos os ambientes
if (environment.equals("dev")) {
    secret = "dev-secret";
} else if (environment.equals("prod")) {
    secret = "dev-secret";  // Mesmo secret!
}
```

#### Sempre Faça Isso

**1. Use variáveis de ambiente**:

```bash
# .env (NÃO commitado, listado em .gitignore)
JWT_SECRET=<saída de: openssl rand -base64 48>
DATABASE_PASSWORD=<senha forte>
```

```properties
# application.properties
archbase.security.jwt.secret-key=${JWT_SECRET}
spring.datasource.password=${DATABASE_PASSWORD}
```

**2. Use serviços de gerenciamento de secrets** pela integração de configuração do Spring
(`spring.config.import` com Spring Cloud AWS, Azure ou Vault), de modo que o segredo chegue como a
propriedade `archbase.security.jwt.secret-key`. Um `@Bean String jwtSecret()` não serve: o
`ArchbaseJwtService` lê a propriedade com `@Value`, não um bean.

**3. Gere chaves no formato certo.** A chave é **decodificada como Base64 padrão** e precisa dar pelo
menos 32 bytes (HS256):

```bash
# OpenSSL (recomendado): 48 bytes aleatórios em Base64
openssl rand -base64 48

# Node.js
node -e "console.log(require('crypto').randomBytes(48).toString('base64'))"
```

Não use `secrets.token_urlsafe()` do Python nem texto livre: o alfabeto URL-safe (`-`, `_`) é recusado
pelo decoder, e uma string curta dá menos de 32 bytes depois de decodificada. Em ambos os casos a
emissão de token falha.

**4. Rotação de chave.** O framework valida com **uma** chave. Trocar `secret-key` invalida todos os
tokens emitidos, e os usuários precisam entrar de novo. Planeje a troca para uma janela de manutenção;
não existe validação com várias chaves ativas.

---

### 2.2 Configuração de CORS

O CORS da cadeia do framework vem das propriedades `archbase.security.cors.*` (obrigatórias, sem default).
Não declare um `@Bean CorsConfigurationSource corsConfigurationSource()` próprio: a configuração base já
registra um bean com esse nome — o Spring Boot recusa a sobreposição na subida — e a cadeia usa o dela de
qualquer forma.

```properties
# application-prod.properties — origens conhecidas, separadas por vírgula e sem espaço
archbase.security.cors.allowed-origins=https://app.example.com,https://admin.example.com
archbase.security.cors.allowed-methods=GET,POST,PUT,PATCH,DELETE,OPTIONS
archbase.security.cors.allowed-headers=Authorization,Content-Type,X-TENANT-ID,X-COMPANY-ID
archbase.security.cors.allow-credentials=true
```

- Os valores são separados por vírgula **sem `trim`**: `a, b` vira a origem `" b"`, que nunca casa.
- As origens vão para `setAllowedOrigins` (não para padrões). `*` com `allow-credentials=true` é recusado
  pelo Spring na primeira requisição com CORS; em desenvolvimento, use `*` só com `allow-credentials=false`, ou
  liste as origens locais (`http://localhost:3000`).
- O cabeçalho `Authorization` é sempre exposto (`exposedHeaders`).
- Para mudar algo além disso (por exemplo, `maxAge`), estenda `BaseArchbaseSecurityConfiguration` e
  sobrescreva `corsConfigurationSource()` — ver [Exemplos de Código](code-examples.md).

---

### 2.3 Whitelist de Endpoints Públicos

Seja explícito sobre endpoints públicos para evitar exposição acidental. Não declare uma segunda
`SecurityFilterChain` sem `securityMatcher`: o framework já registra uma que cobre todas as requisições, e o
Spring Security recusa a subida com duas cadeias para "qualquer requisição" (`UnreachableFilterChainException`).

O que é público vem de três fontes, e a lista somada sai no log da subida ("Superfície anônima da API"):

| Fonte | Padrões | Controle |
|---|---|---|
| Fixos | `/api/v1/auth/**`, `/api/v1/apiToken/activate`, `/error` | sempre |
| Swagger/OpenAPI | `/v3/api-docs/**`, `/swagger-ui/**`, `/swagger-ui.html`, `/webjars/**`… | `archbase.security.public-paths.swagger` (padrão `true`) |
| Actuator | `/actuator/**` | `archbase.security.public-paths.actuator` (padrão `true`) |
| Estáticos | `/api/files/**`, `/static/**`, `/*.html`, `/*.png`, `/*.jpeg`, `/*.jpg` | `archbase.security.public-paths.static-files` (padrão `true`) |
| Rotas legadas de aplicação | `/api/v1/assistente-virtual/webhook`, `/api/v1/licenca/verificar-tenants/**` | `archbase.security.public-paths.legacy-app-routes` (padrão `true`, deprecado) |
| Aplicação | o que você listar | `archbase.security.whitelist` (vírgula, sem espaço; `""` = nenhum) |

`archbase.security.public-paths.registration=false` faz `/api/v1/auth/register` voltar a exigir autenticação
mesmo dentro de `/api/v1/auth/**`.

Em produção, um ponto de partida:

```properties
archbase.security.whitelist=/api/v1/publico/**
archbase.security.public-paths.actuator=false     # /actuator/** passa a exigir autenticação
archbase.security.public-paths.swagger=false      # Swagger/OpenAPI exige autenticação
archbase.security.public-paths.legacy-app-routes=false
archbase.security.public-paths.registration=false # sem auto-cadastro anônimo
```

Com `public-paths.actuator=false`, libere só o health, se o orquestrador precisar:
`archbase.security.whitelist=/api/v1/publico/**,/actuator/health`.

Não use `.hasRole("ADMIN")` numa regra própria: `getAuthorities()` do usuário é vazio e a regra nega sempre.

---

### 2.4 HTTPS em Produção

O mais comum é terminar o TLS no proxy ou no balanceador. Nesse caso, faça a aplicação reconhecer a
requisição original como HTTPS:

```properties
server.forward-headers-strategy=native   # ou framework; só atrás de proxy que sobrescreva X-Forwarded-*
```

Sem proxy, configure TLS no próprio Spring Boot (`server.ssl.*`).

**HSTS.** A cadeia do framework não desliga os cabeçalhos padrão do Spring Security, e o
`Strict-Transport-Security` (1 ano, `includeSubDomains`) já sai nas respostas a requisições **seguras** —
por isso o `forward-headers-strategy` importa atrás de proxy.

**Redirecionar HTTP para HTTPS** ou ajustar o HSTS exige mexer na cadeia do framework, não criar outra.
Estenda `BaseArchbaseSecurityConfiguration` implementando `CustomSecurityConfiguration` (exemplo completo em
[Exemplos de Código](code-examples.md)) e acrescente no `configureAuthorizationRules`, que recebe o mesmo
`HttpSecurity`:

```java
@Override
protected void configureAuthorizationRules(HttpSecurity http) throws Exception {
    http.redirectToHttps(Customizer.withDefaults())
        .headers(headers -> headers
            .httpStrictTransportSecurity(hsts -> hsts
                .includeSubDomains(true)
                .maxAgeInSeconds(31536000)));
    http.authorizeHttpRequests(auth -> auth
        .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
        .anyRequest().authenticated());
}
```

`requiresChannel(...)` ainda existe, mas está deprecado no Spring Security 7; use `redirectToHttps`.

---

## 3. Multi-Tenancy

### 3.1 Propagação de Contexto

**Não escreva um filtro de tenant próprio.** O `ArchbaseJwtAuthenticationFilter` já define e limpa o
`ArchbaseTenantContext` em toda requisição, e um filtro anterior a ele que lesse `X-TENANT-ID` do cliente
abriria troca de tenant por cabeçalho forjado.

O que o framework faz:

- **O tenant do token é a fonte de verdade.** Um `X-TENANT-ID` diferente do tenant do token não troca de tenant:
  - JWT próprio e token de API: a credencial é procurada no tenant do cabeçalho, não é achada e a requisição
    segue **não autenticada (401)**;
  - token de IdP externo (Control Plane, OIDC): **403 `TENANT_MISMATCH`**.

  Com o cabeçalho ausente ou igual, o contexto é alinhado ao tenant do token.
- **Sem token** (rota pública), vale o `X-TENANT-ID` — e, com `archbase.app.tenant.accept-query-param=true`
  (padrão), também o parâmetro de query. Desligue o parâmetro em produção.
- `archbase.app.tenant.fail-on-missing=true` recusa requisição sem tenant em vez de seguir com contexto vazio.
- `ArchbaseTenantContext` guarda só **tenant e empresa**; não existe projeto no contexto.

#### Empresa (`X-COMPANY-ID`): ligue a conferência

> **Atenção.** Por padrão, o `X-COMPANY-ID` (cabeçalho ou query) vai para o contexto **sem conferir se o
> usuário pertence àquela empresa**. Ele alimenta o `companyFilter` do Hibernate e o escopo de empresa do
> `@HasPermission`: um usuário com permissão sem escopo de empresa que troque o cabeçalho lê os dados de outra
> empresa do mesmo tenant.

Se a aplicação usa empresa como fronteira de dados, registre um `ArchbaseCompanyAccessResolver` — o vínculo
usuário–empresa é do seu domínio — e ligue a conferência:

```java
@Component
@RequiredArgsConstructor
public class EmpresasDoUsuario implements ArchbaseCompanyAccessResolver {

    private final UserCompanyRepository memberships; // repositório da aplicação

    @Override
    public boolean canAccess(UserEntity user, String companyId) {
        return memberships.existsByUserIdAndCompanyId(user.getId(), companyId);
    }
}
```

```properties
archbase.security.company.validation=warn      # mede: registra no log o que seria recusado
# depois de conferir o log:
archbase.security.company.validation=enforce   # 403 COMPANY_NOT_ALLOWED; anônimo tem a empresa descartada
```

O filtro de autenticação faz a conferência para JWT próprio, token de API e token de IdP externo. Detalhes em
[`deployment/security-hardening.md`](../../../deployment/security-hardening.md#empresa-no-cabeçalho-x-company-id).

---

### 3.2 Operações Assíncronas

Não é preciso escrever `TaskDecorator`. O `archbase-starter-multitenancy` registra o
`ArchbaseTenantAwareTaskDecorator` (se não houver outro `TaskDecorator`), e o executor auto-configurado do
Spring Boot o aplica. Ele copia tenant, empresa e o `SecurityContext` na submissão e **restaura** o estado
anterior da thread do pool no fim.

- `archbase.multitenancy.async.propagate-security-context=false` deixa de copiar o usuário autenticado.
- Executor criado à mão precisa do decorator explicitamente:

```java
ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
executor.setTaskDecorator(new ArchbaseTenantAwareTaskDecorator());
executor.initialize();
```

- Tarefa `@Scheduled` não tem requisição: defina o tenant você mesmo, para cada tenant processado, e limpe
  no `finally`.

---

## 4. Gerenciamento de Tokens

### 4.1 TTL (Time To Live)

Configure TTLs apropriados baseados no ambiente e requisitos de segurança.

#### Access Tokens

| Ambiente | TTL Recomendado | Milissegundos | Motivo |
|----------|-----------------|---------------|--------|
| **Desenvolvimento** | 24 horas | 86400000 | Conveniência |
| **Homologação** | 4 horas | 14400000 | Simular produção |
| **Produção (Baixa Segurança)** | 4 horas | 14400000 | Aplicações internas |
| **Produção (Média Segurança)** | 1 hora | 3600000 | Recomendado |
| **Produção (Alta Segurança)** | 15-30 min | 900000-1800000 | Sistemas financeiros/saúde |

#### Refresh Tokens

| Ambiente | TTL Recomendado | Milissegundos | Motivo |
|----------|-----------------|---------------|--------|
| **Desenvolvimento** | 30 dias | 2592000000 | Conveniência |
| **Produção (Padrão)** | 7 dias | 604800000 | Equilíbrio |
| **Produção (Mobile)** | 14 dias | 1209600000 | UX móvel |
| **Produção (Alta Segurança)** | 1 dia | 86400000 | Máxima segurança |

#### Configuração por Ambiente

```properties
# application-dev.properties
archbase.security.jwt.token-expiration=86400000      # 24h
archbase.security.jwt.refresh-expiration=2592000000  # 30 dias

# application-prod.properties
archbase.security.jwt.token-expiration=3600000       # 1h
archbase.security.jwt.refresh-expiration=604800000   # 7 dias
```

---

### 4.2 Revogação de Tokens

O framework já revoga nos casos comuns. Use os mecanismos dele em vez de reescrever o serviço:

| Situação | Como |
|----------|------|
| Logout | `POST /api/v1/auth/logout` (`archbase.security.logout.enabled=true`, padrão) revoga o token da requisição |
| Troca de senha | `archbase.security.password-change.revoke-sessions=true` revoga todas as sessões do usuário (padrão `false`) |
| Novo login sem multilogin | Se o usuário não tem `BO_PERMITE_MULTIPLICOS_LOGINS`, as sessões anteriores são revogadas |
| Atividade suspeita, desativação | Chame `AccessTokenJpaRepository.revokeAllTokensOfUser(userId)` dentro de uma transação |
| Um token específico | `AccessTokenJpaRepository.revokeTokenByValue(token)` |

`revokeAllTokensOfUser` e `revokeTokenByValue` são consultas nativas em lote: não carregue os tokens e
salve um a um. Ao desativar um usuário, revogue também os tokens dele: não conte com a desativação
sozinha para encerrar sessões abertas.

---

### 4.3 Limpeza de Tokens Expirados

Ligue o job do framework em vez de escrever um:

```properties
archbase.security.token.cleanup.enabled=true
archbase.security.token.cleanup.cron=0 0 1 * * ?      # padrão: 1h da manhã
archbase.security.token.cleanup.retention-days=30
```

A aplicação precisa ter `@EnableScheduling`.

---

### 4.4 Auditoria

A trilha de eventos de segurança do framework registra `LOGIN`, `LOGIN_FALHOU`, `LOGOUT`, `ACESSO_NEGADO`
e `SIMULACAO` na tabela `SEGURANCA_EVENTO`. `LOGOUT` é gravado pelo `POST /api/v1/auth/logout` com o usuário e o
tenant do token encerrado; `SIMULACAO`, pelo `POST /api/v1/security/diagnostics/simulate`, com quem perguntou e,
no detalhe, sobre quem. Até a 3.5.1 esses dois tipos existiam e nada os gravava.

```properties
archbase.security.audit.enabled=true
archbase.security.audit.tenant-scoped=true     # leitura restrita ao tenant de quem consulta
archbase.security.audit.retention-months=12
```

A consulta é `GET /api/v1/security/audit/events`. Com `audit.tenant-scoped=false` (padrão, por
compatibilidade), um administrador de um tenant lê os eventos de todos — ligue-o.

---

## Resumo das Melhores Práticas

### Design de Permissões
- Use nomenclatura clara (UPPER_SNAKE_CASE para recursos)
- Mantenha granularidade equilibrada
- Componha permissões em um perfil por usuário e em grupos; use permissão direta (e `DENY`) para exceções
- Estreite por empresa na permissão concedida, não na anotação

### Configuração de Segurança
- Nunca hardcode secrets
- Use variáveis de ambiente ou gerenciadores de secrets
- Gere a chave JWT com `openssl rand -base64 48` (Base64 padrão, >= 32 bytes)
- Configure CORS restritivo em produção pelas propriedades `archbase.security.cors.*`
- Force HTTPS em produção (TLS no proxy + `server.forward-headers-strategy`)
- Seja explícito sobre endpoints públicos: desligue os `public-paths.*` que não usa
- Não declare uma segunda `SecurityFilterChain` nem um `CorsConfigurationSource` próprio

### Multi-Tenancy
- Não escreva filtro de tenant: o tenant do token é a fonte de verdade
- Com empresa como fronteira de dados, registre `ArchbaseCompanyAccessResolver` e ligue `company.validation`
- Desligue `archbase.app.tenant.accept-query-param` e ligue `fail-on-missing` em produção
- Use o `ArchbaseTenantAwareTaskDecorator` em executores criados à mão

### Gerenciamento de Tokens
- Configure TTLs apropriados ao ambiente
- Ligue `password-change.revoke-sessions` e revogue com `revokeAllTokensOfUser` ao desativar
- Ligue `token.cleanup.enabled` em vez de escrever um job
- Ligue `audit.enabled` e `audit.tenant-scoped`

---

**Ver também**:
- [Configuração](configuration.md) - Propriedades detalhadas
- [Anotações e Uso](annotations-and-usage.md) - Como usar @HasPermission
- [Troubleshooting](troubleshooting.md) - Problemas comuns

---

[← Anterior: Exemplos de Código](code-examples.md) | [Voltar ao Índice](../README.md) | [Próximo: Troubleshooting →](troubleshooting.md)
