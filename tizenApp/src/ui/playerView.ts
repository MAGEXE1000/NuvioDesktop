import {
  fetchAddonSubtitles,
  LoadedAddon,
  MetaVideo,
  resolveStreamLookupIds,
} from '../api/addons';
import { NuvioCloudClient } from '../api/nuvioCloud';
import {
  NuvioTvPlayer,
  PlayerAudioTrack,
  PlayerSubtitleTrack,
} from '../core/player';
import {
  destroyActiveTorrent,
  fetchTorrentStats,
  getActiveStreamingServerUrl,
  TorrentLiveStats,
} from '../core/localServer';
import { RemoteAction } from '../core/remote';
import { ParsedStream, resolveStreamingServerUrl } from '../core/streamParser';
import { findActiveCue, parseSubtitles, SubtitleCue } from '../core/subtitles';
import { loadSettings, saveSettings } from '../storage';
import { PlayRequest } from './detailsView';
import { createEl, formatDurationMs, setTranslate3d, showToast } from './dom';
import { createIconEl } from './icons';

interface SubOption {
  id: string;
  label: string;
  kind: 'off' | 'embedded' | 'external';
  embeddedIndex?: number;
  externalUrl?: string;
}

export class PlayerView {
  private hudRoot: HTMLElement;
  private cloud: NuvioCloudClient;
  private player = new NuvioTvPlayer();
  private req: PlayRequest | null = null;
  private addons: LoadedAddon[] = [];
  private onExit: (nextVideoId?: string) => void;

  private chromeVisible = true;
  private hideTimer: number | null = null;
  private syncTimer: number | null = null;
  private statsTimer: number | null = null;
  private torrentStats: TorrentLiveStats | null = null;

  private playbackStatus:
    | 'loading'
    | 'playing'
    | 'paused'
    | 'buffering'
    | 'ended'
    | 'error' = 'loading';
  private errorDetail = '';
  private bufferPct = 0;
  private posMs = 0;
  private durMs = 0;

  private audioTracks: PlayerAudioTrack[] = [];
  private activeAudioIdx: number | null = null;
  private subOptions: SubOption[] = [{ id: 'off', label: 'Off', kind: 'off' }];
  private activeSubId = 'off';
  private externalCues: SubtitleCue[] = [];
  private embeddedSubText = '';
  private subSizePx = 44;
  private subOffsetMs = 0;

  private drawer: 'none' | 'audio' | 'subs' | 'sources' | 'episodes' = 'none';
  private btnIdx = 0;
  private drawerIdx = 0;

  private chromeEl: HTMLElement | null = null;
  private subEl: HTMLElement | null = null;
  private statusPillEl: HTMLElement | null = null;
  private timeLabelEl: HTMLElement | null = null;
  private timelineFillEl: HTMLElement | null = null;
  private bufferPillEl: HTMLElement | null = null;
  private drawerEl: HTMLElement | null = null;
  private drawerTrackEl: HTMLElement | null = null;
  private subtitleMetaLineEl: HTMLElement | null = null;
  private buttons: HTMLElement[] = [];
  private drawerRows: HTMLElement[] = [];

  constructor(
    cloud: NuvioCloudClient,
    onExit: (nextVideoId?: string) => void
  ) {
    this.cloud = cloud;
    this.onExit = onExit;
    this.hudRoot = createEl('div', 'player-hud-root');
    document.body.appendChild(this.hudRoot);
  }

