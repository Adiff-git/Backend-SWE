package com.example.demo.auth.config;
import com.example.demo.auth.security.CurrentStateJwtConverter;
import com.example.demo.auth.security.DomainUserDetailsService;
import com.example.demo.auth.service.AuthSessionService;
import com.example.demo.user.service.UserService;
import com.example.demo.auth.security.ApiAuthenticationEntryPoint;
import com.example.demo.auth.security.ApiAccessDeniedHandler;
import com.example.demo.auth.validator.JwtClaimsValidator;
import java.time.Clock;
import java.util.List;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
@Configuration @org.springframework.scheduling.annotation.EnableScheduling
@org.springframework.context.annotation.Import(com.example.demo.common.security.SharedCorsConfiguration.class)
public class AuthSecurityConfiguration {
    @Bean public Clock authClock() {
        return Clock.systemUTC();
    }
    @Bean public CurrentStateJwtConverter currentStateJwtConverter(UserService users, AuthSessionService sessions, Clock clock) {
        return new CurrentStateJwtConverter(users, sessions, clock);
    }
    @Bean public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(10);
    }
    @Bean public JwtEncoder jwtEncoder(JwtProperties properties) {
        return new NimbusJwtEncoder(new com.nimbusds.jose.jwk.source.ImmutableSecret<com.nimbusds.jose.proc.SecurityContext>(properties.secretBytes()));
    }
    @Bean public JwtDecoder jwtDecoder(JwtProperties properties,Clock clock) {
        NimbusJwtDecoder decoder=NimbusJwtDecoder.withSecretKey(new SecretKeySpec(properties.secretBytes(),"HmacSHA256")).macAlgorithm(MacAlgorithm.HS256).build();
        decoder.setJwtValidator(new JwtClaimsValidator(properties,clock));
        return decoder;
    }
    @Bean public AuthenticationManager authenticationManager(DomainUserDetailsService details,PasswordEncoder encoder) {
        DaoAuthenticationProvider provider=new DaoAuthenticationProvider(details);
        provider.setPasswordEncoder(encoder);
        return new ProviderManager(provider);
    }
    @Bean @Order(1) public SecurityFilterChain credentialsChain(HttpSecurity http,ApiAuthenticationEntryPoint entry,ApiAccessDeniedHandler denied) throws Exception {
        RequestMatcher paths=request->"POST".equals(request.getMethod()) && List.of("/api/auth/register","/api/auth/registration-verifications/confirm","/api/auth/registration-verifications/resend","/api/auth/login","/api/auth/refresh","/api/auth/logout").contains(request.getRequestURI().substring(request.getContextPath().length()));
        http.securityMatcher(paths).csrf(c->c.disable()).cors(org.springframework.security.config.Customizer.withDefaults())
            .sessionManagement(s->s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .requestCache(c->c.disable())
            .formLogin(c->c.disable())
            .httpBasic(c->c.disable())
            .logout(c->c.disable())
            .exceptionHandling(e->e.authenticationEntryPoint(entry).accessDeniedHandler(denied))
            .authorizeHttpRequests(a->a.anyRequest().permitAll());
        return http.build();
    }
    @Bean @Order(3) public SecurityFilterChain bearerChain(HttpSecurity http,CurrentStateJwtConverter converter,ApiAuthenticationEntryPoint entry,ApiAccessDeniedHandler denied) throws Exception {
        DefaultBearerTokenResolver resolver=new DefaultBearerTokenResolver();
        resolver.setAllowFormEncodedBodyParameter(false);
        resolver.setAllowUriQueryParameter(false);
        http.csrf(c->c.disable()).cors(org.springframework.security.config.Customizer.withDefaults())
            .sessionManagement(s->s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .requestCache(c->c.disable())
            .formLogin(c->c.disable())
            .httpBasic(c->c.disable())
            .logout(c->c.disable())
            .exceptionHandling(e->e.authenticationEntryPoint(entry).accessDeniedHandler(denied))
        .authorizeHttpRequests(a->a
                .requestMatchers(org.springframework.http.HttpMethod.GET,"/swagger-ui.html","/swagger-ui/**","/v3/api-docs","/v3/api-docs/**","/v3/api-docs.yaml").permitAll()
                .requestMatchers(org.springframework.http.HttpMethod.POST,"/api/me/behavior/events").access((authentication, context) -> {
                    var actor = authentication.get();
                    var grants = actor.getAuthorities().stream().map(org.springframework.security.core.GrantedAuthority::getAuthority).toList();
                    return new org.springframework.security.authorization.AuthorizationDecision(grants.contains("ROLE_USER") && !grants.contains("ROLE_ADMIN"));
                })
                .requestMatchers(org.springframework.http.HttpMethod.GET,"/api/me/behavior","/api/me/recommendations","/api/me/recently-viewed").access((authentication, context) -> {
                    var grants = authentication.get().getAuthorities().stream().map(org.springframework.security.core.GrantedAuthority::getAuthority).toList();
                    return new org.springframework.security.authorization.AuthorizationDecision(grants.contains("ROLE_USER") && !grants.contains("ROLE_ADMIN"));
                })
                .requestMatchers(org.springframework.http.HttpMethod.GET,"/api/recommendations").permitAll()
                .requestMatchers(org.springframework.http.HttpMethod.GET,"/api/store","/api/homepage").permitAll()
                .requestMatchers(org.springframework.http.HttpMethod.POST,"/api/chat").permitAll()
                .requestMatchers(org.springframework.http.HttpMethod.GET,"/api/admin/behavior/overview").hasAuthority("ROLE_ADMIN")
                .requestMatchers(org.springframework.http.HttpMethod.GET,"/api/me/vouchers","/api/me/vouchers/*").authenticated()
                .requestMatchers(org.springframework.http.HttpMethod.GET,"/api/me/orders","/api/me/orders/*").hasAuthority("MANAGE_ORDER")
                .requestMatchers(org.springframework.http.HttpMethod.POST,"/api/me/orders/*/items/*/reviews").hasAuthority("MANAGE_ORDER")
                .requestMatchers(org.springframework.http.HttpMethod.PATCH,"/api/me/reviews/*").hasAuthority("MANAGE_ORDER")
                .requestMatchers(org.springframework.http.HttpMethod.DELETE,"/api/me/reviews/*").hasAuthority("MANAGE_ORDER")
                .requestMatchers(org.springframework.http.HttpMethod.GET,"/api/me/reviews").hasAuthority("MANAGE_ORDER")
                .requestMatchers(org.springframework.http.HttpMethod.POST,"/api/me/orders/*/cancel").hasAuthority("MANAGE_ORDER")
                .requestMatchers(org.springframework.http.HttpMethod.GET,"/api/me/payment-methods").hasAuthority("MANAGE_CHECKOUT")
                .requestMatchers(org.springframework.http.HttpMethod.GET,"/api/me/points","/api/me/points/ledger").hasAuthority("MANAGE_CHECKOUT")
                .requestMatchers(org.springframework.http.HttpMethod.POST,"/api/me/cart/checkout").hasAuthority("MANAGE_CHECKOUT")
                .requestMatchers(org.springframework.http.HttpMethod.GET,"/api/me/checkout/payments/*").hasAuthority("MANAGE_CHECKOUT")
                // Provider callbacks carry no session. The signature is their only credential.
                .requestMatchers(org.springframework.http.HttpMethod.GET,"/api/payments/vnpay/ipn","/api/payments/vnpay/return").permitAll()
                .requestMatchers(org.springframework.http.HttpMethod.POST,"/api/me/vouchers/claims").hasAuthority("MANAGE_CART")
                .requestMatchers(org.springframework.http.HttpMethod.PUT,"/api/me/cart/voucher").hasAuthority("MANAGE_CART")
                .requestMatchers(org.springframework.http.HttpMethod.DELETE,"/api/me/cart/voucher").hasAuthority("MANAGE_CART")
                .requestMatchers(org.springframework.http.HttpMethod.GET,"/api/me/cart").hasAuthority("MANAGE_CART")
                .requestMatchers(org.springframework.http.HttpMethod.POST,"/api/me/cart/items").hasAuthority("MANAGE_CART")
                .requestMatchers(org.springframework.http.HttpMethod.PUT,"/api/me/cart/items/*/quantity","/api/me/cart/items/*/variant").hasAuthority("MANAGE_CART")
                .requestMatchers(org.springframework.http.HttpMethod.DELETE,"/api/me/cart/items/*").hasAuthority("MANAGE_CART")
                .requestMatchers(org.springframework.http.HttpMethod.PUT,"/api/me/cart/items/*/selection","/api/me/cart/selection").hasAuthority("MANAGE_CART")
                .requestMatchers(org.springframework.http.HttpMethod.GET,"/api/me/wishlist").hasAuthority("MANAGE_WISHLIST")
                .requestMatchers(org.springframework.http.HttpMethod.POST,"/api/me/wishlist/*").hasAuthority("MANAGE_WISHLIST")
                .requestMatchers(org.springframework.http.HttpMethod.DELETE,"/api/me/wishlist/*").hasAuthority("MANAGE_WISHLIST")
                .requestMatchers(org.springframework.http.HttpMethod.POST,"/api/image-uploads","/api/image-uploads/*/complete").authenticated()
                .requestMatchers(org.springframework.http.HttpMethod.GET,"/api/image-uploads/*/download-url").authenticated()
                .requestMatchers("/api/me").hasAuthority("MANAGE_USER_PROFILE")
                .requestMatchers("/api/me/addresses","/api/me/addresses/**").hasAuthority("MANAGE_ADDRESS")
                .requestMatchers(org.springframework.http.HttpMethod.GET,"/api/users/*").authenticated()
                .requestMatchers(org.springframework.http.HttpMethod.PUT,"/api/auth/password").authenticated()
                .requestMatchers(org.springframework.http.HttpMethod.POST,"/api/auth/account/deactivate").authenticated()
                .anyRequest().denyAll())
        .oauth2ResourceServer(o->o.bearerTokenResolver(resolver).authenticationEntryPoint(entry).accessDeniedHandler(denied).jwt(jwt->jwt.jwtAuthenticationConverter(converter)));
        return http.build();
    }
}
