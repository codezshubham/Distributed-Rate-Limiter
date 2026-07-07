package com.systemdesign.ratelimiter.resolver;

import com.systemdesign.ratelimiter.model.RateLimitContext;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

@Component
public class ClientRequestContextResolver {

    private final ClientIdentifierResolver clientIdentifierResolver;

    public ClientRequestContextResolver(ClientIdentifierResolver clientIdentifierResolver) {
        this.clientIdentifierResolver = clientIdentifierResolver;
    }

    public RateLimitContext resolve(HttpServletRequest request, Authentication authentication) {
        String userIdHeader = request.getHeader("X-User-Id");
        String apiKey = request.getHeader("X-API-Key");
        String userId = userIdHeader;
        if ((userId == null || userId.isBlank()) && authentication != null && authentication.isAuthenticated()) {
            userId = authentication.getName();
        }
        return new RateLimitContext(
                clientIdentifierResolver.resolve(request),
                blankToNull(userId),
                blankToNull(apiKey),
                request.getRequestURI(),
                request.getMethod()
        );
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