  public start(addons: LoadedAddon[], req: PlayRequest): void {
    this.stop();
    this.addons = addons;
    this.req = req;
    const settings = loadSettings();
    this.subSizePx = settings.subtitleSizePx;
    this.subOffsetMs = settings.subtitleOffsetMs;
    this.audioTracks = [];
    this.activeAudioIdx = null;
    this.subOptions = [{ id: 'off', label: 'Off', kind: 'off' }];
    this.activeSubId = 'off';
    this.externalCues = [];
    this.embeddedSubText = '';
    this.drawer = 'none';
    this.btnIdx = 0;
    this.posMs = req.resumeMs || 0;
    this.durMs = 0;
    this.errorDetail = '';
    this.playbackStatus = 'loading';

    this.buildDom();
    this.bumpHudAutoHide();
    this.loadExternalSubtitles(req);
    this.startStreamInternal(req.stream, req.resumeMs || 0);

    const self = this;
    this.syncTimer = window.setInterval(function () {
      self.pushProgressNow();
    }, 15000);

    if (req.stream.infoHash) {
      this.statsTimer = window.setInterval(async function () {
        if (!self.req || !self.req.stream.infoHash) return;
        const st = await fetchTorrentStats(self.req.stream.infoHash);
        if (st) {
          self.torrentStats = st;
          if (self.playbackStatus === 'loading' || self.playbackStatus === 'buffering') {
            self.updateDynamicHud();
          }
        }
      }, 1000);
    }
  }

  private startStreamInternal(stream: ParsedStream, resumeMs: number): void {
    if (!this.req) return;
    this.req.stream = stream;
    this.playbackStatus = 'loading';
    this.errorDetail = '';
    this.updateHeaderMeta();
    this.updateDynamicHud();

    const self = this;
    this.player.start(stream.playbackUrl || '', stream.headers, resumeMs, {
      onState: function (st, detail) {
        self.playbackStatus = st;
        self.errorDetail = detail || '';
        self.updateDynamicHud();
        if (st === 'ended') {
          self.pushProgressNow();
          const next = self.nextEpisode();
          if (next && loadSettings().autoPlayNext) {
            self.stop();
            self.onExit(next.id);
          }
        }
      },
      onProgress: function (pos, dur, buf) {
        self.posMs = pos;
        self.durMs = dur;
        self.bufferPct = buf;
        self.updateDynamicHud();
      },
      onTracksChanged: function (audio, embeddedSubs) {
        self.audioTracks = audio;
        self.activeAudioIdx = audio.length > 0 ? audio[0].index : null;
        const nextSubs: SubOption[] = [{ id: 'off', label: 'Off', kind: 'off' }];
        for (let i = 0; i < embeddedSubs.length; i++) {
          const s: PlayerSubtitleTrack = embeddedSubs[i];
          nextSubs.push({
            id: 'emb:' + s.index,
            label: '[Embedded] ' + s.label + ' (' + s.language + ')',
            kind: 'embedded',
            embeddedIndex: s.index,
          });
        }
        const externals = self.subOptions.filter((o) => o.kind === 'external');
        self.subOptions = nextSubs.concat(externals);
        if (self.drawer === 'audio' || self.drawer === 'subs') self.renderDrawer();
      },
      onEmbeddedSubtitleText: function (txt) {
        self.embeddedSubText = txt;
        self.updateSubtitleDisplay();
      },
    });
  }

  private async loadExternalSubtitles(req: PlayRequest): Promise<void> {
    try {
      const lookupIds = resolveStreamLookupIds(req.meta, req.meta, req.videoId);
      const rawSubs = await fetchAddonSubtitles(this.addons, req.meta.type, lookupIds);
      const existing = this.subOptions.filter((o) => o.kind !== 'external');
      const extOpts: SubOption[] = rawSubs.slice(0, 30).map((s, idx) => ({
        id: 'ext:' + idx + ':' + s.url,
        label: (s.lang || 'UND').toUpperCase() + ' · Addon Subtitle #' + (idx + 1),
        kind: 'external',
        externalUrl: s.url,
      }));
      this.subOptions = existing.concat(extOpts);
      if (this.drawer === 'subs') this.renderDrawer();
    } catch (_e) {
      // ignore subtitle fetch errors
    }
  }

