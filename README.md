# 365경매퀴즈 Android 앱

## 웹앱 ↔ Android 앱 브리지

Android 앱의 WebView 안에서 실행 중인 웹앱은 `window.AuctionQuizApp` 브리지를 통해 네이티브 기능을 호출할 수 있습니다. 일반 모바일/데스크톱 브라우저에는 이 객체가 없으므로, 반드시 존재 여부를 확인한 뒤 호출하세요.

```js
const nativeApp = window.AuctionQuizApp;

if (nativeApp) {
  // Android 앱에서만 네이티브 기능 호출
}
```

> 이 브리지는 `https://auction-quiz.unbone80.workers.dev` 도메인에서 열린 페이지에서만 동작합니다. 다른 도메인 또는 일반 브라우저에서는 호출해도 아무 동작을 하지 않습니다.

### 앱 종료 신호

웹앱에서 앱을 종료하고 최근 앱 목록에서도 제거하려면 아래를 호출합니다.

```js
window.AuctionQuizApp?.exitApp();
```

### 앱 강제 새로고침 신호

웹앱이 배포된 HTML, CSS, JavaScript, 이미지 등의 최신 자산을 다시 받도록 하려면 아래를 호출합니다.

```js
window.AuctionQuizApp?.reloadApp();
```

`reloadApp()`은 Android WebView의 캐시를 삭제하고, 캐시를 사용하지 않는 모드로 현재 페이지를 다시 로드합니다. 페이지 로드가 끝나면 기본 캐시 정책으로 복원됩니다.

### 권장 헬퍼 함수

```js
export function exitNativeApp() {
  window.AuctionQuizApp?.exitApp();
}

export function reloadNativeApp() {
  window.AuctionQuizApp?.reloadApp();
}
```

### Android 뒤로가기 (Back 버튼) 연동

Android `OnBackPressedDispatcher`는 뒤로가기 입력 시 먼저 웹앱 콜백을 호출하고, 웹에서 처리하지 않은 경우(`false`)에만 네이티브 기본 동작(`webView.goBack()` 또는 액티비티 종료)을 수행합니다.

1. 네이티브 호출 순서:
   - `window.AuctionQuizBackHandler?.onBackPressed?.()` (우선 호출)
   - 없을 경우 `window.onAndroidBackPressed?.()` (폴백 호출)
2. 반환값 규칙 (`boolean`):
   - `true`: 웹에서 모달 닫기, 뷰 전환, "한 번 더 누르면 종료" 안내 등을 이미 처리함 → 네이티브 `goBack()`·`finish()` 건너뜀
   - `false`(또는 핸들러 미등록): 네이티브 기본 동작 실행 (`webView.canGoBack()`이면 이전 페이지 이동, 아니면 액티비티 종료)
3. 루트 화면 2회 입력 종료:
   - 루트 화면에서 2초 내 2회 입력 시 웹에서 `window.AuctionQuizApp?.exitApp()`을 호출하면 액티비티가 즉시 종료됩니다.

```ts
// useAndroidBackListener 예시 (이미 구현된 구조 기준)
window.AuctionQuizBackHandler = {
  onBackPressed: () => {
    if (hasOpenModal) {
      closeModal();
      return true;
    }
    if (canPopInnerView) {
      popInnerView();
      return true;
    }
    // 루트에서 1회 입력 시 토스트 표시 후 true 반환,
    // 2초 내 2회 입력 시 window.AuctionQuizApp?.exitApp() 호출 후 true 반환
    return false;
  },
};
```

## 네트워크 사용불가 / 연결 상태 이벤트 (React)

Android 앱은 `ConnectivityManager`로 기기의 인터넷 연결 상태를 실시간 감지하며, WebView 리소스/API 네트워크 오류(`ERROR_HOST_LOOKUP`, `ERROR_CONNECT`, `ERROR_TIMEOUT` 등) 발생 시에도 웹앱에 이벤트를 전달합니다.

> 첫 진입부터 인터넷이 아예 안 되어 페이지 자체를 불러오지 못한 경우(`main frame` 로드 실패)에는 네이티브 오프라인 재시도 화면이 표시됩니다. 페이지가 이미 로드된 상태에서 네트워크가 끊기거나 요청이 실패하면 아래 브라우저 이벤트가 전달됩니다.

### 이벤트 및 JS API

- **브라우저 이벤트** (`window.addEventListener`):
  - `auction-quiz-network-unavailable`: 인터넷 연결이 끊기거나(`online: false`) 네트워크 오류가 감지될 때 발행
  - `auction-quiz-network-changed`: 페이지 로드 직후(`initial`) 및 온라인 ↔ 오프라인 전환 시 발행
- **전역 스냅샷 & 동기 조회 API**:
  - `window.__AUCTION_QUIZ_NETWORK__`: 최신 네트워크 상태 객체
  - `window.AuctionQuizApp?.isNetworkAvailable()` → `boolean`
  - `window.AuctionQuizApp?.getNetworkStatus()` → JSON 문자열 (`AuctionQuizNetworkStatus`)

### 이벤트 데이터 형식

```ts
export type AuctionQuizNetworkStatus = {
  online: boolean;
  isOnline: boolean;
  networkType: 'wifi' | 'cellular' | 'ethernet' | 'vpn' | 'other' | 'none';
  reason: 'initial' | 'connectivity_changed' | 'web_error' | 'query';
  errorCode: number | null;
  errorDescription: string | null;
  failingUrl: string | null;
};
```

### React Hook 예시

```tsx
import { useEffect, useState } from 'react';

type AuctionQuizNetworkStatus = {
  online: boolean;
  isOnline: boolean;
  networkType: 'wifi' | 'cellular' | 'ethernet' | 'vpn' | 'other' | 'none';
  reason: 'initial' | 'connectivity_changed' | 'web_error' | 'query';
  errorCode: number | null;
  errorDescription: string | null;
  failingUrl: string | null;
};

function getInitialNetworkStatus(): boolean {
  const nativeSnapshot = (
    window as Window & { __AUCTION_QUIZ_NETWORK__?: AuctionQuizNetworkStatus }
  ).__AUCTION_QUIZ_NETWORK__;

  if (nativeSnapshot) {
    return nativeSnapshot.online;
  }

  const nativeBridge = (
    window as Window & {
      AuctionQuizApp?: { isNetworkAvailable?: () => boolean };
    }
  ).AuctionQuizApp;

  if (typeof nativeBridge?.isNetworkAvailable === 'function') {
    return nativeBridge.isNetworkAvailable();
  }

  return navigator.onLine;
}

export function useAuctionQuizNetwork(
  onUnavailable?: (status: AuctionQuizNetworkStatus) => void,
) {
  const [isOnline, setIsOnline] = useState<boolean>(getInitialNetworkStatus);
  const [lastError, setLastError] = useState<AuctionQuizNetworkStatus | null>(null);

  useEffect(() => {
    const handleChanged = (event: Event) => {
      const detail = (event as CustomEvent<AuctionQuizNetworkStatus>).detail;
      setIsOnline(detail.online);
      if (detail.online && detail.reason !== 'web_error') {
        setLastError(null);
      }
    };

    const handleUnavailable = (event: Event) => {
      const detail = (event as CustomEvent<AuctionQuizNetworkStatus>).detail;
      setIsOnline(detail.online);
      setLastError(detail);
      onUnavailable?.(detail);
    };

    window.addEventListener('auction-quiz-network-changed', handleChanged);
    window.addEventListener('auction-quiz-network-unavailable', handleUnavailable);

    return () => {
      window.removeEventListener('auction-quiz-network-changed', handleChanged);
      window.removeEventListener('auction-quiz-network-unavailable', handleUnavailable);
    };
  }, [onUnavailable]);

  return { isOnline, lastError };
}
```

