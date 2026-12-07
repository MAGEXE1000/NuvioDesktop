import { RawStream } from '../api/addons';

export interface ParsedStream {
  id: string;
  addonName: string;
  title: string;
  subtitle: string;
  playbackUrl: string | null;
  infoHash?: string;
  fileIdx?: number;
  trackers: string[];
  requiresServer: boolean;
  isTorrent: boolean;
  isCached: boolean;
  resolution: string;
  resolutionRank: number;
  hdrTags: string[];
  codec: string;
  audioCodec: string;
  audioLanguages: string[];
  subtitleLanguages: string[];
  sizeText: string;
  seeds: number | null;
  headers: Record<string, string>;
}

const LANGUAGE_PATTERNS: Array<{ code: string; regex: RegExp }> = [
  { code: 'EN', regex: /\b(eng|english)\b/i },
  { code: 'ES', regex: /\b(spa|esp|spanish|latino|castellano|espanol)\b/i },
  { code: 'FR', regex: /\b(fre|fra|french)\b/i },
  { code: 'DE', regex: /\b(ger|deu|german)\b/i },
  { code: 'IT', regex: /\b(ita|italian)\b/i },
  { code: 'PT', regex: /\b(por|pt-br|portuguese|dublado)\b/i },
  { code: 'JA', regex: /\b(jpn|japanese)\b/i },
  { code: 'KO', regex: /\b(kor|korean)\b/i },
  { code: 'ZH', regex: /\b(chi|zho|chinese|mandarin)\b/i },
  { code: 'AR', regex: /\b(ara|arabic)\b/i },
  { code: 'HI', regex: /\b(hin|hindi)\b/i },
  { code: 'RU', regex: /\b(rus|russian)\b/i },
];

function uniqueAppend(list: string[], item: string): void {
  if (list.indexOf(item) < 0) list.push(item);
}

function detectResolution(text: string): { label: string; rank: number } {
  if (/\b(2160p|4k|uhd)\b/i.test(text)) return { label: '4K', rank: 400 };
  if (/\b1080p\b/i.test(text)) return { label: '1080p', rank: 300 };
  if (/\b720p\b/i.test(text)) return { label: '720p', rank: 200 };
  if (/\b480p\b/i.test(text)) return { label: '480p', rank: 100 };
  return { label: 'HD', rank: 150 };
}

function detectLanguagesInSegment(segment: string): string[] {
  const out: string[] = [];
  for (let i = 0; i < LANGUAGE_PATTERNS.length; i++) {
    if (LANGUAGE_PATTERNS[i].regex.test(segment)) {
      uniqueAppend(out, LANGUAGE_PATTERNS[i].code);
    }
  }
  if (/🇬🇧|🇺🇸/.test(segment)) uniqueAppend(out, 'EN');
  if (/🇪🇸|🇲🇽/.test(segment)) uniqueAppend(out, 'ES');
  if (/🇫🇷/.test(segment)) uniqueAppend(out, 'FR');
  if (/🇩🇪/.test(segment)) uniqueAppend(out, 'DE');
  if (/🇮🇹/.test(segment)) uniqueAppend(out, 'IT');
  if (/🇧🇷|🇵🇹/.test(segment)) uniqueAppend(out, 'PT');
  if (/🇯🇵/.test(segment)) uniqueAppend(out, 'JA');
  if (/🇰🇷/.test(segment)) uniqueAppend(out, 'KO');
  return out;
}

function formatBytes(bytes: number): string {
  if (!bytes || bytes <= 0) return '';
  const gb = bytes / (1024 * 1024 * 1024);
  if (gb >= 1) return gb.toFixed(2) + ' GB';
  const mb = bytes / (1024 * 1024);
  return Math.round(mb) + ' MB';
}

function extractTrackers(sources?: string[]): string[] {
  if (!Array.isArray(sources) || sources.length === 0) return [];
  const out: string[] = [];
  for (let i = 0; i < sources.length; i++) {
    const s = sources[i];
    if (typeof s === 'string' && s.indexOf('tracker:') === 0) {
      const tr = s.slice('tracker:'.length).trim();
      if (tr && out.indexOf(tr) < 0) out.push(tr);
    }
  }
  return out.slice(0, 8);
}

export function resolveStreamingServerUrl(
  infoHash: string,
  fileIdx: number | undefined,
  streamingServerUrl: string,
  trackers?: string[]
): string | null {
  const base = streamingServerUrl.trim().replace(/\/+$/, '');
  if (!base) return null;
  const idx = typeof fileIdx === 'number' && fileIdx >= 0 ? fileIdx : 0;
  let url = base + '/' + infoHash.toLowerCase() + '/' + idx;
  if (base.indexOf(':11471') >= 0 && trackers && trackers.length > 0) {
    const qs: string[] = [];
    for (let i = 0; i < Math.min(8, trackers.length); i++) {
      qs.push('tr=' + encodeURIComponent(trackers[i]));
    }
    url += '?' + qs.join('&');
  }
  return url;
}

