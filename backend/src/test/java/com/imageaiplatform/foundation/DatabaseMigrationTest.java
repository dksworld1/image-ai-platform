package com.imageaiplatform.foundation;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest(properties = {
        "app.migration.audit-locations=classpath:fixtures/audit-migration,classpath:fixtures/audit-seed",
        "datasource.app.url=jdbc:h2:file:./target/dual-db-test-${random.uuid}/app",
        "datasource.audit.url=jdbc:h2:file:./target/dual-db-test-${random.uuid}/audit"
})
@ActiveProfiles("test")
class DatabaseMigrationTest {
    @Autowired @Qualifier("appFlyway") Flyway app;
    @Autowired @Qualifier("auditFlyway") Flyway audit;

    @Test
    void preservesHistoricalArtifactSetsWhenUpgradingFromV59() {
        try (var source = new SingleConnectionDataSource("jdbc:h2:mem:sets-" + UUID.randomUUID(), "sa", "", true)) {
            var locations = new String[]{"classpath:db/migration/app", "classpath:db/seed/app/common"};
            Flyway.configure().dataSource(source).locations(locations).target("59").load().migrate();
            var jdbc = new JdbcTemplate(source);
            jdbc.update("INSERT INTO auth_user(user_key,user_id,username,password_hash) VALUES('u','u','owner','unused')");
            jdbc.update("INSERT INTO workspace(workspace_id,name,owner_user_key) VALUES('w','test','u')");
            jdbc.update("""
                    INSERT INTO artifact(artifact_id,workspace_id,data_type,status,protected_flag,created_at,updated_at,created_by,updated_by)
                    VALUES('a','w','files','AVAILABLE',FALSE,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,'u','u')
                    """);
            jdbc.update("""
                    INSERT INTO artifact_set VALUES('s','w','set','TRAINING',NULL,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,'u','u')
                    """);
            jdbc.update("""
                    INSERT INTO artifact_set_version VALUES('v','s',1,'CONFIRMED',1,'hash',CURRENT_TIMESTAMP,
                        CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,'u','u')
                    """);
            jdbc.update("""
                    INSERT INTO artifact_set_member VALUES('v','a',0,'image',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,'u','u')
                    """);
            var flyway = Flyway.configure().dataSource(source).locations(locations).target("60").load();
            flyway.migrate();
            assertThat(jdbc.queryForObject("""
                    SELECT a.artifact_id FROM legacy_artifact_set s
                    JOIN legacy_artifact_set_version v ON v.set_id=s.set_id
                    JOIN legacy_artifact_set_member m ON m.version_id=v.version_id
                    JOIN artifact a ON a.artifact_id=m.artifact_id
                    WHERE s.workspace_id='w' AND v.composition_checksum='hash' AND m.ordinal=0 AND m.source_key='image'
                    """, String.class)).isEqualTo("a");
            assertThat(flyway.migrate().migrationsExecuted).isZero();
        }
    }

    @Test
    void appliesOnlyEachDatabasesScriptsAndSkipsAppliedVersions() {
        assertThat(app.info().applied()).anyMatch(migration -> migration.getVersion() != null
                && migration.getVersion().toString().equals("9"));
        assertThat(new JdbcTemplate(app.getConfiguration().getDataSource()).queryForList(
                "SELECT permission_code FROM auth_permission ORDER BY permission_code", String.class))
                .contains("dataset:image:upload", "dataset:item:create", "dataset:item:delete", "dataset:item:read",
                        "dataset:item:update", "dataset:item:use", "stage:execution:run");
        assertThat(audit.info().current().getVersion().toString()).isEqualTo("1");
        String sql = "SELECT TABLE_NAME FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA = 'PUBLIC'";
        assertThat(new JdbcTemplate(app.getConfiguration().getDataSource()).queryForList(sql, String.class))
                .contains("AUTH_USER").doesNotContain("AUDIT_TEST_PROBE", "UI_SCREEN", "UI_MENU", "UI_SCREEN_PERMISSION",
                        "ARTIFACT_SET", "ARTIFACT_SET_VERSION", "ARTIFACT_SET_MEMBER",
                        "LEGACY_ARTIFACT_SET", "LEGACY_ARTIFACT_SET_VERSION", "LEGACY_ARTIFACT_SET_MEMBER");
        assertThat(new JdbcTemplate(audit.getConfiguration().getDataSource()).queryForList(sql, String.class))
                .contains("AUDIT_TEST_PROBE").doesNotContain("AUTH_USER");
        assertThat(app.migrate().migrationsExecuted).isZero();
        assertThat(new JdbcTemplate(audit.getConfiguration().getDataSource()).queryForObject(
                "SELECT COUNT(*) FROM audit_test_probe WHERE id = 7", Integer.class)).isEqualTo(1);
        assertThat(audit.migrate().migrationsExecuted).isZero();
    }
}