사용 예시입니다.

```tsx
const { isOnline, lastError } = useAuctionQuizNetwork((status) => {
  console.warn('네트워크 사용 불가:', status);
});

if (!isOnline) {
  // 상단 배너 또는 안내 모달 표시: "인터넷 연결을 확인해 주세요."
}
```

## FCM 푸시 메시지 수신 (React)

앱이 FCM 푸시를 받으면 WebView는 `auction-quiz-push-received` 브라우저 이벤트를 발행합니다. 앱이 열려 있는 상태에서 메시지를 받는 경우와 사용자가 Android 알림을 탭해 앱을 연 경우 모두 동일한 이벤트를 받습니다.

### 이벤트 데이터 형식

```ts
type AuctionQuizPushMessage = {
  id: string;
  title: string | null;
  body: string | null;
  data: Record<string, string>;
  targetUrl: string | null;
  source: 'received' | 'notification_tap';
};
```

- `source: 'received'`: 앱 프로세스가 실행 중일 때 FCM을 수신했습니다.
- `source: 'notification_tap'`: 사용자가 Android 알림을 탭하여 앱을 열었습니다.
- `targetUrl`: FCM `data`의 `extra_target_url`, `url`, `link`, `targetUrl` 중 하나입니다. 보안을 위해 `https://auction-quiz.unbone80.workers.dev` 주소만 전달됩니다.
- `data`: FCM에서 보낸 모든 `data` 필드입니다.

### React Hook 예시

```tsx
import { useEffect } from 'react';

type AuctionQuizPushMessage = {
  id: string;
  title: string | null;
  body: string | null;
  data: Record<string, string>;
  targetUrl: string | null;
  source: 'received' | 'notification_tap';
};

export function useAuctionQuizPush(
  onPush: (message: AuctionQuizPushMessage) => void,
) {
  useEffect(() => {
    const handlePush = (event: Event) => {
      const message = (event as CustomEvent<AuctionQuizPushMessage>).detail;
      onPush(message);
    };

    window.addEventListener('auction-quiz-push-received', handlePush);
    return () => {
      window.removeEventListener('auction-quiz-push-received', handlePush);
    };
  }, [onPush]);
}
```

사용 예시입니다.

```tsx
useAuctionQuizPush((message) => {
  console.log('네이티브 푸시 수신:', message);

  if (message.source === 'notification_tap' && message.targetUrl) {
    // 필요하다면 targetUrl 또는 data 값을 기준으로 React 라우팅/상태 처리를 수행합니다.
  }
});
```

### 권장 FCM data 메시지

`data` 필드에 제목, 본문, 앱 내 이동 URL 및 웹앱에서 필요한 추가 값을 함께 보내는 **data-only FCM 메시지**를 사용하세요. FCM 최상위 `notification` 필드를 함께 보내면 앱이 백그라운드/종료 상태일 때 Android 시스템이 메시지를 직접 처리하여 WebView 이벤트 전달이 보장되지 않습니다.

```json
{
  "token": "FCM_DEVICE_TOKEN",
  "data": {
    "title": "오늘의 학습문제",
    "body": "365경매퀴즈 문제를 풀어보세요.",
    "targetUrl": "https://auction-quiz.unbone80.workers.dev/daily",
    "quizId": "20261223",
    "type": "daily_quiz"
  }
}
```

## 웹앱 초기화 완료 신호 (`onWebAppReady`)

웹앱은 인증 세션 확인과 초기 화면 렌더링(로그인 모달 또는 초기 퀴즈 문항 로드 완료 + 페인트)이 끝난 시점에 네이티브에 완료 신호를 1회 전달합니다.

> **주의**: 초기 로딩 중 WebView는 브라우저 레이아웃과 `requestAnimationFrame`이 정상 동작하도록 `View.GONE` 대신 **`View.INVISIBLE`** 상태로 시작하며, `onWebAppReady` 호출(또는 6초 타임아웃 폴백) 시점에 자동으로 `View.VISIBLE`로 전환됩니다.

### 사용 가능한 JavaScript 인터페이스 및 이벤트

1. **JavaScript 브리지 메서드 (권장)**:
   - `window.AuctionQuizApp.onWebAppReady(payloadJson)`
   - 호환 별칭: `window.AuctionQuizApp.onWebReady(payloadJson)`, `window.AuctionQuizApp.hideLoading()`
2. **DOM CustomEvent**:
   - `window` 객체에 `"auction-quiz-web-ready"` 이벤트 발행 (`event.detail`에 페이로드 전달)
3. **상태 조회용 전역 객체/함수**:
   - `window.__AUCTION_QUIZ_WEB_READY__` (완료 전 `undefined`, 완료 후 페이로드 객체)
   - `window.isAuctionQuizWebReady()` → `boolean`
4. **자동 타임아웃 안전 폴백**:
   - 네트워크 지연 등으로 6초 이상 신호가 오지 않을 경우, 네이티브에서 자동으로 `stage: "timeout"` 페이로드와 함께 WebView를 화면에 표시합니다.

### 프론트엔드 연동 예시 (React)

```ts
export function notifyWebAppReady(stage = 'ready', extraData = {}) {
  const payload = JSON.stringify({ stage, timestamp: Date.now(), ...extraData });

  // 1. 네이티브 브리지 호출 (선택한 별칭 사용 가능)
  window.AuctionQuizApp?.onWebAppReady?.(payload);

  // 2. 전역 상태 및 CustomEvent 동시 처리
  window.__AUCTION_QUIZ_WEB_READY__ = { stage, ...extraData };
  window.dispatchEvent(
    new CustomEvent('auction-quiz-web-ready', {
      detail: window.__AUCTION_QUIZ_WEB_READY__,
    }),
  );
}

// 초기화 완료 시점 호출 예시
useEffect(() => {
  if (authReady && !anonIssuing && quizLoaded) {
    // 2프레임 페인트 보장 후 호출
    requestAnimationFrame(() => {
      requestAnimationFrame(() => {
        notifyWebAppReady('quiz_ready');
      });
    });
  }
}, [authReady, anonIssuing, quizLoaded]);
```

## AdMob 광고 ID & Android 프로젝트/앱 ID 설정 가이드

