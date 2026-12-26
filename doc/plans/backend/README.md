# 백엔드 단계 설계 문서

## 기존 UI 모듈 철거 — 2026-11-09

[ADR-027](../../decisions/ADR-027-remove-ui-module.md)에 따라 기존 화면·메뉴 API, 서비스·DAO·도메인·매퍼와 프런트 동적 내비게이션을 제거했습니다. 아래 기존 UI 구현·검증 내용은 과거 이력이며 현재 제공 기능이 아닙니다. 로그인·세션·로그아웃과 공통 레이아웃은 유지합니다. 새 메뉴 구현은 별도 작업이며 URL은 React 코드에서, 숨김은 메뉴 렌더링에서 관리합니다.

백엔드 관련 단계 설계는 `doc/plans/backend/`에서 관리합니다. 전체 상태와 집계는 [개발 진척도 현황판](../README.md#개발-진척도-현황판)을 기준으로 합니다. 기존 단계 번호는 유지합니다.

## 문서 목록

- [Docker 기반 Python 플러그인 실행환경](docker-plugin-runtime.md) · 이미지 경로 및 실행 그룹 정책 채택, 미구현
- [GPU 임대 및 실행 복구 구현 계획과 인수인계](../gpu-execution-implementation-plan.md) · 작업 순서, 검증과 재개 기록

- [후속 스테이지 중복 실행 방지](pipeline-stage-dispatch.md) · 입력 준비와 실패 전파 채택, 상위 실행 스키마 검토 중

- [DB 기반 GPU 메모리 임대](gpu-lease-design.md)에서 GPU별 단일 임대, JVM 종료 후 Python 실행 유지와 스케줄러 완료 처리를 다룹니다.

- [실행 파이프라인 설계 데이터 모델링](../execution-pipeline-data-modeling.md): 아티팩트·파일 테이블과 내부 서비스 구현. 스테이지·입출력·실행·프로비넌스는 설계 제안

- [애플리케이션 설정](stage-application-settings.md)
- [1단계: 백엔드 프레임워크와 데이터 기반](stage-01-backend-foundation.md)
- [2단계: 인증과 권한](stage-02-authentication.md)
- [3단계: 데이터셋과 메타데이터](stage-03-datasets.md)
- [4단계: 이미지 수집과 업로드](stage-04-ingestion-upload.md)
- [5단계: 이미지 전처리](stage-05-preprocessing.md)
- [6단계: 레이블링](stage-06-labeling.md)
- [7단계: 클러스터링](stage-07-clustering.md)
- [8단계: 사용자 플러그인 이미지 처리](stage-08-plugin-processing.md)
