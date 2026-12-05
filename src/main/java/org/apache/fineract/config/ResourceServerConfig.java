package org.apache.fineract.config;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import org.apache.fineract.core.service.AudienceVerifier;
import org.apache.fineract.core.service.TenantAwareHeaderFilter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.context.annotation.Primary;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.expression.WebExpressionAuthorizationManager;

import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.util.ArrayList;
import java.util.List;

/**
 * Resource-server half of the old Spring Security OAuth2 setup, rebuilt on
 * Spring Security 6. The old stack (@EnableResourceServer +
 * ResourceServerConfigurerAdapter, spring-security-oauth2 2.4.1) was
 * discontinued and does not exist for Spring Boot 3.
 *
 * Behavior kept from the old ResourceServerConfig:
 * - stateless sessions, everything (csrf/cors/form/basic/rememberMe/x509/jee) disabled
 * - rest.authorization.enabled = false -> /api/v1/** is open
 * - rest.authorization.enabled = true  -> per-endpoint SpEL rules from
 *   rest.authorization.settings, everything else fully authenticated
 * - JWTs are verified with the same RSA public key (jwt_pub.pem), the same
 *   "identity-provider" resource id check and the same per-tenant audience
 *   check (AudienceVerifier)
 * - the "authorities" claim of the token becomes the granted authorities,
 *   with no prefix (same as the old JwtAccessTokenConverter contract)
 *
 * Added since: access tokens of a Keycloak realm are accepted as well when
 * rest.authorization.keycloak.issuer-uri is set (see KeycloakTokens).
 */
@Configuration
@EnableWebSecurity
public class ResourceServerConfig {

    public static final String IDENTITY_PROVIDER_RESOURCE_ID = "identity-provider";

    @Autowired
    private AuthProperties authProperties;

    @Autowired
    private InvalidAuthEntryPoint invalidAuthEntryPoint;

    @Value("${rest.authorization.enabled}")
    private boolean isRestAuthEnabled;

