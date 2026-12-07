import {
  fetchMeta,
  fetchStreamsProgressive,
  LoadedAddon,
  MetaPreview,
  MetaVideo,
  optimizeImageUrl,
  resolveStreamLookupIds,
  resolveTmdbToImdbViaAddon,
} from '../api/addons';
import { NuvioCloudClient } from '../api/nuvioCloud';
import {
  ensureLocalStreamingServer,
  getActiveStreamingServerUrl,
} from '../core/localServer';
import { RemoteAction } from '../core/remote';
import {
  ParsedStream,
  parseRawStream,
  resolveStreamingServerUrl,
  sortParsedStreams,
} from '../core/streamParser';
import { isItemWatched, toggleItemWatched } from '../storage';
import {
  createEl,
  formatRuntimeText,
  setTranslate3d,
  showToast,
} from './dom';
import { createIconEl } from './icons';

export interface PlayRequest {
  meta: MetaPreview;
  videoId: string;
  season: number | null;
  episode: number | null;
  episodeTitle: string;
  stream: ParsedStream;
  allStreams: ParsedStream[];
  resumeMs: number;
  allEpisodes: MetaVideo[];
}

interface ProviderBucket {
  name: string;
  count: number;
  failed: boolean;
}

const H_STREAM_STEP_PX = 472; // 452 + 20 margin-right
const EP_CARD_STEP_PX = 376; // 356 + 20 margin-right
const VIEWPORT_WIDTH = 1740;

export class DetailsView {
  private container: HTMLElement;
  private cloud: NuvioCloudClient;
  private addons: LoadedAddon[] = [];
  private meta: MetaPreview | null = null;
  private initialResumeMs = 0;
  private episodes: MetaVideo[] = [];
  private seasons: number[] = [];
  private selectedSeason = 1;
  private selectedEpisodeIdx = 0;
  private streams: ParsedStream[] = [];
  private providers: Record<string, ProviderBucket> = {};
  private selectedProvider = 'All';
  private loadingMeta = false;
  private loadingStreams = false;
  private streamStatusText = 'Finding streams…';
  private inLibrary = false;
  private isWatched = false;
  private activeLoadToken = 0;

  // Focus zones inside Details
  private zone: 'top' | 'seasons' | 'episodes' | 'providers' | 'streams' = 'top';
  private topIdx = 0;
  private seasonFocusIdx = 0;
  private epFocusIdx = 0;
  private providerFocusIdx = 0;
  private streamFocusIdx = 0;
  private destroyed = false;

  // Incremental DOM slots
  private scrollStageEl: HTMLElement | null = null;
  private backdropImgEl: HTMLImageElement | null = null;
  private heroSlotEl: HTMLElement | null = null;
  private episodesSectionEl: HTMLElement | null = null;
  private streamsStatusEl: HTMLElement | null = null;
  private providerRowEl: HTMLElement | null = null;
  private streamRailEl: HTMLElement | null = null;
  private inspectorEl: HTMLElement | null = null;
  private episodeRailEl: HTMLElement | null = null;

  private topButtons: HTMLElement[] = [];
  private seasonButtons: HTMLElement[] = [];
  private episodeNodes: HTMLElement[] = [];
  private providerNodes: HTMLElement[] = [];
  private streamNodes: HTMLElement[] = [];

  private onPlay: (req: PlayRequest) => void;
  private onBack: () => void;

  constructor(
    container: HTMLElement,
    cloud: NuvioCloudClient,
    onPlay: (req: PlayRequest) => void,
    onBack: () => void
  ) {
    this.container = container;
    this.cloud = cloud;
    this.onPlay = onPlay;
    this.onBack = onBack;
  }