> **현재 상태**: Google Mobile Ads SDK(`play-services-ads:25.6.0`) 연동, **Google 공식 테스트 ID**(`.env.example`), `AndroidManifest.xml` `${ADMOB_APP_ID}`, `AdMobManager.kt`, WebView 브리지(`window.AuctionQuizAds`)까지 모두 연결되어 있습니다.  
> 실제 서비스 ID로 바꿀 때는 Git에 올라가지 않는 `.env` 파일(또는 GitHub Actions Secrets)에만 실제 ID를 입력하세요. (`.env`는 `.gitignore`에 이미 등록되어 있습니다.)

### 한눈에 보기

| 항목 | 현재 값 / 상태 | 수정할 파일 위치 | 형식 / 비고 |
| --- | --- | --- | --- |
| **Android `applicationId`** (앱 고유 패키지 ID) | `"com.auctionquiz.app"` | `app/build.gradle.kts` (`defaultConfig.applicationId`) | Play 스토어·Firebase·AdMob 앱 등록 ID와 반드시 일치 |
| **Kotlin `namespace` / 패키지** | `"com.auctionquiz.app"` | `app/build.gradle.kts` (`android.namespace`) | `applicationId`와 동일하게 통일됨 |
| **Firebase 프로젝트 ID / 패키지 매칭** | 미포함 (파일 없을 때 경고만 출력) | `app/google-services.json` (또는 GitHub Secret `GOOGLE_SERVICES_JSON` base64) | JSON 내부 `project_id`와 `android_client_info.package_name` 확인 |
| **AdMob 앱 ID** | 테스트 ID 적용됨 (`.env.example`) | `.env` → `app/src/main/AndroidManifest.xml` (`${ADMOB_APP_ID}`) | **`~` 포함** 형식 (`ca-app-pub-XXXXXXXXXXXXXXXX~YYYYYYYYYY`) |
| **AdMob 광고 단위 ID** (전면/보상형/배너 등) | 테스트 ID 적용됨 (`.env.example`) | `.env` → `BuildConfig.ADMOB_*` → `AdMobManager.kt` | **`/` 포함** 형식 (`ca-app-pub-XXXXXXXXXXXXXXXX/YYYYYYYYYY`) |
| **웹앱 도메인 / 딥링크** (도메인 변경 시만) | `auction-quiz.unbone80.workers.dev` | `QuizNotificationHelper.kt` (`QUIZ_HOST`), `app/src/main/AndroidManifest.xml` (`<data android:host>`) | 두 곳이 다르면 브리지 보안 차단 및 딥링크 미동작 |

---

### 1. Android 프로젝트/패키지 ID (`applicationId` / `namespace`)

`app/build.gradle.kts`에서 아래 두 값을 모두 `com.auctionquiz.app`으로 맞춰 관리합니다.

```kotlin
android {
  namespace = "com.auctionquiz.app"

  defaultConfig {
    applicationId = "com.auctionquiz.app" // Play Console / Firebase / AdMob 기준 ID
  }
}
```

`applicationId`를 변경한다면 아래 외부 콘솔과 파일도 모두 같은 값으로 맞춰야 합니다.

1. **Google Play Console** 앱 패키지 이름
2. **Firebase Console** Android 앱 패키지 이름 → 새 `google-services.json` 재다운로드
3. **AdMob Console** Android 앱 등록 패키지 이름

### 2. Firebase 프로젝트 ID / FCM 연동

- 로컬 빌드: Firebase Console에서 내려받은 파일을 `app/google-services.json` 경로에 배치합니다.
- GitHub Actions 빌드 (`.github/workflows/build-apk.yml`, `.github/workflows/release.yml`): `google-services.json` 내용을 **base64**로 인코딩해 저장소 Secret `GOOGLE_SERVICES_JSON`에 등록합니다.
- 확인 포인트:
  - `project_info.project_id`가 사용하려는 Firebase 프로젝트인지 확인
  - `client[].client_info.android_client_info.package_name`이 `applicationId`(`com.auctionquiz.app`)와 일치하는지 확인
- 현재 `app/build.gradle.kts`에 `missingGoogleServicesStrategy = MissingGoogleServicesStrategy.WARN`이 설정되어 있어, 파일이 없어도 빌드 자체는 통과하지만 실제 FCM 토큰 발급/수신은 동작하지 않습니다.

### 3. Google Mobile Ads SDK 의존성 (적용 완료)

`gradle/libs.versions.toml`과 `app/build.gradle.kts`에 이미 추가되어 있습니다.

```toml
# gradle/libs.versions.toml
[versions]
playServicesAds = "25.6.0"

[libraries]
play-services-ads = { group = "com.google.android.gms", name = "play-services-ads", version.ref = "playServicesAds" }
```

```kotlin
// app/build.gradle.kts
implementation(libs.play.services.ads)
```

### 4. `.env` / `.env.example`로 AdMob ID 분리 관리 (테스트 ID 적용 완료)

이 프로젝트는 `app/build.gradle.kts`에 Secrets Gradle Plugin(`propertiesFileName = ".env"`, `defaultPropertiesFileName = ".env.example"`)과 `buildConfig = true`가 이미 설정되어 있습니다.

1. **`.env.example`** (Git 커밋용, **Google 공식 테스트 ID**가 이미 입력됨):

```dotenv
ADMOB_APP_ID=ca-app-pub-3940256099942544~3347511713
ADMOB_BANNER_AD_UNIT_ID=ca-app-pub-3940256099942544/6300978111
ADMOB_INTERSTITIAL_AD_UNIT_ID=ca-app-pub-3940256099942544/1033173712
ADMOB_REWARDED_AD_UNIT_ID=ca-app-pub-3940256099942544/5224354917
ADMOB_REWARDED_INTERSTITIAL_AD_UNIT_ID=ca-app-pub-3940256099942544/5354046379
ADMOB_APP_OPEN_AD_UNIT_ID=ca-app-pub-3940256099942544/9257395921
ADMOB_NATIVE_AD_UNIT_ID=ca-app-pub-3940256099942544/2247696110
```

2. **`.env`** (로컬 전용, `.gitignore`에 포함되어 Git에 올라가지 않음):  
   `.env.example`을 복사해 `.env`를 만들고 **실제 AdMob ID 5개**를 채워 넣습니다.

3. **GitHub Actions CI/CD 빌드 시**:  
   저장소 Secrets에 동일한 값을 등록하고, 빌드 스텝 전에 `.env` 파일을 생성하도록 워크플로우에 추가하면 코드에 ID를 적지 않고도 릴리스 빌드에 주입할 수 있습니다.

> **참고**: AdMob ID 자체는 APK 안에 포함되는 클라이언트 식별자이지만, Git 저장소에 테스트 ID만 두고 `.env`/Secrets로 분리해 두면 개발 중 실수로 실광고에 테스트 클릭을 발생시키는 일을 막고 관리하기가 훨씬 깔끔합니다.

### 5. `AndroidManifest.xml`에 AdMob 앱 ID (`~` 형식) (적용 완료)

`app/src/main/AndroidManifest.xml`의 `<application>` 태그 안에 아래 `<meta-data>`가 이미 추가되어 있습니다.

