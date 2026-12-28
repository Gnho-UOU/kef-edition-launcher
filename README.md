<div align="center">

# 🔊 KEF Edition

### 스피커를 닮은 Google TV 홈 화면 — Android TV Launcher

광고와 추천을 걷어 내고, **시계 · 음악 · 앱**만 남긴 나만의 TV 런처

![버전: 1.0](docs/images/badges/version.svg)
![플랫폼: Android TV 11](docs/images/badges/platform.svg)
![테스트: 23 passed](docs/images/badges/tests.svg)
![저장소: public](docs/images/badges/repository.svg)

![Kotlin: 2.1](docs/images/badges/kotlin.svg)
![Android View: Android View](docs/images/badges/ui.svg)
![Gradle: 8.14](docs/images/badges/gradle.svg)
![라이브러리: 0](docs/images/badges/libraries.svg)
![APK: 19.2MB](docs/images/badges/apk.svg)

<img src="docs/images/now-playing.webp" alt="음악에 맞춰 움직이는 유닛" width="92%">

<sub>저음에 맞춰 원뿔이 앞뒤로 움직이고, 가운데 트위터는 실제 Uni-Q처럼 멈춰 있습니다.<br>위 화면은 앱과 같은 계산으로 그린 시연이며, 앨범과 곡은 가상입니다.</sub>

</div>

---

## 📌 한눈에 보기

| | |
|---|---|
| **무엇인가요** | TCL 43V6B(Google TV, Android 11)의 기본 홈을 대신하는 런처입니다. |
| **왜 만들었나요** | 원래 홈은 광고와 추천이 많고 저사양 TV에서 무거웠습니다. 예쁘고 가벼운 홈이 필요했습니다. |
| **무엇을 닮았나요** | TV에 연결한 KEF Coda W의 동축 유닛(Uni-Q)입니다. 음량, 앨범, 재생 위치가 모두 유닛 둘레에 모입니다. |
| **핵심 원칙** | **디자인이 먼저, 그다음 가벼움.** 외부 라이브러리 없이 그리고, 보이지 않을 때는 아무 일도 하지 않습니다. |

> **KEF, Google, TCL의 공식 앱이 아닙니다.** 특정 TV 한 대에 맞춘 비상업 개인 프로젝트입니다. 화면은 1920×1080 기준이고, 리모컨 바로가기와 음량 창 처리는 TCL TV에서만 동작합니다.

---

## 🖼️ 화면 둘러보기

<table>
<tr>
<td colspan="2"><b>TV를 켤 때</b><br>동색 금속 로고가 어둠에서 나오고, 로고와 유닛에 함께 빛이 지나간 뒤 홈이 나타남<br><img src="docs/images/boot.webp" alt="부팅 영상"></td>
</tr>
<tr>
<td width="50%"><b>홈</b><br>시계, 날씨, 인사말, 음량, 자주 쓰는 앱<br><img src="docs/images/home.jpg" alt="홈 화면"></td>
<td width="50%"><b>재생 중</b><br>시계가 물러나고 제목·가수·시간이 들어옴<br><img src="docs/images/song.jpg" alt="재생 중 화면"></td>
</tr>
<tr>
<td colspan="2"><b>홈에서 곡 조작</b><br>위를 누르면 유닛이 버튼이 됨. 왼쪽은 이전 곡, 오른쪽은 다음 곡, 확인은 일시정지<br><img src="docs/images/controls.webp" alt="유닛에 새긴 곡 조작 버튼"></td>
</tr>
<tr>
<td width="50%"><b>모든 앱</b><br>동색으로 맞춘 로고, 길게 누르면 홈에 고정<br><img src="docs/images/all-apps.jpg" alt="모든 앱"></td>
<td width="50%"><b>앱에서 돌아올 때</b><br>빛이 유닛을 훑고 지나간 뒤 화면이 나타남<br><img src="docs/images/intro.webp" alt="인트로"></td>
</tr>
</table>

<sub>홈과 모든 앱은 TV에서 찍은 화면입니다. 와이파이 이름은 바꾸어 적었고, 재생 중 화면과 곡 조작 화면은 가상의 앨범으로 그린 시연입니다.</sub>

---

## ✨ 주요 기능

### 🎵 유닛 위에 그려지는 앨범
- 재생 중인 앨범을 원뿔의 기울기에 맞춰 입히고, 유닛에 떨어지는 **빛과 홈을 그대로 겹쳐** 인쇄한 것처럼 보이게 합니다.
- 곡이 바뀌면 새 앨범이 **가운데에서 가장자리로** 퍼집니다.
- 앱 줄에서 위를 누르면 **유닛이 버튼이 됩니다.** 왼쪽은 이전 곡, 오른쪽은 다음 곡, 확인은 일시정지입니다. 그동안 오른쪽 아래에 조작 안내가 보입니다. 여기서 멈춘 곡은 5분 동안 어두워진 채 남아 있어 이어 들을 수 있습니다.
- 왼쪽 눈금은 재생 위치, 오른쪽 눈금은 음량입니다. 멈추면 인사말이 돌아옵니다.