  public async open(
    addons: LoadedAddon[],
    preview: MetaPreview,
    resumeMs: number,
    preferredVideoId?: string
  ): Promise<void> {
    this.destroyed = false;
    const token = ++this.activeLoadToken;
    this.addons = addons;
    this.meta = { ...preview };
    this.initialResumeMs = resumeMs;
    this.episodes = [];
    this.seasons = [];
    this.streams = [];
    this.providers = {};
    this.selectedProvider = 'All';
    this.loadingMeta = true;
    this.loadingStreams = true;
    this.streamStatusText = 'Checking sources…';
    this.zone = 'top';
    this.topIdx = 0;
    this.streamFocusIdx = 0;
    this.inLibrary = this.cloud
      .getCachedLibrary()
      .some((l) => l.content_id === preview.id && l.content_type === preview.type);
    this.isWatched = isItemWatched(preview.type + ':' + preview.id);

    this.buildShellDom();
    this.renderHero();

    // Ensure local built-in P2P service is online silently in background
    ensureLocalStreamingServer().catch(() => {});

    const isImdbMovieNow =
      preview.type !== 'series' && /^tt\d+/i.test(preview.imdb_id || preview.id);

    const metaPromise = fetchMeta(addons, preview.type, preview.id);
    const tmdbResolvePromise =
      /^tmdb:/i.test(preview.id) && !preview.imdb_id
        ? resolveTmdbToImdbViaAddon(preview.type, preview.id)
        : Promise.resolve<string | null>(null);

    if (isImdbMovieNow) {
      const earlyIds = resolveStreamLookupIds(preview, null, preferredVideoId);
      this.loadStreamsForIds(earlyIds, token);
    }

    const [full, resolvedImdb] = await Promise.all([metaPromise, tmdbResolvePromise]);
    if (this.destroyed || token !== this.activeLoadToken) return;

    if (full) {
      this.meta = { ...preview, ...full };
    }
    if (resolvedImdb && this.meta && !this.meta.imdb_id) {
      this.meta.imdb_id = resolvedImdb;
    }
    this.loadingMeta = false;
    this.renderHero();

    const vids = (this.meta && this.meta.videos ? this.meta.videos : []).filter((v) =>
      Boolean(v.id)
    );
    if (vids.length > 0 && this.meta && this.meta.type === 'series') {
      const seasonSet: number[] = [];
      for (let i = 0; i < vids.length; i++) {
        const s = typeof vids[i].season === 'number' ? (vids[i].season as number) : 1;
        if (s > 0 && seasonSet.indexOf(s) < 0) seasonSet.push(s);
      }
      seasonSet.sort((a, b) => a - b);
      this.seasons = seasonSet.length > 0 ? seasonSet : [1];
      this.episodes = vids;

      let targetEp = vids.find((v) => preferredVideoId && v.id === preferredVideoId);
      if (!targetEp) {
        const regular = vids.filter((v) => (v.season || 1) > 0);
        targetEp = regular[0] || vids[0];
      }
      this.selectedSeason =
        typeof targetEp.season === 'number' ? targetEp.season : this.seasons[0];
      const inSeason = this.visibleEpisodes();
      const idx = inSeason.findIndex((e) => e.id === targetEp!.id);
      this.selectedEpisodeIdx = idx >= 0 ? idx : 0;
      this.epFocusIdx = this.selectedEpisodeIdx;
      this.seasonFocusIdx = Math.max(0, this.seasons.indexOf(this.selectedSeason));
      this.renderEpisodesSection();

      const epLookupIds = resolveStreamLookupIds(preview, this.meta, targetEp.id);
      await this.loadStreamsForIds(epLookupIds, token);
    } else if (!isImdbMovieNow) {
      const movieIds = resolveStreamLookupIds(preview, this.meta, preferredVideoId);
      await this.loadStreamsForIds(movieIds, token);
    } else {
      const lateIds = resolveStreamLookupIds(preview, this.meta, preferredVideoId);
      const earlyPrimary = resolveStreamLookupIds(preview, null, preferredVideoId)[0];
      if (this.streams.length === 0 && lateIds[0] && lateIds[0] !== earlyPrimary) {
        await this.loadStreamsForIds(lateIds, token);
      }
    }
  }

  public dispose(): void {
    this.destroyed = true;
    this.activeLoadToken += 1;
  }

  private visibleEpisodes(): MetaVideo[] {
    return this.episodes.filter(
      (e) => (typeof e.season === 'number' ? e.season : 1) === this.selectedSeason
    );
  }

  private activeVideo(): MetaVideo | null {
    const eps = this.visibleEpisodes();
    return eps[this.selectedEpisodeIdx] || null;
  }

  private filteredStreams(): ParsedStream[] {
    if (this.selectedProvider === 'All') return this.streams;
    return this.streams.filter((s) => s.addonName === this.selectedProvider);
  }