```xml
<meta-data
    android:name="com.google.android.gms.ads.APPLICATION_ID"
    android:value="${ADMOB_APP_ID}" />
```

- Secrets Gradle Plugin이 `.env`(없으면 `.env.example`)의 `ADMOB_APP_ID`를 `${ADMOB_APP_ID}` 자리표시자에 자동 주입합니다.
- 앱 ID는 반드시 **`~`(물결표)** 형식이어야 합니다. 광고 단위 ID(`/` 슬래시)를 넣으면 앱 실행 시 즉시 크래시가 발생합니다.

### 6. 광고 매니저 & `AdMobBridge` 연결 (적용 완료)

`app/src/main/java/com/auctionquiz/app/ads/AdMobManager.kt`가 `BuildConfig`에서 각 광고 단위 ID를 읽어 로드/표시합니다.

```kotlin
val interstitialAdUnitId = BuildConfig.ADMOB_INTERSTITIAL_AD_UNIT_ID
val rewardedAdUnitId = BuildConfig.ADMOB_REWARDED_AD_UNIT_ID
```

연결 위치:
- **`app/src/main/java/com/auctionquiz/app/ui/AuctionQuizApp.kt`**의 `AdEventListener`:
  - `onShowInterstitial(placement)` → `adMobManager.showInterstitial(activity)` 호출 후 결과를 `dispatchAdEvent("interstitial", placement, status, error)`로 전달 (`loaded`, `shown`, `dismissed`, `busy`, `failed_to_load`, `failed_to_show`)
  - `onShowRewarded(placement)` → `adMobManager.showRewarded(activity)` 호출 후 결과를 `dispatchAdEvent("rewarded", placement, status, error)`로 전달 (`loaded`, `shown`, `rewarded`, `dismissed`, `busy`, `failed_to_load`, `failed_to_show`)
- 현재 `AdMobBridge`는 **전면(`showInterstitial`)**과 **보상형(`showRewarded`)** 두 가지 요청만 정의되어 있습니다.
  - **배너 / 앱 오프닝 / 보상형 전면 / 네이티브**도 사용하려면:
    - 앱 오프닝·보상형 전면: `AdMobBridge.kt`의 `AdEventListener`에 `@JavascriptInterface` 메서드를 추가하고 `buildAdEventScript`의 이벤트 이름을 확장
    - 배너/네이티브: `QuizWebViewScreen.kt`에서 `AndroidView(factory = { AdView(it) })` 같은 Compose 영역으로 배치(또는 웹뷰 요청에 따라 표시/숨김 토글)

### 7. 웹앱 광고 브리지 (`window.AuctionQuizAds`)

`https://auction-quiz.unbone80.workers.dev`에서 열린 페이지에서만 동작합니다.

```js
// 전면 / 보상형 광고 요청
window.AuctionQuizAds?.showInterstitial('quiz_finish');
window.AuctionQuizAds?.showRewarded('hint_unlock');

// 상단 / 하단 배너 광고 요청 및 제어
window.AuctionQuizAds?.showBanner('top', 'quiz_top');
window.AuctionQuizAds?.showBanner('bottom', 'quiz_bottom');
window.AuctionQuizAds?.hideBanner('top');
window.AuctionQuizAds?.hideBanner(); // 전체 숨기기
const hasBanner = window.AuctionQuizAds?.isBannerVisible('top');

// 결과 이벤트 수신 (개별 이벤트 또는 통합 이벤트 중 선택)
window.addEventListener('auction-quiz-interstitial', (e) => {
  console.log(e.detail); // { type, placement, status, error }
});
window.addEventListener('auction-quiz-rewarded', (e) => {
  console.log(e.detail); // { type, placement, status, error }
});
window.addEventListener('auction-quiz-banner', (e) => {
  console.log(e.detail); // { type, position: 'top' | 'bottom', placement, status, error }
});
window.addEventListener('auction-quiz-ad-event', (e) => {
  console.log(e.detail); // { type, position, placement, status, error }
});
```

---

## Google Play 인앱결제 연동 (`window.AuctionQuizBilling`)

Android 앱은 **Google Play Billing Library (8.3.0)**를 탑재하고 있으며, WebView 내부의 웹앱은 `window.AuctionQuizBilling` JavaScript 브리지 및 브라우저 이벤트를 통해 인앱 상품 및 구독을 조회하고 결제를 요청할 수 있습니다.

> 이 브리지는 보안 검증을 통과한 `https://auction-quiz.unbone80.workers.dev` 도메인에서만 동작합니다.

### 1. 환경변수 및 시크릿 설정 (`.env` / GitHub Secrets)

결제에 사용되는 상품 목록 ID 및 공개키는 코드에 하드코딩하지 않고 환경변수로 분리되어 있습니다.

```dotenv
# .env 또는 GitHub Secrets
# 1회성 인앱 상품 ID 목록 (쉼표 구분 또는 JSON 배열)
PLAY_BILLING_INAPP_PRODUCT_IDS=quiz_coins_100,quiz_hint_10,quiz_remove_ads

# 정기 구독 상품 ID 목록 (쉼표 구분 또는 JSON 배열)
PLAY_BILLING_SUBS_PRODUCT_IDS=quiz_pass_monthly,quiz_pass_yearly

# Google Play 라이선스 RSA 공개키 (Play Console -> 수익 창출 설정 -> 라이선스)
# 선택 사항: 입력 시 클라이언트에서 결제 서명을 1차 검증하며, 비워둘 경우 서버(Worker)에서 검증합니다.
PLAY_BILLING_PUBLIC_KEY=MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEA...

# 백엔드 API 엔드포인트 기본값 (grant / consume / acknowledge / sync 통신용)
BACKEND_API_BASE_URL=https://auction-quiz-api.unbone80.workers.dev
```

---

### 2. TypeScript 타입 정의