### 🫨 진짜 유닛처럼 움직이는 원뿔
- 크기만 커졌다 작아지는 효과가 아닙니다. 원뿔만 **축 방향으로** 나오고, 고무 에지가 따라 늘어나며, 트위터 둘레에 틈이 벌어집니다.
- TV에서 나가는 소리의 저음(약 45~150Hz)을 읽어 용수철처럼 튀어나왔다 살짝 되돌아갑니다.
- **마이크는 열지 않습니다.** 소리의 크기만 읽고 녹음하거나 저장하지 않습니다.

### 🔉 스피커 음량
- ARC로 연결한 스피커는 TV가 음량 숫자를 보여 주지 않습니다. 홈에서는 유닛 옆 눈금으로, 다른 앱 위에서는 작은 유닛으로 보여 줍니다.
- TV는 스피커에 '한 칸 올려, 한 칸 내려'만 보낼 수 있고, 0.3초 안에 누른 것은 하나로 합칩니다. 런처가 **누른 횟수만큼 목표 음량을 정하고** 스피커가 도착할 때까지 한 칸씩 맞추므로, 빠르게 눌러도 빠지지 않습니다.
- 휴대폰의 Spotify에서 음량을 정해도 TV는 스피커에 한 칸만 보냅니다. 런처가 나머지를 이어서 보내므로 **정한 음량까지** 갑니다. 스피커의 응답과 Spotify가 다시 써 넣는 예전 음량은 시간과 값으로 가려냅니다([Logic.kt](app/src/main/java/dev/home/kefedition/Logic.kt)의 `Requests`).
- 숫자는 누르는 즉시 1씩 셉니다. 켠 직후 스피커가 아직 연결되지 않았을 때도 같은 모양으로 나옵니다.

<img src="docs/images/volume.jpg" alt="다른 앱 위에 뜨는 음량 표시" width="70%">

### 🌗 하루를 따라가는 조명
네 장의 조명은 직접 만든 3D 유닛을 **경로 추적**으로 그린 것입니다([design/driver.html](design/driver.html)). 시간이 바뀌면 2.5초 동안 부드럽게 넘어갑니다.

<img src="docs/images/light.jpg" alt="아침, 낮, 저녁, 밤 조명" width="80%">

### 🏠 그 밖의 기능
- **인사말**: 시간대 7개와 주말 문장. [greetings.json](app/src/main/assets/greetings.json)에서 이름과 문장을 바꿀 수 있음
- **날씨**: 현재 기온, 상태, 최저·최고 기온 눈금
- **동색 로고**: 앱이 제공하는 TV 배너에서 로고만 뽑아 동색으로 칠하고, 고르면 원래 색으로 돌아옴
- **리모컨 바로가기**: 넷플릭스·유튜브·프라임 비디오·쿠팡플레이·인터넷·TV·설정 단추. Google 홈을 끄면 멈추는 단추를 런처가 대신 처리
- **화면 보호기, 와이파이, 설정** 단추

---

## 🪶 가벼움

실제 TV(43V6B, 메모리 2GB)에서 잰 값입니다. 기능을 더한 뒤에도 같은 방법으로 다시 재어 나란히 남깁니다.

**첫 버전 (1.0, 12-28)**

| 상황 | 런처 CPU | 메뉴를 옮길 때 늦은 프레임 | 메모리 |
|---|:---:|:---:|:---:|
| 홈, 음악 없음 | 0% (가만히 있을 때) | 0.5% | 약 60MB |
| 홈, 음악에 맞춰 움직이는 중 | 코어 하나의 18% | 0% | 약 80~88MB |
| 다른 앱을 쓰는 중 | 0% | – | 약 57~77MB |

원래 Google TV 홈은 같은 TV에서 약 110MB를 썼습니다.

**지금 버전 (12-29, 부팅 영상 · 음량 유닛 · 곡 조작 버튼을 더한 뒤)**

| 상황 | 런처 CPU | 메뉴를 옮길 때 늦은 프레임 | 메모리 |
|---|:---:|:---:|:---:|
| 홈, 음악 없음 | 0% (그리는 프레임 0) | 0.7% | 약 74MB |
| 홈, 음악에 맞춰 움직이는 중 | 코어 하나의 16~19% | 0.3% | 약 80MB |
| 홈, 유닛의 곡 조작 버튼을 고른 채 재생 중 | 코어 하나의 29% | 0% (가만히 고르고 있을 때) | – |
| 다른 앱을 쓰는 중 | 0% | – | 약 58~66MB |

