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