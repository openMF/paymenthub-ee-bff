package org.apache.fineract.core.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.lang.reflect.Proxy;
import java.util.Collections;
import org.apache.fineract.config.CacheConfig;
import org.apache.fineract.organisation.tenant.TenantServerConnection;
import org.apache.fineract.organisation.user.AppUser;
import org.apache.fineract.organisation.user.AppUserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;

/**
 * PHEE-516: users live in each tenant's database, but the user cache was keyed by username alone, so with
 * caching on, a login on one tenant could get another tenant's user of the same name.
 */
class UserCachePerTenantTest {

    /** Each tenant's "admin", by the tenant the request is for. */
    static AppUserRepository users() {
        return (AppUserRepository) Proxy.newProxyInstance(AppUserRepository.class.getClassLoader(), new Class<?>[] {AppUserRepository.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("findAppUserByName")) {
                        AppUser user = new AppUser();
                        user.setPassword(ThreadLocalContextUtil.getTenant().getSchemaName() + "-hash");
                        user.setRoles(Collections.emptyList());
                        return user;
                    }
                    switch (method.getName()) {
                        case "toString":
                            return "users";
                        case "hashCode":
                            return System.identityHashCode(proxy);
                        case "equals":
                            return proxy == args[0];
                        default:
                            break;
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
    }

    @Configuration
    @EnableCaching
    static class Config {
        @Bean
        CacheManager cacheManager() {
            return new ConcurrentMapCacheManager(CacheConfig.CACHE_USER_BY_NAME);
        }

        @Bean
        TenantAwareUserDetailsService userDetailsService() {
            return new TenantAwareUserDetailsService();
        }

        @Bean
        AppUserRepository appUserRepository() {
            return users();
        }
    }

    private static TenantServerConnection tenant(String schema) {
        TenantServerConnection connection = new TenantServerConnection();
        connection.setSchemaName(schema);
        return connection;
    }

    @AfterEach
    void clear() {
        ThreadLocalContextUtil.clear();
    }

    @Test
    void theSameUsernameOnTwoTenantsGetsEachTenantsOwnUser() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext(Config.class)) {
            UserDetailsService service = context.getBean(UserDetailsService.class); // the caching proxy implements the interface

            ThreadLocalContextUtil.setTenant(tenant("greenbank"));
            UserDetails first = service.loadUserByUsername("admin");
            ThreadLocalContextUtil.setTenant(tenant("bluebank"));
            UserDetails second = service.loadUserByUsername("admin");
            ThreadLocalContextUtil.setTenant(tenant("greenbank"));
            UserDetails again = service.loadUserByUsername("admin");

            assertEquals("greenbank-hash", first.getPassword());
            assertEquals("bluebank-hash", second.getPassword());
            assertSame(first, again, "still cached, per tenant");
        }
    }
}
