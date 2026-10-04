package com.dyx.market.starter.web.config;

import com.dyx.market.domain.auth.service.AuthSession;
import com.dyx.market.domain.auth.service.IAuthService;
import com.dyx.market.domain.auth.util.JwtTokenUtils;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.context.annotation.Bean;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/** Framework JWT verification plus the existing current-session and revocation policy. */
@AutoConfiguration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class HttpSecurityAutoConfiguration {
    @Bean
    public SecurityFilterChain platformHttpSecurity(HttpSecurity http, ObjectProvider<IAuthService> authentication,
            @Value("${app.security.http.enabled:false}") boolean enabled,
            @Value("${app.jwt.secret:change-me-in-dev-only}") String secret,
            @Value("${app.config.api-version:v1}") String version,
            @Value("${erp.admin.token:${app.admin.token:admin-dev-token}}") String operationalToken) throws Exception {
        http.cors(org.springframework.security.config.Customizer.withDefaults())
                .csrf(csrf -> csrf.disable()).requestCache(cache -> cache.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS));
        if (!enabled) return http.authorizeHttpRequests(rules -> rules.anyRequest().permitAll()).build();
        IAuthService policy = authentication.getIfAvailable();
        if (policy == null) throw new IllegalStateException("HTTP security requires the current Auth session policy");
        NimbusJwtDecoder decoder = jwtDecoder(secret);
        String api = "/api/" + version;
        http.exceptionHandling(errors -> errors
                .authenticationEntryPoint((request,response,error) -> failure(response,401,"0009","登录已失效，请重新登录"))
                .accessDeniedHandler((request,response,error) -> failure(response,403,"0008","当前账号没有此操作权限")));
        http.authorizeHttpRequests(rules -> rules
                .requestMatchers(org.springframework.http.HttpMethod.OPTIONS,"/**").permitAll()
                .requestMatchers("/actuator/health/**", "/actuator/info", "/actuator/prometheus", "/error").permitAll()
                .requestMatchers(api + "/auth/login",api + "/auth/register",api + "/auth/registration",api + "/auth/logout").permitAll()
                .requestMatchers(api + "/auth/internal/**",api + "/internal/**",api + "/ai/**").permitAll()
                .requestMatchers(api + "/admin/config/public/**").permitAll()
                .requestMatchers(api + "/auth/users/**",api + "/admin/**").hasRole("ADMIN")
                .requestMatchers(api + "/auth/me",api + "/auth/verify",api + "/auth/keys/**",
                        api + "/rewards/**",api + "/chatbot/usage-bills/**",api + "/raffle/activity/*_by_token").authenticated()
                // The ERP interceptor also accepts the existing independent static
                // operator credential and writes its audited operational identity.
                .requestMatchers(api + "/raffle/erp/**").access((auth,context) -> {
                    boolean staticAccess = validOperational(context.getRequest(),operationalToken);
                    boolean role = auth.get().getAuthorities().stream().anyMatch(a ->
                            "ROLE_ADMIN".equals(a.getAuthority()) || "ROLE_OPERATOR".equals(a.getAuthority()));
                    return new org.springframework.security.authorization.AuthorizationDecision(staticAccess || role);
                }).anyRequest().permitAll());
        http.oauth2ResourceServer(resource -> resource
                .bearerTokenResolver(request -> {
                    String path = request.getRequestURI();
                    if (path.equals(api + "/auth/logout") || path.startsWith(api + "/auth/internal/")
                            || path.startsWith(api + "/internal/")) return null;
                    String token = JwtTokenUtils.extractToken(request.getHeader("Authorization"));
                    if (path.startsWith(api + "/ai/") && token != null && token.startsWith("bmk_")) return null;
                    if (path.startsWith(api + "/raffle/erp/") && validOperational(request,operationalToken)) return null;
                    return token == null || token.isBlank() ? null : token;
                })
                .jwt(jwt -> jwt.decoder(decoder).jwtAuthenticationConverter(value -> {
                    AuthSession session = policy.authenticatedSession(value.getTokenValue());
                    if (session == null || !session.active()) throw new BadCredentialsException("Current session rejected");
                    var authorities = session.roles().stream().map(role -> new SimpleGrantedAuthority("ROLE_" + role)).toList();
                    var result = new JwtAuthenticationToken(value,authorities,session.userId());
                    result.setDetails(session);
                    return result;
                }))
                .authenticationEntryPoint((request,response,error) -> failure(response,401,"0009","登录已失效，请重新登录")));
        return http.build();
    }
    static NimbusJwtDecoder jwtDecoder(String secret) {
        var key = JwtTokenUtils.buildSigningKey(secret);
        // JJWT chooses HS256/384/512 from the key strength when issuing existing tokens.
        var algorithm = MacAlgorithm.from(io.jsonwebtoken.SignatureAlgorithm.forSigningKey(key).getValue());
        var decoder = NimbusJwtDecoder.withSecretKey(key).macAlgorithm(algorithm).build();
        decoder.setJwtValidator(JwtValidators.createDefault());
        return decoder;
    }
    private static boolean validOperational(HttpServletRequest request, String expected) {
        if (expected == null || expected.isBlank()) return false;
        String supplied = request.getHeader("X-Admin-Token");
        return supplied != null && MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),supplied.getBytes(StandardCharsets.UTF_8));
    }
    private static void failure(HttpServletResponse response,int status,String code,String message) throws IOException {
        response.setStatus(status); response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write("{\"code\":\"" + code + "\",\"info\":\"" + message + "\"}");
    }
}
