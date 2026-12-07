import { DEFAULT_GUEST_ADDON_URLS, NUVIO_CLOUD_CONFIG } from '../config';
import { getOrCreateClientId, loadJson, removeKey, saveJson } from '../storage';

export interface CloudUser {
  id: string;
  email?: string;
}

export interface CloudSession {
  accessToken: string;
  refreshToken: string;
  expiresAtMs: number;
  user: CloudUser;
}

export interface NuvioProfile {
  id: string;
  profile_index: number;
  name: string;
  avatar_color_hex: string;
  avatar_url?: string | null;
  uses_primary_addons?: boolean;
}

export interface AddonRecord {
  url: string;
  name: string;
  enabled: boolean;
  sort_order: number;
}

export interface LibraryEntry {
  content_id: string;
  content_type: string;
  name: string;
  poster?: string | null;
  poster_shape?: string;
  background?: string | null;
  logo?: string | null;
  description?: string | null;
  release_info?: string | null;
  imdb_rating?: number | null;
  genres?: string[];
  addon_base_url?: string | null;
  added_at?: number;
}

export interface WatchProgressRecord {
  content_id: string;
  content_type: string;
  video_id: string;
  season?: number | null;
  episode?: number | null;
  position: number;
  duration: number;
  last_watched: number;
  progress_key: string;
}

export interface DeviceLinkSession {
  deviceCode: string;
  userCode: string;
  verificationUrl: string;
  pollIntervalMs: number;
  nonce: string;
}

const SESSION_KEY = 'cloud_session';
const GUEST_MODE_KEY = 'guest_mode';
const ACTIVE_PROFILE_KEY = 'active_profile_idx';
const CACHED_PROFILES_KEY = 'cached_profiles';
const CACHED_ADDONS_KEY = 'cached_addons';
const CACHED_LIBRARY_KEY = 'cached_library';
const CACHED_PROGRESS_KEY = 'cached_progress';

function createNonce(): string {
  const bytes: string[] = [];
  for (let i = 0; i < 16; i++) {
    const val = Math.floor(Math.random() * 256);
    bytes.push((val < 16 ? '0' : '') + val.toString(16));
  }
  return (
    bytes.slice(0, 4).join('') +
    '-' +
    bytes.slice(4, 6).join('') +
    '-' +
    bytes.slice(6, 8).join('') +
    '-' +
    bytes.slice(8, 10).join('') +
    '-' +
    bytes.slice(10, 16).join('')
  );
}

export function formatDeviceCode(raw: string): string {
  const clean = raw.toUpperCase().replace(/[^A-Z0-9]/g, '').slice(0, 6);
  return clean.length <= 3 ? clean : clean.slice(0, 3) + '-' + clean.slice(3);
}

async function httpJson<T>(
  path: string,
  options: {
    method?: string;
    body?: unknown;
    token?: string;
    timeoutMs?: number;
  }
): Promise<{ status: number; data: T | null; rawText: string }> {
  const headers: Record<string, string> = {
    apikey: NUVIO_CLOUD_CONFIG.anonKey,
    'Content-Type': 'application/json',
    Authorization: 'Bearer ' + (options.token || NUVIO_CLOUD_CONFIG.anonKey),
  };

  let controller: AbortController | null = null;
  let timerId: number | null = null;
  if (typeof AbortController !== 'undefined') {
    controller = new AbortController();
    const timeout = options.timeoutMs || 10000;
    timerId = window.setTimeout(function () {
      if (controller) controller.abort();
    }, timeout);
  }

  try {
    const resp = await fetch(NUVIO_CLOUD_CONFIG.backendUrl + path, {
      method: options.method || 'GET',
      headers: headers,
      body: options.body !== undefined ? JSON.stringify(options.body) : undefined,
      signal: controller ? controller.signal : undefined,
    });
    const rawText = await resp.text();
    let parsed: T | null = null;
    if (rawText) {
      try {
        parsed = JSON.parse(rawText) as T;
      } catch (_e) {
        parsed = null;
      }
    }
    return { status: resp.status, data: parsed, rawText: rawText };
  } finally {
    if (timerId !== null) {
      window.clearTimeout(timerId);
    }
  }
}

export class NuvioCloudClient {
  private session: CloudSession | null = null;
  private guestMode = false;
  private activeProfileIndex = 1;
  private profiles: NuvioProfile[] = [];

  constructor() {
    this.session = loadJson<CloudSession | null>(SESSION_KEY, null);
    this.guestMode = loadJson<boolean>(GUEST_MODE_KEY, false);
    this.activeProfileIndex = loadJson<number>(ACTIVE_PROFILE_KEY, 1);
    this.profiles = loadJson<NuvioProfile[]>(CACHED_PROFILES_KEY, []);
  }