  private async loadStreamsForIds(candidateIds: string[], token: number): Promise<void> {
    this.streams = [];
    this.providers = {};
    this.selectedProvider = 'All';
    this.loadingStreams = true;
    this.streamFocusIdx = 0;
    this.streamStatusText = 'Loading streams…';
    this.renderStreamsRail();

    const collected: ParsedStream[] = [];
    await fetchStreamsProgressive(
      this.addons,
      this.meta ? this.meta.type : 'movie',
      candidateIds,
      (addonName, rawList, doneCount, totalCount, failed) => {
        if (this.destroyed || token !== this.activeLoadToken) return;
        const activeSrvUrl = getActiveStreamingServerUrl();
        if (addonName) {
          this.providers[addonName] = {
            name: addonName,
            count: rawList.length,
            failed: Boolean(failed),
          };
        }
        for (let i = 0; i < rawList.length; i++) {
          collected.push(parseRawStream(rawList[i], addonName, activeSrvUrl, collected.length));
        }
        this.streams = sortParsedStreams(collected);
        this.loadingStreams = doneCount < totalCount;
        this.streamStatusText =
          totalCount === 0
            ? 'No stream addons found'
            : doneCount < totalCount
              ? 'Loading (' + doneCount + '/' + totalCount + ')…'
              : collected.length + ' streams';
        this.renderHeroPlayLabel();
        this.renderStreamsRail();
      }
    );

    if (!this.destroyed && token === this.activeLoadToken && this.streams.length > 0 && this.zone === 'top') {
      // Focus directly on first stream card just like Stremio / NuvioTV for fast 1-click play!
      this.zone = 'streams';
      this.streamFocusIdx = 0;
      this.syncFocusVisuals();
    }
  }

  private toggleLibrary(): void {
    if (!this.meta) return;
    if (this.inLibrary) {
      this.inLibrary = false;
      this.cloud.removeLibraryItem(this.meta.id, this.meta.type);
      showToast('Removed from Library');
    } else {
      this.inLibrary = true;
      this.cloud.pushLibraryItem({
        content_id: this.meta.id,
        content_type: this.meta.type,
        name: this.meta.name,
        poster: this.meta.poster || null,
        poster_shape: this.meta.posterShape || 'POSTER',
        background: this.meta.background || null,
        logo: this.meta.logo || null,
        description: this.meta.description || null,
        release_info: this.meta.releaseInfo || null,
        imdb_rating: this.meta.imdbRating ? parseFloat(this.meta.imdbRating) : null,
        genres: this.meta.genres || [],
        addon_base_url: this.meta.addonBaseUrl || null,
        added_at: Date.now(),
      });
      showToast('Added to Library');
    }
    this.renderHero();
  }

  private toggleWatched(): void {
    if (!this.meta) return;
    this.isWatched = toggleItemWatched(this.meta.type + ':' + this.meta.id);
    showToast(this.isWatched ? 'Marked as Watched' : 'Marked as Unwatched');
    this.renderHero();
  }

  private buildShellDom(): void {
    this.container.innerHTML = '';
    const screen = createEl('div', 'details-screen');

    const bg = document.createElement('img');
    bg.className = 'details-backdrop';
    bg.alt = '';
    this.backdropImgEl = bg;
    screen.appendChild(bg);
    screen.appendChild(createEl('div', 'details-scrim-h'));
    screen.appendChild(createEl('div', 'details-scrim-v'));

    const stage = createEl('div', 'details-scroll-stage');
    this.scrollStageEl = stage;

    this.heroSlotEl = createEl('div', 'details-hero');
    stage.appendChild(this.heroSlotEl);

    this.episodesSectionEl = createEl('div', 'details-section');
    this.episodesSectionEl.style.display = 'none';
    stage.appendChild(this.episodesSectionEl);

    const streamsSection = createEl('div', 'details-section');
    const filterBar = createEl('div', 'streams-filter-bar');
    this.providerRowEl = createEl('div', 'provider-chips');
    filterBar.appendChild(this.providerRowEl);
    this.streamsStatusEl = createEl('div', 'hero-subline', this.streamStatusText);
    filterBar.appendChild(this.streamsStatusEl);
    streamsSection.appendChild(filterBar);

    const stVp = createEl('div', 'streams-h-viewport');
    this.streamRailEl = createEl('div', 'streams-h-rail');
    stVp.appendChild(this.streamRailEl);
    streamsSection.appendChild(stVp);

    this.inspectorEl = createEl('div', 'stream-inspector');
    streamsSection.appendChild(this.inspectorEl);

    stage.appendChild(streamsSection);
    screen.appendChild(stage);
    this.container.appendChild(screen);
  }

  private renderHeroPlayLabel(): void {
    const playBtn = this.topButtons[0];
    if (!playBtn) return;
    const lbl = playBtn.querySelector('.play-label');
    if (!lbl) return;
    if (this.initialResumeMs > 5000) lbl.textContent = 'Resume';
    else lbl.textContent = 'Play';
  }

