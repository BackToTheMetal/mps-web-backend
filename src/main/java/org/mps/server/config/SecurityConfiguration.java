package org.mps.server.config;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

import org.mps.server.model.AccessPrincipal;
import org.mps.server.model.JsonCodec;
import org.mps.server.model.PrincipalProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.firewall.HttpFirewall;
import org.springframework.security.web.firewall.StrictHttpFirewall;

@Configuration
public class SecurityConfiguration {

    @Bean
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    public SecurityFilterChain securityFilterChain(HttpSecurity http, SecurityProperties security) throws Exception {
        http.csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS));
        if (!security.enabled()) {
            return http.authorizeHttpRequests(auth -> auth.anyRequest().permitAll()).build();
        }
        return http.authorizeHttpRequests(auth -> auth
                        .dispatcherTypeMatchers(DispatcherType.ERROR, DispatcherType.ASYNC).permitAll()
                        .requestMatchers("/error", "/api/health", "/", "/index.html", "/editor.*", "/merge.*", "/common.js", "/base.css").permitAll()
                        .requestMatchers("/api/**").authenticated()
                        .anyRequest().denyAll())
                .oauth2ResourceServer(oauth2 -> oauth2.jwt(Customizer.withDefaults()))
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint((req, res, authEx) -> writeError(res, HttpServletResponse.SC_UNAUTHORIZED, "Authentication is required."))
                        .accessDeniedHandler((req, res, accessEx) -> writeError(res, HttpServletResponse.SC_FORBIDDEN, "Access denied.")))
                .build();
    }

    @Bean
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    public HttpFirewall httpFirewall() {
        final var firewall = new StrictHttpFirewall();
        firewall.setAllowUrlEncodedSlash(true);
        firewall.setAllowUrlEncodedPercent(true);
        return firewall;
    }

    @Bean
    public PrincipalProvider principalProvider(SecurityProperties security) {
        return new PrincipalProvider() {
            @Override
            public boolean enabled() {
                return security.enabled();
            }

            @Override
            public AccessPrincipal currentPrincipal() {
                if (!security.enabled()) {
                    return AccessPrincipal.SYSTEM;
                }
                final Authentication auth = SecurityContextHolder.getContext().getAuthentication();
                if (auth == null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken) {
                    return AccessPrincipal.ANONYMOUS;
                }
                final var groups = new LinkedHashSet<String>();
                if (auth.getPrincipal() instanceof Jwt jwt) {
                    final List<String> claimGroups = jwt.getClaimAsStringList(security.groupsClaim());
                    if (claimGroups != null) {
                        groups.addAll(claimGroups);
                    }
                    final String subject = jwt.getSubject() != null && !jwt.getSubject().isBlank() ? jwt.getSubject() : auth.getName();
                    return new AccessPrincipal(subject, groups);
                }
                auth.getAuthorities().forEach(granted -> groups.add(granted.getAuthority()));
                return new AccessPrincipal(auth.getName(), groups);
            }

            @Override
            public String adminGroup() {
                return security.adminGroup();
            }
        };
    }

    private static void writeError(HttpServletResponse response, int status, String message) throws IOException {
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(JsonCodec.write(Map.of("error", message)));
    }
}
