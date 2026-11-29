# archbase-validation

Validador fluente para Java, derivado do [java-fluent-validator](https://github.com/mvallim/java-fluent-validator)
com as classes no pacote `br.com.archbase.validation.fluentvalidator`. Serve para concentrar regras de validação
reutilizáveis em vez de espalhá-las pela camada de negócio.

```xml
<dependency>
    <groupId>br.com.archbase</groupId>
    <artifactId>archbase-validation</artifactId>
    <version>4.0.0</version>
</dependency>
```

Compilado para Java 25, como o restante do framework. Funciona em Kotlin como qualquer biblioteca da JVM.

## Exemplo

`Boy` e `Gender` são classes da aplicação (não vêm no módulo).

### Java

```java
import static br.com.archbase.validation.fluentvalidator.predicate.ComparablePredicate.equalTo;
import static br.com.archbase.validation.fluentvalidator.predicate.LogicalPredicate.not;
import static br.com.archbase.validation.fluentvalidator.predicate.ObjectPredicate.nullValue;
import static br.com.archbase.validation.fluentvalidator.predicate.StringPredicate.stringContains;
import static br.com.archbase.validation.fluentvalidator.predicate.StringPredicate.stringEmptyOrNull;

import br.com.archbase.validation.fluentvalidator.AbstractArchbaseValidator;

public class JavaValidatorBoy extends AbstractArchbaseValidator<Boy> {

    @Override
    public void rules() {   // public: é o método da interface ArchbaseValidator

        ruleFor(Boy::getGender)
                .must(equalTo(Gender.MALE))
                .when(not(nullValue()))
                .withMessage("gender of boy must be MALE")
                .withFieldName("gender")
                .critical();

        ruleFor(Boy::getName)
                .must(stringContains("John"))
                .when(not(stringEmptyOrNull()))
                .withMessage("child name must contains key John")
                .withFieldName("name");
    }

}
```

```java
ArchbaseValidationResult resultado = new JavaValidatorBoy().validate(boy);
```

### Kotlin

```kotlin
import br.com.archbase.validation.fluentvalidator.AbstractArchbaseValidator
import br.com.archbase.validation.fluentvalidator.predicate.ComparablePredicate.equalTo
import br.com.archbase.validation.fluentvalidator.predicate.LogicalPredicate.not
import br.com.archbase.validation.fluentvalidator.predicate.ObjectPredicate.nullValue
import br.com.archbase.validation.fluentvalidator.predicate.StringPredicate.stringContains
import br.com.archbase.validation.fluentvalidator.predicate.StringPredicate.stringEmptyOrNull

class KotlinValidatorBoy : AbstractArchbaseValidator<Boy>() {

    override fun rules() {

        ruleFor(Boy::getGender)
            .must(equalTo(Gender.MALE))
            .`when`(not(nullValue()))
            .withMessage("gender of boy must be MALE")
            .withFieldName("gender")
            .critical()

        ruleFor(Boy::getName)
            .must(stringContains("John"))
            .`when`(not(stringEmptyOrNull()))
            .withMessage("child name must contains key John")
            .withFieldName("name")
    }

}
```

## Guias

Os guias abaixo vieram do projeto original e estão em inglês. Onde divergirem desta página, vale esta: o
pacote é `br.com.archbase.validation.fluentvalidator`, a dependência é a `br.com.archbase:archbase-validation`
acima e a classe base é `AbstractArchbaseValidator`.


1. [Quick start](documentation/1-quick-start.md)
   - [Step by Step](documentation/2-step-by-step.md)
   - [Spring support](documentation/3-spring-support.md)
2. [Validator](documentation/4-validator-methods.md)
3. [Builder](documentation/5-builder-methods.md)
4. [Predicate](documentation/6-predicate-methods.md)
5. [ValidationResult](documentation/7-validation-methods.md)
6. [PredicateBuilder](documentation/8-predicate-builder.md)
7. [FunctionBuilder](documentation/9-function-builder.md)
8. Examples: the classes shown in the guides (`Parent`, `Child`, `ValidatorParent` etc.) are not shipped in this
   repository; the module has no tests.