- 음악에 맞춰 움직이는 동안 한 프레임은 보통 5ms, 느린 1%도 9ms 안쪽입니다. 60Hz 화면의 한 프레임은 16.7ms입니다.
- Spotify에서 홈 버튼을 누르면 0.11~0.17초 만에 홈이 나타납니다.
- CPU와 부드러움은 첫 버전과 같은 수준입니다. 음악 없는 홈의 메모리는 약 14MB 늘었습니다.
- 다른 앱을 모두 종료하면 런처가 약 101~103MB로 잡힙니다. 여러 앱이 나누어 세던 시스템 코드(약 30MB)를 런처 혼자 세기 때문이며, 위 표는 다른 앱이 떠 있는 평소 상태의 값입니다.

<sub>CPU는 8초 동안의 평균, 늦은 프레임은 앱 줄을 좌우로 30번 옮기기를 세 번 한 합계(<code>dumpsys gfxinfo</code>), 메모리는 PSS(<code>dumpsys meminfo</code>)입니다. 재생 중의 늦은 프레임은 Spotify만 남기고 다른 앱을 종료한 상태에서 쟀습니다.</sub>

**가볍게 만든 방법**

| 방법 | 효과 |
|---|---|
| 배경, 유리 독, 로고를 **한 장으로 미리 구움** | 실시간 흐림 효과가 없음 |
| 그림을 **GPU 메모리**에 바로 올림 | 애니메이션 중에 그림을 옮기지 않음 |
| 움직일 때 멈춰 있는 부분은 **그림으로 붙여 둠** | 한 프레임 11ms → 5ms |
| 화면에서 사라지면 **모두 멈추고 앨범 그림을 비움** | 다른 앱에 영향 없음 |

---

## 🏗️ 구조

```mermaid
flowchart LR
    subgraph TV["📺 TV"]
        direction TB
        P["🎵 음악 앱<br/>MediaSession"]
        A["🔊 소리 출력"]
        R["🎮 리모컨"]
    end
    subgraph APP["KEF Edition"]
        direction TB
        S["Song.kt<br/>곡 정보 · 앨범 · 원뿔"]
        B["Beat.kt<br/>저음 크기"]
        V["Volume.kt · Buttons.kt<br/>음량 · 바로가기"]
        M["MainActivity.kt<br/>홈 화면"]
        S --> M
        V --> M
    end
    P --> S
    A --> B --> S
    R --> V
    W["🌤️ Open-Meteo"] -->|"30분마다"| M
```

| 파일 | 내용 |
|---|---|
| [`MainActivity.kt`](app/src/main/java/dev/home/kefedition/MainActivity.kt) | 화면 배치, 조명, 인트로, 앱 목록, 재생 화면 전환 |
| [`Views.kt`](app/src/main/java/dev/home/kefedition/Views.kt) | 시계, 음량 눈금, 앱 카드, 빛이 지나가는 장면 |
| [`Song.kt`](app/src/main/java/dev/home/kefedition/Song.kt) | 재생 중인 곡, 앨범 합성, 원뿔의 움직임 |
| [`Beat.kt`](app/src/main/java/dev/home/kefedition/Beat.kt) | 나가는 소리의 저음 크기 |
| [`Volume.kt`](app/src/main/java/dev/home/kefedition/Volume.kt) | 음량 단추와 다른 앱 위의 음량 표시 |
| [`Buttons.kt`](app/src/main/java/dev/home/kefedition/Buttons.kt) | 리모컨 바로가기 |
| [`Logic.kt`](app/src/main/java/dev/home/kefedition/Logic.kt) | 시간대, 날씨 코드, 원근 계산, 용수철 (테스트 대상) |
| [`design/`](design) | 유닛 3D 렌더러 |

---

## 🚀 설치

### 요구 사항
- JDK 17 이상, Android SDK 36
- Android TV 11 이상이고 **ADB 디버깅을 켠** TV

### 빌드와 테스트

```bash
./gradlew :app:testDebugUnitTest :app:assembleRelease
```

### TV에 설치

```bash
adb connect <TV 주소>:5555
```

```bash
adb install -r app/build/outputs/apk/release/app-release.apk
```

설치만 하면 앱 목록의 **KEF Edition**에서 열어 볼 수 있습니다. 원래 홈은 그대로입니다.

### 권한 (선택)

켜지 않은 기능만 빠지고 나머지는 그대로 동작합니다.