  private async activateSubtitle(opt: SubOption): Promise<void> {
    this.activeSubId = opt.id;
    this.externalCues = [];
    this.embeddedSubText = '';

    if (opt.kind === 'off') {
      this.player.selectEmbeddedSubtitle(null);
    } else if (opt.kind === 'embedded' && typeof opt.embeddedIndex === 'number') {
      this.player.selectEmbeddedSubtitle(opt.embeddedIndex);
    } else if (opt.kind === 'external' && opt.externalUrl) {
      this.player.selectEmbeddedSubtitle(null);
      try {
        const resp = await fetch(opt.externalUrl);
        if (resp.ok) {
          const text = await resp.text();
          this.externalCues = parseSubtitles(text);
        }
      } catch (_e) {
        this.externalCues = [];
      }
    }
    this.updateSubtitleDisplay();
    if (this.drawer === 'subs') this.renderDrawer();
  }

  private pushProgressNow(): void {
    if (!this.req) return;
    const pos = this.player.getPositionMs();
    const dur = this.player.getDurationMs();
    if (pos <= 2000) return;
    const req = this.req;
    const key =
      req.season !== null && req.episode !== null
        ? req.meta.id + '_s' + req.season + 'e' + req.episode
        : req.meta.id;
    this.cloud.pushWatchProgress({
      content_id: req.meta.id,
      content_type: req.meta.type,
      video_id: req.videoId,
      season: req.season,
      episode: req.episode,
      position: pos,
      duration: dur,
      last_watched: Date.now(),
      progress_key: key,
    });
  }

  private nextEpisode(): MetaVideo | null {
    if (!this.req || !this.req.allEpisodes || this.req.allEpisodes.length === 0) return null;
    const idx = this.req.allEpisodes.findIndex((e) => e.id === this.req!.videoId);
    if (idx < 0 || idx + 1 >= this.req.allEpisodes.length) return null;
    return this.req.allEpisodes[idx + 1];
  }

  private updateHeaderMeta(): void {
    if (!this.req || !this.subtitleMetaLineEl) return;
    const epTag =
      this.req.season !== null && this.req.episode !== null
        ? 'S' +
          this.req.season +
          'E' +
          this.req.episode +
          (this.req.episodeTitle ? ' · ' + this.req.episodeTitle : '')
        : '';
    this.subtitleMetaLineEl.textContent =
      (epTag ? epTag + ' · ' : '') +
      this.req.stream.addonName +
      ' · ' +
      this.req.stream.resolution +
      (this.req.stream.sizeText ? ' · ' + this.req.stream.sizeText : '');
  }