```ts
// 상품 옵션/오퍼 정보 (1회성 멀티 구매옵션 및 구독 요금제 포함)
export type AuctionQuizBillingOfferOption = {
  productType: 'inapp' | 'subs';
  purchaseOptionId: string | null;       // 1회성 상품 구매 옵션 ID
  basePlanId: string | null;             // 구독 기본 요금제 ID
  offerId: string | null;                // 프로모션/할인 오퍼 ID
  offerToken: string | null;             // 결제 시 전달하는 오퍼 토큰
  formattedPrice: string;
  priceAmountMicros: number;
  priceCurrencyCode: string;
  offerTags: string[];
  rentalPeriod: string | null;           // 대여 옵션 기간 (ISO 8601)
  rentalExpirationPeriod: string | null; // 대여 만료 유예 기간 (ISO 8601)
};

// 상품 정보
export type AuctionQuizBillingProduct = {
  productId: string;
  title: string;
  description: string;
  productType: 'inapp' | 'subs';
  formattedPrice: string;       // 예: "₩1,200", "$0.99" (사용자 현지 통화 자동 서식)
  priceAmountMicros: number;    // 예: 1200000000
  priceCurrencyCode: string;    // 예: "KRW", "USD"
  offerToken: string | null;    // 기본 오퍼 토큰 (1회성 멀티 옵션 및 구독 모두 포함)
  originalJson: string | null;
  purchaseOptionId: string | null;
  basePlanId: string | null;
  offerId: string | null;
  options: AuctionQuizBillingOfferOption[]; // 사용 가능한 전체 옵션/오퍼 목록
};

// 결제 결과 정보
export type AuctionQuizBillingPurchase = {
  orderId: string | null;       // Google 주문 번호 (예: "GPA.1234-5678-9012-34567")
  productId: string;
  purchaseToken: string;        // 서버 검증 및 소비(Consume)/승인(Acknowledge) 필수 토큰
  purchaseTime: number;
  purchaseState: 'purchased' | 'pending' | 'unspecified';
  isAcknowledged: boolean;
  isAutoRenewing: boolean;
  signature: string | null;     // Google Play 서명값
  originalJson: string | null;  // 검증용 원본 JSON 문자열
  signatureVerified: boolean;   // 공개키가 설정된 경우 로컬 RSA 서명 일치 여부
  products: string[];
  quantity: number;
  productType: 'inapp' | 'subs' | null;
  purchaseOptionId: string | null; // 결제 요청 시 선택/매칭된 구매 옵션 ID
  offerToken: string | null;       // 결제 요청 시 전달된 오퍼 토큰
  basePlanId: string | null;       // 구독 기본 요금제 ID
  offerId: string | null;          // 매칭된 오퍼 ID
};
```

---

### 3. 브리지 JavaScript 메서드 (`window.AuctionQuizBilling`)

| 메서드 | 매개변수 | 설명 |
| --- | --- | --- |
| `setAccessToken(accessToken)` | `accessToken` (`Supabase JWT`, `null`/빈 문자열 전달 시 삭제) | **필수**: 웹 로그인 후 Supabase JWT를 안드로이드 메모리에 전달 (`setAuthToken` 별칭 지원) |
| `clearAccessToken()` | - | 로그아웃 시 안드로이드 메모리의 `accessToken` 삭제 |
| `hasAccessToken()` | - | 안드로이드 메모리에 `accessToken`이 등록되어 있는지 동기 반환 (`boolean`) |
| `getBackendEndpoint()` | - | 현재 설정된 백엔드 API 엔드포인트(`BACKEND_API_BASE_URL`) 반환 |
| `isBillingReady()` | - | Google Play 결제 서비스 연결 완료 여부 동기 반환 (`boolean`) |
| `getConfiguredProductIds()` | - | 환경변수에 등록된 상품 ID·백엔드 엔드포인트·토큰 등록 여부 반환 (`{ inapp, subs, hasPublicKey, backendBaseUrl, hasAccessToken }`) |
| `getCachedProducts()` | - | 현재 캐시된 상품 상세 목록 반환 (`AuctionQuizBillingProduct[]`) |
| `getCachedPurchases()` | - | 앱 실행 시 웜업 및 최근 조회로 캐시된 Google Play 보유 구매 목록 JSON 문자열 반환 (`AuctionQuizBillingPurchase[]`) |
| `queryProductDetails(productIdsJson?, type?)` | 선택 (JSON 배열 문자열, `'inapp' \| 'subs'`) | 상품 정보 조회 요청. 인자 생략 시 환경변수에 등록된 상품 전체 자동 조회 |
| `purchaseWithOption(productId, purchaseOptionId?, offerToken?, accountId?)` | `productId` (필수), `purchaseOptionId` (구매 옵션 ID), `offerToken`, `accountId` | 구매 옵션 ID와 오퍼 토큰을 명시해 Google Play 결제 호출 |
| `purchase(productId, offerToken?, accountId?, purchaseOptionId?)` | 1/2/3/4인자 지원 (`inapp`/`subs`를 2번째 인자로 전달하는 호출도 자동 호환) | Google Play 결제 바텀시트 호출 (완료 시 안드로이드가 자동으로 `grant` + `consume/acknowledge` 수행) |
| `consumePurchase(purchaseToken, productId?, accessToken?)` | `purchaseToken` (필수), `productId`·`accessToken` (선택) | 백엔드 `POST /api/iap/purchases/consume` 호출 및 필요 시 Play SDK 소비 처리 |
| `acknowledgePurchase(purchaseToken, productId?, productType?, accessToken?)` | `purchaseToken` (필수), `productId`·`productType`·`accessToken` (선택) | 백엔드 `POST /api/iap/purchases/acknowledge` 호출 및 필요 시 Play SDK 승인 처리 |
| `finalizePurchase(purchaseToken, productId?, productType?, accessToken?)` | `purchaseToken` (필수) 등 (최대 6인자 지원) | 미완료/재시도 결제 건에 대해 안드로이드가 `grant` → `consume/acknowledge` 일괄 후처리 실행 |
| `queryPurchases()` | - | 현재 유효한 구매 내역 조회 (복원 또는 미소비 확인용) |
| `openPlayStoreSubscriptions(productId?)` | `productId` (선택, 특정 구독 SKU 지정 시 해당 구독 관리 화면으로 직행) | Google Play 스토어 **구독 관리/상태** 딥링크 열기 (`openPlayStoreSubscription` 별칭 지원, `boolean` 반환) |
| `openPlayStoreOrderHistory()` | - | Google Play 스토어 **결제·구매 내역(주문 기록)** 화면 열기 (`boolean` 반환) |
| `openPlayStorePaymentMethods()` | - | Google Play 스토어 **결제 수단 관리** 화면 열기 (`boolean` 반환) |
| `openPlayStoreDeepLink(target, productId?)` | `target`: `'subscriptions' \| 'order_history' \| 'payment_methods' \| 'app_details'` 또는 `https://play.google.com/store/...` URL | 지정 대상 또는 Play 스토어 URL을 스토어 앱(`com.android.vending`)으로 직접 열기 (미설치 시 외부 브라우저 폴백) |
| `getPlayStoreDeepLinkUrl(target, productId?)` | `target`, `productId` (선택) | 실제로 열릴 Google Play 스토어 앱링크 URL 문자열 반환 |

---

### 4. 수신 브라우저 이벤트 (`window.addEventListener`)

1. **`auction-quiz-billing-ready`**: Google Play 연결 상태 변경 시 발생
   - `e.detail`: `{ isReady: boolean }`
2. **`auction-quiz-billing-products`**: 상품 목록 조회 완료 시 발생
   - `e.detail`: `{ success: boolean, products: AuctionQuizBillingProduct[], error: string | null }`
3. **`auction-quiz-billing-purchase`**: 결제 완료/`ITEM_ALREADY_OWNED`/`finalizePurchase` 처리 후 최종 결과 전달 시 발생
   - `e.detail`: `{ status: 'purchased' | 'pending' | 'canceled' | 'failed' | 'already_owned', purchase: AuctionQuizBillingPurchase | null, error: string | null, backendSynced?: boolean, granted?: boolean, consumed?: boolean, acknowledged?: boolean, alreadyProcessed?: boolean, requiresAccessToken?: boolean, httpStatus?: number, grantResponse?: any, consumeResponse?: any, responseCode?: number, reason?: 'item_already_owned' | 'manual_finalize', productId?: string, purchases?: AuctionQuizBillingPurchase[] }`
