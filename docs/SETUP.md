# 개발 환경

## Android Studio

- JDK 17, compile/target SDK 36, min SDK 26
- Kotlin 2.0.21, Gradle 8.13, AGP 8.11.2
- 저장소 루트를 열고 Gradle JDK를 17로 지정합니다.
- `local.properties`는 각 PC의 Android SDK 경로이며 Git에 올리지 않습니다.
- Debug 패키지는 `com.moa.schedulehub.starter`입니다. 기존 데모 앱과 데이터를 덮어쓰지 않습니다.

## 모델 준비

대용량 모델은 Git에서 제외합니다. 모델 묶음은 아래 구조로 준비합니다. `config/model-assets.json`에 크기·SHA256이 기록되어 있습니다.

```text
모델 묶음/
  bundled-model/models/gemma3-1b-it-int4.task
  bundled-ocr/ocr/
    det/inference.onnx, inference.yml
    rec/inference.onnx, inference.yml
    digits/inference.onnx, inference.yml
    LICENSE-PaddleOCR.txt, provenance.json
```

검증된 파일을 가지고 있는 폴더를 지정합니다. 기존 데모 프로젝트도 이 구조입니다.

```powershell
.\scripts\prepare-models.ps1 -SourceRoot '모델 묶음의 절대 경로'
.\gradlew.bat :app:assembleDebug '-Pschedulehub.requireModels=true'
```

파일을 이미 넣었다면 `prepare-models.ps1`만 실행해 해시를 확인합니다.
스크립트는 로그인·다운로드를 하지 않으며 다른 파일로 자동 교체하지 않습니다.
팀원은 팀에서 보관한 모델 묶음을 받아야 합니다. Git clone만으로 전체 AI 모델이 준비되는 것은 아닙니다.

모델이 없는 Debug 빌드는 XML 작업과 단위시험용입니다. ML Kit 글자 인식은 포함되지만 PaddleOCR 보조 인식과 Gemma 실행은 사용할 수 없습니다.
Release는 필수 모델이 없으면 빌드를 막습니다. 서명키는 포함하지 않았습니다.
Gemma 고지·약관과 OCR 라이선스는 배포 전에 확인하고 새 앱의 정보 화면에도 연결해야 합니다.

## 오프라인 범위

준비된 OCR/LLM은 기기에서 실행합니다. 앱의 인터넷 권한은 제거했습니다.
ML Kit Document Scanner는 Google Play 서비스 모듈이라 첫 준비에는 네트워크가 필요할 수 있습니다. 별도 설치 앱은 아닙니다.
스캐너를 사용할 수 없어도 이미지 선택·텍스트·첨부 입력은 별개로 연결할 수 있습니다.

## 검사

```powershell
.\gradlew.bat :core:model:test testDebugUnitTest :app:assembleDebug
```

외부 포스터 평가 파일이 필요한 일부 시험은 입력 환경변수가 없으면 생략됩니다.
단위시험 통과는 인식률이나 실기기 속도를 보장하지 않습니다. 초기 프로젝트는 화면 연결 전이므로 완성 앱 E2E 검사는 아직 할 수 없습니다.