  private buildDom(): void {
    this.hudRoot.innerHTML = '';
    this.buttons = [];
    if (!this.req) return;

    this.subEl = createEl('div', 'player-subtitle-box');
    this.subEl.style.fontSize = this.subSizePx + 'px';
    this.hudRoot.appendChild(this.subEl);

    this.bufferPillEl = createEl('div', 'player-buffer-pill', 'Loading stream on TV…');
    this.hudRoot.appendChild(this.bufferPillEl);

    const chrome = createEl('div', 'player-chrome visible');
    this.chromeEl = chrome;

    const topBar = createEl('div', 'player-top-bar');
    const titleWrap = createEl('div', '');
    titleWrap.appendChild(createEl('div', 'details-title', this.req.meta.name));
    this.subtitleMetaLineEl = createEl('div', 'row-sub', '');
    titleWrap.appendChild(this.subtitleMetaLineEl);
    topBar.appendChild(titleWrap);
    this.statusPillEl = createEl('span', 'pill pill-accent', 'Loading');
    topBar.appendChild(this.statusPillEl);
    chrome.appendChild(topBar);
    this.updateHeaderMeta();

    const bottomBar = createEl('div', 'player-bottom-bar');
    const track = createEl('div', 'timeline-track');
    this.timelineFillEl = createEl('div', 'timeline-fill');
    this.timelineFillEl.style.width = '0%';
    this.timelineFillEl.appendChild(createEl('div', 'timeline-knob'));
    track.appendChild(this.timelineFillEl);
    bottomBar.appendChild(track);

    const row = createEl('div', 'player-controls-row');
    const leftBtns = createEl('div', 'player-btn-group');

    const addCircleBtn = (
      tag: string,
      iconName: 'play' | 'pause' | 'rw10' | 'ff10' | 'subtitles' | 'audio' | 'sources' | 'episodes' | 'aspect' | 'back',
      title: string,
      isPrimary = false
    ): HTMLElement => {
      const btn = createEl('div', 'circle-btn focusable' + (isPrimary ? ' active' : ''));
      btn.title = title;
      btn.setAttribute('data-pbtn', tag);
      btn.appendChild(createIconEl(iconName, 22));
      btn.addEventListener('click', () => this.activateControlTag(tag));
      leftBtns.appendChild(btn);
      this.buttons.push(btn);
      return btn;
    };

    addCircleBtn('toggle', 'pause', 'Play / Pause', true);
    addCircleBtn('rw', 'rw10', 'Rewind 15s');
    addCircleBtn('ff', 'ff10', 'Forward 15s');

    const skipBtn = createEl('div', 'nuvio-pill-btn focusable', '+85s Intro');
    skipBtn.style.height = '46px';
    skipBtn.style.fontSize = '17px';
    skipBtn.setAttribute('data-pbtn', 'skip85');
    skipBtn.addEventListener('click', () => this.activateControlTag('skip85'));
    leftBtns.appendChild(skipBtn);
    this.buttons.push(skipBtn);

    addCircleBtn('subs', 'subtitles', 'Subtitles');
    addCircleBtn('audio', 'audio', 'Audio Tracks');
    addCircleBtn('sources', 'sources', 'Switch Source');
    if (this.req.allEpisodes && this.req.allEpisodes.length > 0) {
      addCircleBtn('episodes', 'episodes', 'Episodes');
    }
    addCircleBtn('aspect', 'aspect', 'Aspect Ratio');
    addCircleBtn('exit', 'back', 'Exit Player');

    row.appendChild(leftBtns);
    this.timeLabelEl = createEl('div', 'shelf-title', '00:00 / 00:00');
    this.timeLabelEl.style.marginBottom = '0';
    row.appendChild(this.timeLabelEl);

    bottomBar.appendChild(row);
    chrome.appendChild(bottomBar);

    this.drawerEl = createEl('div', 'player-drawer');
    chrome.appendChild(this.drawerEl);

    this.hudRoot.appendChild(chrome);
    this.updateDynamicHud();
    this.syncButtonFocus();
  }

