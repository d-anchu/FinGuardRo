package com.finguard.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;

@Configuration
@EnableWebSecurity
public class SecurityConfig {

    private final Environment env;

    @Value("${FINGUARD_CORS_ORIGINS:http://localhost:5173,http://172.16.21.80:5173}")
    private String corsOrigins;

    public SecurityConfig(Environment env) {
        this.env = env;
    }

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http
            .csrf(AbstractHttpConfigurer::disable)
            .cors(cors -> cors.configurationSource(corsConfigurationSource()))
            .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(auth -> auth
                // Temporarily permit all requests until Supabase authentication/authorization is added
                .anyRequest().permitAll()
                /*
                .requestMatchers(
                    "/api/fx/**",
                    "/api/mockpay/**",
                    "/api/payments/mock/**",
                    "/api/wallet/**",
                    "/api/usdc/**",
                    "/api/demo/**",
                    "/api/health",
                    "/error"
                ).permitAll()
                .requestMatchers("/api/admin/**").hasRole("ADMIN")
                .anyRequest().authenticated()
                */
            );

        // In mockkyc dev mode, supply a default demo user UUID when no JWT token is sent
        var profiles = Arrays.asList(env.getActiveProfiles());
        if (profiles.contains("mockkyc") || profiles.contains("devauth")) {
            http.addFilterBefore(new OncePerRequestFilter() {
                @Override
                protected void doFilterInternal(
                    HttpServletRequest request,
                    HttpServletResponse response,
                    FilterChain filterChain
                ) throws ServletException, IOException {
                    if (SecurityContextHolder.getContext().getAuthentication() == null) {
                        String demoUserId = request.getHeader("X-Demo-User-Id");
                        if (demoUserId == null || demoUserId.isBlank()) {
                            demoUserId = "11111111-1111-1111-1111-111111111111";
                        }
                        // DEV ONLY: "X-Demo-Role: ADMIN" unlocks /api/admin/**. Replace with the Supabase JWT role claim.
                        List<SimpleGrantedAuthority> roles = "ADMIN".equalsIgnoreCase(request.getHeader("X-Demo-Role"))
                            ? List.of(new SimpleGrantedAuthority("ROLE_USER"), new SimpleGrantedAuthority("ROLE_ADMIN"))
                            : List.of(new SimpleGrantedAuthority("ROLE_USER"));
                        var auth = new UsernamePasswordAuthenticationToken(demoUserId, null, roles);
                        SecurityContextHolder.getContext().setAuthentication(auth);
                    }
                    filterChain.doFilter(request, response);
                }
            }, UsernamePasswordAuthenticationFilter.class);
        }

        return http.build();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration config = new CorsConfiguration();
        List<String> patterns = new java.util.ArrayList<>(
            Arrays.stream(corsOrigins.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty() && !s.contains("<"))
                .toList()
        );
        patterns.add("http://localhost:5173");
        patterns.add("http://localhost:*");
        patterns.add("http://127.0.0.1:5173");
        patterns.add("http://*:5173");
        config.setAllowedOriginPatterns(patterns);
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(List.of("*"));
        config.setAllowCredentials(true);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }
}