4. **`auction-quiz-billing-consume`**: 소모성 아이템 소비 완료/실패 시 발생
   - `e.detail`: `{ success: boolean, purchaseToken: string, error: string | null, consumed?: boolean, backendSynced?: boolean, requiresAccessToken?: boolean, httpStatus?: number, response?: any }`
5. **`auction-quiz-billing-acknowledge`**: 승인 완료/실패 시 발생
   - `e.detail`: `{ success: boolean, purchaseToken: string, error: string | null, acknowledged?: boolean, backendSynced?: boolean, requiresAccessToken?: boolean, httpStatus?: number, response?: any }`
6. **`auction-quiz-billing-purchases`**: 앱 구동 자동 동기화·구매 내역 조회·이미 보유 복구 완료 시 발생
   - `e.detail`: `{ success: boolean, purchases: AuctionQuizBillingPurchase[], error: string | null, reason: 'startup_sync' | 'query' | 'item_already_owned' | 'resume_sync', productId?: string, responseCode?: number }`
   - 성공 시 전역 스냅샷에도 자동 저장됩니다: `window.__AUCTION_QUIZ_BILLING__.purchases`, `window.__AUCTION_QUIZ_BILLING__.lastPurchasesSync`
7. **`auction-quiz-billing-deeplink`**: Google Play 스토어 딥링크 요청 실행 결과 전달 시 발생
   - `e.detail`: `{ success: boolean, target: string, url: string, openedInPlayStoreApp: boolean, error: string | null, productId?: string }`
8. **`auction-quiz-billing-event`**: 모든 결제 이벤트를 하나로 수신하는 통합 이벤트
   - `e.detail`: `{ action: 'ready' | 'products' | 'purchase' | 'consume' | 'acknowledge' | 'purchases' | 'deeplink', payload: any }`

---

### 5. 웹 프론트엔드 변경 가이드 및 React Hook 예제

이제 결제 완료 후 **백엔드 검증·지급(`POST /api/iap/quota/grant`)과 Google Play 소비·확정(`POST /api/iap/purchases/consume`, `POST /api/iap/purchases/acknowledge`)까지 Android 앱에서 일괄 처리**하고 최종 결과를 웹으로 전달합니다.

#### 웹 변경 필수 사항 5가지
1. **로그인/세션 갱신 시 `accessToken` 전달**:
   - Supabase 로그인 완료, 세션 복원, 토큰 리프레시 시마다 `window.AuctionQuizBilling?.setAccessToken(session.access_token)`을 호출하세요.
   - 로그아웃 시에는 `window.AuctionQuizBilling?.clearAccessToken()`을 호출하세요.
2. **웹의 중복 `grant`/`consumePurchase` 호출 제거 (플래그 분기)**:
   - `auction-quiz-billing-purchase` 수신 시 `e.detail.backendSynced === true && e.detail.granted === true`이면 Android가 이미 서버 지급과 `consume`/`acknowledge`를 완료한 상태입니다.
   - 웹에서 `POST /api/iap/quota/grant`나 `consumePurchase()`를 다시 호출하지 말고, `onRefreshQuota()`(이용 횟수 재조회)와 완료 안내 UI만 표시하면 됩니다.
3. **토큰 누락(`requiresAccessToken`) 및 실패 재시도 처리**:
   - `e.detail.requiresAccessToken === true`이면 최신 `access_token`을 다시 전달한 뒤 `window.AuctionQuizBilling?.finalizePurchase(purchase.purchaseToken, purchase.productId, purchase.productType)`를 호출해 재처리하세요.
   - 지급(`granted === true`)은 되었지만 소비/확정만 실패(`!consumed` / `!acknowledged`)한 경우 `window.AuctionQuizBilling?.consumePurchase(token, productId)` 또는 `acknowledgePurchase(token, productId, 'subscription')`로 후속 처리를 재요청할 수 있습니다.
4. **앱 구동 시 구매 목록 수신 및 백엔드 상태 동기화 (`startup_sync`)**:
   - Android 앱은 **페이지 로드 완료 + Play Billing 연결 완료**가 모두 충족되는 즉시 1회 `queryPurchases()`를 자동 실행하고, 결과를 `auction-quiz-billing-purchases` 이벤트(`reason: 'startup_sync'`)로 웹에 전달합니다(보유 건이 없어도 `purchases: []`로 1회 전달).
   - 만약 React 컴포넌트 마운트 전에 이벤트가 먼저 발행되었을 수 있으므로, 마운트 시점에 `window.__AUCTION_QUIZ_BILLING__?.lastPurchasesSync` 또는 `window.AuctionQuizBilling?.getCachedPurchases()`를 함께 읽어 백엔드(`POST /api/iap/purchases/sync` 등)와 구매·구독 상태를 동기화하세요.
   - 웹에서 `accessToken`이 준비된 이후에 동기화를 보내야 하므로, `startup_sync`로 받은 목록을 상태에 보관했다가 `accessToken`이 있을 때 백엔드 동기화 API를 호출하는 패턴을 권장합니다.
5. **구독 상태·구매 내역 Google Play 스토어 앱링크(딥링크) 요청**:
   - 사용자 마이페이지/결제내역 화면에서 **"Google Play 구독 관리"** 또는 **"Google Play 구매내역 보기"** 버튼을 누르면 아래 브리지 메서드를 호출하세요.
   - Android 앱은 `com.android.vending`(Play 스토어 앱)으로 직접 연결하며, 스토어 앱이 없는 환경에서는 외부 브라우저로 안전하게 폴백합니다.
   - 또한 웹에서 일반 `<a href="https://play.google.com/store/...">` 링크를 열어도 WebView가 자동으로 가로채 Play 스토어 앱으로 열어줍니다.