  private renderDrawer(): void {
    if (!this.drawerEl) return;
    this.drawerRows = [];
    this.drawerTrackEl = null;
    this.drawerEl.innerHTML = '';

    if (this.drawer === 'none') {
      this.drawerEl.classList.remove('open');
      return;
    }
    this.drawerEl.classList.add('open');

    const headerTitle =
      this.drawer === 'audio'
        ? 'Audio Tracks'
        : this.drawer === 'subs'
          ? 'Subtitles & Sync'
          : this.drawer === 'sources'
            ? 'Switch Stream Source'
            : 'Episodes';
    this.drawerEl.appendChild(createEl('div', 'shelf-title', headerTitle));

    const listBox = createEl('div', 'drawer-list');
    const track = createEl('div', 'list-track');
    this.drawerTrackEl = track;
    listBox.appendChild(track);
    this.drawerEl.appendChild(listBox);

    if (this.drawer === 'audio') {
      if (this.audioTracks.length === 0) {
        track.appendChild(createEl('div', 'row-sub', 'Using TV default hardware audio track.'));
      } else {
        for (let i = 0; i < this.audioTracks.length; i++) {
          const t = this.audioTracks[i];
          const row = createEl(
            'div',
            'drawer-row focusable',
            (t.index === this.activeAudioIdx ? '✓ ' : '') + t.label + ' (' + t.language + ')'
          );
          row.addEventListener('click', () => {
            this.activeAudioIdx = t.index;
            this.player.selectAudioTrack(t.index);
            this.renderDrawer();
          });
          track.appendChild(row);
          this.drawerRows.push(row);
        }
      }
    } else if (this.drawer === 'subs') {
      const nudgeRow = createEl('div', 'details-actions');
      nudgeRow.style.marginBottom = '16px';
      const minus = createEl('div', 'chip focusable', 'Sync -0.5s');
      minus.addEventListener('click', () => this.adjustSubOffset(-500));
      const val = createEl(
        'span',
        'pill',
        (this.subOffsetMs >= 0 ? '+' : '') + (this.subOffsetMs / 1000).toFixed(1) + 's'
      );
      const plus = createEl('div', 'chip focusable', 'Sync +0.5s');
      plus.addEventListener('click', () => this.adjustSubOffset(500));
      nudgeRow.appendChild(minus);
      nudgeRow.appendChild(val);
      nudgeRow.appendChild(plus);
      track.appendChild(nudgeRow);
      this.drawerRows.push(minus, plus);

      for (let i = 0; i < Math.min(20, this.subOptions.length); i++) {
        const opt = this.subOptions[i];
        const active = opt.id === this.activeSubId;
        const row = createEl('div', 'drawer-row focusable');
        row.appendChild(createEl('div', 'row-title', (active ? '✓ ' : '') + opt.label));
        row.addEventListener('click', () => this.activateSubtitle(opt));
        track.appendChild(row);
        this.drawerRows.push(row);
      }
    } else if (this.drawer === 'sources' && this.req) {
      const streams = this.req.allStreams || [this.req.stream];
      for (let i = 0; i < streams.length; i++) {
        const st = streams[i];
        const isCurrent = this.req.stream.id === st.id;
        const row = createEl('div', 'drawer-row focusable');
        row.appendChild(
          createEl(
            'div',
            'row-title',
            (isCurrent ? '▶ ' : '') + st.resolution + ' · ' + st.addonName
          )
        );
        row.appendChild(createEl('div', 'row-sub', st.title));
        row.addEventListener('click', () => {
          if (!st.playbackUrl && st.infoHash) {
            const srv = getActiveStreamingServerUrl();
            if (srv) {
              st.playbackUrl = resolveStreamingServerUrl(st.infoHash, st.fileIdx, srv, st.trackers);
            }
          }
          if (!st.playbackUrl) {
            showToast('No local streaming server available for this source.');
            return;
          }
          const pos = this.player.getPositionMs();
          this.drawer = 'none';
          this.renderDrawer();
          this.startStreamInternal(st, pos);
          showToast('Switched to ' + st.addonName + ' (' + st.resolution + ')');
        });
        track.appendChild(row);
        this.drawerRows.push(row);
      }
    } else if (this.drawer === 'episodes' && this.req) {
      const eps = this.req.allEpisodes || [];
      for (let i = 0; i < eps.length; i++) {
        const ep = eps[i];
        const isCurrent = ep.id === this.req.videoId;
        const row = createEl('div', 'drawer-row focusable');
        const lbl =
          'S' +
          (ep.season || 1) +
          'E' +
          (ep.episode || i + 1) +
          ' · ' +
          (ep.title || ep.name || 'Episode');
        row.appendChild(createEl('div', 'row-title', (isCurrent ? '▶ ' : '') + lbl));
        row.addEventListener('click', () => {
          this.stop();
          this.onExit(ep.id);
        });
        track.appendChild(row);
        this.drawerRows.push(row);
      }
    }

    this.drawerIdx = Math.min(this.drawerIdx, Math.max(0, this.drawerRows.length - 1));
    this.syncButtonFocus();
  }

  private adjustSubOffset(deltaMs: number): void {
    this.subOffsetMs += deltaMs;
    const s = loadSettings();
    s.subtitleOffsetMs = this.subOffsetMs;
    saveSettings(s);
    this.updateSubtitleDisplay();
    this.renderDrawer();
  }

