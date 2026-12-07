import esbuild from 'esbuild';
import fs from 'node:fs';
import path from 'node:path';
import zlib from 'node:zlib';

const root = path.resolve(import.meta.dirname, '..');
const distDir = path.join(root, 'dist');
const wgtDir = path.join(root, 'dist-wgt');
const testBuildDir = path.join(root, '.test-dist');

function ensureCleanDir(dir) {
  fs.rmSync(dir, { recursive: true, force: true });
  fs.mkdirSync(dir, { recursive: true });
}

function buildZipBuffer(files) {
  // Minimal standard ZIP writer with deflate + CRC32 (zero external binaries)
  const crcTable = new Uint32Array(256);
  for (let n = 0; n < 256; n++) {
    let c = n;
    for (let k = 0; k < 8; k++) {
      c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1;
    }
    crcTable[n] = c >>> 0;
  }
  function crc32(buf) {
    let c = 0xffffffff;
    for (let i = 0; i < buf.length; i++) {
      c = crcTable[(c ^ buf[i]) & 0xff] ^ (c >>> 8);
    }
    return (c ^ 0xffffffff) >>> 0;
  }

  const localParts = [];
  const centralParts = [];
  let offset = 0;

  for (const entry of files) {
    const nameBuf = Buffer.from(entry.zipPath, 'utf8');
    const raw = fs.readFileSync(entry.fullPath);
    const compressed = zlib.deflateRawSync(raw, { level: 9 });
    const crc = crc32(raw);

    const local = Buffer.alloc(30 + nameBuf.length);
    local.writeUInt32LE(0x04034b50, 0);
    local.writeUInt16LE(20, 4);
    local.writeUInt16LE(0x0800, 6);
    local.writeUInt16LE(8, 8);
    local.writeUInt16LE(0, 10);
    local.writeUInt16LE(0, 12);
    local.writeUInt32LE(crc, 14);
    local.writeUInt32LE(compressed.length, 18);
    local.writeUInt32LE(raw.length, 22);
    local.writeUInt16LE(nameBuf.length, 26);
    local.writeUInt16LE(0, 28);
    nameBuf.copy(local, 30);

    localParts.push(local, compressed);

    const central = Buffer.alloc(46 + nameBuf.length);
    central.writeUInt32LE(0x02014b50, 0);
    central.writeUInt16LE(20, 4);
    central.writeUInt16LE(20, 6);
    central.writeUInt16LE(0x0800, 8);
    central.writeUInt16LE(8, 10);
    central.writeUInt16LE(0, 12);
    central.writeUInt16LE(0, 14);
    central.writeUInt32LE(crc, 16);
    central.writeUInt32LE(compressed.length, 20);
    central.writeUInt32LE(raw.length, 24);
    central.writeUInt16LE(nameBuf.length, 28);
    central.writeUInt16LE(0, 30);
    central.writeUInt16LE(0, 32);
    central.writeUInt16LE(0, 34);
    central.writeUInt16LE(0, 36);
    central.writeUInt32LE(0, 38);
    central.writeUInt32LE(offset, 42);
    nameBuf.copy(central, 46);
    centralParts.push(central);

    offset += local.length + compressed.length;
  }

  const centralBuf = Buffer.concat(centralParts);
  const eocd = Buffer.alloc(22);
  eocd.writeUInt32LE(0x06054b50, 0);
  eocd.writeUInt16LE(0, 4);
  eocd.writeUInt16LE(0, 6);
  eocd.writeUInt16LE(files.length, 8);
  eocd.writeUInt16LE(files.length, 10);
  eocd.writeUInt32LE(centralBuf.length, 12);
  eocd.writeUInt32LE(offset, 16);
  eocd.writeUInt16LE(0, 20);

  return Buffer.concat([...localParts, centralBuf, eocd]);
}

