package com.example.realtimedevboard.workspace;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;

/** Form login on our own /login page; sessions are stored in the database (Spring Session JDBC). Accounts come from
 * registration (POST /api/register), approved guest join requests, or the demo data. */
@Configuration
public class SecurityConfig {

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http.authorizeHttpRequests(auth -> auth
                        // our own account pages (AuthPageController) and the files they load
                        .requestMatchers("/api/health", "/api/register", "/login", "/register", "/join", "/auth.css", "/auth.js", "/error").permitAll()
                        // the guest side of join requests (the guest has no account yet; approve/decline stay protected)
                        .requestMatchers(HttpMethod.POST, "/api/join-requests", "/api/join-requests/*/claim").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/join-requests/*").permitAll()
                        .requestMatchers(HttpMethod.DELETE, "/api/join-requests/*").permitAll()
                        .anyRequest().authenticated())
                // POST /login is still handled by Spring Security; only the page is ours
                .formLogin(form -> form.loginPage("/login").defaultSuccessUrl("/", true))
                .logout(logout -> logout.logoutSuccessUrl("/login?logout"))
                // SPA mode: token is sent by the TypeScript client in the X-XSRF-TOKEN header
                .csrf(csrf -> csrf.spa())
                // API clients get 401 instead of a redirect to the login page
                .exceptionHandling(e -> e.defaultAuthenticationEntryPointFor(
                        new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED),
                        PathPatternRequestMatcher.withDefaults().matcher("/api/**")));
        return http.build();
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }

    @Bean
    UserDetailsService userDetailsService(AppUserRepository users) {
        return username -> users.findByUsername(username)
                .map(u -> User.withUsername(u.getUsername()).password(u.getPasswordHash()).roles("USER").build())
                .orElseThrow(() -> new UsernameNotFoundException(username));
    }
}
