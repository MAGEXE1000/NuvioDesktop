export interface SubtitleCue {
  startMs: number;
  endMs: number;
  text: string;
}

function parseTimestampMs(raw: string): number | null {
  const clean = raw.trim().replace(',', '.');
  const parts = clean.split(':');
  let h = 0;
  let m = 0;
  let s = 0;
  if (parts.length === 3) {
    h = parseInt(parts[0], 10) || 0;
    m = parseInt(parts[1], 10) || 0;
    s = parseFloat(parts[2]) || 0;
  } else if (parts.length === 2) {
    m = parseInt(parts[0], 10) || 0;
    s = parseFloat(parts[1]) || 0;
  } else {
    return null;
  }
  return Math.round(((h * 3600 + m * 60 + s) * 1000));
}

function cleanCueText(rawLines: string[]): string {
  return rawLines
    .join('\n')
    .replace(/\{\\[^}]+\}/g, '')
    .replace(/<[^>]+>/g, '')
    .trim();
}

export function parseSubtitles(content: string): SubtitleCue[] {
  const normalized = content.replace(/\r\n/g, '\n').replace(/\r/g, '\n').replace(/^\uFEFF/, '');
  const blocks = normalized.split(/\n{2,}/);
  const cues: SubtitleCue[] = [];

  for (let i = 0; i < blocks.length; i++) {
    const lines = blocks[i].split('\n').filter((l) => l.trim().length > 0);
    if (lines.length === 0) continue;
    let timeLineIdx = -1;
    for (let j = 0; j < lines.length; j++) {
      if (lines[j].indexOf('-->') >= 0) {
        timeLineIdx = j;
        break;
      }
    }
    if (timeLineIdx < 0) continue;
    const arrowParts = lines[timeLineIdx].split('-->');
    if (arrowParts.length < 2) continue;
    const startMs = parseTimestampMs(arrowParts[0]);
    const endRaw = arrowParts[1].trim().split(/\s+/)[0];
    const endMs = parseTimestampMs(endRaw);
    if (startMs === null || endMs === null || endMs <= startMs) continue;
    const text = cleanCueText(lines.slice(timeLineIdx + 1));
    if (text) {
      cues.push({ startMs: startMs, endMs: endMs, text: text });
    }
  }

  cues.sort((a, b) => a.startMs - b.startMs);
  return cues;
}

export function findActiveCue(cues: SubtitleCue[], positionMs: number, offsetMs: number): SubtitleCue | null {
  if (cues.length === 0) return null;
  const target = positionMs - offsetMs;
  let lo = 0;
  let hi = cues.length - 1;
  while (lo <= hi) {
    const mid = (lo + hi) >> 1;
    const cue = cues[mid];
    if (target < cue.startMs) {
      hi = mid - 1;
    } else if (target > cue.endMs) {
      lo = mid + 1;
    } else {
      return cue;
    }
  }
  return null;
}