async function run() {
  ensureCleanDir(distDir);
  ensureCleanDir(wgtDir);
  ensureCleanDir(testBuildDir);

  await esbuild.build({
    entryPoints: [path.join(root, 'src', 'main.ts')],
    outfile: path.join(distDir, 'app.js'),
    bundle: true,
    minify: true,
    format: 'iife',
    target: ['chrome69', 'es2017'],
    charset: 'utf8',
    legalComments: 'none',
  });

  // Bundle built-in Tizen Node.js torrent streaming background service
  const serviceOutDir = path.join(distDir, 'service');
  fs.mkdirSync(serviceOutDir, { recursive: true });
  await esbuild.build({
    entryPoints: [path.join(root, 'service', 'src', 'index.js')],
    outfile: path.join(serviceOutDir, 'index.js'),
    bundle: true,
    minify: true,
    platform: 'node',
    format: 'cjs',
    target: ['node8'],
    charset: 'utf8',
    legalComments: 'none',
  });

  // Also compile core modules as ESM for Node unit tests
  await esbuild.build({
    entryPoints: [
      path.join(root, 'src', 'api', 'addons.ts'),
      path.join(root, 'src', 'core', 'streamParser.ts'),
      path.join(root, 'src', 'core', 'localServer.ts'),
      path.join(root, 'src', 'core', 'subtitles.ts'),
      path.join(root, 'src', 'core', 'qr.ts'),
      path.join(root, 'src', 'core', 'remote.ts'),
      path.join(root, 'src', 'core', 'theme.ts'),
    ],
    outdir: testBuildDir,
    outbase: path.join(root, 'src'),
    bundle: true,
    format: 'esm',
    target: ['node20', 'es2020'],
    outExtension: { '.js': '.mjs' },
  });

  const staticAssets = [
    ['index.html', 'index.html'],
    ['src/styles.css', 'styles.css'],
    ['config.xml', 'config.xml'],
    ['icon.png', 'icon.png'],
  ];
  for (const [srcRel, dstRel] of staticAssets) {
    fs.copyFileSync(path.join(root, srcRel), path.join(distDir, dstRel));
  }

  const assetsSrcDir = path.join(root, 'assets');
  const assetsDistDir = path.join(distDir, 'assets');
  const assetZipEntries = [];
  if (fs.existsSync(assetsSrcDir)) {
    fs.mkdirSync(assetsDistDir, { recursive: true });
    for (const fileName of fs.readdirSync(assetsSrcDir)) {
      const fullSrc = path.join(assetsSrcDir, fileName);
      if (!fs.statSync(fullSrc).isFile()) continue;
      const fullDst = path.join(assetsDistDir, fileName);
      fs.copyFileSync(fullSrc, fullDst);
      assetZipEntries.push({
        zipPath: 'assets/' + fileName,
        fullPath: fullDst,
      });
    }
  }

  const wgtEntries = [
    ...['index.html', 'styles.css', 'app.js', 'config.xml', 'icon.png'].map((f) => ({
      zipPath: f,
      fullPath: path.join(distDir, f),
    })),
    {
      zipPath: 'service/index.js',
      fullPath: path.join(distDir, 'service', 'index.js'),
    },
    ...assetZipEntries,
  ];
  const wgtPath = path.join(wgtDir, 'NuvioTV.wgt');
  fs.writeFileSync(wgtPath, buildZipBuffer(wgtEntries));

  const jsKb = (fs.statSync(path.join(distDir, 'app.js')).size / 1024).toFixed(1);
  const cssKb = (fs.statSync(path.join(distDir, 'styles.css')).size / 1024).toFixed(1);
  const wgtKb = (fs.statSync(wgtPath).size / 1024).toFixed(1);
  console.log(`Built Tizen TV bundle: app.js=${jsKb} KB, styles.css=${cssKb} KB, NuvioTV.wgt=${wgtKb} KB`);
}

run().catch((err) => {
  console.error(err);
  process.exit(1);
});
