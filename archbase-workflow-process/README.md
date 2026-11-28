# archbase-workflow-process


Trata-se de um mecanismo de fluxo de trabalho para Java. Ele fornece APIs e blocos de construção simples para facilitar a criação e a execução de fluxos de trabalho combináveis.

```xml
<dependency>
    <groupId>br.com.archbase</groupId>
    <artifactId>archbase-workflow-process</artifactId>
    <version>3.5.0</version>
</dependency>
```

A execução é em memória e síncrona (exceto dentro de um `ParallelFlow`): não há persistência de estado,
retomada, histórico nem monitoramento. O resultado de cada passo é o `WorkReport` que ele devolve. Não há
auto-configuração nem propriedades: tudo é montado por código.

Uma unidade de trabalho no framework é representada pela interface`Work`. Um fluxo de trabalho é representado pela interface `WorkFlow`. O framework fornece 4 implementações da interface `WorkFlow`:

![SequentialFlow, ParallelFlow, ConditionalFlow e RepeatFlow](docs/img/fluxos.svg)


Esses são os únicos fluxos básicos que você precisa saber para começar a criar fluxos de trabalho com o framework. Você não precisa aprender uma notação ou conceitos complexos, apenas algumas APIs naturais que são fáceis de pensar.


## Definindo uma unidade de trabalho

Uma unidade de trabalho no framework é representada pela interface `Work`:

```java
public interface Work {
    default String getName() {
        return UUID.randomUUID().toString();
    }

    WorkReport execute(WorkContext workContext);
}
```

As implementações desta interface devem:

-   capturar qualquer exceção marcada ou não verificada e retornar `WorkStatus#FAILED`no`WorkReport` (os fluxos não capturam exceção de um `Work`: ela sobe até quem chamou `run`)
-   certificar-se de que o trabalho seja concluído em um período de tempo finito

Um nome de trabalho deve ser exclusivo em uma definição de fluxo de trabalho. Cada trabalho deve retornar um `WorkReport`no final da execução. Este relatório pode servir como condição para o próximo trabalho no fluxo de trabalho por meio de  `WorkReportPredicate` (prontos: `COMPLETED`, `FAILED`, `ALWAYS_TRUE`, `ALWAYS_FALSE`).

O `WorkReport` padrão é o `SimpleWorkReport`, criado pelas fábricas estáticas:

```java
SimpleWorkReport.of(WorkStatus.COMPLETED, workContext, ResultData.of(resultado));
SimpleWorkReport.of(WorkStatus.FAILED, workContext, excecao, ResultData.of(null));
```

`WorkStatus` tem `STARTED`, `FAILED` e `COMPLETED`. O `WorkContext` é um mapa compartilhado entre os passos
(`put`, `get`, `has`), e o mesmo objeto passa por todo o fluxo.


## Definindo um fluxo de trabalho

Um fluxo de trabalho no Framework é representado pela interface `WorkFlow`:

```java
public interface WorkFlow extends Work {

}
```

Um fluxo de trabalho também é um trabalho. Isso é o que torna os fluxos de trabalho combináveis. O framework vem com 4 implementações da interface `WorkFlow`:

- Fluxo condicional;
- Fluxo sequencial;
- Fluxo repetido;
- Fluxo paralelo.

### Fluxo condicional

Um fluxo condicional é definido por 4 artefatos:

-   A unidade de trabalho a ser executada primeiro;
-   A `WorkReportPredicate`para a lógica condicional;
-   A unidade de trabalho a ser executada se o predicado for satisfeito;
-   A unidade de trabalho a ser executada se o predicado não for satisfeito (opcional).

Se `otherwise` não for informado e o predicado falhar, o fluxo devolve o relatório do primeiro trabalho. Para criar um `ConditionalFlow`, você pode usar `ConditionalFlow.Builder`:

```java
ConditionalFlow conditionalFlow = ConditionalFlow.Builder.aNewConditionalFlow()
        .named("meu fluxo condicional")
        .execute(work1)
        .when(WorkReportPredicate.COMPLETED)
        .then(work2)
        .otherwise(work3)
        .build();
```
### Fluxo sequencial

A `SequentialFlow`, como o próprio nome indica, executa um conjunto de unidades de trabalho em sequência. Se uma unidade de trabalho devolver `FAILED`, as próximas unidades de trabalho no pipeline serão ignoradas, e o fluxo devolve o relatório do último trabalho executado. Para criar um `SequentialFlow` , você pode usar `SequentialFlow.Builder`:

```java
SequentialFlow sequentialFlow = SequentialFlow.Builder.aNewSequentialFlow()
        .named("executar 'work1', 'work2' e 'work3' em sequência")
        .execute(work1)
        .then(work2)
        .then(work3)
        .build();
```

### Fluxo paralelo

Um fluxo paralelo executa um conjunto de unidades de trabalho em paralelo no `ExecutorService` informado e espera todas terminarem. Ele devolve um `ParallelFlowReport` (com os relatórios de cada unidade), cujo status é:

-   `WorkStatus#COMPLETED` : Se todas as unidades de trabalho foram concluídas com sucesso;
-   `WorkStatus#FAILED` : Se uma das unidades de trabalho falhou.

Para criar um `ParallelFlow`, você pode usar `ParallelFlow.Builder`:

```java
ExecutorService executorService = Executors.newFixedThreadPool(3);
ParallelFlow parallelFlow = ParallelFlow.Builder.aNewParallelFlow()
        .named("executar 'work1', 'work2' e 'work3' em paralelo")
        .execute(work1, work2, work3)
        .with(executorService)
        .build();
// ... execute o fluxo ...
executorService.shutdown();   // só depois de executar
```
Obs: É responsabilidade do chamador gerenciar o ciclo de vida do serviço do executor.

