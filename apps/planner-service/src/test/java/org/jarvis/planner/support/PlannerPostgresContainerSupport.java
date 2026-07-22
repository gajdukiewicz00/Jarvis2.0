package org.jarvis.planner.support;

import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Shared Postgres container for planner repository persistence tests.
 *
 * {@code @Testcontainers(disabledWithoutDocker = true)} + {@code @Container}: the extension starts
 * the container and, when no usable Docker environment is present (including a Docker Engine whose
 * API the bundled docker-java client can't negotiate), SKIPS these tests instead of throwing an
 * {@code ExceptionInInitializerError} from a manual {@code static} start block — which otherwise
 * fail-fasts the reactor. Meta-annotations on this abstract base are inherited by every subclass.
 */
@Testcontainers(disabledWithoutDocker = true)
public abstract class PlannerPostgresContainerSupport {

    @Container
    @SuppressWarnings("resource")
    protected static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("planner_test")
            .withUsername("planner")
            .withPassword("planner");

    @DynamicPropertySource
    static void configurePostgres(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", POSTGRES::getDriverClassName);
        registry.add("spring.flyway.url", POSTGRES::getJdbcUrl);
        registry.add("spring.flyway.user", POSTGRES::getUsername);
        registry.add("spring.flyway.password", POSTGRES::getPassword);
    }
}