  private activateControlTag(tag: string): void {
    if (tag === 'toggle') this.player.togglePlayPause();
    else if (tag === 'rw') this.player.seekBy(-15000);
    else if (tag === 'ff') this.player.seekBy(15000);
    else if (tag === 'skip85') this.player.seekBy(85000);
    else if (tag === 'subs') {
      this.drawer = this.drawer === 'subs' ? 'none' : 'subs';
      this.drawerIdx = 0;
      this.renderDrawer();
    } else if (tag === 'audio') {
      this.drawer = this.drawer === 'audio' ? 'none' : 'audio';
      this.drawerIdx = 0;
      this.renderDrawer();
    } else if (tag === 'sources') {
      this.drawer = this.drawer === 'sources' ? 'none' : 'sources';
      this.drawerIdx = 0;
      this.renderDrawer();
    } else if (tag === 'episodes') {
      this.drawer = this.drawer === 'episodes' ? 'none' : 'episodes';
      this.drawerIdx = 0;
      this.renderDrawer();
    } else if (tag === 'aspect') {
      const modeLabel = this.player.cycleAspectMode();
      showToast('Aspect Ratio: ' + modeLabel);
    } else if (tag === 'exit') {
      this.stop();
      this.onExit();
    }
  }

  private syncButtonFocus(): void {
    for (let i = 0; i < this.buttons.length; i++) {
      if (this.drawer === 'none' && i === this.btnIdx) this.buttons[i].classList.add('is-focused');
      else this.buttons[i].classList.remove('is-focused');
    }
    for (let i = 0; i < this.drawerRows.length; i++) {
      if (this.drawer !== 'none' && i === this.drawerIdx) {
        this.drawerRows[i].classList.add('is-focused');
      } else {
        this.drawerRows[i].classList.remove('is-focused');
      }
    }
    if (this.drawerTrackEl && this.drawer !== 'none') {
      const scrollIdx = this.drawer === 'subs' ? Math.max(0, this.drawerIdx - 2) : this.drawerIdx;
      setTranslate3d(this.drawerTrackEl, 0, -Math.max(0, (scrollIdx - 1) * 76));
    }
  }

  private updateSubtitleDisplay(): void {
    if (!this.subEl) return;
    if (this.activeSubId === 'off') {
      this.subEl.textContent = '';
      return;
    }
    if (this.externalCues.length > 0) {
      const cue = findActiveCue(this.externalCues, this.posMs, this.subOffsetMs);
      this.subEl.textContent = cue ? cue.text : '';
    } else {
      this.subEl.textContent = this.embeddedSubText;
    }
  }

  private updateDynamicHud(): void {
    if (this.buttons[0]) {
      this.buttons[0].innerHTML = '';
      this.buttons[0].appendChild(
        createIconEl(this.playbackStatus === 'playing' ? 'pause' : 'play', 22)
      );
    }
    if (this.statusPillEl) {
      if (this.playbackStatus === 'buffering') {
        this.statusPillEl.textContent = 'Buffering ' + this.bufferPct + '%';
      } else if (this.playbackStatus === 'error') {
        this.statusPillEl.textContent = 'Error';
      } else {
        this.statusPillEl.textContent = this.playbackStatus.toUpperCase();
      }
    }
    if (this.bufferPillEl) {
      if (this.playbackStatus === 'loading' || this.playbackStatus === 'buffering') {
        this.bufferPillEl.style.display = 'block';
        if (this.torrentStats && this.torrentStats.active) {
          const mbps = (this.torrentStats.downloadSpeed / (1024 * 1024)).toFixed(1);
          this.bufferPillEl.textContent =
            (this.playbackStatus === 'buffering' ? 'Buffering ' + this.bufferPct + '%' : 'Connecting') +
            ' · ' +
            this.torrentStats.peers +
            ' peers · ' +
            mbps +
            ' MB/s';
        } else {
          this.bufferPillEl.textContent =
            this.playbackStatus === 'buffering'
              ? 'Buffering… ' + this.bufferPct + '%'
              : 'Starting stream…';
        }
      } else if (this.playbackStatus === 'error') {
        this.bufferPillEl.style.display = 'block';
        this.bufferPillEl.textContent =
          this.errorDetail || 'Stream failed on TV decoder. Open Sources or press Back.';
      } else {
        this.bufferPillEl.style.display = 'none';
      }
    }
    if (this.timeLabelEl) {
      this.timeLabelEl.textContent =
        formatDurationMs(this.posMs) + ' / ' + formatDurationMs(this.durMs);
    }
    if (this.timelineFillEl) {
      const pct = this.durMs > 0 ? Math.min(100, Math.max(0, (this.posMs / this.durMs) * 100)) : 0;
      this.timelineFillEl.style.width = pct.toFixed(2) + '%';
    }
    this.updateSubtitleDisplay();
  }

