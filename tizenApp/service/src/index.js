"use strict";

var http = require('http');
var url = require('url');
var torrentStream = require('torrent-stream');

var DEFAULT_PORT = 11471;
var RAM_BUDGET_BYTES = 64 * 1024 * 1024;
var DEFAULT_TRACKERS = [
  'udp://tracker.opentrackr.org:1337/announce',
  'udp://open.demonii.com:1337/announce',
  'udp://open.stealth.si:80/announce',
  'udp://tracker.torrent.eu.org:451/announce',
  'udp://exodus.desync.com:6969/announce',
  'udp://tracker.moeking.me:6969/announce',
  'http://tracker.opentrackr.org:1337/announce',
];

var VIDEO_EXTS = /\.(mp4|m4v|mkv|webm|avi|mov|ts|m2ts|wmv|flv|mpg|mpeg)$/i;

var activeServer = null;
var activeState = null;

function guessMimeType(fileName) {
  var lower = (fileName || '').toLowerCase();
  if (lower.endsWith('.mp4') || lower.endsWith('.m4v')) return 'video/mp4';
  if (lower.endsWith('.webm')) return 'video/webm';
  if (lower.endsWith('.mkv')) return 'video/x-matroska';
  if (lower.endsWith('.avi')) return 'video/x-msvideo';
  if (lower.endsWith('.mov')) return 'video/quicktime';
  if (lower.endsWith('.ts') || lower.endsWith('.m2ts')) return 'video/mp2t';
  return 'application/octet-stream';
}

function createLruStorageFactory(evictedSet) {
  return function LruMemoryChunkStore(chunkLength, opts) {
    var totalBytes = 0;
    if (opts && Array.isArray(opts.files)) {
      for (var i = 0; i < opts.files.length; i++) {
        totalBytes += opts.files[i].length || 0;
      }
    }
    var totalPieces = chunkLength > 0 ? Math.max(1, Math.ceil(totalBytes / chunkLength)) : 1;
    var maxChunks = Math.max(16, Math.floor(RAM_BUDGET_BYTES / Math.max(1, chunkLength)));
    var chunks = new Map();

    function isPinned(index) {
      if (index < 3) return true;
      if (totalPieces >= 6 && index >= totalPieces - 3) return true;
      return false;
    }

    function evictIfNeeded() {
      if (chunks.size <= maxChunks) return;
      var keys = chunks.keys();
      var step = keys.next();
      while (!step.done && chunks.size > maxChunks) {
        var idx = step.value;
        step = keys.next();
        if (!isPinned(idx)) {
          chunks.delete(idx);
          if (evictedSet) evictedSet.add(idx);
        }
      }
      // If all remaining pieces were somehow pinned, remove oldest anyway
      if (chunks.size > maxChunks + 8) {
        var oldest = chunks.keys().next();
        if (!oldest.done) {
          chunks.delete(oldest.value);
          if (evictedSet) evictedSet.add(oldest.value);
        }
      }
    }

    return {
      chunkLength: chunkLength,
      put: function (index, buf, cb) {
        chunks.delete(index);
        chunks.set(index, buf);
        if (evictedSet) evictedSet.delete(index);
        evictIfNeeded();
        if (typeof cb === 'function') process.nextTick(function () { cb(null); });
      },
      get: function (index, getOpts, cb) {
        if (typeof getOpts === 'function') {
          cb = getOpts;
          getOpts = null;
        }
        var buf = chunks.get(index);
        if (!buf) {
          var err = new Error('Chunk ' + index + ' not cached');
          err.notFound = true;
          if (typeof cb === 'function') process.nextTick(function () { cb(err); });
          return;
        }
        // Touch LRU order
        chunks.delete(index);
        chunks.set(index, buf);
        var start = (getOpts && getOpts.offset) || 0;
        var len = getOpts && typeof getOpts.length === 'number' ? getOpts.length : null;
        var slice = len !== null ? buf.slice(start, start + len) : (start > 0 ? buf.slice(start) : buf);
        if (typeof cb === 'function') process.nextTick(function () { cb(null, slice); });
      },
      close: function (cb) {
        chunks.clear();
        if (typeof cb === 'function') process.nextTick(function () { cb(null); });
      },
      destroy: function (cb) {
        chunks.clear();
        if (typeof cb === 'function') process.nextTick(function () { cb(null); });
      },
    };
  };
}

