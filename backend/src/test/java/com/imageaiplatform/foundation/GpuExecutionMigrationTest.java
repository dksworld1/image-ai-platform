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
        var locations = new String[]{"classpath:db/migration/app","classpath:db/seed/app/common"};
        Flyway.configure().dataSource(source).locations(locations).target("47").load().migrate();
        var jdbc = new JdbcTemplate(source);
        // V47에는 GPU 컬럼이 없으므로 최신 로컬 플러그인 시드와 독립적으로 CPU 이력을 만든다.
        jdbc.update("INSERT INTO auth_user(user_key,user_id,username,password_hash) VALUES('u','u','user','unused')");
        jdbc.update("INSERT INTO workspace(workspace_id,name,owner_user_key) VALUES('w','test','u')");
        jdbc.update("INSERT INTO processor(processor_id,workspace_id,name) VALUES('pc','w','CPU')");
        jdbc.update("""
                INSERT INTO processor_version(processor_version_id,processor_id,version_no,status,execution_type,
                    code_ref,entry_point,runtime_ref,contract_version,parameter_defaults_json)
                VALUES('pv','pc',1,'PUBLISHED','PYTHON_SCRIPT','example','run.py','python','2','{}')
                """);
        jdbc.update("INSERT INTO stage(stage_id,workspace_id,name) VALUES('s','w','test')");
        jdbc.update("""
                INSERT INTO stage_version(stage_version_id,stage_id,version_no,status,revision,viewport_x,viewport_y,viewport_zoom)
                VALUES('sv','s',1,'PUBLISHED',1,0,0,1)
                """);
        jdbc.update("""
                INSERT INTO stage_processor_node(processor_node_id,stage_version_id,client_key,processor_version_id,
                    label,position_x,position_y,parameters_json) VALUES('n','sv','cpu','pv','CPU',0,0,'{}')
                """);
        jdbc.update("""
                INSERT INTO stage_run(run_id,stage_version_id,workspace_id,status,started_at)
                VALUES('r','sv','w','SUCCEEDED',CURRENT_TIMESTAMP)
                """);
        jdbc.update("""
                INSERT INTO processor_run(processor_run_id,run_id,processor_node_id,processor_version_id,status,parameters_json)
                VALUES('p','r','n','pv','SUCCEEDED','{}')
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