export function parseRawStream(
  raw: RawStream,
  addonName: string,
  streamingServerUrl: string,
  index: number
): ParsedStream {
  const namePart = raw.name || '';
  const bodyPart = raw.description || raw.title || '';
  const fileName = raw.behaviorHints && raw.behaviorHints.filename ? raw.behaviorHints.filename : '';
  const combined = namePart + '\n' + bodyPart + '\n' + fileName;

  const res = detectResolution(combined);
  const hdrTags: string[] = [];
  if (/\b(dolby\s*vision|dovi|\bdv\b)\b/i.test(combined)) hdrTags.push('DV');
  if (/\bhdr10\+/i.test(combined)) hdrTags.push('HDR10+');
  else if (/\bhdr10?\b/i.test(combined)) hdrTags.push('HDR');

  let codec = '';
  if (/\b(hevc|x265|h\.?265)\b/i.test(combined)) codec = 'HEVC';
  else if (/\bav1\b/i.test(combined)) codec = 'AV1';
  else if (/\b(x264|h\.?264|avc)\b/i.test(combined)) codec = 'H.264';

  let audioCodec = '';
  if (/\batmos\b/i.test(combined)) audioCodec = 'Atmos';
  else if (/\btruehd\b/i.test(combined)) audioCodec = 'TrueHD';
  else if (/\bdts-?hd\b/i.test(combined)) audioCodec = 'DTS-HD';
  else if (/\bdd\+|eac3\b/i.test(combined)) audioCodec = 'DD+';
  else if (/\bdd5\.1|ac3|5\.1\b/i.test(combined)) audioCodec = '5.1';

  const sizeMatch = combined.match(/(\d+(?:[.,]\d+)?)\s*(GB|GiB|MB|MiB)/i);
  const sizeText = sizeMatch
    ? sizeMatch[1] + ' ' + sizeMatch[2].toUpperCase()
    : raw.behaviorHints && typeof raw.behaviorHints.videoSize === 'number'
      ? formatBytes(raw.behaviorHints.videoSize)
      : '';

  const seedMatch = combined.match(/(?:👤\s*|🌱\s*|seeds?[:\s]+)(\d+)/i);
  const seeds = seedMatch ? parseInt(seedMatch[1], 10) : null;

  const isCached =
    /(?:⚡|\[(?:RD|TB|AD|PM|DL|ED|OC)\+\]|cached)/i.test(combined) ||
    Boolean(raw.url && /^https?:\/\//i.test(raw.url) && !raw.infoHash);

  const lines = bodyPart.split(/\r?\n/);
  const audioLangs: string[] = [];
  const subLangs: string[] = [];
  for (let i = 0; i < lines.length; i++) {
    const line = lines[i];
    if (/\b(sub|subs|subtitle|subtitles|cc)\b/i.test(line)) {
      const found = detectLanguagesInSegment(line);
      found.forEach((c) => uniqueAppend(subLangs, c));
    } else {
      const found = detectLanguagesInSegment(line);
      found.forEach((c) => uniqueAppend(audioLangs, c));
    }
  }
  if (audioLangs.length === 0 && /\bdual[\s-]*audio\b/i.test(combined)) {
    audioLangs.push('MULTI');
  }
  if (subLangs.length === 0 && /\bmulti[\s-]*subs?\b/i.test(combined)) {
    subLangs.push('MULTI');
  }

  let playbackUrl: string | null = null;
  let isTorrent = false;
  let requiresServer = false;
  const trackers = extractTrackers(raw.sources);

  if (raw.url && /^https?:\/\//i.test(raw.url)) {
    playbackUrl = raw.url;
  } else if (raw.infoHash) {
    isTorrent = true;
    playbackUrl = resolveStreamingServerUrl(raw.infoHash, raw.fileIdx, streamingServerUrl, trackers);
    requiresServer = playbackUrl === null;
  } else if (
    raw.externalUrl &&
    /^https?:\/\/.+\.(?:mp4|mkv|m3u8|webm|mpd)(?:\?|$)/i.test(raw.externalUrl)
  ) {
    playbackUrl = raw.externalUrl;
  }

  const linesClean = bodyPart
    .split(/\r?\n/)
    .map((l) => l.trim())
    .filter((l) => Boolean(l));

  return {
    id: addonName + ':' + index + ':' + (raw.infoHash || raw.url || index),
    addonName: addonName || namePart.split(/\r?\n/)[0] || 'Addon',
    title: linesClean[0] || namePart.replace(/\r?\n/g, ' ').trim() || 'Stream #' + (index + 1),
    subtitle: linesClean.slice(1, 3).join(' · '),
    playbackUrl: playbackUrl,
    infoHash: raw.infoHash ? raw.infoHash.toLowerCase() : undefined,
    fileIdx: typeof raw.fileIdx === 'number' ? raw.fileIdx : undefined,
    trackers: trackers,
    requiresServer: requiresServer,
    isTorrent: isTorrent,
    isCached: isCached,
    resolution: res.label,
    resolutionRank: res.rank,
    hdrTags: hdrTags,
    codec: codec,
    audioCodec: audioCodec,
    audioLanguages: audioLangs,
    subtitleLanguages: subLangs,
    sizeText: sizeText,
    seeds: seeds,
    headers:
      raw.behaviorHints && raw.behaviorHints.proxyHeaders && raw.behaviorHints.proxyHeaders.request
        ? raw.behaviorHints.proxyHeaders.request
        : {},
  };
}

export function sortParsedStreams(streams: ParsedStream[]): ParsedStream[] {
  return streams.slice().sort(function (a, b) {
    if (a.requiresServer !== b.requiresServer) return a.requiresServer ? 1 : -1;
    if (a.isCached !== b.isCached) return a.isCached ? -1 : 1;
    if (a.resolutionRank !== b.resolutionRank) return b.resolutionRank - a.resolutionRank;
    if (a.hdrTags.length !== b.hdrTags.length) return b.hdrTags.length - a.hdrTags.length;
    return (b.seeds || 0) - (a.seeds || 0);
  });
}