function destroyActiveState(cb) {
  if (!activeState) {
    if (typeof cb === 'function') cb();
    return;
  }
  var st = activeState;
  activeState = null;
  if (st.statsTimer) {
    clearInterval(st.statsTimer);
    st.statsTimer = null;
  }
  try {
    st.engine.removeAllListeners();
    st.engine.destroy(function () {
      if (typeof cb === 'function') cb();
    });
  } catch (_e) {
    if (typeof cb === 'function') cb();
  }
}

function parseTrackersFromQuery(queryObj) {
  var list = [];
  var raw = queryObj && queryObj.tr;
  if (Array.isArray(raw)) {
    for (var i = 0; i < raw.length; i++) {
      if (raw[i] && list.indexOf(raw[i]) < 0) list.push(raw[i]);
    }
  } else if (typeof raw === 'string' && raw.trim()) {
    list.push(raw.trim());
  }
  for (var j = 0; j < DEFAULT_TRACKERS.length; j++) {
    if (list.indexOf(DEFAULT_TRACKERS[j]) < 0) list.push(DEFAULT_TRACKERS[j]);
  }
  return list;
}

function getOrCreateEngine(infoHash, trackers, forceRecreate, cb) {
  var cleanHash = (infoHash || '').toLowerCase();
  if (
    !forceRecreate &&
    activeState &&
    activeState.infoHash === cleanHash &&
    activeState.engine
  ) {
    var cur = activeState;
    cur.lastAccessAt = Date.now();
    if (cur.ready) {
      cb(null, cur);
    } else {
      cur.waiters.push(cb);
    }
    return;
  }

  destroyActiveState(function () {
    var evictedSet = new Set();
    var magnet = 'magnet:?xt=urn:btih:' + cleanHash;
    var engine = torrentStream(magnet, {
      connections: 55,
      uploads: 2,
      dht: true,
      tracker: true,
      verify: true,
      trackers: trackers,
      storage: createLruStorageFactory(evictedSet),
    });

    var state = {
      infoHash: cleanHash,
      engine: engine,
      evictedSet: evictedSet,
      ready: false,
      waiters: [cb],
      selectedFileIdx: -1,
      downloadedBytes: 0,
      prevDownloadedBytes: 0,
      downloadSpeedBps: 0,
      lastAccessAt: Date.now(),
      statsTimer: null,
    };
    activeState = state;

    engine.on('download', function (_pieceIdx, buf) {
      state.downloadedBytes += buf ? buf.length : 0;
    });

    state.statsTimer = setInterval(function () {
      var delta = state.downloadedBytes - state.prevDownloadedBytes;
      state.prevDownloadedBytes = state.downloadedBytes;
      state.downloadSpeedBps = Math.max(0, delta);
    }, 1000);

    engine.on('ready', function () {
      state.ready = true;
      var waiters = state.waiters.slice();
      state.waiters = [];
      for (var i = 0; i < waiters.length; i++) {
        waiters[i](null, state);
      }
    });

    engine.on('error', function (err) {
      if (!state.ready) {
        var waiters = state.waiters.slice();
        state.waiters = [];
        for (var i = 0; i < waiters.length; i++) {
          waiters[i](err || new Error('Torrent engine error'), null);
        }
      }
    });
  });
}

function pickTargetFile(engine, requestedIdx) {
  var files = engine.files || [];
  if (files.length === 0) return { file: null, index: -1 };
  if (
    typeof requestedIdx === 'number' &&
    !isNaN(requestedIdx) &&
    requestedIdx >= 0 &&
    requestedIdx < files.length
  ) {
    return { file: files[requestedIdx], index: requestedIdx };
  }
  var bestIdx = 0;
  var bestSize = -1;
  for (var i = 0; i < files.length; i++) {
    var f = files[i];
    var score = VIDEO_EXTS.test(f.name || '') ? f.length + 1e14 : f.length;
    if (score > bestSize) {
      bestSize = score;
      bestIdx = i;
    }
  }
  return { file: files[bestIdx], index: bestIdx };
}

