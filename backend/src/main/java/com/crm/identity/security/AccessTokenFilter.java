package com.crm.identity.security;

import com.crm.shared.tenancy.TenantFilterSupport;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** Authenticates the request from its access token and binds the user's tenant for the request. */
@Component
public class AccessTokenFilter extends OncePerRequestFilter {

    private final AccessTokenAuthenticator authenticator;

    public AccessTokenFilter(AccessTokenAuthenticator authenticator) {
        this.authenticator = authenticator;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        try {
            authenticator.authenticate(request.getHeader(HttpHeaders.AUTHORIZATION)).ifPresent(auth -> {
                SecurityContextHolder.getContext().setAuthentication(auth);
                TenantFilterSupport.bind(((CurrentUser) auth.getPrincipal()).tenantId());
            });
            chain.doFilter(request, response);
        } finally {
            TenantFilterSupport.release();
        }
    }
}
