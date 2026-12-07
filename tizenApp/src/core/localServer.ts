import { probeStreamingServer } from '../api/addons';
import { loadSettings } from '../storage';

export const BUILTIN_SERVER_URL = 'http://127.0.0.1:11471';
export const STREMIO_LOCAL_SERVER_URL = 'http://127.0.0.1:11470';

export interface StreamingServerStatus {
  online: boolean;
  url: string;
  mode: 'builtin' | 'stremio-local' | 'custom' | 'offline';
}

export interface TorrentLiveStats {
  active: boolean;
  ready: boolean;
  peers: number;
  downloadSpeed: number;
  downloaded: number;
}

interface TizenRuntime {
  ApplicationControl?: new (operation: string) => unknown;
  application?: {
    getCurrentApplication?: () => {
      appInfo?: { packageId?: string };
    };
    launchAppControl?: (
      control: unknown,
      id: string,
      onSuccess?: () => void,
      onError?: (err: unknown) => void
    ) => void;
  };
}

let activeUrl = '';
let activeMode: StreamingServerStatus['mode'] = 'offline';
let inFlightBoot: Promise<StreamingServerStatus> | null = null;

function getTizenRuntime(): TizenRuntime | null {
  try {
    const w = window as unknown as { tizen?: TizenRuntime };
    return w && w.tizen ? w.tizen : null;
  } catch (_e) {
    return null;
  }
}

function launchBuiltinTizenService(): void {
  const tz = getTizenRuntime();
  if (!tz || !tz.application || !tz.ApplicationControl || !tz.application.launchAppControl) {
    return;
  }
  try {
    let pkgId = 'NuvioTV001';
    if (tz.application.getCurrentApplication) {
      const app = tz.application.getCurrentApplication();
      if (app && app.appInfo && app.appInfo.packageId) {
        pkgId = app.appInfo.packageId;
      }
    }
    const control = new tz.ApplicationControl('http://tizen.org/appcontrol/operation/service');
    tz.application.launchAppControl(
      control,
      pkgId + '.TorrentService',
      function () {
        // service started
      },
      function () {
        // ignore if unsupported in preview
      }
    );
  } catch (_e) {
    // ignore outside Tizen
  }
}

function sleep(ms: number): Promise<void> {
  return new Promise((resolve) => {
    window.setTimeout(resolve, ms);
  });
}

export async function ensureLocalStreamingServer(
  forceRestart = false
): Promise<StreamingServerStatus> {
  if (!forceRestart && activeUrl) {
    const quick = await probeStreamingServer(activeUrl);
    if (quick.ok) {
      return { online: true, url: activeUrl, mode: activeMode };
    }
  }
  if (!forceRestart && inFlightBoot) {
    return inFlightBoot;
  }

  inFlightBoot = (async () => {
    const customUrl = loadSettings().streamingServerUrl;
    if (customUrl) {
      const customProbe = await probeStreamingServer(customUrl);
      if (customProbe.ok) {
        activeUrl = customProbe.url;
        activeMode = 'custom';
        return { online: true, url: activeUrl, mode: activeMode };
      }
    }

    // 1. Check built-in Nuvio Tizen P2P Service (127.0.0.1:11471)
    const firstProbe = await probeStreamingServer(BUILTIN_SERVER_URL);
    if (firstProbe.ok) {
      activeUrl = BUILTIN_SERVER_URL;
      activeMode = 'builtin';
      return { online: true, url: activeUrl, mode: activeMode };
    }

    // 2. Launch built-in Tizen Node.js Web Service and wait briefly
    launchBuiltinTizenService();
    if (getTizenRuntime()) {
      for (let i = 0; i < 14; i++) {
        await sleep(300);
        const poll = await probeStreamingServer(BUILTIN_SERVER_URL);
        if (poll.ok) {
          activeUrl = BUILTIN_SERVER_URL;
          activeMode = 'builtin';
          return { online: true, url: activeUrl, mode: activeMode };
        }
      }
    }

    // 3. Fallback to Stremio's local TV server if present (127.0.0.1:11470)
    const stremioProbe = await probeStreamingServer(STREMIO_LOCAL_SERVER_URL);
    if (stremioProbe.ok) {
      activeUrl = STREMIO_LOCAL_SERVER_URL;
      activeMode = 'stremio-local';
      return { online: true, url: activeUrl, mode: activeMode };
    }

    // In browser preview (not TV), return custom if set even if unreachable, else empty
    activeUrl = customUrl ? customUrl.replace(/\/+$/, '') : '';
    activeMode = 'offline';
    return { online: false, url: activeUrl, mode: 'offline' };
  })();

  try {
    return await inFlightBoot;
  } finally {
    inFlightBoot = null;
  }
}

export function getActiveStreamingServerUrl(): string {
  const custom = loadSettings().streamingServerUrl;
  if (activeUrl) return activeUrl;
  return custom ? custom.trim().replace(/\/+$/, '') : '';
}

export function getStreamingServerStatus(): StreamingServerStatus {
  return {
    online: Boolean(activeUrl),
    url: activeUrl || BUILTIN_SERVER_URL,
    mode: activeUrl ? activeMode : 'offline',
  };
}

export async function fetchTorrentStats(infoHash: string): Promise<TorrentLiveStats | null> {
  const base = activeUrl || BUILTIN_SERVER_URL;
  if (!infoHash || base.indexOf(':11471') < 0) return null;
  try {
    const resp = await fetch(base + '/stats/' + encodeURIComponent(infoHash.toLowerCase()), {
      method: 'GET',
    });
    if (!resp.ok) return null;
    return (await resp.json()) as TorrentLiveStats;
  } catch (_e) {
    return null;
  }
}

export async function destroyActiveTorrent(): Promise<void> {
  const base = activeUrl;
  if (!base || base.indexOf(':11471') < 0) return;
  try {
    await fetch(base + '/destroy', { method: 'GET' });
  } catch (_e) {
    // ignore cleanup errors
  }
}
