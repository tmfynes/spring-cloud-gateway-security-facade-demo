package com.example.mgmt.security;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Guards every {@code /api/**} endpoint except {@code /api/health} with the shared admin
 * token (bearer, {@code X-Admin-Token}, or HTTP Basic password). Never logs the token, the
 * {@code Authorization} header, or request bodies.
 */
public class AdminTokenFilter extends OncePerRequestFilter {

    private final String expectedToken;

    public AdminTokenFilter(String expectedToken) {
        this.expectedToken = expectedToken;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return !path.startsWith("/api/") || path.equals("/api/health");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (expectedToken != null && !expectedToken.isBlank() && presentedToken(request).map(expectedToken::equals).orElse(false)) {
            chain.doFilter(request, response);
            return;
        }
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setContentType("application/json");
        response.getWriter().write("{\"error\":\"unauthorized\"}");
    }

    private java.util.Optional<String> presentedToken(HttpServletRequest request) {
        String header = request.getHeader("Authorization");
        if (header != null) {
            if (header.startsWith("Bearer ")) return java.util.Optional.of(header.substring(7).trim());
            if (header.startsWith("Basic ")) {
                try {
                    String decoded = new String(Base64.getDecoder().decode(header.substring(6).trim()), StandardCharsets.UTF_8);
                    int colon = decoded.indexOf(':');
                    return java.util.Optional.of(colon >= 0 ? decoded.substring(colon + 1) : decoded);
                } catch (IllegalArgumentException ignored) {
                    return java.util.Optional.empty();
                }
            }
        }
        String adminHeader = request.getHeader("X-Admin-Token");
        if (adminHeader != null) return java.util.Optional.of(adminHeader.trim());
        return java.util.Optional.empty();
    }
}