  public isSignedIn(): boolean {
    return this.session !== null && Boolean(this.session.accessToken);
  }

  public isGuest(): boolean {
    return this.guestMode && !this.isSignedIn();
  }

  public hasEntryMode(): boolean {
    return this.isSignedIn() || this.guestMode;
  }

  public getUserEmail(): string {
    if (this.session && this.session.user && this.session.user.email) {
      return this.session.user.email;
    }
    return this.isGuest() ? 'Guest Mode' : '';
  }

  public getProfiles(): NuvioProfile[] {
    return this.profiles;
  }

  public getActiveProfileIndex(): number {
    return this.activeProfileIndex;
  }

  public getEffectiveAddonProfileId(): number {
    const active = this.profiles.find((p) => p.profile_index === this.activeProfileIndex);
    if (active && active.profile_index !== 1 && active.uses_primary_addons) {
      return 1;
    }
    return this.activeProfileIndex || 1;
  }

  public setActiveProfileIndex(profileIndex: number): void {
    this.activeProfileIndex = profileIndex;
    saveJson(ACTIVE_PROFILE_KEY, profileIndex);
  }

  public enterGuestMode(): void {
    this.guestMode = true;
    this.profiles = [
      {
        id: 'guest-1',
        profile_index: 1,
        name: 'Guest',
        avatar_color_hex: '#3A7AFE',
      },
    ];
    saveJson(GUEST_MODE_KEY, true);
    saveJson(CACHED_PROFILES_KEY, this.profiles);
  }

  public signOut(): void {
    this.session = null;
    this.guestMode = false;
    this.profiles = [];
    this.activeProfileIndex = 1;
    removeKey(SESSION_KEY);
    removeKey(GUEST_MODE_KEY);
    removeKey(CACHED_PROFILES_KEY);
    removeKey(CACHED_ADDONS_KEY);
    removeKey(CACHED_LIBRARY_KEY);
    removeKey(CACHED_PROGRESS_KEY);
  }

  private saveSession(session: CloudSession): void {
    this.session = session;
    this.guestMode = false;
    saveJson(SESSION_KEY, session);
    saveJson(GUEST_MODE_KEY, false);
  }

  public async ensureValidAccessToken(): Promise<string | null> {
    if (!this.session) return null;
    if (Date.now() < this.session.expiresAtMs - 60 * 1000) {
      return this.session.accessToken;
    }
    return this.refreshSession();
  }

  public async refreshSession(): Promise<string | null> {
    if (!this.session || !this.session.refreshToken) return null;
    const res = await httpJson<{
      access_token?: string;
      refresh_token?: string;
      expires_in?: number;
      user?: CloudUser;
    }>('/auth/v1/token?grant_type=refresh_token', {
      method: 'POST',
      body: { refresh_token: this.session.refreshToken },
    });
    if (res.status >= 200 && res.status < 300 && res.data && res.data.access_token) {
      this.saveSession({
        accessToken: res.data.access_token,
        refreshToken: res.data.refresh_token || this.session.refreshToken,
        expiresAtMs: Date.now() + (res.data.expires_in || 3600) * 1000,
        user: res.data.user || this.session.user,
      });
      return this.session ? this.session.accessToken : null;
    }
    if (res.status === 400 || res.status === 401 || res.status === 403) {
      this.signOut();
    }
    return null;
  }

  public async signInWithEmail(email: string, password: string): Promise<{ ok: boolean; error?: string }> {
    const res = await httpJson<{
      access_token?: string;
      refresh_token?: string;
      expires_in?: number;
      user?: CloudUser;
      error_description?: string;
      msg?: string;
      message?: string;
    }>('/auth/v1/token?grant_type=password', {
      method: 'POST',
      body: { email: email.trim(), password: password },
    });

    if (res.status >= 200 && res.status < 300 && res.data && res.data.access_token && res.data.user) {
      this.saveSession({
        accessToken: res.data.access_token,
        refreshToken: res.data.refresh_token || '',
        expiresAtMs: Date.now() + (res.data.expires_in || 3600) * 1000,
        user: res.data.user,
      });
      return { ok: true };
    }
    const errMsg =
      (res.data && (res.data.error_description || res.data.msg || res.data.message)) ||
      'Invalid email or password (' + res.status + ')';
    return { ok: false, error: errMsg };
  }

