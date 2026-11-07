package br.com.capitulando;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import static org.junit.jupiter.api.Assertions.assertEquals;

@ActiveProfiles(value = "postgres-test", inheritProfiles = false)
@EnabledIfEnvironmentVariable(named = "TEST_DATABASE_URL", matches = "jdbc:postgresql://(127\\.0\\.0\\.1|localhost):[0-9]+/.*")
class PostgresSchemaIntegrationTest extends WorkspaceBackupIntegrationTest {
    @Autowired
    JdbcTemplate jdbc;

    @Test
    void allMigrationsAppliedAndHibernateValidated() {
        assertEquals(5, jdbc.queryForObject(
                "select count(*) from flyway_schema_history where success = true and type = 'SQL'", Integer.class));
        // V5 is already applied in production; formatting changes also alter its checksum.
        assertEquals(1235354964, jdbc.queryForObject(
                "select checksum from flyway_schema_history where version = '5' and success = true", Integer.class));
    }
}
