package org.apache.fineract.config;

import io.swagger.v3.oas.annotations.OpenAPIDefinition;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.enums.SecuritySchemeIn;
import io.swagger.v3.oas.annotations.enums.SecuritySchemeType;
import io.swagger.v3.oas.annotations.info.Info;
import io.swagger.v3.oas.annotations.info.License;
import io.swagger.v3.oas.annotations.security.SecurityScheme;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.parameters.HeaderParameter;
import io.swagger.v3.oas.models.parameters.Parameter;
import org.springdoc.core.customizers.OperationCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.configuration.WebSecurityCustomizer;
import org.springframework.web.method.HandlerMethod;

@OpenAPIDefinition (
        info = @Info (
                title = "Operations App",
                description = "" +
                        "Operations app is a secure, multi-tenanted microservice platform",
                license = @License (
                        name = "MIT Licence",
                        url = "https://github.com/openMF/ph-ee-operations-app/blob/master/LICENSE"
                )
        )
)
@SecurityScheme (
        name = "auth",
        scheme = "bearer",
        type = SecuritySchemeType.HTTP,
        in = SecuritySchemeIn.HEADER,
        paramName = "Authorization: Bearer",
        description = "Use this curl request to generate authToken\n\n\n" +
                "curl --location --request POST 'https://ops-bk.mifos.gazelle.test/oauth/token?username=mifos&password=password&grant_type=password' --header 'Platform-TenantId: greenbank' --header 'Authorization: Basic Y2xpZW50Og==' --header 'Content-Type: text/plain' --data-raw '{}'\n\n"
)
@Configuration
public class WebSecurityConfiguration {

    // Spring Security 6 removed WebSecurityConfigurerAdapter; the ignore list
    // moves to a WebSecurityCustomizer bean (same effect).
    @Bean
    public WebSecurityCustomizer webSecurityCustomizer() {
        return web -> web.ignoring().requestMatchers(
                "/v3/api-docs/**",
                "/swagger-resources/**",
                "/swagger-ui/**",
                "/swagger-config/**");
        // /api/v1/errorcode/** was in this list, which took it out of the security chain: its POST, PUT and DELETE
        // wrote to the tenant's error-code table without a token, even with rest.authorization.enabled
        // (PHEE-513). It is under /api/v1/** like every other API now.
    }

    @Bean
    public OperationCustomizer customGlobalHeaders() {

        return (Operation operation, HandlerMethod handlerMethod) -> {

            Parameter missingParam1 = new HeaderParameter()
                    .in(ParameterIn.HEADER.toString())
                    .name("Platform-TenantId")
                    .schema(new StringSchema())
                    .description("Tenant Id")
                    .required(true);
            operation.addParametersItem(missingParam1);
            return operation;
        };
    }
}