  public async startDeviceLink(): Promise<DeviceLinkSession | null> {
    const nonce = createNonce();
    const res = await httpJson<
      Array<{
        device_code?: string;
        user_code?: string;
        verification_uri_complete?: string;
        poll_interval_seconds?: number;
      }>
    >('/rest/v1/rpc/start_device_login_session', {
      method: 'POST',
      body: {
        p_device_nonce: nonce,
        p_redirect_base_url: NUVIO_CLOUD_CONFIG.deviceLinkUrl,
        p_device_name: NUVIO_CLOUD_CONFIG.deviceName,
        p_device_type: 'mobile',
      },
    });
    const row = Array.isArray(res.data) ? res.data[0] : res.data;
    if (
      !row ||
      typeof row !== 'object' ||
      !row.device_code ||
      !row.user_code ||
      !row.verification_uri_complete
    ) {
      return null;
    }
    const sec = Math.max(2, Math.min(10, row.poll_interval_seconds || 3));
    return {
      deviceCode: row.device_code,
      userCode: formatDeviceCode(row.user_code),
      verificationUrl: row.verification_uri_complete,
      pollIntervalMs: sec * 1000,
      nonce: nonce,
    };
  }

  public async pollDeviceLink(session: DeviceLinkSession): Promise<'pending' | 'approved' | 'expired'> {
    const res = await httpJson<Array<{ status?: string }>>('/rest/v1/rpc/poll_tv_login_session', {
      method: 'POST',
      body: {
        p_code: session.deviceCode,
        p_device_nonce: session.nonce,
      },
    });
    const row = Array.isArray(res.data) ? res.data[0] : res.data;
    const st = row && row.status ? String(row.status).trim().toLowerCase() : 'expired';
    if (st === 'approved') {
      const exchanged = await this.completeDeviceLink(session);
      return exchanged ? 'approved' : 'expired';
    }
    if (st === 'pending') return 'pending';
    return 'expired';
  }

  private async completeDeviceLink(session: DeviceLinkSession): Promise<boolean> {
    const res = await httpJson<{
      access_token?: string;
      refresh_token?: string;
      expires_in?: number;
      user?: CloudUser;
    }>('/functions/v1/tv-logins-exchange', {
      method: 'POST',
      body: {
        code: session.deviceCode,
        device_nonce: session.nonce,
      },
    });
    if (res.status < 200 || res.status >= 300 || !res.data || !res.data.access_token) {
      return false;
    }
    let user = res.data.user;
    if (!user) {
      const userRes = await httpJson<CloudUser>('/auth/v1/user', {
        method: 'GET',
        token: res.data.access_token,
      });
      if (userRes.data && userRes.data.id) {
        user = userRes.data;
      }
    }
    if (!user) {
      user = { id: 'nuvio-user' };
    }
    this.saveSession({
      accessToken: res.data.access_token,
      refreshToken: res.data.refresh_token || '',
      expiresAtMs: Date.now() + (res.data.expires_in || 3600) * 1000,
      user: user,
    });
    return true;
  }

  private async rpcAuthed<T>(fnName: string, params: unknown): Promise<T | null> {
    let token = await this.ensureValidAccessToken();
    if (!token) return null;
    let res = await httpJson<T>('/rest/v1/rpc/' + fnName, {
      method: 'POST',
      body: params,
      token: token,
    });
    if (res.status === 401) {
      token = await this.refreshSession();
      if (!token) return null;
      res = await httpJson<T>('/rest/v1/rpc/' + fnName, {
        method: 'POST',
        body: params,
        token: token,
      });
    }
    return res.status >= 200 && res.status < 300 ? res.data : null;
  }

  public getCachedProfiles(): NuvioProfile[] {
    return this.profiles;
  }

  public async pullProfiles(): Promise<NuvioProfile[]> {
    if (!this.isSignedIn()) return this.profiles;
    const rows = await this.rpcAuthed<NuvioProfile[]>('sync_pull_profiles', {});
    if (Array.isArray(rows) && rows.length > 0) {
      this.profiles = rows.slice().sort((a, b) => a.profile_index - b.profile_index);
      const found = this.profiles.find((p) => p.profile_index === this.activeProfileIndex);
      if (!found) {
        this.activeProfileIndex = this.profiles[0].profile_index;
        saveJson(ACTIVE_PROFILE_KEY, this.activeProfileIndex);
      }
      saveJson(CACHED_PROFILES_KEY, this.profiles);
    }
    return this.profiles;
  }

