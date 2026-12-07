import assert from 'node:assert/strict';
import fs from 'node:fs';
import { createRequire } from 'node:module';
import path from 'node:path';
import test from 'node:test';
import { pathToFileURL } from 'node:url';

const root = path.resolve(import.meta.dirname, '..');
const require = createRequire(import.meta.url);
const loadMod = (rel) => import(pathToFileURL(path.join(root, '.test-dist', rel)).href);
const addons = await loadMod('api/addons.mjs');
const parser = await loadMod('core/streamParser.mjs');
const subs = await loadMod('core/subtitles.mjs');
const qr = await loadMod('core/qr.mjs');
const theme = await loadMod('core/theme.mjs');

test('normalizeManifestUrl, buildAddonResourceUrl and mirrorFallbackUrl preserve query params', () => {
  assert.equal(
    addons.normalizeManifestUrl('stremio://torrentio.strem.fun/providers=yts/configure?key=abc'),
    'https://torrentio.strem.fun/providers=yts/manifest.json?key=abc'
  );
  assert.equal(
    addons.buildAddonResourceUrl(
      'https://addon.example.com/manifest.json?token=xyz',
      'stream',
      'movie',
      'tt1375666'
    ),
    'https://addon.example.com/stream/movie/tt1375666.json?token=xyz'
  );
  assert.equal(
    addons.mirrorFallbackUrl('https://94c8cb9f702d-tmdb-addon.baby-beamup.club/%7B%7D/manifest.json'),
    'https://tmdb.elfhosted.com/%7B%7D/manifest.json'
  );
});

test('resolveStreamLookupIds resolves TMDB catalog IDs to canonical IMDb IDs for movies and episodes', () => {
  const movieIds = addons.resolveStreamLookupIds(
    { id: 'tmdb:27205', type: 'movie', name: 'Inception' },
    { id: 'tmdb:27205', imdb_id: 'tt1375666', type: 'movie', name: 'Inception' }
  );
  assert.equal(movieIds[0], 'tt1375666');
  assert.ok(movieIds.includes('tmdb:27205'));

  const epIds = addons.resolveStreamLookupIds(
    { id: 'tmdb:1399', type: 'series', name: 'Game of Thrones' },
    { id: 'tmdb:1399', imdb_id: 'tt0944947', type: 'series', name: 'Game of Thrones' },
    'tmdb:1399:2:5'
  );
  assert.equal(epIds[0], 'tt0944947:2:5');
  assert.ok(epIds.includes('tmdb:1399:2:5'));
});

test('optimizeImageUrl downscales TMDB original posters and backdrops for TV RAM', () => {
  assert.equal(
    addons.optimizeImageUrl('https://image.tmdb.org/t/p/original/abc123.jpg', 'poster'),
    'https://image.tmdb.org/t/p/w342/abc123.jpg'
  );
  assert.equal(
    addons.optimizeImageUrl('https://image.tmdb.org/t/p/original/hero.jpg', 'backdrop'),
    'https://image.tmdb.org/t/p/w1280/hero.jpg'
  );
});

test('parseRawStream & sortParsedStreams attach trackers for built-in :11471 server and prioritize direct/cached streams', () => {
  const direct = parser.parseRawStream(
    {
      name: 'Torrentio [RD+]\n4K DV | HDR10+',
      description: 'Interstellar.2014.2160p.UHD.BluRay.HEVC.TrueHD.Atmos\n💾 16.87 GB 👤 54\n🇬🇧 English\nSubtitles: Spanish, French',
      url: 'https://cdn.example.com/interstellar.mkv',
    },
    'Torrentio',
    '',
    0
  );
  assert.equal(direct.resolution, '4K');
  assert.deepEqual(direct.hdrTags, ['DV', 'HDR10+']);
  assert.equal(direct.codec, 'HEVC');
  assert.equal(direct.audioCodec, 'Atmos');
  assert.equal(direct.sizeText, '16.87 GB');
  assert.equal(direct.seeds, 54);
  assert.equal(direct.isCached, true);
  assert.deepEqual(direct.audioLanguages, ['EN']);
  assert.deepEqual(direct.subtitleLanguages, ['ES', 'FR']);
  assert.equal(direct.requiresServer, false);

  const builtinP2p = parser.parseRawStream(
    {
      name: 'Torrentio 4K DV',
      description: 'Movie.2160p.HEVC\n💾 12.2 GB 👤 420',
      infoHash: 'ABCDEF1234',
      fileIdx: 1,
      sources: ['tracker:udp://tracker.opentrackr.org:1337/announce'],
    },
    'Torrentio',
    'http://127.0.0.1:11471',
    1
  );
  assert.equal(builtinP2p.isTorrent, true);
  assert.equal(builtinP2p.requiresServer, false);
  assert.equal(
    builtinP2p.playbackUrl,
    'http://127.0.0.1:11471/abcdef1234/1?tr=udp%3A%2F%2Ftracker.opentrackr.org%3A1337%2Fannounce'
  );

  const p2pNoServer = parser.parseRawStream(
    {
      name: 'Torrentio 1080p',
      description: 'Movie.1080p.x264\n💾 2.4 GB 👤 18',
      infoHash: 'ABCDEF1234',
      fileIdx: 2,
    },
    'Torrentio',
    '',
    2
  );
  assert.equal(p2pNoServer.requiresServer, true);
  assert.equal(p2pNoServer.playbackUrl, null);

  const sorted = parser.sortParsedStreams([p2pNoServer, builtinP2p, direct]);
  assert.equal(sorted[0].id, direct.id);
  assert.equal(sorted[1].id, builtinP2p.id);
  assert.equal(sorted[2].id, p2pNoServer.id);
});

