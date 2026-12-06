# K8 N Active Sound Studio (Kia K8 1.6T Hybrid · GL3HEV)

[English](README.en.md) · [최신 릴리스 다운로드 (v0.11.0-k8hev)](https://github.com/dlatnqls0815-spec/K8-N-Active-Sound-Studio/releases/tag/v0.11.0-k8hev) · [연동 대시보드: K8 N Performance Dash](https://github.com/dlatnqls0815-spec/K8-N-Performance-Dash)

> **원본 프로젝트 출처:** 이 저장소는 [L3V3L-Z3R0/N-Active-Sound-Studio](https://github.com/L3V3L-Z3R0/N-Active-Sound-Studio) (더 뉴 그랜저 IGPE 3.0 LPI용)를 공식 포크하여 **기아 K8 1.6T 하이브리드(GL3HEV, Gen5W V039)** 지원을 추가한 버전입니다. 원저작자(L3V3L-Z3R0)의 그랜저 IGPE 프로필을 그대로 유지하면서 `K8Gl3HevV039` 프로필과 Gen3 CAN-FD + 6단 가상 RPM 입력 파이프라인을 추가했습니다.

---

## K8 1.6T 하이브리드 포팅 핵심 내용 (`v0.11.0-k8hev`)

하이브리드 차량은 EV 전기 주행 구간에서 엔진이 꺼져 실측 RPM이 `0`으로 떨어지기 때문에, 일반 내연기관 방식 그대로는 배기음이 끊깁니다. 이 포팅 버전은 **K8 6단 자동변속기(`A6MF2H-2`) 기어비와 차속·페달 기반 6단 가상 RPM**을 연속 계산해 사운드 엔진에 공급합니다.

| 항목 | K8 1.6T 하이브리드 구현 (`K8Gl3HevV039` / `K8Gl3HevInput`) |
| --- | --- |
| 대상 차량 / 품번 | 기아 K8 1.6T 하이브리드 (GL3HEV), 품번 `96560N0000`, `wp_daudioplus_gl3hev_kr` |
| 대상 펌웨어 | `GL3HEV.KOR.0000.V039.001.260902` (7개 순정 프레임워크·`hscand` SHA-256 검증) |
| 구동 방식 / 변속기 | `Powertrain.HEV`, 실제 6단 / 모델 6단 (`A6MF2H-2` 기어비 `{4.639, 2.826, 1.841, 1.386, 1.000, 0.772}`, 종감속 `3.648`) |
| CAN 수신 | Gen3 CAN-FD (`hscan_mux` `micomFunctionFD` 배치 디코더: `0x0063` 10비트 페달, `0x0044` CLU 차속, `0x007d` 브레이크 압력, `0x00c4` 기어 셀렉터, `0x0066` 냉각수) + `BCM.getSpeed_KMHUnit() / 2.0` 보조 |
| EV 구간 사운드 연속성 | 전기 주행(실측 RPM 0)에서도 6단 가상 RPM으로 사운드 엔진을 끊김 없이 구동, 엔진 시동·정지 전환 시에도 자연스럽게 이어짐 |
| 오디오 출력 / 성능 | `VehicleAudioOutput.OEM_MIX_V039` (순정 내비 안내음 믹싱 경로), `VehiclePerformance.STANDARD` |
| 대시보드 연동 | [K8 N Performance Dash (`v1.1.0-k8hev`)](https://github.com/dlatnqls0815-spec/K8-N-Performance-Dash)와 동일 인증서로 서명 → 대시보드 하단 스위치로 사운드 ON/OFF 및 바로가기 지원 |

---

## 설치 방법 (K8 1.6T 하이브리드 · NEMESIS)

> **참고:** 공개 저장소 릴리스에는 오픈 소스 빌드 스크립트(`demo/generate.py`)가 합성한 기본 데모 음원팩(**Studio Coupe 01**, 6개 음원)이 포함되어 있습니다. 별도의 600종 상용/외부 카탈로그 음원은 포함되어 있지 않습니다.

### 1. 음원팩 및 화면 데이터팩 배치
[릴리스 페이지](https://github.com/dlatnqls0815-spec/K8-N-Active-Sound-Studio/releases/tag/v0.11.0-k8hev)에서 아래 두 파일을 내려받아 차량 내장 저장소(`/storage/upgrade/active-sound/packs/`) 또는 USB(`/storage/usb0/ActiveSound/packs/`)에 복사합니다.
- `studio-assets-b4c9dcd6c797c4e8.zip`
- `studio-demo-a16d8c07ff8299dc.aspack`

ADB 예시:
```sh
adb shell "mkdir -p /storage/upgrade/active-sound/packs && chmod 755 /storage/upgrade/active-sound /storage/upgrade/active-sound/packs"
adb push studio-assets-b4c9dcd6c797c4e8.zip /storage/upgrade/active-sound/packs/
adb push studio-demo-a16d8c07ff8299dc.aspack /storage/upgrade/active-sound/packs/
adb shell "chmod 644 /storage/upgrade/active-sound/packs/studio-assets-b4c9dcd6c797c4e8.zip /storage/upgrade/active-sound/packs/studio-demo-a16d8c07ff8299dc.aspack"
```

### 2. NEMESIS 패키지 설치
K8 Gen5W는 일반 `adb install` 시 순정 서명 검사를 통과하지 못하므로 **NEMESIS 패키지**(`K8-N-Active-Sound-Studio-0.11.0-k8hev-Nemesis.zip`)로 설치합니다.
- **USB + NEMESIS Manager:** ZIP을 USB로 복사해 주차 상태에서 설치
- **ADB (`nemesis install`):**
  ```sh
  adb push K8-N-Active-Sound-Studio-0.11.0-k8hev-Nemesis.zip /data/local/tmp/
  adb shell nemesis install /data/local/tmp/K8-N-Active-Sound-Studio-0.11.0-k8hev-Nemesis.zip
  adb shell rm -f /data/local/tmp/K8-N-Active-Sound-Studio-0.11.0-k8hev-Nemesis.zip
  ```

### 3. N Performance Dash 연동 시
- **N Active Sound Studio를 먼저 설치**한 뒤 [K8 N Performance Dash](https://github.com/dlatnqls0815-spec/K8-N-Performance-Dash/releases/tag/v1.1.0-k8hev)를 설치하면 대시보드 하단 스위치에서 바로 사운드를 켜고 끌 수 있습니다.
- 주차 중(P/N, 차속 0)에는 앱 안의 **REV 모드**로 스피커 출력을 먼저 점검한 뒤 주행 테스트하세요.

---

## 검증 현황 (정직한 기록)

- **PC 자동 검증 완료:**
  - `python3 tests/check_runtime.py` (`k8Gl3HevProfile()` EV 6단 가상 RPM + Gen3 CAN-FD 테스트 포함) 통과
  - `python3 -m unittest discover -s demo` 통과
  - Windows NDK r25c(`ld.lld.exe`) + UTF-8 javac 빌드 및 `apksigner` v1+v2 서명 검증 통과
- **실차 설치 및 앱 권한 검증 완료 (`GL3HEV.KOR.0000.V039.001.260902`):**
  - `nemesis install` 정상 설치 (`compat=full`, `com.grandeur5w.activesound`, `versionCode=63`)
  - 실제 앱 UID(`u0_a211`)에서 `PackVerificationService` 실행 → `success=true`, `verified=true`, `catalogReady=true`, `entryCount=6` 확인 (K8 플랫폼 프로필 일치 + 화면/음원팩 SHA-256 무결성 검증 완료)
- **실차 오디오·주행 확인 예정:**
  - 정차 REV 모드 스피커 출력, 순정 내비 안내음 믹싱 복귀, EV ↔ 엔진 전환 시 가상 RPM 사운드 감각 확인은 실차 정차·주행 테스트 후 추가 튜닝 예정입니다.

---

## 소스에서 빌드하기

Python 3.9+, JDK 17+, Android SDK Platform 19, Build-Tools(`aapt2`, `d8`), Android NDK r25c가 필요합니다.

```sh
python3 tests/check_runtime.py
python3 -m unittest discover -s demo
python3 build.py
```

빌드 결과물 `build/Studio-unsigned.apk`와 `build/packs/`의 두 팩 파일이 생성됩니다. 자체 카탈로그를 쓰려면 `--assets ./owner-inputs/assets` 옵션을 사용하세요.

---

## 원본 프로젝트 기능 안내 (L3V3L-Z3R0)

- **엔진음·배기음 개별 조절 및 15개 프리셋 저장**, 실내음/실외음 비율 전환
- **10종 효과음** (카탈로그 음원 보유 시): 터보 회전음, 블로오프, 백파이어, 팝앤뱅/감속 버블링, 안티랙, 변속 크랙, 변속기 와인, 슈퍼차저, 리미터, EV 모터·후진음
- **주차 중 REV 모드**: P/N 정차 상태에서 680 RPM 공회전 및 가상 가속/감속 사운드 미리 듣기
- 차량 기여 구조 및 아키텍처 상세는 [CONTRIBUTING.md](CONTRIBUTING.md)를 참고하세요.