  public getCachedAddons(): AddonRecord[] {
    const cached = loadJson<AddonRecord[]>(CACHED_ADDONS_KEY, []);
    if (cached.length > 0) return cached;
    return DEFAULT_GUEST_ADDON_URLS.map((url, idx) => ({
      url: url,
      name: '',
      enabled: true,
      sort_order: idx,
    }));
  }

  public async pullAddons(): Promise<AddonRecord[]> {
    if (!this.isSignedIn()) {
      return this.getCachedAddons();
    }
    let token = await this.ensureValidAccessToken();
    if (!token) return this.getCachedAddons();
    const profileId = this.getEffectiveAddonProfileId();
    const path = '/rest/v1/addons?select=*&profile_id=eq.' + profileId + '&order=sort_order.asc';
    let res = await httpJson<AddonRecord[]>(path, { method: 'GET', token: token });
    if (res.status === 401) {
      token = await this.refreshSession();
      if (!token) return this.getCachedAddons();
      res = await httpJson<AddonRecord[]>(path, { method: 'GET', token: token });
    }
    if (res.status >= 200 && res.status < 300 && Array.isArray(res.data)) {
      const normalized = res.data.map((row, i) => ({
        url: row.url,
        name: row.name || '',
        enabled: row.enabled !== false,
        sort_order: typeof row.sort_order === 'number' ? row.sort_order : i,
      }));
      saveJson(CACHED_ADDONS_KEY, normalized);
      return normalized;
    }
    return this.getCachedAddons();
  }

  public getCachedLibrary(): LibraryEntry[] {
    return loadJson<LibraryEntry[]>(CACHED_LIBRARY_KEY, []);
  }

  public async pullLibrary(): Promise<LibraryEntry[]> {
    if (!this.isSignedIn()) return this.getCachedLibrary();
    const profileId = this.activeProfileIndex || 1;
    const rows = await this.rpcAuthed<LibraryEntry[]>('sync_pull_library', {
      p_profile_id: profileId,
      p_limit: 200,
      p_offset: 0,
    });
    if (Array.isArray(rows)) {
      saveJson(CACHED_LIBRARY_KEY, rows);
      return rows;
    }
    return this.getCachedLibrary();
  }

  public async pushLibraryItem(item: LibraryEntry): Promise<void> {
    const current = this.getCachedLibrary().filter(
      (x) => !(x.content_id === item.content_id && x.content_type === item.content_type)
    );
    const updated = [item].concat(current);
    saveJson(CACHED_LIBRARY_KEY, updated);
    if (!this.isSignedIn()) return;
    await this.rpcAuthed('sync_push_library_items', {
      p_profile_id: this.activeProfileIndex || 1,
      p_items: [item],
      p_origin_client_id: getOrCreateClientId(),
    });
  }

  public async removeLibraryItem(contentId: string, contentType: string): Promise<void> {
    const updated = this.getCachedLibrary().filter(
      (x) => !(x.content_id === contentId && x.content_type === contentType)
    );
    saveJson(CACHED_LIBRARY_KEY, updated);
    if (!this.isSignedIn()) return;
    await this.rpcAuthed('sync_delete_library_items', {
      p_profile_id: this.activeProfileIndex || 1,
      p_keys: [{ content_id: contentId, content_type: contentType }],
      p_origin_client_id: getOrCreateClientId(),
    });
  }

  public getCachedProgress(): WatchProgressRecord[] {
    return loadJson<WatchProgressRecord[]>(CACHED_PROGRESS_KEY, []);
  }

  public async pullWatchProgress(): Promise<WatchProgressRecord[]> {
    if (!this.isSignedIn()) return this.getCachedProgress();
    const rows = await this.rpcAuthed<WatchProgressRecord[]>('sync_pull_watch_progress', {
      p_profile_id: this.activeProfileIndex || 1,
      p_limit: 120,
    });
    if (Array.isArray(rows)) {
      const sorted = rows.slice().sort((a, b) => (b.last_watched || 0) - (a.last_watched || 0));
      saveJson(CACHED_PROGRESS_KEY, sorted);
      return sorted;
    }
    return this.getCachedProgress();
  }

  public async pushWatchProgress(entry: WatchProgressRecord): Promise<void> {
    const current = this.getCachedProgress().filter((x) => x.progress_key !== entry.progress_key);
    const next = [entry].concat(current).slice(0, 120);
    saveJson(CACHED_PROGRESS_KEY, next);
    if (!this.isSignedIn()) return;
    await this.rpcAuthed('sync_push_watch_progress', {
      p_profile_id: this.activeProfileIndex || 1,
      p_entries: [entry],
      p_origin_client_id: getOrCreateClientId(),
    });
  }
}
