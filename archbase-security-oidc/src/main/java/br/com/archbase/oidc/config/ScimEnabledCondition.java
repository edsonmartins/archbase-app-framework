package br.com.archbase.oidc.config;

import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.type.AnnotatedTypeMetadata;

import java.util.Map;

/**
 * Algum provedor com {@code scim.enabled=true}. Sem isso, nem rota {@code /scim/v2}, nem tabelas SCIM.
 *
 * @since 4.1.0
 */
public class ScimEnabledCondition implements Condition {

    @Override
    public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
        Binder binder = Binder.get(context.getEnvironment());
        Map<String, Object> providers = binder.bind(OidcProvidersConfiguredCondition.PREFIX,
                Bindable.mapOf(String.class, Object.class)).orElse(Map.of());
        return providers.keySet().stream().anyMatch(id -> binder
                .bind(OidcProvidersConfiguredCondition.PREFIX + "." + id + ".scim.enabled", Boolean.class)
                .orElse(false));
    }
}
