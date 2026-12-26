# Docker 이미지

## scikit-learn 파생 이미지

로컬 베이스 등록 후 저장소 루트에서 `./backend/script/docker/build-pytorch-sklearn.ps1`을 실행합니다. 기본 패키지 인덱스를 사용하며 Nexus 설정은 `-PipConfig C:\config\pip.conf`로 전달합니다. 기존 패키지 버전을 고정하고 설치 전후 pip check 결과가 달라지면 빌드를 중단합니다. 베이스의 ninja 1.11.1.1 플랫폼 경고는 유지됩니다.

## PyTorch 베이스

- `images.json`은 배포할 이미지 이름, 버전 및 검증한 로컬 이미지 ID의 목록입니다.
- 최초 준비 시 공식 베이스를 다운로드합니다.

```powershell
docker pull pytorch/pytorch:2.5.1-cuda12.4-cudnn9-runtime
./backend/script/docker/build-pytorch.ps1
```

빌드 스크립트는 로컬 베이스를 요구합니다. 빌드 후 이미지 ID가 목록과 다르면 배포 전에 GPU 검증 후 목록을 갱신합니다. 빌드 환경과 운영 이미지 ID는 같은 tar를 전달해 일치시킵니다.

```powershell
docker save -o pytorch.tar image-ai/pytorch:torch251-cu124-v1
docker load -i pytorch.tar
docker image inspect image-ai/pytorch:torch251-cu124-v1
```

운영 실행 시 `--pull=never`를 사용합니다. DB `runtime_ref`는 `pytorch:torch251-cu124-v1`, Spring 이미지 루트는 `image-ai`입니다. tar 파일은 저장소에 커밋하지 않습니다.
