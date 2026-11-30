package br.com.archbase.security.usecase;


import br.com.archbase.security.domain.dto.ApiTokenDto;
import br.com.archbase.security.domain.entity.ApiToken;

import java.time.LocalDateTime;
import java.util.Optional;

public interface ApiTokenUseCase {

    public ApiTokenDto createToken(String email, LocalDateTime expirationDate, String name, String description);

    public void revokeToken (String token);

    /**
     * Revoga pelo id, no tenant corrente. É o caminho para a tela de tokens: desde a 3.0.11 o valor fica gravado só
     * como hash e a listagem não o devolve, então revogar pelo valor não acha nada.
     *
     * @return {@code false} se não há token com esse id neste tenant
     * @since 4.1.1
     */
    default boolean revokeTokenById(String id) {
        throw new UnsupportedOperationException("revokeTokenById não implementado");
    }

    public boolean validateToken (String token);

    public Optional<ApiToken> getApiToken(String token);
}