  private bumpHudAutoHide(): void {
    this.chromeVisible = true;
    if (this.chromeEl) this.chromeEl.classList.add('visible');
    if (this.hideTimer !== null) window.clearTimeout(this.hideTimer);
    const self = this;
    this.hideTimer = window.setTimeout(function () {
      if (self.drawer === 'none' && self.playbackStatus === 'playing') {
        self.chromeVisible = false;
        if (self.chromeEl) self.chromeEl.classList.remove('visible');
      }
    }, 4500);
  }

  public stop(): void {
    if (this.hideTimer !== null) {
      window.clearTimeout(this.hideTimer);
      this.hideTimer = null;
    }
    if (this.syncTimer !== null) {
      window.clearInterval(this.syncTimer);
      this.syncTimer = null;
    }
    if (this.statsTimer !== null) {
      window.clearInterval(this.statsTimer);
      this.statsTimer = null;
    }
    this.torrentStats = null;
    this.pushProgressNow();
    this.player.stop();
    destroyActiveTorrent().catch(() => {});
    this.hudRoot.innerHTML = '';
    this.req = null;
  }

  public handleAction(action: RemoteAction): boolean {
    if (!this.req) return false;
    this.bumpHudAutoHide();

    if (action === 'PLAY_PAUSE') {
      this.player.togglePlayPause();
      return true;
    }
    if (action === 'PLAY') {
      this.player.setPlaying(true);
      return true;
    }
    if (action === 'PAUSE') {
      this.player.setPlaying(false);
      return true;
    }
    if (action === 'FF') {
      this.player.seekBy(15000);
      return true;
    }
    if (action === 'RW') {
      this.player.seekBy(-15000);
      return true;
    }
    if (action === 'STOP' || action === 'BACK') {
      if (this.drawer !== 'none') {
        this.drawer = 'none';
        this.renderDrawer();
        this.syncButtonFocus();
        return true;
      }
      this.stop();
      this.onExit();
      return true;
    }

    if (this.drawer !== 'none') {
      if (action === 'UP' || action === 'LEFT') {
        if (this.drawerIdx > 0) this.drawerIdx -= 1;
        this.syncButtonFocus();
        return true;
      }
      if (action === 'DOWN' || action === 'RIGHT') {
        if (this.drawerIdx + 1 < this.drawerRows.length) this.drawerIdx += 1;
        this.syncButtonFocus();
        return true;
      }
      if (action === 'ENTER') {
        const row = this.drawerRows[this.drawerIdx];
        if (row) row.click();
        return true;
      }
      return true;
    }

    if (action === 'LEFT' && this.btnIdx > 0) {
      this.btnIdx -= 1;
      this.syncButtonFocus();
      return true;
    }
    if (action === 'RIGHT' && this.btnIdx + 1 < this.buttons.length) {
      this.btnIdx += 1;
      this.syncButtonFocus();
      return true;
    }
    if (action === 'ENTER') {
      const btn = this.buttons[this.btnIdx];
      if (btn) btn.click();
      return true;
    }
    return true;
  }
}