  private renderHero(): void {
    if (!this.meta || !this.heroSlotEl) return;
    const hero = this.heroSlotEl;
    hero.innerHTML = '';
    this.topButtons = [];

    if (this.backdropImgEl) {
      const bgUrl = optimizeImageUrl(this.meta.background || this.meta.poster, 'backdrop');
      if (bgUrl && this.backdropImgEl.getAttribute('src') !== bgUrl) {
        this.backdropImgEl.src = bgUrl;
      }
    }

    const logoUrl = optimizeImageUrl(this.meta.logo, 'logo');
    if (logoUrl) {
      const logoImg = document.createElement('img');
      logoImg.className = 'details-clearlogo';
      logoImg.src = logoUrl;
      logoImg.alt = this.meta.name || '';
      const metaName = this.meta.name || this.meta.id;
      logoImg.onerror = function () {
        if (logoImg.parentNode === hero) {
          hero.replaceChild(createEl('div', 'details-title', metaName), logoImg);
        }
      };
      hero.appendChild(logoImg);
    } else {
      hero.appendChild(createEl('div', 'details-title', this.meta.name || this.meta.id));
    }

    // Clean Stremio/Nuvio-PC 1-line meta (NO grey boxes)
    const metaLine = createEl('div', 'hero-meta-line');
    const parts: Array<string | HTMLElement> = [];
    const rt = formatRuntimeText(this.meta.runtime);
    if (rt) parts.push(rt);
    if (this.meta.releaseInfo) parts.push(String(this.meta.releaseInfo));
    if (this.meta.imdbRating) {
      const badge = createEl('span', 'imdb-badge');
      badge.appendChild(document.createTextNode(String(this.meta.imdbRating)));
      const imdbImg = document.createElement('img');
      imdbImg.src = 'assets/rating-imdb.png';
      imdbImg.alt = 'IMDb';
      imdbImg.className = 'imdb-logo';
      badge.appendChild(imdbImg);
      parts.push(badge);
    }
    if (this.meta.genres && this.meta.genres.length > 0) {
      parts.push(this.meta.genres.slice(0, 3).join(' · '));
    }
    for (let i = 0; i < parts.length; i++) {
      if (i > 0) metaLine.appendChild(createEl('span', 'hero-meta-sep', '•'));
      const p = parts[i];
      if (typeof p === 'string') metaLine.appendChild(document.createTextNode(p));
      else metaLine.appendChild(p);
    }
    if (parts.length > 0) hero.appendChild(metaLine);

    if (this.meta.description) {
      hero.appendChild(createEl('div', 'details-overview', this.meta.description));
    }

    const actions = createEl('div', 'details-actions');
    const playBtn = createEl('div', 'nuvio-pill-btn primary focusable');
    playBtn.setAttribute('data-top', 'play');
    playBtn.appendChild(createIconEl('play', 20));
    playBtn.appendChild(createEl('span', 'play-label', 'Play'));
    playBtn.addEventListener('click', () => this.activateTopAction('play'));

    const libBtn = createEl(
      'div',
      'circle-btn focusable' + (this.inLibrary ? ' active' : '')
    );
    libBtn.title = this.inLibrary ? 'In Library' : 'Add to Library';
    libBtn.setAttribute('data-top', 'library');
    libBtn.appendChild(createIconEl(this.inLibrary ? 'check' : 'plus', 22));
    libBtn.addEventListener('click', () => this.activateTopAction('library'));

    const watchBtn = createEl(
      'div',
      'circle-btn focusable' + (this.isWatched ? ' active' : '')
    );
    watchBtn.title = this.isWatched ? 'Watched' : 'Mark Watched';
    watchBtn.setAttribute('data-top', 'watched');
    watchBtn.appendChild(createIconEl('watched', 22));
    watchBtn.addEventListener('click', () => this.activateTopAction('watched'));

    const backBtn = createEl('div', 'circle-btn focusable');
    backBtn.title = 'Back';
    backBtn.setAttribute('data-top', 'back');
    backBtn.appendChild(createIconEl('back', 22));
    backBtn.addEventListener('click', () => this.activateTopAction('back'));

    actions.appendChild(playBtn);
    actions.appendChild(libBtn);
    actions.appendChild(watchBtn);
    actions.appendChild(backBtn);
    this.topButtons.push(playBtn, libBtn, watchBtn, backBtn);
    hero.appendChild(actions);

    this.renderHeroPlayLabel();
    this.syncFocusVisuals();
  }

