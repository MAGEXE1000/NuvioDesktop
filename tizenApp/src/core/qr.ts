// Compact pure-TypeScript QR Code generator (Byte mode, ECC Level L, Versions 1-6)
// Produces clean offline SVG with zero external image fetches for TV Device-Link pairing.

const GF_EXP = new Uint8Array(512);
const GF_LOG = new Uint8Array(256);

(function initGalois() {
  let x = 1;
  for (let i = 0; i < 255; i++) {
    GF_EXP[i] = x;
    GF_LOG[x] = i;
    x <<= 1;
    if (x & 0x100) x ^= 0x11d;
  }
  for (let i = 255; i < 512; i++) {
    GF_EXP[i] = GF_EXP[i - 255];
  }
})();

function gfMul(a: number, b: number): number {
  if (a === 0 || b === 0) return 0;
  return GF_EXP[GF_LOG[a] + GF_LOG[b]];
}

function rsGeneratorPoly(degree: number): Uint8Array {
  let poly = new Uint8Array([1]);
  for (let i = 0; i < degree; i++) {
    const next = new Uint8Array(poly.length + 1);
    const factor = GF_EXP[i];
    for (let j = 0; j < poly.length; j++) {
      next[j] ^= poly[j];
      next[j + 1] ^= gfMul(poly[j], factor);
    }
    poly = next;
  }
  return poly;
}

function rsComputeEcc(data: Uint8Array, ecCount: number): Uint8Array {
  const gen = rsGeneratorPoly(ecCount);
  const work = new Uint8Array(data.length + ecCount);
  work.set(data);
  for (let i = 0; i < data.length; i++) {
    const coeff = work[i];
    if (coeff !== 0) {
      for (let j = 0; j < gen.length; j++) {
        work[i + j] ^= gfMul(gen[j], coeff);
      }
    }
  }
  return work.slice(data.length);
}

// Level L specs for versions 1..6 (sufficient up to ~134 bytes)
const VERSION_SPECS: Array<{
  version: number;
  size: number;
  dataCodewords: number;
  ecPerBlock: number;
  blocks: number;
  alignment: number[];
}> = [
  { version: 1, size: 21, dataCodewords: 19, ecPerBlock: 7, blocks: 1, alignment: [] },
  { version: 2, size: 25, dataCodewords: 34, ecPerBlock: 10, blocks: 1, alignment: [6, 18] },
  { version: 3, size: 29, dataCodewords: 55, ecPerBlock: 15, blocks: 1, alignment: [6, 22] },
  { version: 4, size: 33, dataCodewords: 80, ecPerBlock: 20, blocks: 1, alignment: [6, 26] },
  { version: 5, size: 37, dataCodewords: 108, ecPerBlock: 26, blocks: 1, alignment: [6, 30] },
  { version: 6, size: 41, dataCodewords: 136, ecPerBlock: 18, blocks: 2, alignment: [6, 34] },
];

function utf8Bytes(text: string): Uint8Array {
  const out: number[] = [];
  for (let i = 0; i < text.length; i++) {
    const c = text.charCodeAt(i);
    if (c < 128) out.push(c);
    else if (c < 2048) out.push(192 | (c >> 6), 128 | (c & 63));
    else out.push(224 | (c >> 12), 128 | ((c >> 6) & 63), 128 | (c & 63));
  }
  return new Uint8Array(out);
}

