# PaddleOCR Android SDK

- Upstream: https://github.com/PaddlePaddle/PaddleOCR
- Revision: `dab3fe35379033fdcb2d0e9572fac0b36c9a9ebf`
- Path: `deploy/ppocr-android/ppocr-sdk/src/main`
- Apache-2.0; LICENSE 및 각 파일의 저작권 표시를 유지한다.
- SDK 소스는 `src/` 아래에 보관한다. 빌드 설정을 일정모아의 Kotlin/AGP/JDK17 버전에 맞추고, 아래의 전처리·인식 세션 변경을 적용했다.
- 한국어 모델은 별도의 `bundled-ocr/` assets를 사용한다. 빌드 시 외부에서 자동 다운로드하지 않는다.
- 기본 앱 OCR 교체 여부는 별도 평가한다. SDK 도입 자체를 품질 검증 완료로 간주하지 않는다.
- 변경: `RecPreprocessor`의 채널 순서를 한국어 v5 `inference.yml`에 맞춰 BGR로 유지하고 최소 너비 320의 zero padding을 적용했다. v6 RGB 모델과 그대로 혼용하지 않는다.
- 변경: 예제의 QuickBird OpenCV 4.5.3은 API36 x86_64에서 `__lttf2` 로딩 오류가 발생해 공식 OpenCV 4.12.0 AAR로 교체했다.
- 변경: `ORTSessionManager.loadRecognition`으로 검출기를 다시 만들지 않고 숫자 교차검사용 영어 인식 세션만 초기화할 수 있게 했다.
- 변경: `PaddleOCR.recognizeLine` / `OCREngine.readLine`은 이미 로드한 한국어 인식 세션을 재사용한다. 검출된 한 줄의 여백 검증용이며 호출자는 전체 인식과 직렬화하고 bitmap 수명을 관리한다. 외부 모델이나 별도 세션을 추가하지 않는다.