  private renderEpisodesSection(): void {
    if (!this.episodesSectionEl) return;
    const sec = this.episodesSectionEl;
    const visibleEps = this.visibleEpisodes();
    this.seasonButtons = [];
    this.episodeNodes = [];
    this.episodeRailEl = null;

    if (visibleEps.length === 0) {
      sec.style.display = 'none';
      return;
    }

    sec.style.display = 'block';
    sec.innerHTML = '';

    const head = createEl('div', 'episodes-controls');
    head.appendChild(createEl('div', 'shelf-title', 'Episodes (' + visibleEps.length + ')'));

    const seasonRow = createEl('div', 'season-pills');
    for (let i = 0; i < this.seasons.length; i++) {
      const s = this.seasons[i];
      const chip = createEl(
        'div',
        'tab-link focusable' + (s === this.selectedSeason ? ' active' : ''),
        'Season ' + s
      );
      chip.addEventListener('click', () => this.selectSeason(s));
      seasonRow.appendChild(chip);
      this.seasonButtons.push(chip);
    }
    head.appendChild(seasonRow);
    sec.appendChild(head);

    const vp = createEl('div', 'episodes-viewport');
    const rail = createEl('div', 'episodes-rail');
    this.episodeRailEl = rail;

    for (let i = 0; i < visibleEps.length; i++) {
      const ep = visibleEps[i];
      const card = createEl(
        'div',
        'ep-card focusable' + (i === this.selectedEpisodeIdx ? ' selected' : '')
      );
      const thumbUrl = optimizeImageUrl(
        ep.thumbnail || (this.meta ? this.meta.background : ''),
        'poster'
      );
      const img = document.createElement('img');
      img.className = 'ep-card-thumb';
      img.alt = '';
      if (thumbUrl) img.src = thumbUrl;
      card.appendChild(img);

      const body = createEl('div', 'ep-card-body');
      const epNum = ep.episode || i + 1;
      body.appendChild(
        createEl(
          'div',
          'ep-card-title',
          'E' + epNum + ' · ' + (ep.title || ep.name || 'Episode ' + epNum)
        )
      );
      body.appendChild(
        createEl('div', 'ep-card-sub', ep.overview || 'Press Enter to load streams')
      );
      card.appendChild(body);
      card.addEventListener('click', () => this.selectEpisode(i));
      rail.appendChild(card);
      this.episodeNodes.push(card);
    }
    vp.appendChild(rail);
    sec.appendChild(vp);
    this.syncFocusVisuals();
  }

  private renderStreamsRail(): void {
    if (!this.streamRailEl || !this.providerRowEl) return;
    if (this.streamsStatusEl) {
      this.streamsStatusEl.textContent = this.streamStatusText;
    }

    // Minimal addon filter tabs
    this.providerRowEl.innerHTML = '';
    this.providerNodes = [];
    const providerNames = Object.keys(this.providers);
    if (providerNames.length > 0) {
      const allTab = createEl(
        'div',
        'tab-link focusable' + (this.selectedProvider === 'All' ? ' active' : ''),
        'All (' + this.streams.length + ')'
      );
      allTab.addEventListener('click', () => {
        this.selectedProvider = 'All';
        this.streamFocusIdx = 0;
        this.renderStreamsRail();
      });
      this.providerRowEl.appendChild(allTab);
      this.providerNodes.push(allTab);

      for (let i = 0; i < providerNames.length; i++) {
        const pName = providerNames[i];
        const bucket = this.providers[pName];
        const label = bucket.failed ? pName + ' (!)' : pName + ' (' + bucket.count + ')';
        const tab = createEl(
          'div',
          'tab-link focusable' + (this.selectedProvider === pName ? ' active' : ''),
          label
        );
        tab.addEventListener('click', () => {
          this.selectedProvider = pName;
          this.streamFocusIdx = 0;
          this.renderStreamsRail();
        });
        this.providerRowEl.appendChild(tab);
        this.providerNodes.push(tab);
      }
      this.providerFocusIdx = Math.min(this.providerFocusIdx, this.providerNodes.length - 1);
    }

    this.streamRailEl.innerHTML = '';
    this.streamNodes = [];
    const shown = this.filteredStreams();

    if (shown.length === 0) {
      if (this.loadingStreams || this.loadingMeta) {
        for (let s = 0; s < 3; s++) {
          const sk = createEl('div', 'h-stream-card');
          sk.appendChild(createEl('div', 'h-stream-name', 'Loading sources…'));
          this.streamRailEl.appendChild(sk);
        }
      } else {
        const empty = createEl('div', 'h-stream-card');
        const txt = createEl('div', 'h-stream-text');
        txt.appendChild(createEl('div', 'h-stream-name', 'No streams found'));
        txt.appendChild(
          createEl('div', 'h-stream-preview', 'Check your addons in Addons & Settings')
        );
        empty.appendChild(txt);
        this.streamRailEl.appendChild(empty);
      }
      this.updateStreamInspector();
      this.syncFocusVisuals();
      return;
    }

    for (let i = 0; i < shown.length; i++) {
      const st = shown[i];
      const card = createEl('div', 'h-stream-card focusable');

      const playDot = createEl('div', 'h-stream-play-dot');
      playDot.appendChild(createIconEl('play', 20));
      card.appendChild(playDot);

      const txt = createEl('div', 'h-stream-text');
      const hdrSummary = st.hdrTags.length > 0 ? ' ' + st.hdrTags.join(' | ') : '';
      const heading = st.addonName + ' ' + st.resolution + hdrSummary;
      txt.appendChild(createEl('div', 'h-stream-name', heading));
      txt.appendChild(createEl('div', 'h-stream-preview', st.title));
      card.appendChild(txt);

      card.addEventListener('click', () => this.activateStream(st));
      this.streamRailEl.appendChild(card);
      this.streamNodes.push(card);
    }

    this.streamFocusIdx = Math.min(this.streamFocusIdx, Math.max(0, this.streamNodes.length - 1));
    this.updateStreamInspector();
    this.syncFocusVisuals();
  }