function parseByteRange(rangeHeader, fileSize) {
  if (!rangeHeader || typeof rangeHeader !== 'string') return null;
  var m = /^bytes=(\d+)-(\d*)$/i.exec(rangeHeader.trim());
  if (!m) return null;
  var start = parseInt(m[1], 10);
  var end = m[2] ? parseInt(m[2], 10) : fileSize - 1;
  if (isNaN(start) || start < 0 || start >= fileSize) return { invalid: true };
  if (isNaN(end) || end >= fileSize) end = fileSize - 1;
  if (end < start) return { invalid: true };
  return { start: start, end: end, invalid: false };
}

function setCorsHeaders(res) {
  res.setHeader('Access-Control-Allow-Origin', '*');
  res.setHeader('Access-Control-Allow-Methods', 'GET, HEAD, POST, OPTIONS');
  res.setHeader('Access-Control-Allow-Headers', 'Range, Content-Type, Accept');
}

function sendJson(res, statusCode, obj) {
  setCorsHeaders(res);
  res.writeHead(statusCode, { 'Content-Type': 'application/json; charset=utf-8' });
  res.end(JSON.stringify(obj));
}

function handleHttpRequest(req, res) {
  if (req.method === 'OPTIONS') {
    setCorsHeaders(res);
    res.writeHead(204);
    res.end();
    return;
  }

  var parsedUrl = url.parse(req.url || '/', true);
  var pathname = parsedUrl.pathname || '/';

  if (pathname === '/stats.json' || pathname === '/health') {
    sendJson(res, 200, {
      ok: true,
      version: '1.0.0',
      engine: 'nuvio-tizen-p2p',
      nodeVersion: process.version,
      activeHash: activeState ? activeState.infoHash : null,
    });
    return;
  }

  if (pathname === '/destroy') {
    destroyActiveState(function () {
      sendJson(res, 200, { ok: true });
    });
    return;
  }

  var statsMatch = /^\/stats\/([a-fA-F0-9]{20,64})$/.exec(pathname);
  if (statsMatch) {
    var qHash = statsMatch[1].toLowerCase();
    if (!activeState || activeState.infoHash !== qHash) {
      sendJson(res, 200, {
        ok: true,
        active: false,
        peers: 0,
        downloadSpeed: 0,
        downloaded: 0,
      });
      return;
    }
    var swarm = activeState.engine && activeState.engine.swarm;
    var wires = swarm && Array.isArray(swarm.wires) ? swarm.wires : [];
    var swarmSpeed =
      swarm && typeof swarm.downloadSpeed === 'function'
        ? swarm.downloadSpeed()
        : activeState.downloadSpeedBps;
    sendJson(res, 200, {
      ok: true,
      active: true,
      ready: activeState.ready,
      peers: wires.length,
      downloadSpeed: swarmSpeed || activeState.downloadSpeedBps || 0,
      downloaded: activeState.downloadedBytes,
    });
    return;
  }

  var streamMatch = /^\/(?:stream\/)?([a-fA-F0-9]{20,64})(?:\/(\d+))?$/.exec(pathname);
  if (!streamMatch) {
    sendJson(res, 404, { ok: false, error: 'Not found' });
    return;
  }

  var infoHash = streamMatch[1].toLowerCase();
  var fileIdx = streamMatch[2] !== undefined ? parseInt(streamMatch[2], 10) : undefined;
  var trackers = parseTrackersFromQuery(parsedUrl.query);

  var rangePreview = parseByteRange(req.headers && req.headers.range, Number.MAX_SAFE_INTEGER);
  var forceRecreate = false;
  if (
    activeState &&
    activeState.infoHash === infoHash &&
    activeState.ready &&
    activeState.engine &&
    activeState.engine.torrent &&
    rangePreview &&
    !rangePreview.invalid
  ) {
    var pickedNow = pickTargetFile(activeState.engine, fileIdx);
    if (pickedNow.file) {
      var pieceLen = activeState.engine.torrent.pieceLength || 1;
      var reqStartPiece = ((pickedNow.file.offset + rangePreview.start) / pieceLen) | 0;
      if (activeState.evictedSet && activeState.evictedSet.has(reqStartPiece)) {
        forceRecreate = true;
      }
    }
  }

  getOrCreateEngine(infoHash, trackers, forceRecreate, function (err, state) {
    if (err || !state || !state.engine) {
      sendJson(res, 500, { ok: false, error: err ? err.message : 'Engine failure' });
      return;
    }
    var engine = state.engine;
    var picked = pickTargetFile(engine, fileIdx);
    var file = picked.file;
    if (!file) {
      sendJson(res, 404, { ok: false, error: 'No files in torrent' });
      return;
    }

    if (state.selectedFileIdx !== picked.index) {
      for (var i = 0; i < engine.files.length; i++) {
        if (i !== picked.index && typeof engine.files[i].deselect === 'function') {
          try { engine.files[i].deselect(); } catch (_e) {}
        }
      }
      if (typeof file.select === 'function') {
        try { file.select(); } catch (_e) {}
      }
      state.selectedFileIdx = picked.index;
    }

    var totalSize = file.length;
    var range = parseByteRange(req.headers && req.headers.range, totalSize);
    if (range && range.invalid) {
      setCorsHeaders(res);
      res.writeHead(416, { 'Content-Range': 'bytes */' + totalSize });
      res.end();
      return;
    }

    var start = range ? range.start : 0;
    var end = range ? range.end : totalSize - 1;
    var contentLength = end - start + 1;
    var mime = guessMimeType(file.name);

    setCorsHeaders(res);
    var headers = {
      'Accept-Ranges': 'bytes',
      'Content-Type': mime,
      'Content-Length': String(contentLength),
    };
    if (range) {
      headers['Content-Range'] = 'bytes ' + start + '-' + end + '/' + totalSize;
      res.writeHead(206, headers);
    } else {
      res.writeHead(200, headers);
    }

    if (req.method === 'HEAD') {
      res.end();
      return;
    }

    var readStream = file.createReadStream({ start: start, end: end });
    var cleaned = false;
    function cleanupStream() {
      if (cleaned) return;
      cleaned = true;
      if (readStream && typeof readStream.destroy === 'function') {
        try { readStream.destroy(); } catch (_e) {}
      }
    }
    req.on('close', cleanupStream);
    res.on('close', cleanupStream);
    readStream.on('error', function () {
      cleanupStream();
      if (!res.headersSent) {
        res.writeHead(500);
      }
      try { res.end(); } catch (_e) {}
    });
    readStream.pipe(res);
  });
}

