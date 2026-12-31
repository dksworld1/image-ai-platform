# 이미지 분류 학습·모델 선택·추론 결과·평가

- 종류: 승인된 과제 1~4의 구현·검증 기록
- 승인 상태: 사용자 구현 지시
- 구현 상태: 프런트·백엔드·Python 모듈 및 실제 데이터 검증 완료
- 기준일: 2027-01-01
- 결정: [ADR-069](../../decisions/ADR-069-image-classification-workflow.md)

## 완료 범위

| 과제 | 구현 |
|---|---|
| 1. 실제 학습·추론 | image-classification-train-v1 / infer-v1 모듈, local 공개 스테이지, CPU 로지스틱 회귀와 JSON 모델 |
| 2. 모델 목록·선택 | /models 메뉴, 이름·학습 데이터/스테이지·생성 시각, 모델 상세의 클래스·전처리·검증 지표, 추론 포트의 학습 모델 선택 |
| 3. 이미지별 결과 | 추론 잡 목록→상세→추론 결과 탭. 이미지/클래스/신뢰도/상태/오류, 검색·클래스/상태 필터, 행 클릭 상세 모달·원본·클래스별 점수·이전/다음 |
| 4. 평가 | image-classification-evaluate-v1 모듈과 스테이지, 연관 라벨 선택/접수 시 복사, 정확도·macro 정밀도/재현율/F1·혼동행렬 표시 |

학습 상세에도 모델의 검증 지표를 표시한다. 추론 상세의 실행 정보 탭은 입력 연결·산출물 다운로드·로그를 유지한다. 목록을 모달로 대체하지 않으며 모달을 닫아도 목록 필터와 위치를 유지한다. 이미지 확대/점수 확인은 목록과 동시에 볼 필요가 있어 모달을 사용하고 창 크기 안에서 제한한다. 혼동행렬은 클래스 축의 수치 표로 제공하며 일반 목록과 구분한다.

## Python 모듈과 포트

| 모듈·codeRef | 입력 | 출력 |
|---|---|---|
| local/image-classification-train-v1 | images, labels | model/model.json, metrics/metrics.json |
| local/image-classification-infer-v1 | images, model | predictions/predictions.json |
| local/image-classification-evaluate-v1 | predictions, labels, model | metrics/metrics.json |

각 모듈은 최상위 manifest.yaml과 processor.py를 갖고 공통 Python 실행 계약 2의 run(inputs, parameters=..., work_directory=...)를 사용한다. DB runtimeRef가 실행 환경을 결정한다. local 공통 공간 두 개에 명시적 seed로 등록하며 운영에 자동 등록하지 않는다.

### 로컬 Docker 실행 환경 검증

