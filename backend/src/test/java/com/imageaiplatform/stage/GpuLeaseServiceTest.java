package com.imageaiplatform.stage;

import com.imageaiplatform.stage.dao.GpuLeaseDao;
import com.imageaiplatform.stage.dao.StageExecutionDao;
import com.imageaiplatform.stage.domain.GpuDiscovery;
import com.imageaiplatform.stage.domain.GpuDiscovery.Candidate;
import com.imageaiplatform.stage.domain.GpuLeaseRows.Lease;
import com.imageaiplatform.stage.domain.StageExecutionProperties;
import com.imageaiplatform.stage.service.GpuExecutionService;
import com.imageaiplatform.stage.service.GpuInputPreparation;
import com.imageaiplatform.stage.service.GpuLeaseService;
import com.imageaiplatform.stage.service.JavaInstanceRegistry;
import com.imageaiplatform.stage.service.ProcessorAccessService;
import com.imageaiplatform.stage.service.GpuCompletionService;
import com.imageaiplatform.stage.service.GpuExecutionEvidence;
import java.io.IOException;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

@SpringBootTest(properties = {
        "datasource.app.url=jdbc:h2:mem:gpu-lease;DB_CLOSE_DELAY=-1",
        "datasource.audit.url=jdbc:h2:mem:gpu-lease-audit;DB_CLOSE_DELAY=-1",
        "datasource.catalog.url=jdbc:h2:mem:gpu-lease-catalog;DB_CLOSE_DELAY=-1",
        "datasource.archive.url=jdbc:h2:mem:gpu-lease-archive;DB_CLOSE_DELAY=-1",
        "app.stage-execution.max-parallel-gpu-jobs=1"})
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class GpuLeaseServiceTest {
    @Autowired @Qualifier("appDataSource") DataSource source;
    @Autowired GpuLeaseService service;
    @Autowired com.imageaiplatform.stage.service.GpuAllocationQueue allocation;
    @Autowired GpuExecutionService execution;
    @Autowired GpuCompletionService completion;
    @Autowired StageExecutionDao runs;
    @Autowired StageExecutionProperties settings;
    @MockitoSpyBean GpuLeaseDao dao;
    @MockitoBean GpuDiscovery discovery;
    @MockitoBean com.imageaiplatform.stage.domain.DockerClient docker;
    @Autowired com.imageaiplatform.stage.service.DockerAttemptService dockerService;
    @MockitoSpyBean com.imageaiplatform.stage.dao.DockerAttemptDao dockerStore;
    @MockitoBean GpuInputPreparation preparation;
    @MockitoBean GpuExecutionEvidence evidence;
    @MockitoBean JavaInstanceRegistry registry;
    @MockitoBean com.imageaiplatform.stage.service.GpuRecoveryScheduler recoveryScheduler;
    @MockitoBean ProcessorAccessService access;
    JdbcTemplate jdbc;
    OffsetDateTime deadline;

    @BeforeAll void fixture() {
        jdbc = new JdbcTemplate(source);
        jdbc.update("INSERT INTO auth_user(user_key,user_id,username,password_hash) VALUES('owner','owner','Owner','unused')");
        jdbc.update("INSERT INTO workspace(workspace_id,name,owner_user_key) VALUES('w','W','owner')");
        jdbc.update("INSERT INTO processor(processor_id,workspace_id,name) VALUES('p','w','GPU')");
        jdbc.update("""
                INSERT INTO processor_version(processor_version_id,processor_id,version_no,status,execution_type,
                    code_ref,entry_point,runtime_ref,contract_version,parameter_defaults_json,gpu_required)
                VALUES('pv','p',1,'PUBLISHED','PYTHON_SCRIPT','plugin','run.py','python','2','{}',TRUE)
                """);
        jdbc.update("INSERT INTO processor_input(processor_input_id,processor_version_id,port_name,required) VALUES('pi','pv','in',TRUE)");
        jdbc.update("INSERT INTO stage(stage_id,workspace_id,name,created_by) VALUES('s','w','Stage','owner')");
        jdbc.update("INSERT INTO stage_version(stage_version_id,stage_id,version_no,status,revision,viewport_x,viewport_y,viewport_zoom) VALUES('sv','s',1,'PUBLISHED',1,0,0,1)");
        jdbc.update("""
                INSERT INTO stage_processor_node(processor_node_id,stage_version_id,client_key,processor_version_id,
                    label,position_x,position_y,parameters_json) VALUES('n','sv','node','pv','GPU',0,0,'{}')
                """);
        jdbc.update("INSERT INTO stage_input(stage_input_id,stage_version_id,input_name,position_x,position_y) VALUES('si','sv','source',0,0)");
        jdbc.update("INSERT INTO stage_input_binding(binding_id,stage_input_id,target_processor_node_id,target_processor_input_id) VALUES('b','si','n','pi')");
        jdbc.update("""
                INSERT INTO artifact(artifact_id,workspace_id,data_type,status,protected_flag,created_at,updated_at,created_by,updated_by)
                VALUES('input','w','files','AVAILABLE',FALSE,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,'owner','owner')
                """);
        for (int i = 1; i <= 2; i++) {
            jdbc.update("INSERT INTO java_instance(instance_id,host_id,pid,process_started_at) VALUES(?,'host',?,CURRENT_TIMESTAMP)", "j"+i, i);
            jdbc.update("INSERT INTO stage_run(run_id,stage_version_id,workspace_id,status,started_at,created_by) VALUES(?,'sv','w','RUNNING',CURRENT_TIMESTAMP,'owner')", "r"+i);
            jdbc.update("INSERT INTO stage_run_input(run_input_id,run_id,stage_input_id,artifact_id) VALUES(?,?,'si','input')", "i"+i, "r"+i);
            jdbc.update("INSERT INTO processor_run(processor_run_id,run_id,processor_node_id,processor_version_id,status,parameters_json,created_by) VALUES(?,?,'n','pv','WAITING','{}','owner')", "p"+i, "r"+i);
        }
    }

    @BeforeEach void resetRuns() {
        jdbc.update("DELETE FROM gpu_lease");
        jdbc.update("DELETE FROM processor_attempt_input");
        jdbc.update("DELETE FROM processor_attempt");
        deadline = OffsetDateTime.now().plusMinutes(7).truncatedTo(ChronoUnit.SECONDS);
        jdbc.update("UPDATE processor_run SET status='WAITING',waiting_instance_id=NULL,waiting_deadline_at=?", deadline);
        var owner = dao.instance("j1");
        when(registry.current()).thenReturn(owner);
        when(discovery.devices()).thenReturn(List.of(new Candidate("g1", "GPU", 8192L)));
    }

    private java.util.Optional<Lease> reserve(String run,String processor,String attempt) {
        if(!service.begin(run,processor).isPositive())return java.util.Optional.empty();
        return java.util.Optional.ofNullable(service.reserve(run,processor,attempt).lease());
    }

    @Test void fifoWaitsForAvailabilityAndCommittedReleaseWithoutPolling() throws Exception {
        allocation.recoverAvailability();
        verifyNoInteractions(discovery);
        when(discovery.devices()).thenReturn(List.of());
        var first=allocation.submit("r1","p1","a1");
        var second=allocation.submit("r2","p2","a2");
        verify(dao,timeout(3000)).lockProcessor("p2");
        verify(discovery,after(1200).times(1)).devices();
        assertThat(first.isDone()).isFalse();
        assertThat(second.isDone()).isFalse();
        when(discovery.devices()).thenReturn(List.of(new Candidate("g1","GPU",8192L)));
        allocation.recoverAvailability();
        var lease=first.get(5,TimeUnit.SECONDS);
        assertThat(lease.attemptId()).isEqualTo("a1");
        assertThat(second.isDone()).isFalse();
        doThrow(new IOException("input failure")).when(preparation).prepare(any(),any(),any(),any());
        assertThat(execution.prepare("r1","p1",lease)).isEmpty();
        assertThat(second.get(5,TimeUnit.SECONDS).attemptId()).isEqualTo("a2");
        assertThat(dao.unreleasedLeases("g1")).extracting(Lease::attemptId).containsExactly("a2");
    }

    @Test void availabilityDuringDiscoveryIsNotLost() throws Exception {
        var entered=new java.util.concurrent.CountDownLatch(1);
        var resume=new java.util.concurrent.CountDownLatch(1);
        when(discovery.devices()).thenAnswer(call->{
            entered.countDown();
            if(!resume.await(5,TimeUnit.SECONDS))throw new IllegalStateException("discovery timeout");
            return List.of();
        }).thenReturn(List.of(new Candidate("g1","GPU",8192L)));
        var result=allocation.submit("r1","p1","a1");
        assertThat(entered.await(5,TimeUnit.SECONDS)).isTrue();
        allocation.available(new com.imageaiplatform.stage.service.GpuAllocationQueue.GpuAvailableEvent());
        resume.countDown();
        assertThat(result.get(5,TimeUnit.SECONDS).attemptId()).isEqualTo("a1");
        verify(discovery,times(2)).devices();
    }

    @Test void expiresNonHeadWithoutRetryingHead() throws Exception {
        when(discovery.devices()).thenReturn(List.of());
        jdbc.update("UPDATE processor_run SET waiting_deadline_at=? WHERE processor_run_id='p2'",dao.now().plusSeconds(1));
        var first=allocation.submit("r1","p1","a1");
        var second=allocation.submit("r2","p2","a2");
        assertThat(second.get(5,TimeUnit.SECONDS)).isNull();
        assertThat(runs.processors("r2").getFirst().status()).isEqualTo("FAILED");
        verify(discovery,times(1)).devices();
        when(discovery.devices()).thenReturn(List.of(new Candidate("g1","GPU",8192L)));
        allocation.recoverAvailability();
        assertThat(first.get(5,TimeUnit.SECONDS).attemptId()).isEqualTo("a1");
    }

    @ParameterizedTest
    @CsvSource({
            "2,j2,g1", // 같은 GPU, 다른 JVM
            "1,j2,g2", // 같은 프로세서, 다른 GPU
            "2,j1,g2"  // 같은 JVM의 마지막 슬롯
    })
    void admitsOnlyOneReservation(String secondRun, String secondJvm, String secondGpu) throws Exception {
        var second = ThreadLocal.withInitial(() -> false);
        var discovered = ThreadLocal.withInitial(() -> false);
        var firstOwner = dao.instance("j1");
        var secondOwner = dao.instance(secondJvm);
        when(registry.current()).thenAnswer(i -> second.get() ? secondOwner : firstOwner);
        when(discovery.devices()).thenAnswer(i -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            discovered.set(true);
            return List.of(new Candidate(second.get() ? secondGpu : "g1", "GPU", 8192L));
        });
        var sessions = ConcurrentHashMap.<Integer>newKeySet();
        var gate = new CyclicBarrier(2);
        doAnswer(i -> {
            if (discovered.get()) {
                discovered.set(false);
                assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
                sessions.add(jdbc.queryForObject("SELECT SESSION_ID()", Integer.class));
                gate.await(5, TimeUnit.SECONDS);
            }
            return i.callRealMethod();
        }).when(dao).lockRun(anyString());

        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> reserve("r1", "p1", "a1"));
            var b = pool.submit(() -> {
                second.set(true);
                return reserve("r"+secondRun, "p"+secondRun, "a2");
            });
            var first = a.get(10, TimeUnit.SECONDS);
            var other = b.get(10, TimeUnit.SECONDS);
            assertThat(sessions).hasSize(2);
            assertThat(first.isPresent()).isNotEqualTo(other.isPresent());
            var winner = first.or(() -> other).orElseThrow();
            assertThat(winner.attemptId()).isEqualTo(first.isPresent() ? "a1" : "a2");
            assertThat(winner.ownerInstanceId()).isEqualTo(first.isPresent() ? "j1" : secondJvm);
            assertThat(winner.gpuUuid()).isEqualTo(first.isPresent() ? "g1" : secondGpu);
            assertThat(winner.reservedMib()).isEqualTo(8192L);
            assertThat(winner.state()).isEqualTo("RESERVED");
            assertThat(dao.leaseForAttempt(winner.attemptId()).leaseId()).isEqualTo(winner.leaseId());
            assertThat(jdbc.queryForObject("SELECT artifact_id FROM processor_attempt_input WHERE attempt_id=? AND processor_input_id='pi'",
                    String.class, winner.attemptId())).isEqualTo("input");
        }
        assertCounts(1);
    }

    @Test void skipsBusyDeviceAndReservesNextCandidate() throws Exception {
        var device=new Candidate("busy","GPU",8192L);
        jdbc.update("INSERT INTO gpu_device(gpu_uuid,gpu_name,total_mib,status) VALUES('busy','GPU',8192,'ACTIVE')");
        when(discovery.devices()).thenReturn(List.of(device,new Candidate("g2","GPU",8192L)));
        try(var other=source.getConnection();var lock=other.createStatement()) {
            other.setAutoCommit(false);
            try {
                lock.execute("SELECT * FROM gpu_device WHERE gpu_uuid='busy' FOR UPDATE");
                assertThat(reserve().gpuUuid()).isEqualTo("g2");
                verify(dao,times(1)).lockAvailable(anyList());
                verify(dao,times(1)).unreleasedLeases("g2");
                verify(dao,never()).unreleasedLeases("busy");
            } finally {
                other.rollback();
            }
        }
    }

    @Test void rollsBackClaimAttemptInputsAndLeaseTogether() {
        doAnswer(i -> {
            i.callRealMethod();
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM processor_attempt_input", Integer.class)).isOne();
            throw new IllegalStateException("injected failure after lease insert");
        }).when(dao).insertLease(any());
        assertThatThrownBy(() -> reserve("r1", "p1", "a1"))
                .isInstanceOf(IllegalStateException.class).hasMessage("injected failure after lease insert");
        assertCounts(0);
    }

    @Test void reservationDeadlineUsesTimeAfterDeviceLock() {
        jdbc.update("UPDATE processor_run SET waiting_deadline_at=NULL WHERE processor_run_id='p1'");
        var lockedAt = new AtomicReference<OffsetDateTime>();
        doAnswer(i -> {
            var device = i.callRealMethod();
            Thread.sleep(100);
            lockedAt.set(OffsetDateTime.now().truncatedTo(ChronoUnit.MILLIS));
            return device;
        }).when(dao).lockAvailable(anyList());
        var lease = reserve("r1", "p1", "a1").orElseThrow();
        assertThat(lease.reservationDeadlineAt()).isAfterOrEqualTo(lockedAt.get().plus(settings.reservationTimeout()));
    }

    private Lease reserve() {
        return reserve("r1", "p1", "a1").orElseThrow();
    }

    @Test void expiredWaitFailsBeforeDiscovery() {
        jdbc.update("UPDATE processor_run SET waiting_deadline_at=? WHERE processor_run_id='p1'", dao.now().minusSeconds(1));
        assertThat(reserve("r1", "p1", "a1")).isEmpty();
        verifyNoInteractions(discovery);
        assertThat(runs.processors("r1").getFirst().status()).isEqualTo("FAILED");
        assertThat(runs.attempts("r1")).isEmpty();
    }

    @Test void unavailableDevicesPreserveOriginalWait() {
        when(discovery.devices()).thenReturn(List.of());
        assertThat(reserve("r1", "p1", "a1")).isEmpty();
        verify(discovery).devices();
        assertCounts(0);
    }

    @Test void preparesOutsideTransactionAndApprovesOnlyOneStart() throws IOException {
        doAnswer(i -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            assertThat(dao.leaseForAttempt("a1").state()).isEqualTo("STARTING");
            return null;
        }).when(preparation).prepare(any(), any(), any(), any());
        var reserved = reserve();
        var starting = execution.prepare("r1", "p1", reserved).orElseThrow();
        assertThat(starting.preparationDeadlineAt()).isAfter(starting.startingAt());
        assertThat(execution.prepare("r1", "p1", reserved)).isEmpty();
        verify(preparation).prepare(any(), any(), any(), any());
        var approved = execution.authorizeStart("r1", "p1", starting).orElseThrow();
        assertThat(execution.authorizeStart("r1", "p1", starting)).isEmpty();
        assertThat(dao.leaseForAttempt("a1").state()).isEqualTo("RUNNING");
        var gpu = runs.attempts("r1").getFirst().gpu();
        assertThat(gpu).isEqualTo(approved.gpu());
        assertThat(UUID.fromString(gpu.executionGroupId()).toString()).isEqualTo(gpu.executionGroupId());
        assertThat(gpu.executionDeadlineAt()).isAfter(gpu.preparedAt());
        assertThat(gpu.processId()).isNull();
    }

    @Test void expiredReservationReturnsToOriginalWaitWithoutCopyingInputs() {
        var reserved = reserve();
        jdbc.update("UPDATE gpu_lease SET reservation_deadline_at=? WHERE attempt_id='a1'", dao.now().minusSeconds(1));
        assertThat(execution.prepare("r1", "p1", reserved)).isEmpty();
        verifyNoInteractions(preparation);
        assertReleased("FAILED", "WAITING");
        assertThat(runs.processors("r1").getFirst().waitingDeadlineAt()).isEqualTo(deadline);
    }

    @Test void refusesStartExactlyAtStoredPreparationDeadline() {
        var starting = execution.prepare("r1", "p1", reserve()).orElseThrow();
        var cutoff = dao.now().minusSeconds(1);
        jdbc.update("UPDATE gpu_lease SET preparation_deadline_at=? WHERE attempt_id='a1'", cutoff);
        doReturn(cutoff).when(dao).now();
        assertThat(execution.authorizeStart("r1", "p1", starting)).isEmpty();
        assertReleased("TIMED_OUT", "FAILED");
    }

    @Test void inputCopyFailureReleasesWithoutRetry() throws IOException {
        doThrow(new IOException("input unavailable")).when(preparation).prepare(any(), any(), any(), any());
        assertThat(execution.prepare("r1", "p1", reserve())).isEmpty();
        assertReleased("FAILED", "FAILED");
        assertThat(dao.leaseForAttempt("a1").reason()).isEqualTo("INPUT_IO_ERROR");
        assertThat(runs.attempts("r1").getFirst().error()).isEqualTo("입력 파일에 접근할 권한이 없습니다.");
    }

    private com.imageaiplatform.stage.domain.DockerClient.Target unstartedDockerAttempt() {
        jdbc.update("UPDATE stage_run SET execution_mode='DOCKER' WHERE run_id='r1'");
        try {
            var starting=execution.prepare("r1","p1",reserve()).orElseThrow();
            var target=new com.imageaiplatform.stage.domain.DockerClient.Target("a1","name","daemon","image",null,starting.leaseId());
            dockerStore.name(target);
            assertThat(execution.recoverUnstarted("r1","p1",starting)).isTrue();
            assertThat(dao.leaseForAttempt("a1").state()).isEqualTo("RELEASED");
            return target;
        } finally { jdbc.update("UPDATE stage_run SET execution_mode='NATIVE' WHERE run_id='r1'"); }
    }

    @Test void dockerNamedButNeverStartedCanRecoverAndConfirmAbsence() {
        var target=unstartedDockerAttempt();
        var absent=new com.imageaiplatform.stage.domain.DockerClient.Container(null,"absent");
        when(docker.inspect(target)).thenReturn(absent);
        assertThat(dockerService.sweep("host")).isOne();
        assertThat(dockerService.sweep("host")).isZero();
        verify(docker).inspect(target);
        verify(dockerStore,never()).job(anyString());
        verify(dockerStore).lockJob("a1");
        assertThat(dockerStore.job("a1").count()).isOne();
        // 24시간 경계를 넘으면 직전 확인에서 30분이 지나지 않았어도 최종 부재를 확인한다.
        var now=dao.now();
        jdbc.update("UPDATE processor_attempt SET container_absent_since=?,container_last_checked_at=?,container_absence_count=2 WHERE attempt_id='a1'",
                now.minusHours(24).minusSeconds(20),now.minusMinutes(1));
        assertThat(dockerService.sweep("host")).isOne();
        verify(docker,times(3)).inspect(target);
        assertThat(dockerStore.job("a1").reason()).isEqualTo("ABSENT_CONFIRMED");
        assertThat(jdbc.queryForObject("SELECT container_deleted_at IS NULL FROM processor_attempt WHERE attempt_id='a1'",Boolean.class)).isTrue();
        when(docker.managed()).thenReturn(List.of("other","name"));
        when(docker.inspect(target)).thenReturn(new com.imageaiplatform.stage.domain.DockerClient.Container("late","created"));
        assertThat(dockerService.sweep("host")).isOne();
        assertThat(dockerStore.job("a1").reason()).isNull();
        assertThat(dockerStore.job("a1").target().id()).isEqualTo("late");
        assertThat(dao.leaseForAttempt("a1").state()).isEqualTo("RELEASED");
    }

    @ParameterizedTest
    @CsvSource({"35,5", "180,30", "1200,300", "21600,1800"})
    void missingContainersAreSelectedOnlyWhenDue(int elapsedSeconds,int intervalSeconds) {
        var target=unstartedDockerAttempt();
        var now=dao.now();
        jdbc.update("UPDATE processor_attempt SET container_absent_since=?,container_last_checked_at=?,container_absence_count=3 WHERE attempt_id='a1'",
                now.minusSeconds(elapsedSeconds),now.minusSeconds(intervalSeconds/2));
        assertThat(dockerService.sweep("host")).isZero();
        verifyNoInteractions(docker);
        verify(dockerStore,never()).lockJob(anyString());
        assertThat(dockerStore.job("a1").count()).isEqualTo(3);

        jdbc.update("UPDATE processor_attempt SET container_last_checked_at=? WHERE attempt_id='a1'",now.minusSeconds(intervalSeconds));
        when(docker.inspect(target)).thenReturn(new com.imageaiplatform.stage.domain.DockerClient.Container(null,"absent"));
        assertThat(dockerService.sweep("host")).isOne();
        verify(docker).inspect(target);
        assertThat(dockerStore.job("a1").count()).isEqualTo(4);
        assertThat(dockerStore.job("a1").reason()).isNull();
    }

    @Test void staleAbsenceDoesNotOverwriteAnotherSchedulersObservation() {
        var target=unstartedDockerAttempt();
        var checked=dao.now().truncatedTo(ChronoUnit.MICROS);
        when(docker.inspect(target)).thenAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            // 목록을 가져온 뒤 Docker가 응답하기 전에 다른 JVM이 같은 시도의 관찰을 기록했다.
            jdbc.update("UPDATE processor_attempt SET container_absent_since=?,container_last_checked_at=?,container_absence_count=1 WHERE attempt_id='a1'",
                    checked,checked);
            return new com.imageaiplatform.stage.domain.DockerClient.Container(null,"absent");
        });
        assertThat(dockerService.sweep("host")).isOne();
        verify(dockerStore).lockJob("a1");
        verify(dockerStore,never()).observe(anyString(),any(),any(),anyInt());
        assertThat(dockerStore.job("a1").checked()).isEqualTo(checked);
    }

    @Test void terminationIntentKeepsRunningUntilStopped() {
        var starting=execution.prepare("r1","p1",reserve()).orElseThrow();
        execution.authorizeStart("r1","p1",starting).orElseThrow();
        jdbc.update("UPDATE processor_attempt SET execution_deadline_at=? WHERE attempt_id='a1'",dao.now().minusSeconds(1));
        var stoppedAt=dao.now();
        when(evidence.inspect(any(),any(),anyString(),any())).thenReturn(
                new GpuExecutionEvidence.Decision(false,false,true,null,"EXECUTION_ACTIVE"),
                new GpuExecutionEvidence.Decision(true,false,true,stoppedAt,"EXECUTION_TIMEOUT"));
        assertThat(completion.reconcile("r1",dao.lockAttempt("a1"))).isEqualTo(GpuCompletionService.Outcome.PENDING);
        assertThat(dao.leaseForAttempt("a1").state()).isEqualTo("RUNNING");
        var saved=dao.lockAttempt("a1");
        assertThat(saved.gpu().terminationRequestedAt()).isNotNull();
        assertThat(completion.reconcile("r1",saved)).isEqualTo(GpuCompletionService.Outcome.FAILED);
        assertThat(dao.leaseForAttempt("a1").state()).isEqualTo("RELEASED");
        assertThat(dao.lockAttempt("a1").gpu().terminationRequestedAt()).isEqualTo(saved.gpu().terminationRequestedAt());
    }

    @Test void revokedPermissionAfterPreparationPreventsStart() {
        var starting = execution.prepare("r1", "p1", reserve()).orElseThrow();
        doThrow(new AccessDeniedException("read revoked")).when(access).check("owner", "w");
        assertThat(execution.authorizeStart("r1", "p1", starting)).isEmpty();
        assertReleased("FAILED", "FAILED");
        assertThat(dao.leaseForAttempt("a1").reason()).isEqualTo("PERMISSION_DENIED");
    }

    @Test void releasesOnlyOnceAndLeavesSuccessfulOutputForFinalization() {
        var starting=execution.prepare("r1","p1",reserve()).orElseThrow();
        var running=execution.authorizeStart("r1","p1",starting).orElseThrow();
        var finished=dao.now();
        when(evidence.inspect(any(),any(),anyString(),any())).thenReturn(
                new GpuExecutionEvidence.Decision(true,true,false,finished,"SUCCEEDED"));
        assertThat(completion.reconcile("r1",running)).isEqualTo(GpuCompletionService.Outcome.FINALIZING);
        assertThat(completion.reconcile("r1",running)).isEqualTo(GpuCompletionService.Outcome.PENDING);
        assertThat(dao.leaseForAttempt("a1").state()).isEqualTo("RELEASED");
        assertThat(runs.attempts("r1").getFirst().status()).isEqualTo("FINALIZING");
        assertThat(runs.processors("r1").getFirst().status()).isEqualTo("FINALIZING");
    }

    @Test void recoversUnstartedAttemptWithoutReusingItsLease() {
        var starting=execution.prepare("r1","p1",reserve()).orElseThrow();
        assertThat(execution.recoverUnstarted("r1","p1",starting)).isTrue();
        assertThat(execution.authorizeStart("r1","p1",starting)).isEmpty();
        assertReleased("FAILED","WAITING");
        assertThat(runs.processors("r1").getFirst().waitingDeadlineAt()).isEqualTo(deadline);
        assertThat(reserve("r1","p1","a2")).isPresent();
        assertThat(runs.attempts("r1")).hasSize(2);
    }

    private void assertReleased(String attemptStatus, String processorStatus) {
        var lease = dao.leaseForAttempt("a1");
        assertThat(lease.state()).isEqualTo("RELEASED");
        assertThat(lease.releasedAt()).isNotNull();
        var attempt = runs.attempts("r1").getFirst();
        assertThat(attempt.status()).isEqualTo(attemptStatus);
        assertThat(attempt.gpu().executionGroupId()).isNull();
        assertThat(runs.processors("r1").getFirst().status()).isEqualTo(processorStatus);
    }

    private void assertCounts(int approved) {
        for (var table : List.of("processor_attempt", "processor_attempt_input", "gpu_lease")) {
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class)).as(table).isEqualTo(approved);
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM processor_run WHERE status='RUNNING'", Integer.class)).isEqualTo(approved);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM processor_run WHERE status='WAITING' AND waiting_deadline_at=?",
                Integer.class, deadline)).isEqualTo(2 - approved);
    }
}
