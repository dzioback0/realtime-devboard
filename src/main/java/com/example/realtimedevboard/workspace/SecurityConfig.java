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

/** Prisijungimas per formą mūsų /login puslapyje; sesijos saugomos duomenų bazėje (Spring Session JDBC). Paskyros atsiranda iš
 * registracijos (POST /api/register), priimtų svečių užklausų arba demo duomenų. */
@Configuration
public class SecurityConfig {

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http.authorizeHttpRequests(auth -> auth
                        // mūsų paskyrų puslapiai (AuthPageController) ir failai, kuriuos jie įkelia
                        .requestMatchers("/api/health", "/api/register", "/login", "/register", "/join", "/auth.css", "/auth.js", "/error").permitAll()
                        // svečio užklausų pusė (svečias dar neturi paskyros; priimti ir atmesti lieka apsaugota)
                        .requestMatchers(HttpMethod.POST, "/api/join-requests", "/api/join-requests/*/claim").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/join-requests/*").permitAll()
                        .requestMatchers(HttpMethod.DELETE, "/api/join-requests/*").permitAll()
                        .anyRequest().authenticated())
                // POST /login vis tiek apdoroja Spring Security; mūsų tik puslapis
                .formLogin(form -> form.loginPage("/login").defaultSuccessUrl("/", true))
                .logout(logout -> logout.logoutSuccessUrl("/login?logout"))
                // SPA režimas: TypeScript klientas žetoną siunčia X-XSRF-TOKEN antrašte
                .csrf(csrf -> csrf.spa())
                // API klientai gauna 401, o ne nukreipimą į prisijungimo puslapį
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
