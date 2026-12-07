import { CACHE_TTLS, MIRROR_HOST_FALLBACKS } from '../config';
import { getCached, setCached } from '../storage';

export interface AddonCatalogDef {
  type: string;
  id: string;
  name?: string;
  extra?: Array<{ name: string; isRequired?: boolean; options?: string[] }>;
}

export interface AddonResourceDef {
  name: string;
  types?: string[];
  idPrefixes?: string[];
}

export interface AddonManifest {
  id: string;
  name: string;
  version: string;
  description?: string;
  logo?: string;
  types?: string[];
  resources?: Array<string | AddonResourceDef>;
  catalogs?: AddonCatalogDef[];
  idPrefixes?: string[];
}

export interface LoadedAddon {
  manifestUrl: string;
  baseUrl: string;
  userName?: string;
  manifest: AddonManifest;
  latencyMs?: number;
}

export interface MetaVideo {
  id: string;
  title?: string;
  name?: string;
  season?: number;
  episode?: number;
  released?: string;
  overview?: string;
  thumbnail?: string;
}

export interface MetaPreview {
  id: string;
  imdb_id?: string;
  type: string;
  name: string;
  poster?: string;
  posterShape?: string;
  background?: string;
  logo?: string;
  description?: string;
  releaseInfo?: string;
  imdbRating?: string;
  runtime?: string;
  genres?: string[];
  cast?: string[];
  director?: string[];
  awards?: string;
  country?: string;
  links?: Array<{ name: string; category: string }>;
  behaviorHints?: {
    defaultVideoId?: string;
  };
  videos?: MetaVideo[];
  addonBaseUrl?: string;
}

export interface RawStream {
  name?: string;
  title?: string;
  description?: string;
  url?: string;
  infoHash?: string;
  fileIdx?: number;
  externalUrl?: string;
  behaviorHints?: {
    filename?: string;
    bingeGroup?: string;
    notWebReady?: boolean;
    videoSize?: number;
    proxyHeaders?: {
      request?: Record<string, string>;
    };
  };
  sources?: string[];
}

export interface RawSubtitle {
  id?: string;
  url: string;
  lang: string;
}

export function normalizeManifestUrl(raw: string): string {
  let s = raw.trim();
  if (!s) return '';
  if (s.toLowerCase().indexOf('stremio://') === 0) {
    s = 'https://' + s.slice('stremio://'.length);
  } else if (s.toLowerCase().indexOf('nuvio://') === 0) {
    s = 'https://' + s.slice('nuvio://'.length);
  }
  const qIndex = s.indexOf('?');
  let pathPart = qIndex >= 0 ? s.slice(0, qIndex) : s;
  const queryPart = qIndex >= 0 ? s.slice(qIndex) : '';
  while (pathPart.endsWith('/')) {
    pathPart = pathPart.slice(0, -1);
  }
  const lower = pathPart.toLowerCase();
  if (lower.endsWith('/configure/manifest.json')) {
    pathPart = pathPart.slice(0, -'/configure/manifest.json'.length);
  } else if (lower.endsWith('/configure')) {
    pathPart = pathPart.slice(0, -'/configure'.length);
  }
  if (!pathPart.toLowerCase().endsWith('.json')) {
    pathPart = pathPart + '/manifest.json';
  }
  return pathPart + queryPart;
}

export function mirrorFallbackUrl(rawUrl: string): string | null {
  const keys = Object.keys(MIRROR_HOST_FALLBACKS);
  for (let i = 0; i < keys.length; i++) {
    const deadHost = keys[i];
    const mirrorHost = MIRROR_HOST_FALLBACKS[deadHost];
    const marker = '://' + deadHost;
    const idx = rawUrl.toLowerCase().indexOf(marker);
    if (idx >= 0) {
      return rawUrl.slice(0, idx) + '://' + mirrorHost + rawUrl.slice(idx + marker.length);
    }
  }
  return null;
}

export function addonBaseFromManifestUrl(manifestUrl: string): string {
  const q = manifestUrl.indexOf('?');
  const path = q >= 0 ? manifestUrl.slice(0, q) : manifestUrl;
  const idx = path.lastIndexOf('/manifest.json');
  return idx >= 0 ? path.slice(0, idx) : path.replace(/\/+$/, '');
}