export function generateQrMatrix(text: string): { size: number; modules: Uint8Array } {
  const bytes = utf8Bytes(text);
  let spec = VERSION_SPECS[VERSION_SPECS.length - 1];
  for (let i = 0; i < VERSION_SPECS.length; i++) {
    if (bytes.length + 2 <= VERSION_SPECS[i].dataCodewords) {
      spec = VERSION_SPECS[i];
      break;
    }
  }

  const bits: number[] = [];
  function pushBits(val: number, len: number): void {
    for (let i = len - 1; i >= 0; i--) {
      bits.push((val >> i) & 1);
    }
  }

  pushBits(0b0100, 4); // Byte mode
  pushBits(Math.min(bytes.length, spec.dataCodewords - 2), 8);
  const maxBytes = spec.dataCodewords - 2;
  for (let i = 0; i < Math.min(bytes.length, maxBytes); i++) {
    pushBits(bytes[i], 8);
  }
  pushBits(0, 4);
  while (bits.length % 8 !== 0) bits.push(0);

  const codewords = new Uint8Array(spec.dataCodewords);
  for (let i = 0; i < bits.length / 8; i++) {
    let b = 0;
    for (let j = 0; j < 8; j++) b = (b << 1) | bits[i * 8 + j];
    codewords[i] = b;
  }
  const padBytes = [0xec, 0x11];
  for (let i = bits.length / 8; i < spec.dataCodewords; i++) {
    codewords[i] = padBytes[(i - bits.length / 8) % 2];
  }

  const blockSize = Math.floor(spec.dataCodewords / spec.blocks);
  const dataBlocks: Uint8Array[] = [];
  const eccBlocks: Uint8Array[] = [];
  for (let b = 0; b < spec.blocks; b++) {
    const slice = codewords.slice(b * blockSize, (b + 1) * blockSize);
    dataBlocks.push(slice);
    eccBlocks.push(rsComputeEcc(slice, spec.ecPerBlock));
  }

  const interleaved: number[] = [];
  for (let i = 0; i < blockSize; i++) {
    for (let b = 0; b < spec.blocks; b++) interleaved.push(dataBlocks[b][i]);
  }
  for (let i = 0; i < spec.ecPerBlock; i++) {
    for (let b = 0; b < spec.blocks; b++) interleaved.push(eccBlocks[b][i]);
  }

  const N = spec.size;
  const grid = new Uint8Array(N * N);
  const fixed = new Uint8Array(N * N);

  function setMod(r: number, c: number, dark: boolean): void {
    if (r < 0 || c < 0 || r >= N || c >= N) return;
    grid[r * N + c] = dark ? 1 : 0;
    fixed[r * N + c] = 1;
  }

  function placeFinder(r0: number, c0: number): void {
    for (let r = -1; r <= 7; r++) {
      for (let c = -1; c <= 7; c++) {
        if (r0 + r < 0 || c0 + c < 0 || r0 + r >= N || c0 + c >= N) continue;
        const onOuter = r === 0 || r === 6 || c === 0 || c === 6;
        const onInner = r >= 2 && r <= 4 && c >= 2 && c <= 4;
        const inBox = r >= 0 && r <= 6 && c >= 0 && c <= 6;
        setMod(r0 + r, c0 + c, inBox && (onOuter || onInner));
      }
    }
  }

  placeFinder(0, 0);
  placeFinder(0, N - 7);
  placeFinder(N - 7, 0);

  for (let i = 8; i < N - 8; i++) {
    setMod(6, i, i % 2 === 0);
    setMod(i, 6, i % 2 === 0);
  }

  for (let i = 0; i < spec.alignment.length; i++) {
    for (let j = 0; j < spec.alignment.length; j++) {
      const r = spec.alignment[i];
      const c = spec.alignment[j];
      if (fixed[r * N + c]) continue;
      for (let dr = -2; dr <= 2; dr++) {
        for (let dc = -2; dc <= 2; dc++) {
          const dark = Math.max(Math.abs(dr), Math.abs(dc)) !== 1;
          setMod(r + dr, c + dc, dark);
        }
      }
    }
  }

  setMod(N - 8, 8, true); // dark module
  for (let i = 0; i < 9; i++) {
    if (i !== 6) {
      fixed[8 * N + i] = 1;
      fixed[i * N + 8] = 1;
    }
  }
  for (let i = 0; i < 8; i++) {
    fixed[8 * N + (N - 1 - i)] = 1;
    fixed[(N - 1 - i) * N + 8] = 1;
  }

  // Place data bits (Mask 0: (r + c) % 2 === 0)
  let bitIdx = 0;
  let col = N - 1;
  let upward = true;
  while (col > 0) {
    if (col === 6) col -= 1;
    for (let step = 0; step < N; step++) {
      const r = upward ? N - 1 - step : step;
      for (let dc = 0; dc < 2; dc++) {
        const c = col - dc;
        if (!fixed[r * N + c]) {
          const byteIdx = bitIdx >> 3;
          const bitOffset = 7 - (bitIdx & 7);
          const rawBit = byteIdx < interleaved.length ? (interleaved[byteIdx] >> bitOffset) & 1 : 0;
          const masked = rawBit ^ ((r + c) % 2 === 0 ? 1 : 0);
          grid[r * N + c] = masked;
          bitIdx += 1;
        }
      }
    }
    col -= 2;
    upward = !upward;
  }

  // Format bits for ECC Level L (01) + Mask 0 (000) -> 01000 -> BCH 01000 ^ 101010000010010 = 111011111000100
  const fmt = 0x77c4; // 15-bit format sequence for L + mask 0
  for (let i = 0; i < 15; i++) {
    const bit = ((fmt >> (14 - i)) & 1) === 1;
    if (i < 6) grid[8 * N + i] = bit ? 1 : 0;
    else if (i === 6) grid[8 * N + 7] = bit ? 1 : 0;
    else if (i === 7) grid[8 * N + 8] = bit ? 1 : 0;
    else if (i === 8) grid[7 * N + 8] = bit ? 1 : 0;
    else grid[(14 - i) * N + 8] = bit ? 1 : 0;

    if (i < 8) grid[(N - 1 - i) * N + 8] = bit ? 1 : 0;
    else grid[8 * N + (N - 15 + i)] = bit ? 1 : 0;
  }

  return { size: N, modules: grid };
}

export function generateQrSvg(text: string, sizePx: number = 240): string {
  const { size, modules } = generateQrMatrix(text);
  const quiet = 2;
  const total = size + quiet * 2;
  let path = '';
  for (let r = 0; r < size; r++) {
    for (let c = 0; c < size; c++) {
      if (modules[r * size + c]) {
        path += 'M' + (c + quiet) + ',' + (r + quiet) + 'h1v1h-1z';
      }
    }
  }
  return (
    '<svg xmlns="http://www.w3.org/2000/svg" width="' +
    sizePx +
    '" height="' +
    sizePx +
    '" viewBox="0 0 ' +
    total +
    ' ' +
    total +
    '" shape-rendering="crispEdges">' +
    '<rect width="' +
    total +
    '" height="' +
    total +
    '" rx="2" fill="#FFFFFF"/>' +
    '<path d="' +
    path +
    '" fill="#0D0D10"/>' +
    '</svg>'
  );
}