  private updateStreamInspector(): void {
    if (!this.inspectorEl) return;
    this.inspectorEl.innerHTML = '';
    const shown = this.filteredStreams();
    const active = shown[this.streamFocusIdx] || shown[0];
    if (!active) return;

    const hdrSummary = active.hdrTags.length > 0 ? ' · ' + active.hdrTags.join(' / ') : '';
    this.inspectorEl.appendChild(
      createEl('div', 'inspector-title', active.addonName + ' · ' + active.resolution + hdrSummary)
    );
    this.inspectorEl.appendChild(
      createEl(
        'div',
        'inspector-filename',
        active.title + (active.subtitle ? ' · ' + active.subtitle : '')
      )
    );

    const specParts: string[] = [];
    if (active.codec) specParts.push(active.codec);
    if (active.audioCodec) specParts.push(active.audioCodec);
    if (active.sizeText) specParts.push(active.sizeText);
    if (active.seeds !== null) specParts.push('👤 ' + active.seeds);
    if (active.audioLanguages.length > 0) {
      specParts.push('Audio: ' + active.audioLanguages.join(', '));
    }
    if (active.subtitleLanguages.length > 0) {
      specParts.push('Sub: ' + active.subtitleLanguages.join(', '));
    }
    if (active.isCached) specParts.push('⚡ Direct');
    else if (active.isTorrent) specParts.push('Built-in TV Engine');
    if (specParts.length > 0) {
      this.inspectorEl.appendChild(createEl('div', 'inspector-specs', specParts.join('   •   ')));
    }
  }

  private syncFocusVisuals(): void {
    const focused = this.container.querySelectorAll('.is-focused');
    for (let i = 0; i < focused.length; i++) focused[i].classList.remove('is-focused');

    if (this.zone === 'top' && this.topButtons[this.topIdx]) {
      this.topButtons[this.topIdx].classList.add('is-focused');
    } else if (this.zone === 'seasons' && this.seasonButtons[this.seasonFocusIdx]) {
      this.seasonButtons[this.seasonFocusIdx].classList.add('is-focused');
    } else if (this.zone === 'episodes' && this.episodeNodes[this.epFocusIdx]) {
      this.episodeNodes[this.epFocusIdx].classList.add('is-focused');
      if (this.episodeRailEl) {
        const totalW = this.episodeNodes.length * EP_CARD_STEP_PX;
        const maxScroll = Math.max(0, totalW - VIEWPORT_WIDTH);
        const desiredLeft = Math.max(0, this.epFocusIdx * EP_CARD_STEP_PX - 180);
        setTranslate3d(this.episodeRailEl, -Math.min(maxScroll, desiredLeft), 0);
      }
    } else if (this.zone === 'providers' && this.providerNodes[this.providerFocusIdx]) {
      this.providerNodes[this.providerFocusIdx].classList.add('is-focused');
    } else if (this.zone === 'streams' && this.streamNodes[this.streamFocusIdx]) {
      this.streamNodes[this.streamFocusIdx].classList.add('is-focused');
      if (this.streamRailEl) {
        const totalW = this.streamNodes.length * H_STREAM_STEP_PX;
        const maxScroll = Math.max(0, totalW - VIEWPORT_WIDTH);
        const desiredLeft = Math.max(0, this.streamFocusIdx * H_STREAM_STEP_PX - 120);
        setTranslate3d(this.streamRailEl, -Math.min(maxScroll, desiredLeft), 0);
      }
      this.updateStreamInspector();
    }

    if (this.scrollStageEl) {
      const hasEps = this.episodeNodes.length > 0;
      let stageY = 0;
      if (hasEps) {
        if (this.zone === 'seasons' || this.zone === 'episodes') stageY = -180;
        else if (this.zone === 'providers' || this.zone === 'streams') stageY = -410;
      }
      setTranslate3d(this.scrollStageEl, 0, stageY);
    }
  }