```tsx
import { useCallback, useEffect, useState } from 'react';

export function useGooglePlayBilling(accessToken: string | null, onRefreshQuota: () => Promise<void>) {
  const [isReady, setIsReady] = useState(() => window.AuctionQuizBilling?.isBillingReady() ?? false);
  const [products, setProducts] = useState<AuctionQuizBillingProduct[]>([]);
  const [ownedPurchases, setOwnedPurchases] = useState<AuctionQuizBillingPurchase[]>([]);
  const [hasStartupSync, setHasStartupSync] = useState(false);
  const [purchasing, setPurchasing] = useState(false);

  // 1. 웹 로그인 토큰 변경 시 Android 메모리에 동기화
  useEffect(() => {
    if (!window.AuctionQuizBilling) return;
    if (accessToken) {
      window.AuctionQuizBilling.setAccessToken?.(accessToken);
    } else {
      window.AuctionQuizBilling.clearAccessToken?.();
    }
  }, [accessToken]);

  // 2. 앱 구동 시 전달된 Play 구매 목록을 백엔드와 동기화
  const syncOwnedPurchasesWithBackend = useCallback(
    async (purchases: AuctionQuizBillingPurchase[], token: string) => {
      await fetch(`${BACKEND_API_BASE_URL}/api/iap/purchases/sync`, {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          Authorization: `Bearer ${token}`,
        },
        body: JSON.stringify({
          source: 'android_startup_sync',
          purchases: purchases.map((p) => ({
            orderId: p.orderId,
            productId: p.productId,
            purchaseToken: p.purchaseToken,
            productType: p.productType === 'subs' ? 'subscription' : 'inapp',
            purchaseState: p.purchaseState,
            purchaseTime: p.purchaseTime,
            isAcknowledged: p.isAcknowledged,
            isAutoRenewing: p.isAutoRenewing,
          })),
        }),
      });
      await onRefreshQuota();
    },
    [onRefreshQuota],
  );

  useEffect(() => {
    if (!window.AuctionQuizBilling) return;

    setIsReady(window.AuctionQuizBilling.isBillingReady());
    try {
      const cached = JSON.parse(window.AuctionQuizBilling.getCachedProducts() || '[]');
      if (cached.length > 0) setProducts(cached);
    } catch {}

    // React 마운트 전에 startup_sync가 이미 끝났을 수 있으므로 캐시/스냅샷 우선 확인
    const snapshot = window.__AUCTION_QUIZ_BILLING__?.lastPurchasesSync;
    if (snapshot?.success && Array.isArray(snapshot.purchases)) {
      setOwnedPurchases(snapshot.purchases);
      setHasStartupSync(true);
    } else {
      try {
        const cachedPurchases = JSON.parse(window.AuctionQuizBilling.getCachedPurchases?.() || '[]');
        if (Array.isArray(cachedPurchases) && cachedPurchases.length > 0) {
          setOwnedPurchases(cachedPurchases);
          setHasStartupSync(true);
        }
      } catch {}
    }

    const handleReady = (e: Event) => {
      const ready = (e as CustomEvent<{ isReady: boolean }>).detail.isReady;
      setIsReady(ready);
      if (ready) {
        window.AuctionQuizBilling?.queryProductDetails();
      }
    };

    const handleProducts = (e: Event) => {
      const { success, products } = (
        e as CustomEvent<{ success: boolean; products: AuctionQuizBillingProduct[] }>
      ).detail;
      if (success) setProducts(products);
    };

    const handlePurchases = (e: Event) => {
      const detail = (
        e as CustomEvent<{
          success: boolean;
          purchases: AuctionQuizBillingPurchase[];
          reason: string;
        }>
      ).detail;
      if (detail.success) {
        setOwnedPurchases(detail.purchases);
        setHasStartupSync(true);
      }
    };

    const handleDeepLink = (e: Event) => {
      const detail = (
        e as CustomEvent<{
          success: boolean;
          target: string;
          url: string;
          openedInPlayStoreApp: boolean;
          error: string | null;
        }>
      ).detail;
      if (!detail.success && detail.error) {
        alert(`Google Play 이동 실패: ${detail.error}`);
      }
    };

    const handlePurchase = async (e: Event) => {
      setPurchasing(false);
      const detail = (
        e as CustomEvent<{
          status: 'purchased' | 'pending' | 'canceled' | 'failed' | 'already_owned';
          purchase: AuctionQuizBillingPurchase | null;
          error: string | null;
          backendSynced?: boolean;
          granted?: boolean;
          consumed?: boolean;
          acknowledged?: boolean;
          requiresAccessToken?: boolean;
          grantResponse?: any;
          purchases?: AuctionQuizBillingPurchase[];
        }>
      ).detail;

      if (detail.status === 'purchased' || detail.status === 'already_owned') {
        const target = detail.purchase ?? detail.purchases?.[0];

        // Case A: Android가 grant + consume/acknowledge까지 모두 완료한 경우
        if (detail.backendSynced && detail.granted) {
          await onRefreshQuota();
          alert('구매 및 지급이 완료되었습니다!');
          return;
        }

        // Case B: accessToken 누락/만료로 백엔드 검증이 보류된 경우
        if (detail.requiresAccessToken && target && accessToken) {
          window.AuctionQuizBilling?.setAccessToken?.(accessToken);
          window.AuctionQuizBilling?.finalizePurchase?.(
            target.purchaseToken,
            target.productId,
            target.productType ?? 'inapp',
          );
          return;
        }

        // Case C: 구버전 앱(안드로이드 미처리) 하위 호환 또는 부분 실패
        if (target && !detail.granted) {
          // 필요 시 기존 웹 grant 로직 폴백
        } else if (target && detail.granted && target.productType === 'inapp' && !detail.consumed) {
          window.AuctionQuizBilling?.consumePurchase(target.purchaseToken, target.productId);
        } else if (target && detail.granted && target.productType === 'subs' && !detail.acknowledged) {
          window.AuctionQuizBilling?.acknowledgePurchase(target.purchaseToken, target.productId, 'subscription');
        }
      } else if (detail.status === 'canceled') {
        console.log('사용자가 결제를 취소했습니다.');
      } else if (detail.status === 'failed') {
        alert(`결제 오류: ${detail.error || '결제에 실패했습니다.'}`);
      }
    };

    window.addEventListener('auction-quiz-billing-ready', handleReady);
    window.addEventListener('auction-quiz-billing-products', handleProducts);
    window.addEventListener('auction-quiz-billing-purchases', handlePurchases);
    window.addEventListener('auction-quiz-billing-deeplink', handleDeepLink);
    window.addEventListener('auction-quiz-billing-purchase', handlePurchase);

    return () => {
      window.removeEventListener('auction-quiz-billing-ready', handleReady);
      window.removeEventListener('auction-quiz-billing-products', handleProducts);
      window.removeEventListener('auction-quiz-billing-purchases', handlePurchases);
      window.removeEventListener('auction-quiz-billing-deeplink', handleDeepLink);
      window.removeEventListener('auction-quiz-billing-purchase', handlePurchase);
    };
  }, [accessToken, onRefreshQuota]);

  // accessToken과 startup_sync 목록이 준비되면 백엔드 상태 동기화 실행
  useEffect(() => {
    if (!accessToken || !hasStartupSync) return;
    syncOwnedPurchasesWithBackend(ownedPurchases, accessToken).catch(console.error);
  }, [accessToken, hasStartupSync, ownedPurchases, syncOwnedPurchasesWithBackend]);

  const buyProduct = (productId: string, purchaseOptionId?: string, offerToken?: string) => {
    setPurchasing(true);
    if (purchaseOptionId) {
      window.AuctionQuizBilling?.purchaseWithOption(productId, purchaseOptionId, offerToken);
    } else {
      window.AuctionQuizBilling?.purchase(productId, offerToken);
    }
  };

  // 구독 상태 확인 및 구매 내역 Google Play 스토어 딥링크
  const openPlaySubscriptions = (productId?: string) => {
    return window.AuctionQuizBilling?.openPlayStoreSubscriptions(productId) ?? false;
  };

  const openPlayOrderHistory = () => {
    return window.AuctionQuizBilling?.openPlayStoreOrderHistory() ?? false;
  };

  const openPlayPaymentMethods = () => {
    return window.AuctionQuizBilling?.openPlayStorePaymentMethods() ?? false;
  };

  return {
    isReady,
    products,
    ownedPurchases,
    purchasing,
    buyProduct,
    openPlaySubscriptions,
    openPlayOrderHistory,
    openPlayPaymentMethods,
  };
}
```

