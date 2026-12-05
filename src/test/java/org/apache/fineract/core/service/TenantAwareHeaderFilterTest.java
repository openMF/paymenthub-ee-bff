package org.apache.fineract.core.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.apache.fineract.organisation.tenant.TenantServerConnection;
import org.apache.fineract.organisation.tenant.TenantServerConnectionRepository;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/** PHEE-513: a request without a tenant was a 500 (and an unknown tenant failed later, also a 500). */
class TenantAwareHeaderFilterTest {

    private final TenantServerConnectionRepository repository = mock(TenantServerConnectionRepository.class);
    private final TenantAwareHeaderFilter filter = new TenantAwareHeaderFilter(repository);

    @Test
    void aMissingOrUnknownTenantIs400AndGoesNoFurther() throws Exception {
        for (String tenant : new String[] {null, "", "nobank"}) {
            MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/transfers");
            request.setServletPath("/api/v1/transfers");
            if (tenant != null) {
                request.addHeader("Platform-TenantId", tenant);
            }
            MockHttpServletResponse response = new MockHttpServletResponse();
            MockFilterChain chain = new MockFilterChain();

            filter.doFilter(request, response, chain);

            assertThat(response.getStatus()).as("tenant %s", tenant).isEqualTo(400);
            assertThat(response.getContentType()).startsWith("application/json");
            assertThat(response.getContentAsString()).contains("Missing or unknown tenant").doesNotContain("nobank");
            assertThat(chain.getRequest()).as("the chain must not run").isNull();
        }
    }

    @Test
    void aKnownTenantGoesThrough() throws Exception {
        when(repository.findOneBySchemaName("greenbank")).thenReturn(new TenantServerConnection());
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/transfers");
        request.setServletPath("/api/v1/transfers");
        request.addHeader("Platform-TenantId", "greenbank");
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, new MockHttpServletResponse(), chain);

        assertThat(chain.getRequest()).isNotNull();
    }
}