    /**
     * The paths TenantAwareHeaderFilter lets through without resolving a tenant get
     * their own chain, with no resource server on it.
     *
     * Spring Security validates a bearer token whenever one is present, permitAll or
     * not. On these paths no tenant is set, so AudienceVerifier - which compares the
     * token's audience against the tenant schema name - dereferences a null tenant
     * and the request comes back 500 instead of being served. The operations web
     * console sends the Authorization header on every request (its interceptor keeps
     * it in a shared header map), so every G2P call from the console hit that.
     *
     * The same hole applied to the health endpoints and /oauth/token_key, which the
     * filter also skips. swagger and api-docs are already outside the chain entirely,
     * via the WebSecurityCustomizer in WebSecurityConfiguration. The rest of
     * /actuator is deliberately left on the main chain, so a token attached to it is
     * still validated - see the note on the matcher list below.
     */
    @Bean
    @Order(1)
    public SecurityFilterChain tenantLessSecurityFilterChain(HttpSecurity http) throws Exception {
        http.securityMatcher(tenantLessMatchers())
                .authorizeHttpRequests(auth -> auth.anyRequest().permitAll())
                .csrf(AbstractHttpConfigurer::disable)
                .cors(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS));
        return http.build();
    }

    /**
     * Built from TenantAwareHeaderFilter.TENANT_LESS_PATHS so the list of G2P paths
     * lives in one place.
     */
    private static String[] tenantLessMatchers() {
        List<String> patterns = new ArrayList<>();
        for (String path : TenantAwareHeaderFilter.TENANT_LESS_PATHS) {
            patterns.add(path);
            patterns.add(path + "/**");
        }
        // only the health endpoints, not the whole /actuator tree. The reason for the
        // exemption is the kubernetes probes, which carry no token, and the old
        // ResourceServerConfig closed its rest.authorization.enabled branch with
        // anyRequest().fullyAuthenticated(), so the rest of the tree was authenticated
        // there. Keeping it narrow means a later exposure.include: "*" in some
        // environment cannot publish /actuator/env unauthenticated through this chain.
        patterns.add("/actuator/health");
        patterns.add("/actuator/health/liveness");
        patterns.add("/actuator/health/readiness");
        patterns.add(TenantAwareHeaderFilter.EXCLUDED_URL);
        return patterns.toArray(new String[0]);
    }

    @Bean
    @Order(2)
    public SecurityFilterChain securityFilterChain(HttpSecurity http, JwtDecoder jwtDecoder) throws Exception {
        http.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .csrf(AbstractHttpConfigurer::disable)
                .cors(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .rememberMe(AbstractHttpConfigurer::disable)
                .x509(AbstractHttpConfigurer::disable)
                .jee(AbstractHttpConfigurer::disable);

        if (!isRestAuthEnabled) {
            // .anonymous() stays enabled here, exactly like the old config:
            // without it every request fails with 401 regardless of permissions
            //
            // anyRequest().permitAll() is not a relaxation, it keeps the old
            // behaviour: the old config listed only /api/v1/** and had no
            // anyRequest() rule at all, and a request matching no rule was let
            // through. Anything stricter here breaks the kubernetes probes on
            // /actuator/health/liveness and /actuator/health/readiness, which
            // never carry a token.
            http.authorizeHttpRequests(auth -> auth
                    .requestMatchers("/oauth/token", "/oauth/token_key").permitAll()
                    // check_token was isAuthenticated() in the old AuthorizationServerConfig,
                    // and that chain was separate from this one, so it did not follow
                    // rest.authorization.enabled. Keep it closed here too.
                    .requestMatchers("/oauth/check_token").authenticated()
                    .requestMatchers("/api/v1/**").permitAll()
                    .anyRequest().permitAll());
        } else {
            http.anonymous(AbstractHttpConfigurer::disable);
            http.authorizeHttpRequests(auth -> {
                // token_key was permitAll in the old AuthorizationServerConfig; check_token was
                // isAuthenticated(), which the anyRequest().fullyAuthenticated() below covers
                auth.requestMatchers("/oauth/token", "/oauth/token_key").permitAll();
                // The error-code table is reference data, and connector-mpesa reads it
                // (GET /api/v1/errorcode/filter) without a token. Reads stay open; writes need
                // a token like the rest of /api/v1 (PHEE-513: the whole path used to be
                // outside the security chain, so writes needed none).
                auth.requestMatchers(HttpMethod.GET, "/api/v1/errorcode/**").permitAll();
                List<EndpointSetting> settings = authProperties.getSettings();
                if (settings.isEmpty()) {
                    throw new RuntimeException("Configuration property rest.authorization.settings can not be empty!");
                }
                for (EndpointSetting setting : settings) {
                    // the old .access(String) SpEL contract is kept via WebExpressionAuthorizationManager
                    auth.requestMatchers(setting.getEndpoint()).access(new WebExpressionAuthorizationManager(setting.getAuthority()));
                }
                auth.anyRequest().fullyAuthenticated();
            });
        }

        http.oauth2ResourceServer(rs -> rs
                .authenticationEntryPoint(invalidAuthEntryPoint)
                .jwt(jwt -> jwt.decoder(jwtDecoder).jwtAuthenticationConverter(jwtAuthenticationConverter())));

        return http.build();
    }

    private JwtAuthenticationConverter jwtAuthenticationConverter() {
        JwtGrantedAuthoritiesConverter authoritiesConverter = new JwtGrantedAuthoritiesConverter();
        authoritiesConverter.setAuthoritiesClaimName("authorities");
        authoritiesConverter.setAuthorityPrefix("");
        AuthProperties.Keycloak keycloak = authProperties.getKeycloak();
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(jwt -> keycloak.isEnabled()
                && keycloak.getIssuerUri().equals(jwt.getClaimAsString("iss"))
                ? KeycloakTokens.realmRoles(jwt)
                : authoritiesConverter.convert(jwt));
        return converter;
    }

    /**
     * Decoder the resource server uses for bearer tokens. On top of the shared
     * validators it refuses refresh tokens: those are signed with the same key and
     * carry no "authorities" claim, so without this check one could be sent as a
     * bearer token and would authenticate with an empty authority list. That is
     * enough to satisfy anyRequest().fullyAuthenticated() on every endpoint with no
     * explicit rule in rest.authorization.settings, for the whole
     * refresh_token_validity (30 days by default, against 12 hours for an access
     * token).
     *
     * With rest.authorization.keycloak.issuer-uri set, tokens from that realm are
     * routed to KeycloakTokens' decoder instead (see IssuerRoutingJwtDecoder).
     */
    @Bean
    @Primary
    public JwtDecoder jwtDecoder(AudienceVerifier audienceVerifier) {
        JwtDecoder legacyDecoder = buildDecoder(List.of(JwtValidators.createDefault(), resourceIdValidator(), audienceVerifier,
                accessTokenOnlyValidator()));
        AuthProperties.Keycloak keycloak = authProperties.getKeycloak();
        if (!keycloak.isEnabled()) {
            return legacyDecoder;
        }
        return new IssuerRoutingJwtDecoder(keycloak.getIssuerUri(), KeycloakTokens.decoder(keycloak), legacyDecoder);
    }

    /**
     * Decoder for /oauth/token and /oauth/check_token, which have to be able to
     * read a refresh token. Same validators as the one above, without the
     * access-token-only check. TokenController still verifies the "refresh" claim
     * itself before accepting a token for the refresh grant.
     */
    @Bean
    public JwtDecoder tokenEndpointJwtDecoder(AudienceVerifier audienceVerifier) {
        return buildDecoder(List.of(JwtValidators.createDefault(), resourceIdValidator(), audienceVerifier));
    }

    private static JwtDecoder buildDecoder(List<OAuth2TokenValidator<Jwt>> validators) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey(PemUtils.readPublicKey("jwt_pub.pem")).build();
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(validators));
        return decoder;
    }

    /**
     * Rejects a token carrying the "refresh" claim set by
     * TokenController.buildRefreshToken.
     */
    static OAuth2TokenValidator<Jwt> accessTokenOnlyValidator() {
        return jwt -> {
            if (Boolean.TRUE.equals(jwt.getClaim("refresh"))) {
                return OAuth2TokenValidatorResult.failure(new OAuth2Error(OAuth2ErrorCodes.INVALID_TOKEN,
                        "A refresh token cannot be used as an access token", null));
            }
            return OAuth2TokenValidatorResult.success();
        };
    }

    /**
     * Replaces the resourceId(IDENTITY_PROVIDER_RESOURCE_ID) call of the old
     * ResourceServerSecurityConfigurer. The old stack checked this in
     * OAuth2AuthenticationManager, with the same rule kept here: a token is
     * rejected only if it carries an audience list that does not contain
     * "identity-provider". A token with no audience at all passes this validator,
     * as it did before; note that AudienceVerifier, next in the same chain, then
     * rejects it because the tenant schema name is missing from "aud".
     */
    static OAuth2TokenValidator<Jwt> resourceIdValidator() {
        return jwt -> {
            List<String> audiences = jwt.getAudience();
            if (audiences == null || audiences.isEmpty() || audiences.contains(IDENTITY_PROVIDER_RESOURCE_ID)) {
                return OAuth2TokenValidatorResult.success();
            }
            String message = "Token audiences " + audiences + " do not contain the resource id " + IDENTITY_PROVIDER_RESOURCE_ID;
            return OAuth2TokenValidatorResult.failure(new OAuth2Error(OAuth2ErrorCodes.INVALID_TOKEN, message, null));
        };
    }

    @Bean
    public JwtEncoder jwtEncoder() {
        RSAPublicKey publicKey = PemUtils.readPublicKey("jwt_pub.pem");
        RSAPrivateKey privateKey = PemUtils.readPrivateKey("jwt.pem");
        RSAKey key = new RSAKey.Builder(publicKey).privateKey(privateKey).build();
        return new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(key)));
    }
}