  private selectSeason(seasonNum: number): void {
    this.selectedSeason = seasonNum;
    this.selectedEpisodeIdx = 0;
    this.epFocusIdx = 0;
    this.initialResumeMs = 0;
    this.renderEpisodesSection();
    const firstEp = this.visibleEpisodes()[0];
    if (firstEp && this.meta) {
      const ids = resolveStreamLookupIds(this.meta, this.meta, firstEp.id);
      this.loadStreamsForIds(ids, ++this.activeLoadToken);
    }
  }

  private selectEpisode(epIdx: number): void {
    this.selectedEpisodeIdx = epIdx;
    this.epFocusIdx = epIdx;
    this.initialResumeMs = 0;
    this.renderEpisodesSection();
    const chosen = this.visibleEpisodes()[epIdx];
    if (chosen && this.meta) {
      const ids = resolveStreamLookupIds(this.meta, this.meta, chosen.id);
      this.loadStreamsForIds(ids, ++this.activeLoadToken);
    }
  }

  private async activateTopAction(tag: string): Promise<void> {
    if (tag === 'library') {
      this.toggleLibrary();
      return;
    }
    if (tag === 'watched') {
      this.toggleWatched();
      return;
    }
    if (tag === 'back') {
      this.onBack();
      return;
    }
    if (tag === 'play') {
      const best = this.streams[0];
      if (best) {
        await this.activateStream(best);
      } else if (this.loadingStreams) {
        showToast('Loading streams…');
      } else {
        showToast('No playable streams returned by your addons.');
      }
    }
  }

  private async activateStream(chosen: ParsedStream): Promise<void> {
    if (chosen.playbackUrl) {
      this.launchStream(chosen);
      return;
    }

    // Stream has infoHash — ensure built-in Tizen local server is running automatically
    if (chosen.isTorrent && chosen.infoHash) {
      showToast('Starting TV Streaming Engine…');
      const status = await ensureLocalStreamingServer();
      const srvUrl = status.url || getActiveStreamingServerUrl();
      if (status.online && srvUrl) {
        // Re-resolve ALL torrent streams now that local server URL is online
        for (let i = 0; i < this.streams.length; i++) {
          const s = this.streams[i];
          if (s.isTorrent && s.infoHash && !s.playbackUrl) {
            s.playbackUrl = resolveStreamingServerUrl(s.infoHash, s.fileIdx, srvUrl, s.trackers);
            s.requiresServer = s.playbackUrl === null;
          }
        }
        chosen.playbackUrl = resolveStreamingServerUrl(
          chosen.infoHash,
          chosen.fileIdx,
          srvUrl,
          chosen.trackers
        );
        chosen.requiresServer = chosen.playbackUrl === null;
        if (chosen.playbackUrl) {
          this.launchStream(chosen);
          return;
        }
      }

      // If TV engine isn't reachable (e.g. desktop preview) try best direct HTTPS stream if present
      const fallbackDirect = this.streams.find((s) => s.playbackUrl !== null);
      if (fallbackDirect) {
        showToast('Starting direct stream (' + fallbackDirect.addonName + ')');
        this.launchStream(fallbackDirect);
        return;
      }
      showToast('Streaming Engine runs on TV (port 11471). Install on TV or set LAN URL in Settings.');
    }
  }

