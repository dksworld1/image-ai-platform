-- H2 CURRENT_TIMESTAMP는 트랜잭션 시작 시각이다. 행 잠금 대기 이후 DB의 실제 시각을 읽는다.
CREATE ALIAS gpu_clock FOR 'java.time.Instant.now';
