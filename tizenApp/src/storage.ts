const PREFIX = 'nuvio_tv_v1:';
const CACHE_PREFIX = 'nuvio_tv_cache_v1:';

interface CacheEnvelope<T> {
  t: number;
  v: T;
}

export interface TvSettings {
  streamingServerUrl: string;
  subtitleSizePx: number;
  subtitleOffsetMs: number;
  autoPlayNext: boolean;
  themeId: string;
}

const DEFAULT_SETTINGS: TvSettings = {
  streamingServerUrl: '',
  subtitleSizePx: 44,
  subtitleOffsetMs: 0,
  autoPlayNext: true,
  themeId: 'white',
};

function safeStorage(): Storage | null {
  try {
    return typeof window !== 'undefined' && window.localStorage ? window.localStorage : null;
  } catch (_e) {
    return null;
  }
}

export function loadJson<T>(key: string, fallback: T): T {
  const s = safeStorage();
  if (!s) return fallback;
  try {
    const raw = s.getItem(PREFIX + key);
    if (!raw) return fallback;
    return JSON.parse(raw) as T;
  } catch (_e) {
    return fallback;
  }
}

export function saveJson(key: string, value: unknown): void {
  const s = safeStorage();
  if (!s) return;
  try {
    s.setItem(PREFIX + key, JSON.stringify(value));
  } catch (_e) {
    evictOldestCacheEntries(12);
    try {
      s.setItem(PREFIX + key, JSON.stringify(value));
    } catch (_e2) {
      // ignore storage full
    }
  }
}

export function removeKey(key: string): void {
  const s = safeStorage();
  if (!s) return;
  try {
    s.removeItem(PREFIX + key);
  } catch (_e) {
    // ignore
  }
}

export function getCached<T>(key: string, maxAgeMs: number): { value: T; stale: boolean } | null {
  const s = safeStorage();
  if (!s) return null;
  try {
    const raw = s.getItem(CACHE_PREFIX + key);
    if (!raw) return null;
    const parsed = JSON.parse(raw) as CacheEnvelope<T>;
    if (!parsed || typeof parsed.t !== 'number') return null;
    const age = Date.now() - parsed.t;
    return {
      value: parsed.v,
      stale: age > maxAgeMs,
    };
  } catch (_e) {
    return null;
  }
}

export function setCached<T>(key: string, value: T): void {
  const s = safeStorage();
  if (!s) return;
  const payload = JSON.stringify({ t: Date.now(), v: value });
  try {
    s.setItem(CACHE_PREFIX + key, payload);
  } catch (_e) {
    evictOldestCacheEntries(20);
    try {
      s.setItem(CACHE_PREFIX + key, payload);
    } catch (_e2) {
      // ignore
    }
  }
}

export function clearHttpCache(): void {
  const s = safeStorage();
  if (!s) return;
  const toDelete: string[] = [];
  for (let i = 0; i < s.length; i++) {
    const k = s.key(i);
    if (k && k.indexOf(CACHE_PREFIX) === 0) {
      toDelete.push(k);
    }
  }
  for (let i = 0; i < toDelete.length; i++) {
    s.removeItem(toDelete[i]);
  }
}

function evictOldestCacheEntries(count: number): void {
  const s = safeStorage();
  if (!s) return;
  const entries: Array<{ key: string; t: number }> = [];
  for (let i = 0; i < s.length; i++) {
    const k = s.key(i);
    if (!k || k.indexOf(CACHE_PREFIX) !== 0) continue;
    let ts = 0;
    try {
      const parsed = JSON.parse(s.getItem(k) || '{}') as { t?: number };
      if (typeof parsed.t === 'number') ts = parsed.t;
    } catch (_e) {
      ts = 0;
    }
    entries.push({ key: k, t: ts });
  }
  entries.sort(function (a, b) {
    return a.t - b.t;
  });
  const limit = Math.min(count, entries.length);
  for (let i = 0; i < limit; i++) {
    s.removeItem(entries[i].key);
  }
}

export function loadSettings(): TvSettings {
  const stored = loadJson<Partial<TvSettings>>('tv_settings', {});
  return {
    streamingServerUrl:
      typeof stored.streamingServerUrl === 'string'
        ? stored.streamingServerUrl.trim()
        : DEFAULT_SETTINGS.streamingServerUrl,
    subtitleSizePx:
      typeof stored.subtitleSizePx === 'number' && stored.subtitleSizePx >= 24 && stored.subtitleSizePx <= 72
        ? stored.subtitleSizePx
        : DEFAULT_SETTINGS.subtitleSizePx,
    subtitleOffsetMs:
      typeof stored.subtitleOffsetMs === 'number'
        ? stored.subtitleOffsetMs
        : DEFAULT_SETTINGS.subtitleOffsetMs,
    autoPlayNext:
      typeof stored.autoPlayNext === 'boolean' ? stored.autoPlayNext : DEFAULT_SETTINGS.autoPlayNext,
    themeId:
      typeof stored.themeId === 'string' && stored.themeId.trim()
        ? stored.themeId.trim()
        : DEFAULT_SETTINGS.themeId,
  };
}

export function saveSettings(next: TvSettings): void {
  saveJson('tv_settings', next);
}

export function isItemWatched(key: string): boolean {
  const map = loadJson<Record<string, boolean>>('watched_items', {});
  return Boolean(map[key]);
}

export function toggleItemWatched(key: string): boolean {
  const map = loadJson<Record<string, boolean>>('watched_items', {});
  const next = !map[key];
  if (next) {
    map[key] = true;
  } else {
    delete map[key];
  }
  saveJson('watched_items', map);
  return next;
}

export function getOrCreateClientId(): string {
  const existing = loadJson<string>('client_id', '');
  if (existing) return existing;
  const generated =
    'tizen-' +
    Date.now().toString(36) +
    '-' +
    Math.floor(Math.random() * 1e9).toString(36);
  saveJson('client_id', generated);
  return generated;
}
