# K8 N Active Sound Studio (Kia K8 Hybrid 6AT & Gasoline/LPi 8AT · GL3)

[English](README.en.md) · [최신 릴리스 다운로드 (v0.12.0-k8)](https://github.com/dlatnqls0815-spec/K8-N-Active-Sound-Studio/releases/tag/v0.12.0-k8) · [연동 대시보드: K8 N Performance Dash](https://github.com/dlatnqls0815-spec/K8-N-Performance-Dash)

> **원본 프로젝트 출처:** 이 저장소는 [L3V3L-Z3R0/N-Active-Sound-Studio](https://github.com/L3V3L-Z3R0/N-Active-Sound-Studio) (더 뉴 그랜저 IGPE 3.0 LPI용)를 공식 포크하여 **기아 K8 1.6T 하이브리드(6단)** 및 **기아 K8 가솔린/LPi(8단)** 지원을 추가한 버전입니다. 원저작자의 그랜저 IGPE 프로필을 그대로 유지하면서 두 K8 플랫폼(`K8Gl3HevV039`, `K8Gl3IceV039`)을 함께 등록했습니다.

---

## K8 지원 차종 및 입력 방식 (`v0.12.0-k8`)

하나의 앱이 헤드유닛 식별값을 자동 판별해 알맞은 Gen3 CAN-FD 어댑터로 동작합니다.

| 항목 | K8 1.6T 하이브리드 (`K8Gl3HevV039`) | K8 가솔린 2.5 / 3.5 · LPi (`K8Gl3IceV039`) |
| --- | --- | --- |
| 구동 방식 / 변속기 | `Powertrain.HEV`, 6단 (`A6MF2H-2`) | `Powertrain.ICE`, **8단 (`A8LF1` / `A8MF1`)** |
| 사운드 RPM 입력 | 속도 + 6단 기어비 + 페달 기반 **연속 가상 RPM** (EV 주행 중에도 배기음 유지) | **`EMS_01_10ms_3` (`0x0049`) 실측 엔진 RPM 직접 연동** (가상 RPM 미사용) |
| 기어 단수 연동 | 6단 모델링 (`D1–D6`) | **실측 RPM ÷ 차속 기반 8단 판별 (`D1–D8`)** (변속 크랙·팝앤뱅·터보 연동) |
| Gen3 CAN-FD 코드 | `0x0044` 차속 · `0x0063` RPM/페달 · `0x007d` 12비트 브레이크 · `0x00c4` 셀렉터 | `0x0029` 차속 · `0x0049` 실측 RPM · `0x004c` 10비트 페달 · `0x0070` 12비트 브레이크 · `0x00b3` 셀렉터 |
| 보조 Binder 폴백 | `BCM` 차속(`/2.0`), `ISystemService` 모드(`tx 49`), `tm_hscan_service` 셀렉터(`tx 120`) | `BCM` 차속(`/2.0`), `tm_hscan_service` 셀렉터(`tx 120`) |
| 오디오 출력 / 성능 | `VehicleAudioOutput.OEM_MIX_V039` (내비 안내음 믹싱), `VehiclePerformance.STANDARD` | 동일 |
| 대시보드 연동 | [K8 N Performance Dash (`v1.2.0-k8`)](https://github.com/dlatnqls0815-spec/K8-N-Performance-Dash)와 동일 인증서 서명 | 동일 |

---

## 설치 방법 (K8 Gen5W · NEMESIS + 데모 음원팩)

> **참고:** 공개 릴리스에는 오픈 소스 빌드 스크립트(`demo/generate.py`)가 합성한 기본 데모 음원팩(**Studio Coupe 01**, 6개 음원)이 첨부되어 있습니다.

### 방법 A. USB 꽂아서 한 번에 자동 설치 (가장 쉬움 · 추천)
1. [릴리스 페이지](https://github.com/dlatnqls0815-spec/K8-N-Active-Sound-Studio/releases/tag/v0.12.0-k8)에서 **`K8-N-Active-Sound-Studio-0.12.0-k8-USB-install.zip`**을 내려받습니다.
2. 압축을 **USB 최상위(루트)**에 그대로 풉니다 (`NEMESIS.data` + `packages/...` + **`ActiveSound/packs/` 데모 음원팩까지 자동 생성**).
3. 주차 상태에서 차량 USB에 꽂고 설치 팝업에서 **예**를 누릅니다. USB를 꽂아둔 상태에서 앱을 열면 데모 음원팩도 바로 인식됩니다.
   - *(구버전 위에 덮어쓸 때는 USB 최상위 `NEMESIS.data`의 `type=install`을 `type=update`로 바꾼 뒤 꽂으세요.)*

### 방법 B. 내장 저장소 배치 + ADB / NEMESIS Manager 직접 설치
1. 음원팩(`studio-assets-b4c9dcd6c797c4e8.zip`, `studio-demo-a16d8c07ff8299dc.aspack`)을 차량 내장 저장소(`/storage/upgrade/active-sound/packs/`)에 복사합니다:
```sh
adb shell "mkdir -p /storage/upgrade/active-sound/packs && chmod 755 /storage/upgrade/active-sound /storage/upgrade/active-sound/packs"
adb push studio-assets-b4c9dcd6c797c4e8.zip /storage/upgrade/active-sound/packs/
adb push studio-demo-a16d8c07ff8299dc.aspack /storage/upgrade/active-sound/packs/
adb shell "chmod 644 /storage/upgrade/active-sound/packs/studio-assets-b4c9dcd6c797c4e8.zip /storage/upgrade/active-sound/packs/studio-demo-a16d8c07ff8299dc.aspack"
```
2. **`K8-N-Active-Sound-Studio-0.12.0-k8-Nemesis.zip`**은 **압축을 풀지 말고 `.zip` 그대로** NEMESIS Manager 또는 ADB로 설치합니다 *(압축을 USB 최상위에 풀면 `Invalid package descriptor` 오류가 납니다)*:
```sh
adb push K8-N-Active-Sound-Studio-0.12.0-k8-Nemesis.zip /data/local/tmp/
adb shell nemesis install --update /data/local/tmp/K8-N-Active-Sound-Studio-0.12.0-k8-Nemesis.zip
adb shell rm -f /data/local/tmp/K8-N-Active-Sound-Studio-0.12.0-k8-Nemesis.zip
```
*(최초 설치 시 `--update` 제외)*

### 3. N Performance Dash 연동 시
- **N Active Sound Studio를 먼저 설치**한 뒤 [K8 N Performance Dash (`v1.2.0-k8`)](https://github.com/dlatnqls0815-spec/K8-N-Performance-Dash/releases/tag/v1.2.0-k8)를 설치하면 대시보드 하단 스위치로 바로 제어할 수 있습니다.
- 주차 중(P/N, 차속 0) 앱 안의 **REV 모드**로 스피커 출력을 먼저 점검한 뒤 주행 테스트하세요.

---

## 검증 현황 (정직한 기록)

- **PC 자동 검증 완료:**
  - `python3 tests/check_runtime.py` (`k8Gl3HevProfile()` 6AT EV 가상 RPM + `k8Gl3IceProfile()` 8AT 실측 RPM·D8/D3 변속·12비트 브레이크 포함) 통과
  - `python3 -m unittest discover -s demo` 통과
  - K8 가솔린 Gen3 CAN-FD 코드(`CanGEN3GeneralMessage` / `CanGEN3Csm`)는 실제 K8 순정 `com.infobank.odex` 역어셈블 결과와 대조 완료
  - Android 4.4.2(API 19) v1+v2 서명 및 에뮬레이터 업그레이드 설치 확인
- **실차 검증 현황:**
  - **K8 1.6T 하이브리드 (`GL3HEV` V039):** NEMESIS 설치 및 앱 UID 백그라운드 팩 무결성 검증(`success=true, verified=true, catalogReady=true, entryCount=6`) 완료 (정차 REV 스피커 출력·주행 청취 확인 대기)
  - **K8 가솔린/LPi (`GL3` 8AT):** 오프라인 OEM `com.infobank.odex` 매핑 및 PC 테스트 완료, **가솔린 실차 장착·스피커 출력 시험은 아직 미확인**입니다. 실차 테스트 시 앱 저장소 화면의 **차량 호환 정보 저장** 결과를 공유해 주시면 바로 정밀 핀닝 및 보완이 가능합니다.

---

## 소스에서 빌드하기

Python 3.9+, JDK 17+, Android SDK Platform 19, Build-Tools(`aapt2`, `d8`), Android NDK r25c가 필요합니다.

```sh
python3 tests/check_runtime.py
python3 -m unittest discover -s demo
python3 build.py
```

자체 카탈로그를 쓰려면 `--assets ./owner-inputs/assets` 옵션을 사용하세요. 상세 구조는 [CONTRIBUTING.md](CONTRIBUTING.md)를 참고하세요.
