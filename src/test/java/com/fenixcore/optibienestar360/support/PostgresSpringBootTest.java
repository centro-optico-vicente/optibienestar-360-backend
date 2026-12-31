package com.fenixcore.optibienestar360.support;

import org.junit.jupiter.api.Tag;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Spring context test against the real Postgres ("dev" profile, Flyway enabled).
 *
 * <p>All of these share one database, so they must never run at the same time. The
 * {@code postgres} tag moves them out of the parallel {@code test} task and into the
 * serial {@code postgresTest} one (see build.gradle). Use this annotation instead of
 * {@code @ActiveProfiles("dev")}.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Tag("postgres")
@SpringBootTest
@ActiveProfiles("dev")
public @interface PostgresSpringBootTest {
}