| 기능 | 명령 |
|---|---|
| 날씨 | `adb shell pm grant dev.home.kefedition android.permission.ACCESS_COARSE_LOCATION` |
| 와이파이 이름 | `adb shell pm grant dev.home.kefedition android.permission.ACCESS_FINE_LOCATION` |
| 재생 중인 곡 | `adb shell cmd notification allow_listener dev.home.kefedition/dev.home.kefedition.SongAccess` |
| 음악에 맞춘 움직임 | `adb shell pm grant dev.home.kefedition android.permission.RECORD_AUDIO` |
| 음량 표시, 리모컨 바로가기 | 접근성 서비스 **KEF 음량** 켜기 (아래 두 줄) |

```bash
adb shell settings put secure enabled_accessibility_services dev.home.kefedition/.VolumeService
```

```bash
adb shell settings put secure accessibility_enabled 1
```

> 첫 줄은 이미 켜 둔 다른 접근성 서비스를 끕니다. 쓰는 것이 있으면 `:`로 이어서 함께 적으십시오.

<details>
<summary><b>기본 홈으로 바꾸기와 되돌리기</b></summary>

<br>

> 아래 명령은 Google 홈과 초기 설정 앱을 끕니다. 계정 추가, 새 리모컨 연결, TV 초기화 화면은 초기 설정 앱에 있어서 필요할 때 잠시 켜야 합니다.

**바꾸기**

```bash
adb shell pm disable-user --user 0 com.google.android.tungsten.setupwraith
```

```bash
adb shell pm disable-user --user 0 com.google.android.apps.tv.launcherx
```

```bash
adb shell cmd package set-home-activity dev.home.kefedition/.MainActivity
```

**되돌리기**

```bash
adb shell pm enable com.google.android.tungsten.setupwraith
```

```bash
adb shell pm enable com.google.android.apps.tv.launcherx
```

```bash
adb shell cmd package set-home-activity com.google.android.apps.tv.launcherx/.home.HomeActivity
```

</details>

---

## 🔒 개인정보

| 권한 | 쓰는 곳 | 하지 않는 것 |
|---|---|---|
| 위치 | 날씨. **약 10km 단위로 줄여** Open-Meteo에만 보냄 | 정확한 위치 전송 |
| 알림 접근 | 재생 중인 곡의 제목, 가수, 앨범 | 알림 읽기. 연결되자마자 수신을 끊음 |
| 오디오 | 나가는 소리의 저음 크기 | 마이크 사용, 녹음, 저장 |
| 접근성 | 음량·음소거 단추와 바로가기 단추 | 화면 내용 읽기 |

인터넷은 날씨에만 씁니다. 사용 기록을 모으거나 보내지 않습니다.

---

## 📜 만들어 온 과정

| 날짜 | 변화 |
|:---:|---|
| 12-27 | 첫 화면: 3D 유닛, 시간대별 조명, 시계, 인사말, 날씨, 동색 로고. 기본 홈으로 적용 |
| 12-28 | 스피커 음량 눈금과 다른 앱 위의 음량 표시, 시계와 인사말 새 디자인, 리모컨 바로가기 복구 |
| 12-28 | 재생 중인 곡과 앨범, 저음에 맞춰 움직이는 원뿔 |
| 12-28 | TV를 켤 때의 영상, 빠르게 눌러도 빠지지 않는 음량 |
| 12-29 | 부드럽게 나타나고 사라지는 음량 유닛, 매끄러운 재생 바늘, 휴대폰의 Spotify에서 정한 음량까지 가기 |
| 12-29 | 유닛에 새긴 곡 조작 버튼 |

**아직 확인하지 않은 것**: 아침·낮·저녁 조명에서의 앨범 화면, YouTube Music.

---

## 🙏 출처

| 항목 | 출처 |
|---|---|
| 글꼴 | [Google Sans Flex](docs/OFL-GoogleSansFlex.txt), [SUIT](docs/OFL-SUIT.txt) (SIL OFL 1.1) |
| 설정 아이콘 | [Tabler Icons](docs/MIT-Tabler.txt) (MIT) |
| 날씨 | [Open-Meteo](https://open-meteo.com/) (CC BY 4.0) |

KEF, Uni-Q, Google TV와 각 앱의 이름·로고는 해당 회사의 상표입니다. 이 프로젝트는 개인이 만든 것으로 KEF, Google, TCL과 관계가 없습니다.

소스 코드에는 별도의 라이선스를 두지 않았습니다. 글꼴과 아이콘은 위 라이선스를 따릅니다.

---

<div align="center">
<sub>KEF Edition · TCL 43V6B × KEF Coda W · 근호님의 TV를 위해<br>형제 프로젝트: <a href="https://github.com/Gnho-UOU/samsung-home-launcher">Samsung Home</a></sub>
</div>