  private launchStream(stream: ParsedStream): void {
    if (!this.meta || !stream.playbackUrl) return;
    const ep = this.activeVideo();
    this.onPlay({
      meta: this.meta,
      videoId: ep ? ep.id : this.meta.id,
      season: ep ? (typeof ep.season === 'number' ? ep.season : 1) : null,
      episode: ep ? (typeof ep.episode === 'number' ? ep.episode : 1) : null,
      episodeTitle: ep ? ep.title || ep.name || '' : '',
      stream: stream,
      allStreams: this.streams.filter((s) => s.playbackUrl !== null || Boolean(s.infoHash)),
      resumeMs: this.initialResumeMs,
      allEpisodes: this.episodes,
    });
  }

  public handleAction(action: RemoteAction): boolean {
    if (action === 'BACK') {
      this.onBack();
      return true;
    }

    const hasEps = this.episodeNodes.length > 0;
    const hasProviders = this.providerNodes.length > 0;

    if (this.zone === 'top') {
      if (action === 'LEFT' && this.topIdx > 0) this.topIdx -= 1;
      else if (action === 'RIGHT' && this.topIdx + 1 < this.topButtons.length) this.topIdx += 1;
      else if (action === 'DOWN') {
        if (this.seasonButtons.length > 0) this.zone = 'seasons';
        else if (hasEps) this.zone = 'episodes';
        else if (hasProviders) this.zone = 'providers';
        else if (this.streamNodes.length > 0) this.zone = 'streams';
      } else if (action === 'ENTER') {
        const tag =
          this.topButtons[this.topIdx] && this.topButtons[this.topIdx].getAttribute('data-top');
        if (tag) this.activateTopAction(tag);
        return true;
      }
      this.syncFocusVisuals();
      return true;
    }

    if (this.zone === 'seasons') {
      if (action === 'LEFT' && this.seasonFocusIdx > 0) this.seasonFocusIdx -= 1;
      else if (action === 'RIGHT' && this.seasonFocusIdx + 1 < this.seasonButtons.length)
        this.seasonFocusIdx += 1;
      else if (action === 'UP') this.zone = 'top';
      else if (action === 'DOWN') {
        if (hasEps) this.zone = 'episodes';
        else if (hasProviders) this.zone = 'providers';
        else if (this.streamNodes.length > 0) this.zone = 'streams';
      } else if (action === 'ENTER') {
        this.selectSeason(this.seasons[this.seasonFocusIdx] || 1);
        return true;
      }
      this.syncFocusVisuals();
      return true;
    }

    if (this.zone === 'episodes') {
      if (action === 'LEFT' && this.epFocusIdx > 0) this.epFocusIdx -= 1;
      else if (action === 'RIGHT' && this.epFocusIdx + 1 < this.episodeNodes.length)
        this.epFocusIdx += 1;
      else if (action === 'UP') this.zone = this.seasonButtons.length > 0 ? 'seasons' : 'top';
      else if (action === 'DOWN') {
        if (hasProviders) this.zone = 'providers';
        else if (this.streamNodes.length > 0) this.zone = 'streams';
      } else if (action === 'ENTER') {
        this.selectEpisode(this.epFocusIdx);
        this.zone = 'streams';
        this.syncFocusVisuals();
        return true;
      }
      this.syncFocusVisuals();
      return true;
    }

    if (this.zone === 'providers') {
      if (action === 'LEFT' && this.providerFocusIdx > 0) this.providerFocusIdx -= 1;
      else if (action === 'RIGHT' && this.providerFocusIdx + 1 < this.providerNodes.length)
        this.providerFocusIdx += 1;
      else if (action === 'UP') {
        if (hasEps) this.zone = 'episodes';
        else this.zone = 'top';
      } else if (action === 'DOWN' && this.streamNodes.length > 0) {
        this.zone = 'streams';
      } else if (action === 'ENTER') {
        const chip = this.providerNodes[this.providerFocusIdx];
        if (chip) chip.click();
        return true;
      }
      this.syncFocusVisuals();
      return true;
    }

    if (this.zone === 'streams') {
      if (action === 'LEFT' && this.streamFocusIdx > 0) {
        this.streamFocusIdx -= 1;
      } else if (action === 'RIGHT' && this.streamFocusIdx + 1 < this.streamNodes.length) {
        this.streamFocusIdx += 1;
      } else if (action === 'UP') {
        if (hasProviders) this.zone = 'providers';
        else if (hasEps) this.zone = 'episodes';
        else this.zone = 'top';
      } else if (action === 'ENTER') {
        const shown = this.filteredStreams();
        const chosen = shown[this.streamFocusIdx];
        if (chosen) this.activateStream(chosen);
        return true;
      }
      this.syncFocusVisuals();
      return true;
    }

    return false;
  }
}
