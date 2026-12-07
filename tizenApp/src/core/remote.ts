export type RemoteAction =
  | 'UP'
  | 'DOWN'
  | 'LEFT'
  | 'RIGHT'
  | 'ENTER'
  | 'BACK'
  | 'PLAY'
  | 'PAUSE'
  | 'PLAY_PAUSE'
  | 'FF'
  | 'RW'
  | 'STOP'
  | 'RED'
  | 'GREEN'
  | 'YELLOW'
  | 'BLUE';

declare global {
  interface Window {
    tizen?: {
      tvinputdevice?: {
        registerKey?: (keyName: string) => void;
        registerKeyBatch?: (keys: string[], okCb?: () => void, errCb?: () => void) => void;
      };
      application?: {
        getCurrentApplication?: () => { exit: () => void };
      };
    };
  }
}

const TV_KEYS = [
  'MediaPlay',
  'MediaPause',
  'MediaPlayPause',
  'MediaFastForward',
  'MediaRewind',
  'MediaStop',
  'ColorF0Red',
  'ColorF1Green',
  'ColorF2Yellow',
  'ColorF3Blue',
  '0',
  '1',
  '2',
  '3',
  '4',
  '5',
  '6',
  '7',
  '8',
  '9',
];

export function registerTizenRemoteKeys(): void {
  try {
    const dev = window.tizen && window.tizen.tvinputdevice;
    if (!dev) return;
    if (typeof dev.registerKeyBatch === 'function') {
      dev.registerKeyBatch(TV_KEYS);
    } else if (typeof dev.registerKey === 'function') {
      for (let i = 0; i < TV_KEYS.length; i++) {
        try {
          dev.registerKey(TV_KEYS[i]);
        } catch (_e) {
          // ignore unsupported key
        }
      }
    }
  } catch (_e) {
    // ignore outside Tizen
  }
}

export function exitTizenApplication(): void {
  try {
    if (window.tizen && window.tizen.application && window.tizen.application.getCurrentApplication) {
      window.tizen.application.getCurrentApplication().exit();
    }
  } catch (_e) {
    // ignore
  }
}

export function mapKeyEventToAction(e: KeyboardEvent, isInputFocused: boolean): RemoteAction | null {
  const code = e.keyCode;
  if (code === 10009 || code === 27) return 'BACK';
  if (code === 8 && !isInputFocused) return 'BACK';

  if (isInputFocused) {
    if (code === 13) return 'ENTER';
    if (code === 38) return 'UP';
    if (code === 40) return 'DOWN';
    return null;
  }

  switch (code) {
    case 38:
      return 'UP';
    case 40:
      return 'DOWN';
    case 37:
      return 'LEFT';
    case 39:
      return 'RIGHT';
    case 13:
      return 'ENTER';
    case 415:
      return 'PLAY';
    case 19:
      return 'PAUSE';
    case 10252:
    case 32:
      return 'PLAY_PAUSE';
    case 417:
      return 'FF';
    case 412:
      return 'RW';
    case 413:
      return 'STOP';
    case 403:
      return 'RED';
    case 404:
      return 'GREEN';
    case 405:
      return 'YELLOW';
    case 406:
      return 'BLUE';
    default:
      return null;
  }
}

export function attachRemoteListener(handler: (action: RemoteAction) => boolean): () => void {
  let lastDirTime = 0;
  const onKeyDown = function (e: KeyboardEvent): void {
    const active = document.activeElement as HTMLElement | null;
    const isInput =
      active !== null &&
      (active.tagName === 'INPUT' || active.tagName === 'TEXTAREA');
    const action = mapKeyEventToAction(e, isInput);
    if (!action) return;

    if (
      e.repeat &&
      (action === 'UP' || action === 'DOWN' || action === 'LEFT' || action === 'RIGHT')
    ) {
      const now = Date.now();
      if (now - lastDirTime < 55) {
        e.preventDefault();
        return;
      }
      lastDirTime = now;
    } else if (action === 'UP' || action === 'DOWN' || action === 'LEFT' || action === 'RIGHT') {
      lastDirTime = Date.now();
    }

    const handled = handler(action);
    if (handled || action === 'BACK' || action === 'ENTER') {
      e.preventDefault();
    }
  };

  window.addEventListener('keydown', onKeyDown, true);
  return function () {
    window.removeEventListener('keydown', onKeyDown, true);
  };
}