### Fluxo repetido

A `RepeatFlow`executa um determinado trabalho em loop por um número fixo de vezes (`times(n)`) ou **enquanto** um `WorkReportPredicate` for `true` (`until(predicado)`). Apesar do nome, `until` não é "até": a implementação é `do { work } while (predicado)`, então o trabalho roda ao menos uma vez e repete enquanto o predicado aplicado ao último relatório for verdadeiro. Para repetir até completar, use `until(WorkReportPredicate.FAILED)`. Para criar um `RepeatFlow`, você pode usar `RepeatFlow.Builder`:

```java
RepeatFlow repeatFlow = RepeatFlow.Builder.aNewRepeatFlow()
        .named("executar work 3 vezes")
        .repeat(work)
        .times(3)
        .build();

// ou

RepeatFlow repeatFlow = RepeatFlow.Builder.aNewRepeatFlow()
        .named("repetir enquanto falhar")
        .repeat(work)
        .until(WorkReportPredicate.FAILED)   // ALWAYS_TRUE aqui = laço infinito
        .build();
```

Esses são os fluxos básicos que você precisa saber para começar a criar fluxos de trabalho com o framework.

## Criação de fluxos personalizados

Você pode criar seus próprios fluxos implementando a interface `WorkFlow`. O `WorkFlowEngine`funciona com interfaces, portanto, sua implementação deve ser interoperável com fluxos integrados sem qualquer problema. O motor (`WorkFlowEngineBuilder.aNewWorkFlowEngine().build()`) só registra o nome do fluxo no log e chama `workFlow.execute(workContext)`.


## Exemplo

Este é um tutorial simples sobre as principais APIs do framework. Primeiro, vamos escrever um trabalho:

```java
class ImprimirMensagemWork implements Work {

    private String mensagem;

    public ImprimirMensagemWork(String mensagem) {
        this.mensagem = mensagem;
    }

    public String getName() {
        return "imprimir mensagem";
    }

    public WorkReport execute(WorkContext workContext) {
        System.out.println(mensagem);
        return SimpleWorkReport.of(WorkStatus.COMPLETED, workContext, ResultData.of(mensagem));
    }
}
```

Esta unidade de trabalho imprime uma determinada mensagem na saída padrão. Agora, vamos supor que queremos criar o seguinte fluxo de trabalho:

1.  imprima "Vasco" três vezes
2.  em seguida, imprima "olá" e "mundo" em paralelo
3.  então, se "olá" e "mundo" forem impressos com sucesso no console, imprima "ok", caso contrário imprima "nok"

Este fluxo de trabalho pode ser ilustrado da seguinte forma:

![Fluxo do exemplo: flow1 repete work1, depois flow3 decide por flow2](docs/img/fluxo-exemplo.svg)

-   `flow1`é um `RepeatFlow`dos `work1`quais está imprimindo "Vasco" três vezes
-   `flow2`é um `ParallelFlow`de `work2`e `work3`que imprimem respectivamente "olá" e " mundo" em paralelo
-   `flow3`é um `ConditionalFlow`. Ele primeiro executa `flow2`(um fluxo de trabalho também é um trabalho), então se `flow2`for concluído, ele executa `work4`(imprimir "ok"), caso contrário, executa `work5` (imprimir "não")
-   `flow4`é um `SequentialFlow`. Ele executa `flow1` e, em seguida, `flow3`.

Com o framework, este fluxo de trabalho pode ser implementado com o seguinte trecho de código:

```java
import static br.com.archbase.workflow.process.engine.WorkFlowEngineBuilder.aNewWorkFlowEngine;
import static br.com.archbase.workflow.process.flows.ConditionalFlow.Builder.aNewConditionalFlow;
import static br.com.archbase.workflow.process.flows.ParallelFlow.Builder.aNewParallelFlow;
import static br.com.archbase.workflow.process.flows.RepeatFlow.Builder.aNewRepeatFlow;
import static br.com.archbase.workflow.process.flows.SequentialFlow.Builder.aNewSequentialFlow;

ImprimirMensagemWork work1 = new ImprimirMensagemWork("Vasco");
ImprimirMensagemWork work2 = new ImprimirMensagemWork("Olá");
ImprimirMensagemWork work3 = new ImprimirMensagemWork("Mundo");
ImprimirMensagemWork work4 = new ImprimirMensagemWork("ok");
ImprimirMensagemWork work5 = new ImprimirMensagemWork("não");

ExecutorService executorService = Executors.newFixedThreadPool(2);
WorkFlow workflow = aNewSequentialFlow() // flow 4
        .execute(aNewRepeatFlow() // flow 1
                    .named("imprimindo Vasco 3 vezes")
                    .repeat(work1)
                    .times(3)
                    .build())
        .then(aNewConditionalFlow() // flow 3
                .execute(aNewParallelFlow() // flow 2
                            .named("imprimindo 'Olá' e 'Mundo' em paralelo")
                            .execute(work2, work3)
                            .with(executorService)
                            .build())
                .when(WorkReportPredicate.COMPLETED)
                .then(work4)
                .otherwise(work5)
                .build())
        .build();

WorkFlowEngine workFlowEngine = aNewWorkFlowEngine().build();
WorkContext workContext = new WorkContext();
WorkReport workReport = workFlowEngine.run(workflow, workContext);
executorService.shutdown();
```