package br.com.capitulando;

import java.util.List;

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
        assertEquals(List.of(
                "V1__initial_schema.sql",
                "V2__authentication_and_writer_features.sql",
                "V3__invalidate_jwt_after_password_reset.sql",
                "V4__extend_character_profiles.sql",
                "V5__persistent_workspace.sql",
                "V6__expand_password_hash.sql",
                "V7__roles_and_refresh_sessions.sql",
                "V8__chapter_revision.sql",
                "V9__relational_ideas_and_goals.sql"), jdbc.queryForList(
                "select script from flyway_schema_history where success = true and type = 'SQL' order by installed_rank",
                String.class));
        assertEquals(1235354964, jdbc.queryForObject(
                "select checksum from flyway_schema_history where version = '5' and success = true", Integer.class));
    }
}