test('subtitles parser, QR generator, and theme presets work as expected', () => {
  const cues = subs.parseSubtitles(
    'WEBVTT\n\n00:00:01.000 --> 00:00:03.000\n<i>Hello</i> TV!\n\n2\n00:00:05,000 --> 00:00:08,500\n{\\an8}Second line'
  );
  assert.equal(cues.length, 2);
  assert.equal(subs.findActiveCue(cues, 2000, 0)?.text, 'Hello TV!');
  assert.equal(subs.findActiveCue(cues, 3500, 1500)?.text, 'Hello TV!');

  const svg = qr.generateQrSvg('https://nuvio.tv/link?code=ABC123', 240);
  assert.ok(svg.startsWith('<svg') && svg.includes('<path d="M'));

  assert.equal(theme.getThemePreset('white').background, '#0D0D0D');
  assert.ok(theme.NUVIO_THEMES.length >= 6);
});

test('built-in Tizen Node.js torrent service boots and responds on /stats.json', async () => {
  const serviceMod = require(path.join(root, 'dist', 'service', 'index.js'));
  const srv = await new Promise((resolve, reject) => {
    serviceMod.startServer(0, (err, server) => {
      if (err) reject(err);
      else resolve(server);
    });
  });
  try {
    const port = srv.address().port;
    const resp = await fetch(`http://127.0.0.1:${port}/stats.json`);
    assert.equal(resp.status, 200);
    const json = await resp.json();
    assert.equal(json.ok, true);
    assert.equal(json.engine, 'nuvio-tizen-p2p');
  } finally {
    await new Promise((resolve) => serviceMod.stopServer(resolve));
  }
});

test('built Tizen 5.5 UI, Node 8 service, and WGT archive are compatible and complete', () => {
  const appJs = fs.readFileSync(path.join(root, 'dist', 'app.js'), 'utf8');
  const serviceJs = fs.readFileSync(path.join(root, 'dist', 'service', 'index.js'), 'utf8');
  const stylesCss = fs.readFileSync(path.join(root, 'dist', 'styles.css'), 'utf8');
  const configXml = fs.readFileSync(path.join(root, 'dist', 'config.xml'), 'utf8');
  const wgtPath = path.join(root, 'dist-wgt', 'NuvioTV.wgt');

  assert.ok(Buffer.byteLength(appJs, 'utf8') < 180 * 1024, 'Expected app.js under 180 KB');
  assert.ok(Buffer.byteLength(stylesCss, 'utf8') < 30 * 1024, 'Expected styles.css under 30 KB');

  // Chrome 69 (Tizen 5.5) CSS checks: no flexbox gap, no backdrop-filter, no aspect-ratio
  assert.equal(/\bgap\s*:/.test(stylesCss), false, 'styles.css must not use flexbox gap for Chrome 69');
  assert.equal(/backdrop-filter\s*:/.test(stylesCss), false, 'styles.css must not use backdrop-filter on TV GPU');
  assert.equal(/aspect-ratio\s*:/.test(stylesCss), false, 'styles.css must not use aspect-ratio for Chrome 69');
  assert.ok(/body\.video-active/.test(stylesCss), 'styles.css must make stage transparent during AVPlay');

  // Chrome 69 & Node 8 JS checks: no ES2020 optional chaining `?.` or nullish coalescing `??`
  assert.equal(/[\w$\])]\?\./.test(appJs), false, 'dist/app.js must transpile away optional chaining ?. for Chrome 69');
  assert.equal(/\?\?/.test(appJs), false, 'dist/app.js must transpile away nullish coalescing ?? for Chrome 69');
  assert.equal(/[\w$\])]\?\./.test(serviceJs), false, 'dist/service/index.js must be Node 8 safe (no ?.)');
  assert.equal(/\?\?/.test(serviceJs), false, 'dist/service/index.js must be Node 8 safe (no ??)');

  // Tizen background service declaration in config.xml (public privileges only)
  assert.ok(configXml.includes('<tizen:service id="NuvioTV001.TorrentService"'), 'config.xml must declare TorrentService');
  assert.equal(configXml.includes('privilege/network.public'), false, 'must not require partner privilege');

  // Verify assets & service exist inside NuvioTV.wgt ZIP
  const wgtBuf = fs.readFileSync(wgtPath);
  for (const entryName of [
    'assets/nuvio-wordmark.png',
    'assets/nuvio-icon.png',
    'assets/rating-imdb.png',
    'service/index.js',
    'app.js',
    'styles.css',
    'config.xml',
  ]) {
    assert.ok(wgtBuf.includes(Buffer.from(entryName, 'utf8')), `Missing ${entryName} inside NuvioTV.wgt`);
  }
});
