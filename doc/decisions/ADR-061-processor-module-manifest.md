# ADR-061: 모듈 최상위 매니페스트 등록과 DB 실행 환경 우선

- 상태: 채택·구현
- 날짜: 2026-12-04
- 관련 기록: [ADR-059](ADR-059-stage-execution-engine.md), [프로세서 실행 설계](../plans/backend/python-plugin-stage-design.md)

## 맥락

사용자는 모듈 최상위에 매니페스트를 두고, 계열·표시 이름·버전을 구분하되 특정 버전마다 모듈 ID가 달라야 한다고 결정했습니다. 최종 매니페스트 형식 적용과 DB 실행 환경 정의 우선을 지시했습니다.

## 대안

- 실행마다 파일의 설정을 읽어 적용: 등록 후 파일 변경이 기존 스테이지에 영향을 줄 수 있습니다.
- 명시적 등록 때 파일을 DB에 저장: 버전 참조를 고정하고 실행 환경을 서버 정책으로 선택할 수 있습니다.

## 결정

최상위 manifest.yaml에 id·familyId·name·version과 실행 계약·포트·기본 매개변수를 둡니다. id는 버전별 고유 모듈 식별자, familyId는 계열 식별자입니다. DB의 processor_id·processor_version_id UUID와 구분하며 배포 버전 문자열과 내부 증가 번호도 분리합니다.

POST /api/processors/register는 서버에 배포·등록된 codeRef의 매니페스트를 명시적으로 읽어 같은 공간의 계열과 공개 버전을 한 트랜잭션으로 등록합니다. 공간 행 잠금으로 계열 생성·버전 번호 발급을 조율하고 중복 모듈 ID·계열 내 배포 버전은 거부합니다. 이미 공개한 버전은 덮어쓰지 않습니다. 기동 스캔·자동 동기화·임의 파일 업로드·서버 경로 입력은 추가하지 않습니다.

등록자는 DB에 저장할 runtimeRef를 명시해야 합니다. 매니페스트의 runtimeRef는 선택적 참고값이며 대체·우선 선택에 사용하지 않습니다. 실행은 기존 DB의 execution_type·entry_point·runtime_ref·contract_version을 따릅니다. 실제 Python 경로는 DB runtime_ref에 대응하는 서버 YAML 매핑에서 해석합니다. DB 실행 환경이 없거나 서버에 매핑되지 않으면 파일 값으로 자동 대체하지 않습니다.

V36은 processor.family_id, processor_version.module_id/module_version과 유일 제약을 추가합니다. 기존 자료는 NULL을 허용해 UUID·참조·실행 환경을 유지하며 새 등록에서는 필수로 기록합니다. 같은 모듈을 여러 공간에 등록할 수 있고 중복 검사는 공간 단위입니다. 계열의 표시 이름·설명은 새 등록 때 갱신할 수 있으나 기존 버전의 코드·포트·실행 환경은 변경하지 않습니다.

## 결과

파이썬 파일 계약과 실행기는 변경하지 않았습니다. 현재 등록은 PYTHON_SCRIPT·계약 1만 지원하며 JAVA_BUILTIN은 구현하지 않았습니다. 등록 권한 processor:catalog:register 및 활성 공간 소유자/ADMIN 범위를 요구합니다. local 파일 복사 예시에 manifest.yaml과 식별자를 연결했습니다. [API](../api/api.md#프로세서-매니페스트-등록--2026-12-04), [구현·검증](../plans/backend/python-plugin-stage-design.md#모듈-매니페스트-등록--2026-12-04)을 따릅니다.

후속 결정: [ADR-062](ADR-062-common-python-plugin-runner.md)에서 실행 계약은 2의 공통 실행기로 전환하고 파일 복사 샘플을 이미지 회전으로 교체했습니다. 이 기록의 등록·식별자·DB 환경 우선 원칙은 유지합니다.
