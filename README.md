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