export function buildAddonResourceUrl(
  manifestUrl: string,
  resource: string,
  type: string,
  id: string,
  extraPathSegment?: string
): string {
  const qIndex = manifestUrl.indexOf('?');
  const query = qIndex >= 0 ? manifestUrl.slice(qIndex) : '';
  const baseUrl = addonBaseFromManifestUrl(manifestUrl);
  const encodedId = encodeURIComponent(id);
  const extraSeg = extraPathSegment ? '/' + extraPathSegment : '';
  return (
    baseUrl +
    '/' +
    encodeURIComponent(resource) +
    '/' +
    encodeURIComponent(type) +
    '/' +
    encodedId +
    extraSeg +
    '.json' +
    query
  );
}

export function optimizeImageUrl(
  raw: string | null | undefined,
  kind: 'poster' | 'backdrop' | 'logo'
): string {
  if (!raw || typeof raw !== 'string') return '';
  const trimmed = raw.trim();
  if (!trimmed) return '';
  if (trimmed.indexOf('image.tmdb.org/t/p/') >= 0) {
    const targetSize = kind === 'poster' ? 'w342' : kind === 'backdrop' ? 'w1280' : 'w500';
    return trimmed.replace(/\/t\/p\/(?:original|w\d+)\//i, '/t/p/' + targetSize + '/');
  }
  return trimmed;
}

async function fetchWithTimeout(url: string, timeoutMs: number): Promise<Response> {
  let controller: AbortController | null = null;
  let timerId: number | null = null;
  if (typeof AbortController !== 'undefined') {
    controller = new AbortController();
    timerId = window.setTimeout(function () {
      if (controller) controller.abort();
    }, timeoutMs);
  }
  try {
    return await fetch(url, {
      method: 'GET',
      headers: { Accept: 'application/json' },
      signal: controller ? controller.signal : undefined,
    });
  } finally {
    if (timerId !== null) {
      window.clearTimeout(timerId);
    }
  }
}

async function fetchJsonDirect<T>(url: string, timeoutMs: number): Promise<T> {
  const mirror = mirrorFallbackUrl(url);
  try {
    const resp = await fetchWithTimeout(url, timeoutMs);
    if (!resp.ok) {
      const shouldRetryMirror =
        mirror &&
        (resp.status === 429 || resp.status === 502 || resp.status === 503 || resp.status === 504);
      if (shouldRetryMirror && mirror) {
        const retry = await fetchWithTimeout(mirror, timeoutMs);
        if (retry.ok) {
          return (await retry.json()) as T;
        }
      }
      throw new Error('HTTP ' + resp.status);
    }
    return (await resp.json()) as T;
  } catch (err) {
    if (mirror) {
      try {
        const retry = await fetchWithTimeout(mirror, timeoutMs);
        if (retry.ok) {
          return (await retry.json()) as T;
        }
      } catch (_retryErr) {
        // throw original error below
      }
    }
    throw err;
  }
}

async function fetchJsonSwr<T>(
  cacheKey: string,
  url: string,
  ttlMs: number,
  timeoutMs: number,
  onFresh?: (val: T) => void
): Promise<T> {
  const hit = getCached<T>(cacheKey, ttlMs);
  if (hit) {
    if (hit.stale) {
      fetchJsonDirect<T>(url, timeoutMs)
        .then(function (fresh) {
          setCached(cacheKey, fresh);
          if (onFresh) onFresh(fresh);
        })
        .catch(function () {
          // ignore background refresh failure
        });
    }
    return hit.value;
  }
  const fresh = await fetchJsonDirect<T>(url, timeoutMs);
  setCached(cacheKey, fresh);
  return fresh;
}

export function addonSupportsResource(
  manifest: AddonManifest,
  resourceName: string,
  type: string,
  id?: string
): boolean {
  const resources = manifest.resources || [];
  let matchesResource = false;
  let resourcePrefixes: string[] | undefined;
  for (let i = 0; i < resources.length; i++) {
    const r = resources[i];
    if (typeof r === 'string') {
      if (r === resourceName) {
        matchesResource = true;
        break;
      }
    } else if (r && r.name === resourceName) {
      if (!r.types || r.types.indexOf(type) >= 0) {
        matchesResource = true;
        resourcePrefixes = r.idPrefixes;
        break;
      }
    }
  }
  if (!matchesResource) return false;
  if (manifest.types && manifest.types.length > 0 && manifest.types.indexOf(type) < 0) {
    let explicitType = false;
    for (let i = 0; i < resources.length; i++) {
      const r = resources[i];
      if (typeof r !== 'string' && r.name === resourceName && r.types && r.types.indexOf(type) >= 0) {
        explicitType = true;
      }
    }
    if (!explicitType) return false;
  }
  if (id) {
    const prefixes = resourcePrefixes || manifest.idPrefixes;
    if (prefixes && prefixes.length > 0) {
      return prefixes.some((p) => id.indexOf(p) === 0);
    }
  }
  return true;
}

export async function loadManifest(rawUrl: string, userName?: string): Promise<LoadedAddon> {
  const manifestUrl = normalizeManifestUrl(rawUrl);
  const start = Date.now();
  const manifest = await fetchJsonSwr<AddonManifest>(
    'manifest:' + manifestUrl,
    manifestUrl,
    CACHE_TTLS.manifestMs,
    7000
  );
  return {
    manifestUrl: manifestUrl,
    baseUrl: addonBaseFromManifestUrl(manifestUrl),
    userName: userName,
    manifest: manifest,
    latencyMs: Date.now() - start,
  };
}

export async function measureAddonLatency(
  rawUrl: string
): Promise<{ ok: boolean; latencyMs: number; error?: string }> {
  const manifestUrl = normalizeManifestUrl(rawUrl);
  const start = Date.now();
  try {
    await fetchJsonDirect<AddonManifest>(manifestUrl, 5000);
    return { ok: true, latencyMs: Date.now() - start };
  } catch (e) {
    return {
      ok: false,
      latencyMs: Date.now() - start,
      error: e instanceof Error ? e.message : 'Error',
    };
  }
}

export async function fetchCatalog(
  addon: LoadedAddon,
  catalog: AddonCatalogDef,
  extraArgs?: string,
  onFresh?: (metas: MetaPreview[]) => void
): Promise<MetaPreview[]> {
  const url = buildAddonResourceUrl(
    addon.manifestUrl,
    'catalog',
    catalog.type,
    catalog.id,
    extraArgs
  );
  const cacheKey = 'catalog:' + url;
  const resp = await fetchJsonSwr<{ metas?: MetaPreview[] }>(
    cacheKey,
    url,
    CACHE_TTLS.catalogMs,
    7500,
    onFresh
      ? function (fresh) {
          if (fresh && Array.isArray(fresh.metas)) {
            onFresh(tagMetas(fresh.metas, addon.baseUrl));
          }
        }
      : undefined
  );
  return tagMetas(resp && Array.isArray(resp.metas) ? resp.metas : [], addon.baseUrl);
}

function tagMetas(metas: MetaPreview[], addonBaseUrl: string): MetaPreview[] {
  return metas.map((m) => ({
    ...m,
    addonBaseUrl: m.addonBaseUrl || addonBaseUrl,
  }));
}

function pickBestMetaCandidate(results: Array<MetaPreview | null>): MetaPreview | null {
  const valid = results.filter((m): m is MetaPreview => m !== null && Boolean(m.id));
  if (valid.length === 0) return null;
  let merged: MetaPreview = { ...valid[0] };
  for (let i = 1; i < valid.length; i++) {
    const next = valid[i];
    merged = {
      ...next,
      ...merged,
      imdb_id: merged.imdb_id || next.imdb_id,
      logo: merged.logo || next.logo,
      background: merged.background || next.background,
      poster: merged.poster || next.poster,
      description: merged.description || next.description,
      imdbRating: merged.imdbRating || next.imdbRating,
      runtime: merged.runtime || next.runtime,
      genres: merged.genres && merged.genres.length > 0 ? merged.genres : next.genres,
      cast: merged.cast && merged.cast.length > 0 ? merged.cast : next.cast,
      videos: merged.videos && merged.videos.length > 0 ? merged.videos : next.videos,
    };
  }
  return merged;
}

export async function fetchMeta(
  addons: LoadedAddon[],
  type: string,
  id: string
): Promise<MetaPreview | null> {
  const cacheKey = 'meta:' + type + ':' + id;
  const cached = getCached<MetaPreview>(cacheKey, CACHE_TTLS.metaMs);
  if (cached && !cached.stale) {
    return cached.value;
  }

  const candidates = addons.filter((a) => addonSupportsResource(a.manifest, 'meta', type, id));
  const urls: Array<{ url: string; baseUrl: string }> = [];
  for (let i = 0; i < candidates.length; i++) {
    urls.push({
      url: buildAddonResourceUrl(candidates[i].manifestUrl, 'meta', type, id),
      baseUrl: candidates[i].baseUrl,
    });
  }

  // Always include fast Cinemeta / TMDB fallback if ID prefix fits and not already in installed candidates
  if (/^tt\d+/i.test(id)) {
    const hasCinemeta = candidates.some((c) => c.baseUrl.indexOf('v3-cinemeta.strem.io') >= 0);
    if (!hasCinemeta) {
      urls.push({
        url: 'https://v3-cinemeta.strem.io/meta/' + encodeURIComponent(type) + '/' + encodeURIComponent(id) + '.json',
        baseUrl: 'https://v3-cinemeta.strem.io',
      });
    }
  } else if (/^tmdb:/i.test(id)) {
    const hasTmdb = candidates.some((c) => c.baseUrl.indexOf('tmdb.elfhosted.com') >= 0);
    if (!hasTmdb) {
      urls.push({
        url: 'https://tmdb.elfhosted.com/meta/' + encodeURIComponent(type) + '/' + encodeURIComponent(id) + '.json',
        baseUrl: 'https://tmdb.elfhosted.com',
      });
    }
  }

  const settled = await Promise.all(
    urls.slice(0, 5).map(async (entry) => {
      try {
        const resp = await fetchJsonDirect<{ meta?: MetaPreview }>(entry.url, 4500);
        if (resp && resp.meta && resp.meta.id) {
          return { ...resp.meta, addonBaseUrl: entry.baseUrl } as MetaPreview;
        }
      } catch (_e) {
        // ignore failing meta provider
      }
      return null;
    })
  );

  const merged = pickBestMetaCandidate(settled);
  if (merged) {
    setCached(cacheKey, merged);
    return merged;
  }
  return cached ? cached.value : null;
}

function extractImdbId(value: string | null | undefined): string | null {
  if (!value) return null;
  const match = value.trim().match(/^(tt\d+)(?::(\d+):(\d+))?/i);
  return match ? match[1] : null;
}

/**
 * Resolves canonical Stremio lookup IDs so stream addons like Torrentio (which expect `tt...` or
 * `tt...:season:episode`) still match when the user clicks a card from a `tmdb:...` catalog.
 */
export function resolveStreamLookupIds(
  preview: MetaPreview,
  fullMeta: MetaPreview | null,
  videoId?: string
): string[] {
  const out: string[] = [];
  const pushUnique = function (id: string | null | undefined): void {
    if (!id) return;
    const clean = id.trim();
    if (!clean) return;
    if (out.indexOf(clean) < 0) out.push(clean);
  };

  // Extract season:episode suffix if present in videoId (e.g. tmdb:12345:1:2 or tt999:1:2)
  let epSuffix = '';
  if (videoId) {
    const epMatch = videoId.trim().match(/^[^:]+:(\d+:\d+)$/);
    if (epMatch) {
      epSuffix = ':' + epMatch[1];
    } else {
      const tmdbEpMatch = videoId.trim().match(/^tmdb:\d+:(\d+:\d+)$/i);
      if (tmdbEpMatch) {
        epSuffix = ':' + tmdbEpMatch[1];
      }
    }
  }

  const rawDefaultVid =
    (fullMeta && fullMeta.behaviorHints && fullMeta.behaviorHints.defaultVideoId) ||
    (preview.behaviorHints && preview.behaviorHints.defaultVideoId);

  const ttFromVideo = extractImdbId(videoId);
  const ttFromMetaImdb = extractImdbId((fullMeta && fullMeta.imdb_id) || preview.imdb_id);
  const ttFromDefault = extractImdbId(rawDefaultVid);
  const ttFromIds = extractImdbId(fullMeta && fullMeta.id) || extractImdbId(preview.id);
  const resolvedTt = ttFromVideo || ttFromMetaImdb || ttFromDefault || ttFromIds;

  if (resolvedTt) {
    pushUnique(epSuffix ? resolvedTt + epSuffix : resolvedTt);
  }
  pushUnique(videoId);
  pushUnique(fullMeta && fullMeta.imdb_id);
  pushUnique(rawDefaultVid);
  pushUnique(fullMeta && fullMeta.id);
  pushUnique(preview.imdb_id);
  pushUnique(preview.id);

  return out;
}

export async function resolveTmdbToImdbViaAddon(
  type: string,
  id: string
): Promise<string | null> {
  if (!/^tmdb:/i.test(id)) return extractImdbId(id);
  const baseTmdbId = id.replace(/^(tmdb:\d+).*/i, '$1');
  const cacheKey = 'tmdb_imdb:' + type + ':' + baseTmdbId;
  const cached = getCached<string>(cacheKey, CACHE_TTLS.metaMs);
  if (cached && cached.value) return cached.value;
  try {
    const url =
      'https://tmdb.elfhosted.com/meta/' +
      encodeURIComponent(type) +
      '/' +
      encodeURIComponent(baseTmdbId) +
      '.json';
    const resp = await fetchJsonDirect<{ meta?: MetaPreview }>(url, 3500);
    const imdb = resp && resp.meta ? extractImdbId(resp.meta.imdb_id || resp.meta.id) : null;
    if (imdb) {
      setCached(cacheKey, imdb);
      return imdb;
    }
  } catch (_e) {
    // ignore fallback failure
  }
  return null;
}

export async function fetchStreamsProgressive(
  addons: LoadedAddon[],
  type: string,
  candidateIdsInput: string | string[],
  onBatch: (
    addonName: string,
    streams: RawStream[],
    doneCount: number,
    totalCount: number,
    failed?: boolean
  ) => void
): Promise<void> {
  const candidateIds = Array.isArray(candidateIdsInput) ? candidateIdsInput : [candidateIdsInput];
  const jobs: Array<{ addon: LoadedAddon; lookupId: string }> = [];

  for (let i = 0; i < addons.length; i++) {
    const addon = addons[i];
    let matchedId: string | null = null;
    for (let j = 0; j < candidateIds.length; j++) {
      const cid = candidateIds[j];
      if (addonSupportsResource(addon.manifest, 'stream', type, cid)) {
        matchedId = cid;
        break;
      }
    }
    if (matchedId) {
      jobs.push({ addon: addon, lookupId: matchedId });
    }
  }

  const total = jobs.length;
  if (total === 0) {
    onBatch('', [], 0, 0, false);
    return;
  }
  let done = 0;
  await Promise.all(
    jobs.map(async (job) => {
      const url = buildAddonResourceUrl(job.addon.manifestUrl, 'stream', type, job.lookupId);
      let list: RawStream[] = [];
      let failed = false;
      try {
        const resp = await fetchJsonDirect<{ streams?: RawStream[] }>(url, 12000);
        if (resp && Array.isArray(resp.streams)) {
          list = resp.streams;
        }
      } catch (_e) {
        list = [];
        failed = true;
      }
      done += 1;
      onBatch(job.addon.userName || job.addon.manifest.name, list, done, total, failed);
    })
  );
}

export async function fetchAddonSubtitles(
  addons: LoadedAddon[],
  type: string,
  candidateIdsInput: string | string[]
): Promise<RawSubtitle[]> {
  const candidateIds = Array.isArray(candidateIdsInput) ? candidateIdsInput : [candidateIdsInput];
  const jobs: Array<{ addon: LoadedAddon; lookupId: string }> = [];
  for (let i = 0; i < addons.length; i++) {
    const addon = addons[i];
    for (let j = 0; j < candidateIds.length; j++) {
      const cid = candidateIds[j];
      if (addonSupportsResource(addon.manifest, 'subtitles', type, cid)) {
        jobs.push({ addon: addon, lookupId: cid });
        break;
      }
    }
  }
  if (jobs.length === 0) return [];
  const results = await Promise.all(
    jobs.map(async (job) => {
      const url = buildAddonResourceUrl(job.addon.manifestUrl, 'subtitles', type, job.lookupId);
      try {
        const resp = await fetchJsonSwr<{ subtitles?: RawSubtitle[] }>(
          'subs:' + url,
          url,
          CACHE_TTLS.subtitlesMs,
          6000
        );
        return resp && Array.isArray(resp.subtitles) ? resp.subtitles : [];
      } catch (_e) {
        return [];
      }
    })
  );
  const merged: RawSubtitle[] = [];
  for (let i = 0; i < results.length; i++) {
    for (let j = 0; j < results[i].length; j++) {
      const sub = results[i][j];
      if (sub && sub.url) merged.push(sub);
    }
  }
  return merged;
}

export async function probeStreamingServer(
  rawUrl: string
): Promise<{ ok: boolean; url: string }> {
  const base = rawUrl.trim().replace(/\/+$/, '');
  if (!base || !/^https?:\/\//i.test(base)) {
    return { ok: false, url: base };
  }
  const probePaths = ['/stats.json', '/settings'];
  for (let i = 0; i < probePaths.length; i++) {
    try {
      const resp = await fetchWithTimeout(base + probePaths[i], 1800);
      if (resp.ok || resp.status < 500) {
        return { ok: true, url: base };
      }
    } catch (_e) {
      // try next path
    }
  }
  return { ok: false, url: base };
}
