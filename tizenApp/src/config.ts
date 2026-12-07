export const NUVIO_CLOUD_CONFIG = {
  backendUrl: 'https://api.nuvio.tv',
  anonKey:
    'eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJyb2xlIjoiYW5vbiIsImlzcyI6InN1cGFiYXNlIiwiaWF0IjoxNzgxNTIxMzQ2LCJleHAiOjE5MzkyMDEzNDZ9.tmQaj682pwzehpqlgCDMnySOqiUvpgRbrE43T4VJpDI',
  deviceLinkUrl: 'https://nuvio.tv/link',
  deviceName: 'Samsung TV (UN43TU8000)',
};

export const DEFAULT_GUEST_ADDON_URLS = [
  'https://v3-cinemeta.strem.io/manifest.json',
  'https://tmdb.elfhosted.com/manifest.json',
];

export const MIRROR_HOST_FALLBACKS: Record<string, string> = {
  '94c8cb9f702d-tmdb-addon.baby-beamup.club': 'tmdb.elfhosted.com',
};

export const CACHE_TTLS = {
  manifestMs: 6 * 60 * 60 * 1000,
  catalogMs: 20 * 60 * 1000,
  metaMs: 30 * 60 * 1000,
  subtitlesMs: 10 * 60 * 1000,
};