[로컬 이미지 매핑과 V67 이관](../../operations/deployment.md#이미지-분류-학습추론평가)을 적용한 뒤 기존 추론 실행 ID를 유지한 채 복구 스케줄러가 첫 스테이지를 접수했다. Docker에서 이미지 300건의 예측이 모두 성공한 것을 결과 파일에서 확인했다. 별도 회귀 테스트의 독립 표본 100건으로 평가 플러그인을 scikit-learn 이미지에서 직접 실행해 네이티브 결과와 정확도 및 혼동행렬이 같은지 확인했다. 평가 정확도는 0.82였다.

학습의 기본값은 image_size=16, validation_fraction=0.2, random_seed=42, regularization_c=1.0이다. Pillow EXIF 방향 보정→회색조→BILINEAR 크기 변경→0~1 정규화를 적용한다. 이미지마다 정확히 한 라벨, 2개 이상의 클래스, 클래스별 3장 이상이 필요하며 실제 층화 분할에 충분한 표본 수도 필요하다. 중복 이미지 바이트는 거부한다. 모델은 fit 분할에만 학습하며 검증 분할로 재학습하지 않는다.

모델 형식은 image-classifier/1이다. classes, preprocessing, coefficients, intercepts, training(원본 데이터셋/버전·라벨·seed·학습/검증 경로/체크섬·라이브러리 버전), metrics를 저장한다. 추론의 클래스 순서는 모델을 따른다. softmax 확률은 모델의 예측 점수이며 별도 보정된 확률을 보장하지 않는다.

## 예측·평가 규약

predictions.json은 schemaVersion=1, task=image-classification, imagePort=images, modelChecksum, classes, images를 가진다. 각 이미지에는 imagePath(원본 상대경로), checksum(SHA-256), status(SUCCEEDED/FAILED), predictedClass, confidence(0~1), scores[{label,confidence}], error가 있다. 개별 이미지 디코딩 실패는 행에 기록하며 나머지 이미지를 처리한다. 프로세스 성공과 모든 이미지 성공은 구분한다.

기본 스테이지는 외부 이미지 포트 이름을 images로 유지한다. 사용자 정의 스테이지에서 결과 포트 규약을 바꾸면 imagePort가 실제 외부 입력 이름을 가리키도록 해당 플러그인도 맞춰야 한다. 출력 아티팩트는 image-classification-predictions / 1 스키마를 선언한다.

labels.json에는 이미지별 SHA-256이 추가된다. 기존 필드는 유지하고 CSV 열은 변경하지 않는다. 학습/평가가 같은 LabelArtifactService를 사용하며 덮어쓰기 가능한 원본 라벨 대신 접수 시의 AVAILABLE 스냅샷을 사용한다.

평가는 모델과 예측의 체크섬·클래스 순서, 이미지와 정답 스냅샷의 체크섬, 정답의 단일 라벨, 예측 성공을 확인한다. 평가용 예측이 모델의 학습/검증 바이트를 포함하면 거부한다. 체크섬은 동일 바이트 유출을 검출하며 같은 이미지의 다른 인코딩/증강/동일 촬영 대상까지 자동 구분하지 않는다. 이런 누출 방지는 데이터 준비 단계에서 별도로 관리해야 한다.

metrics.json의 스키마는 classification-metrics / 1이며 split=validation 또는 test, sampleCount, classes, accuracy, precisionMacro, recallMacro, f1Macro, confusionMatrix를 가진다. 행은 정답, 열은 예측이다. 일반 추론에 정답 라벨을 요구하지 않는다.

## 조회·권한·저장

모델 목록은 model_training_run→stage_run_output→stage_output(model)→artifact의 조회 결과다. 별도 모델 테이블을 추가하지 않았다. 모델 이름은 학습 이름이며 별도 이름 편집/모델 업로드는 이번 범위가 아니다. 메타데이터 API는 계수나 학습 파일 전체 목록을 UI로 보내지 않는다.

결과는 완료된 아티팩트에서 읽고 원본 상대경로를 접수 당시 입력 버전에 매핑한다. 이미지 조회는 잡의 결과에 실제 연결된 이미지 ID만 허용한다. 별도 서버 경로를 받지 않으며 기존 공간 멤버십·데이터셋/아티팩트 읽기 권한을 유지한다. 원본 미매핑·권한 부족·파일 유실은 모달에서 오류로 표시한다. 화면 JSON 조회는 5MB 이하로 제한하며 더 큰 결과의 페이지 분할 조회는 후속이다.

박스/마스크 렌더링, 자동 라벨 확정, 실행 중 부분 결과, 취소/복구/GPU 스케줄링은 추가하지 않았다. 단일 라벨 분류의 첫 구현이며 모든 이미지 문제에 적합한 정확도를 보장하지 않는다.

## 실제 테스트 이미지 수집

- 데이터: UCI Optical Recognition of Handwritten Digits.
- 저자: E. Alpaydin, C. Kaynak. DOI [10.24432/C50P49](https://doi.org/10.24432/C50P49).
- 출처/조건: [UCI 데이터셋 페이지](https://archive.ics.uci.edu/dataset/80/optical+recognition+of+handwritten+digits), CC BY 4.0. 2026-12-15 페이지의 라이선스 링크 확인.
- 내려받은 [원본 ZIP](https://archive.ics.uci.edu/static/public/80/optical+recognition+of+handwritten+digits.zip)의 SHA-256: 0d7b054fea010270e9b3f06411c654c5e59547732ad626381980baffe0a23fb0.
- 변환: 64개 0~16 특징값을 0~255의 8×8 회색조 PNG로 변환. 원본 optdigits.tra에서 클래스당 30장, optdigits.tes에서 클래스당 10장을 선택하고 두 분할 간 같은 픽셀을 제거.
- 결과: 학습 입력 300장(실제 fit 240, validation 60), 독립 test 100장. 수집 경로·라벨·체크섬·원본 해시는 backend/target/ml-digits/collection.json에 기록한다.
- 데이터 ZIP·PNG·실행 DB·생성 모델은 Git에 포함하지 않는다. 재수집 스크립트와 출처만 소스에 둔다.

## 검증 결과

- 실제 분류 Python 테스트 5개: 학습/재로딩/독립 평가, 이진 모델, 잘못된 모델·정답 내용·학습 이미지 재사용 거부, 손상 이미지 행 실패, 다중 라벨/중복 이미지 거부.
- 백엔드 관련 23개 통과: 실제 전체 API 흐름 1, 기존 학습 4, 추론 4, 실행 10, 매니페스트 4. 라벨 서비스 추출 정리 후 영향받는 전체 흐름 1·학습 4도 재실행해 통과.
- 프런트 학습 3·추론 4개 통과, TypeScript/Vite 빌드 성공.
- headless Chromium: 실제 이미지 400장 등록, 학습 이력/검증 지표, 모델 목록/선택, 추론 100행, 표 높이 제한, 이미지 클릭 모달·원본 로딩·이전/다음·필터 유지, 다운로드, 평가 라벨 선택, 독립 평가/재조회까지 통과.
- 검증 정확도 96.67%, macro F1 0.9646. 독립 테스트 정확도 **82.00%**, 정밀도(macro) 85.28%, 재현율(macro) 82.00%, F1(macro) **80.75%**. 이 수치는 수집한 소규모 숫자 표본의 결과다.

재현 명령과 서버 실행 설정은 [배포 문서](../../operations/deployment.md#이미지-분류-학습추론평가)를 따른다.