function startServer(port, cb) {
  if (activeServer) {
    if (typeof cb === 'function') cb(null, activeServer);
    return activeServer;
  }
  var server = http.createServer(handleHttpRequest);
  server.on('error', function (err) {
    if (typeof cb === 'function') cb(err, null);
  });
  var listenPort = typeof port === 'number' ? port : DEFAULT_PORT;
  server.listen(listenPort, '127.0.0.1', function () {
    activeServer = server;
    if (typeof cb === 'function') cb(null, server);
  });
  return server;
}

function stopServer(cb) {
  destroyActiveState(function () {
    if (!activeServer) {
      if (typeof cb === 'function') cb();
      return;
    }
    var srv = activeServer;
    activeServer = null;
    try {
      srv.close(function () {
        if (typeof cb === 'function') cb();
      });
    } catch (_e) {
      if (typeof cb === 'function') cb();
    }
  });
}

// Tizen Web Service lifecycle hooks
module.exports.onStart = function () {
  startServer(DEFAULT_PORT);
};

module.exports.onRequest = function () {
  startServer(DEFAULT_PORT);
};

module.exports.onExit = function () {
  stopServer();
};

module.exports.startServer = startServer;
module.exports.stopServer = stopServer;
module.exports.handleHttpRequest = handleHttpRequest;

if (typeof require !== 'undefined' && require.main === module) {
  startServer(DEFAULT_PORT, function (err, srv) {
    if (err) {
      console.error('Failed to start Nuvio Tizen torrent server:', err);
      process.exit(1);
    }
    var addr = srv.address();
    console.log('Nuvio Tizen torrent server listening on http://127.0.0.1:' + (addr && addr.port));
  });
}