#### Google Play 스토어 앱링크(딥링크) 타겟 표

| 호출 방법 | 열리는 Google Play 화면 | 생성 URL |
| --- | --- | --- |
| `window.AuctionQuizBilling?.openPlayStoreSubscriptions()` | 내 Google Play 정기 결제 목록 | `https://play.google.com/store/account/subscriptions` |
| `window.AuctionQuizBilling?.openPlayStoreSubscriptions('quiz_pass_monthly')` | 특정 구독 상품 상세 관리 화면 | `https://play.google.com/store/account/subscriptions?sku=quiz_pass_monthly&package=com.auctionquiz.app` |
| `window.AuctionQuizBilling?.openPlayStoreOrderHistory()` | Google Play 주문/구매 내역 | `https://play.google.com/store/account/orderhistory` |
| `window.AuctionQuizBilling?.openPlayStorePaymentMethods()` | Google Play 결제 수단 관리 | `https://play.google.com/store/paymentmethods` |
| `window.AuctionQuizBilling?.openPlayStoreDeepLink('app_details')` | Play 스토어 앱 상세 페이지 | `https://play.google.com/store/apps/details?id=com.auctionquiz.app` |

### 8. 출시 전 체크리스트

- [x] `app/build.gradle.kts`의 `applicationId`가 `com.auctionquiz.app`으로 설정됨
- [x] `gradle/libs.versions.toml` 및 `app/build.gradle.kts`에 `play-services-ads:25.6.0` 추가됨
- [x] `.env.example`에 **Google 공식 테스트 ID** 입력됨
- [x] `app/src/main/AndroidManifest.xml`에 `${ADMOB_APP_ID}` `<meta-data>` 추가됨
- [x] `AdMobManager.kt` 및 `AuctionQuizApp.kt`의 `AdEventListener` 연결됨 (`MobileAds.initialize` 포함)
- [ ] `app/google-services.json`(또는 GitHub Secret `GOOGLE_SERVICES_JSON`)의 `project_id`와 `package_name` 일치 확인
- [ ] `.env`(또는 GitHub Secrets)에 **실제 AdMob ID 5개** 입력 (앱 ID `~` 형식, 광고 단위 ID `/` 형식 확인)
- [x] `.github/workflows/release.yml` 키스토어 환경변수(`KEYSTORE_PATH`) 및 가독화 파일 아티팩트 업로드 설정 완료
- [x] 릴리스 코드 난독화(`isMinifyEnabled = true`, R8) 및 자원 축소(`isShrinkResources = true`) 활성화
- [x] `app/proguard-rules.pro`에 WebView JS 브리지(`@JavascriptInterface`) 및 모델 클래스 보존 규칙 적용
- [x] 네이티브 디버그 기호 자동 추출(`ndk { debugSymbolLevel = "FULL" }`) 설정 완료

---

## Google Play Console 배포 경고 해결 가이드

Google Play Console에 버전 코드 1의 App Bundle(AAB)을 업로드할 때 나타나는 2가지 경고의 원인과 해결 내용입니다.

### 1. 가독화 파일(mapping.txt) 미업로드 경고

> **경고 내용**: *"이 App Bundle 유형과 연결된 가독화 파일이 없습니다. 난독화된 코드(R8/proguard)를 사용하는 경우 가독화 파일을 업로드하면 비정상 종료 및 ANR을 더 쉽게 분석하고 디버그할 수 있습니다. R8/proguard를 사용하면 앱 크기를 줄이는 데 도움이 됩니다."*

- **발생 원인**: 기존 설정에서 `buildTypes.release`의 `isMinifyEnabled`가 `false`로 꺼져 있어 R8 코드 난독화/최적화 및 `mapping.txt` 파일이 생성되지 않았습니다.
- **적용된 해결책**:
  1. `app/build.gradle.kts`에서 `isMinifyEnabled = true` 및 `isShrinkResources = true`를 활성화하여 불필요한 코드를 제거하고 앱 용량을 최적화했습니다.
  2. `app/proguard-rules.pro`에 웹뷰 브리지 및 모델 보존 규칙을 지정했습니다:
     - `@JavascriptInterface`가 붙은 모든 브리지 메서드 보존 (`window.AuctionQuizApp`, `window.AuctionQuizAds`)
     - 패키지 내 브리지 및 데이터 전송 모델(`PushMessage`, `NetworkStatus` 등) 보존
     - 크래시 스택 트레이스 추적용 소스 파일 라인 번호 속성(`SourceFile`, `LineNumberTable`) 유지
- **Play Console 반영 방식**:
  - Gradle의 `bundleRelease` 작업 시 생성된 가독화 맵(`mapping.txt`)이 AAB 내부의 `BUNDLE-METADATA/com.android.tools.build.obfuscation/proguard.map` 경로에 **자동으로 패키징**됩니다.
  - 새로 빌드된 AAB를 Play Console에 업로드하면 별도의 수동 파일 업로드 없이 가독화가 자동 처리됩니다.
  - 필요 시 수동 업로드 경로:
    - 로컬 빌드 파일: `app/build/outputs/mapping/release/mapping.txt`
    - GitHub Actions 빌드: `auction-quiz-release-mapping` 아티팩트로 다운로드 가능

### 2. 네이티브 디버그 기호(Native Debug Symbols) 미업로드 경고

> **경고 내용**: *"이 App Bundle 아티팩트 유형은 네이티브 코드를 포함하며 아직 디버그 기호가 업로드되지 않았습니다. 비정상 종료 및 ANR을 더 쉽게 분석하고 디버그할 수 있도록 기호 파일을 업로드하는 것이 좋습니다."*

- **발생 원인**: AdMob SDK(`play-services-ads`), Firebase 등 서드파티 라이브러리 내부에 포함된 C/C++ 네이티브 바이너리(`.so`)에 대한 디버그 심볼 메타데이터가 번들에 포함되지 않았습니다.
- **적용된 해결책**:
  - `app/build.gradle.kts`의 `buildTypes.release` 블록에 아래 설정을 적용했습니다:
    ```kotlin
    ndk {
      debugSymbolLevel = "FULL"
    }
    ```
- **Play Console 반영 방식**:
  - Android Gradle Plugin이 AAB 빌드 시 `extractReleaseNativeDebugMetadata` 작업을 자동으로 수행하여 네이티브 심볼을 App Bundle에 **직접 포함**시킵니다.
  - 다음 번들 업로드 시 Play Console이 네이티브 크래시 및 ANR 스택 트레이스를 자동으로 심볼화(symbolication)하여 분석해 주며 경고가 해소됩니다.