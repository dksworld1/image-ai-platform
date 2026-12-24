package com.imageaiplatform.foundation;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

class GpuExecutionMigrationTest {
    @Test void upgradingFromV47PreservesCpuHistory() {
        try (var source = new SingleConnectionDataSource("jdbc:h2:mem:upgrade-" + UUID.randomUUID(),"sa","",true)) {
            verifyUpgrade(source);
        }
    }

    private void verifyUpgrade(SingleConnectionDataSource source) {
        var locations = new String[]{"classpath:db/migration/app","classpath:db/seed/app/common","classpath:db/seed/app/local"};
        Flyway.configure().dataSource(source).locations(locations).target("47").load().migrate();
        var jdbc = new JdbcTemplate(source);
        jdbc.update("""
                INSERT INTO stage_run(run_id,stage_version_id,workspace_id,status,started_at)
                SELECT 'r',n.stage_version_id,s.workspace_id,'SUCCEEDED',CURRENT_TIMESTAMP
                FROM stage_processor_node n JOIN stage_version v ON v.stage_version_id=n.stage_version_id
                JOIN stage s ON s.stage_id=v.stage_id ORDER BY n.processor_node_id FETCH FIRST ROW ONLY
                """);
        jdbc.update("""
                INSERT INTO processor_run(processor_run_id,run_id,processor_node_id,processor_version_id,status,parameters_json)
                SELECT 'p','r',processor_node_id,processor_version_id,'SUCCEEDED','{}'
                FROM stage_processor_node ORDER BY processor_node_id FETCH FIRST ROW ONLY
                """);
        jdbc.update("""
                INSERT INTO processor_attempt(attempt_id,processor_run_id,attempt_number,status,stdout_text,stderr_text,started_at)
                VALUES('a','p',1,'SUCCEEDED','original','',CURRENT_TIMESTAMP)
                """);
        var current = Flyway.configure().dataSource(source).locations(locations).target("50").load();
        assertThat(current.migrate().migrationsExecuted).isEqualTo(3);
        assertThat(jdbc.queryForObject("""
                SELECT a.stdout_text FROM processor_attempt a
                JOIN processor_run p ON p.processor_run_id=a.processor_run_id
                JOIN processor_version v ON v.processor_version_id=p.processor_version_id
                WHERE a.attempt_id='a' AND a.status='SUCCEEDED' AND a.owner_instance_id IS NULL
                AND p.waiting_deadline_at IS NULL AND v.gpu_required=FALSE
                """, String.class)).isEqualTo("original");
        assertThat(current.migrate().migrationsExecuted).isZero();
    }
}
