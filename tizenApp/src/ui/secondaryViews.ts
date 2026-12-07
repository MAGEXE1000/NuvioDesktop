import {
  fetchCatalog,
  LoadedAddon,
  measureAddonLatency,
  MetaPreview,
  probeStreamingServer,
} from '../api/addons';
import { LibraryEntry, NuvioCloudClient } from '../api/nuvioCloud';
import {
  ensureLocalStreamingServer,
  getStreamingServerStatus,
} from '../core/localServer';
import { RemoteAction } from '../core/remote';
import { applyTheme, NUVIO_THEMES } from '../core/theme';
import { clearHttpCache, loadSettings, saveSettings } from '../storage';
import { createEl, createPosterCard, setTranslate3d, showToast } from './dom';

const GRID_COLS = 6;

export class SearchView {
  private container: HTMLElement;
  private addons: LoadedAddon[] = [];
  private query = '';
  private results: MetaPreview[] = [];
  private searching = false;
  private focusZone: 'input' | 'grid' = 'input';
  private gridIdx = 0;
  private cardNodes: HTMLElement[] = [];
  private gridTrack: HTMLElement | null = null;
  private debounceTimer: number | null = null;

  private onOpenItem: (meta: MetaPreview) => void;
  private onExitLeft: () => void;

  constructor(
    container: HTMLElement,
    onOpenItem: (meta: MetaPreview) => void,
    onExitLeft: () => void
  ) {
    this.container = container;
    this.onOpenItem = onOpenItem;
    this.onExitLeft = onExitLeft;
  }

  public mount(addons: LoadedAddon[]): void {
    this.addons = addons;
    this.render();
  }

  private scheduleSearch(q: string): void {
    this.query = q;
    if (this.debounceTimer !== null) window.clearTimeout(this.debounceTimer);
    if (!q.trim()) {
      this.results = [];
      this.render();
      return;
    }
    const self = this;
    this.debounceTimer = window.setTimeout(function () {
      self.executeSearch(q.trim());
    }, 350);
  }

  private async executeSearch(q: string): Promise<void> {
    this.searching = true;
    this.render();
    const searchCatalogs: Array<{ addon: LoadedAddon; catalogId: string; type: string }> = [];
    for (let i = 0; i < this.addons.length; i++) {
      const a = this.addons[i];
      const cats = a.manifest.catalogs || [];
      for (let j = 0; j < cats.length; j++) {
        const c = cats[j];
        const supportsSearch = (c.extra || []).some((e) => e.name === 'search');
        if (supportsSearch) {
          searchCatalogs.push({ addon: a, catalogId: c.id, type: c.type });
        }
      }
    }
    const collected: MetaPreview[] = [];
    const seen: Record<string, boolean> = {};
    await Promise.all(
      searchCatalogs.slice(0, 6).map(async (entry) => {
        try {
          const metas = await fetchCatalog(
            entry.addon,
            { type: entry.type, id: entry.catalogId },
            'search=' + encodeURIComponent(q)
          );
          for (let k = 0; k < metas.length; k++) {
            const m = metas[k];
            const key = m.type + ':' + m.id;
            if (!seen[key]) {
              seen[key] = true;
              collected.push(m);
            }
          }
        } catch (_e) {
          // ignore failing search provider
        }
      })
    );
    this.searching = false;
    this.results = collected;
    this.gridIdx = 0;
    this.render();
  }

  public render(): void {
    this.container.innerHTML = '';
    this.cardNodes = [];
    const screen = createEl('div', 'page-screen');
    screen.appendChild(createEl('div', 'page-title', 'Search Movies & Series'));

    const input = document.createElement('input');
    input.type = 'text';
    input.className = 'tv-input focusable';
    input.placeholder = 'Type title and press Enter or wait…';
    input.value = this.query;
    input.addEventListener('input', () => {
      this.scheduleSearch(input.value);
    });
    screen.appendChild(input);

    if (this.searching) {
      screen.appendChild(createEl('div', 'row-sub', 'Searching across your addons…'));
    } else if (this.query.trim() && this.results.length === 0) {
      screen.appendChild(createEl('div', 'row-sub', 'No matches found.'));
    }

    const scrollBox = createEl('div', 'list-scroll-box');
    const grid = createEl('div', 'grid-rows list-track');
    this.gridTrack = grid;
    for (let i = 0; i < this.results.length; i++) {
      const m = this.results[i];
      const card = createPosterCard(m, false, () => this.onOpenItem(m));
      grid.appendChild(card);
      this.cardNodes.push(card);
    }
    scrollBox.appendChild(grid);
    screen.appendChild(scrollBox);
    this.container.appendChild(screen);
    this.syncFocus(input);
  }

  private syncFocus(inputEl?: HTMLInputElement | null): void {
    const input = inputEl || (this.container.querySelector('.tv-input') as HTMLInputElement | null);
    for (let i = 0; i < this.cardNodes.length; i++) {
      this.cardNodes[i].classList.remove('is-focused');
    }
    if (this.focusZone === 'input') {
      if (input) {
        input.classList.add('is-focused');
        input.focus();
      }
    } else {
      if (input) {
        input.classList.remove('is-focused');
        input.blur();
      }
      if (this.cardNodes[this.gridIdx]) {
        this.cardNodes[this.gridIdx].classList.add('is-focused');
        const row = Math.floor(this.gridIdx / GRID_COLS);
        if (this.gridTrack) {
          setTranslate3d(this.gridTrack, 0, -Math.max(0, row * 412));
        }
      }
    }
  }

  public focusFromSidebar(): void {
    this.focusZone = 'input';
    this.syncFocus();
  }

  public blurToSidebar(): void {
    const input = this.container.querySelector('.tv-input') as HTMLInputElement | null;
    if (input) {
      input.classList.remove('is-focused');
      input.blur();
    }
    for (let i = 0; i < this.cardNodes.length; i++) {
      this.cardNodes[i].classList.remove('is-focused');
    }
  }

  public handleAction(action: RemoteAction): boolean {
    if (this.focusZone === 'input') {
      if (action === 'LEFT') {
        this.blurToSidebar();
        this.onExitLeft();
        return true;
      }
      if (action === 'DOWN' && this.results.length > 0) {
        this.focusZone = 'grid';
        this.gridIdx = 0;
        this.syncFocus();
        return true;
      }
      if (action === 'ENTER') {
        const input = this.container.querySelector('.tv-input') as HTMLInputElement | null;
        if (input && input.value.trim()) this.executeSearch(input.value.trim());
        return true;
      }
      return false;
    }

    if (action === 'LEFT') {
      if (this.gridIdx % GRID_COLS === 0) {
        this.blurToSidebar();
        this.onExitLeft();
      } else {
        this.gridIdx -= 1;
        this.syncFocus();
      }
      return true;
    }
    if (action === 'RIGHT' && this.gridIdx + 1 < this.results.length) {
      this.gridIdx += 1;
      this.syncFocus();
      return true;
    }
    if (action === 'UP') {
      if (this.gridIdx - GRID_COLS >= 0) {
        this.gridIdx -= GRID_COLS;
      } else {
        this.focusZone = 'input';
      }
      this.syncFocus();
      return true;
    }
    if (action === 'DOWN' && this.gridIdx + GRID_COLS < this.results.length) {
      this.gridIdx += GRID_COLS;
      this.syncFocus();
      return true;
    }
    if (action === 'ENTER' && this.results[this.gridIdx]) {
      this.onOpenItem(this.results[this.gridIdx]);
      return true;
    }
    return false;
  }
}

export class LibraryView {
  private container: HTMLElement;
  private cloud: NuvioCloudClient;
  private filter: 'all' | 'movie' | 'series' = 'all';
  private focusZone: 'tabs' | 'grid' = 'grid';
  private tabIdx = 0;
  private gridIdx = 0;
  private tabNodes: HTMLElement[] = [];
  private cardNodes: HTMLElement[] = [];
  private gridTrack: HTMLElement | null = null;
  private items: LibraryEntry[] = [];
  private onOpenItem: (meta: MetaPreview) => void;
  private onExitLeft: () => void;

  constructor(
    container: HTMLElement,
    cloud: NuvioCloudClient,
    onOpenItem: (meta: MetaPreview) => void,
    onExitLeft: () => void
  ) {
    this.container = container;
    this.cloud = cloud;
    this.onOpenItem = onOpenItem;
    this.onExitLeft = onExitLeft;
  }

  public mount(): void {
    this.items = this.cloud.getCachedLibrary();
    this.gridIdx = 0;
    this.focusZone = this.filteredItems().length > 0 ? 'grid' : 'tabs';
    this.render();
  }

  private filteredItems(): LibraryEntry[] {
    if (this.filter === 'all') return this.items;
    return this.items.filter((x) => x.content_type === this.filter);
  }

  public render(): void {
    this.container.innerHTML = '';
    this.tabNodes = [];
    this.cardNodes = [];
    const screen = createEl('div', 'page-screen');
    screen.appendChild(createEl('div', 'page-title', 'Library'));

    const tabs = createEl('div', 'season-pills');
    tabs.style.marginBottom = '20px';
    const defs: Array<{ key: 'all' | 'movie' | 'series'; label: string }> = [
      { key: 'all', label: 'All (' + this.items.length + ')' },
      { key: 'movie', label: 'Movies' },
      { key: 'series', label: 'Series' },
    ];
    for (let i = 0; i < defs.length; i++) {
      const def = defs[i];
      const b = createEl(
        'div',
        'tab-link focusable' + (def.key === this.filter ? ' active' : ''),
        def.label
      );
      b.addEventListener('click', () => {
        this.filter = def.key;
        this.gridIdx = 0;
        this.render();
      });
      tabs.appendChild(b);
      this.tabNodes.push(b);
    }
    screen.appendChild(tabs);

    const list = this.filteredItems();
    const box = createEl('div', 'list-scroll-box');
    const grid = createEl('div', 'grid-rows list-track');
    this.gridTrack = grid;
    if (list.length === 0) {
      grid.appendChild(
        createEl('div', 'row-sub', 'Your Library is empty. Open any title and select + Add to Library.')
      );
    } else {
      for (let i = 0; i < list.length; i++) {
        const entry = list[i];
        const preview: MetaPreview = {
          id: entry.content_id,
          type: entry.content_type,
          name: entry.name,
          poster: entry.poster || undefined,
          background: entry.background || undefined,
          logo: entry.logo || undefined,
          description: entry.description || undefined,
          releaseInfo: entry.release_info || undefined,
          imdbRating: entry.imdb_rating ? String(entry.imdb_rating) : undefined,
        };
        const card = createPosterCard(preview, i > 13, () => this.onOpenItem(preview));
        grid.appendChild(card);
        this.cardNodes.push(card);
      }
    }
    box.appendChild(grid);
    screen.appendChild(box);
    this.container.appendChild(screen);
  }

  public focusFromSidebar(): void {
    this.focusZone = this.cardNodes.length > 0 ? 'grid' : 'tabs';
    this.syncFocus();
  }

  public blurToSidebar(): void {
    const all = this.container.querySelectorAll('.is-focused');
    for (let i = 0; i < all.length; i++) all[i].classList.remove('is-focused');
  }

  private syncFocus(): void {
    this.blurToSidebar();
    if (this.focusZone === 'tabs' && this.tabNodes[this.tabIdx]) {
      this.tabNodes[this.tabIdx].classList.add('is-focused');
    } else if (this.cardNodes[this.gridIdx]) {
      this.cardNodes[this.gridIdx].classList.add('is-focused');
      const row = Math.floor(this.gridIdx / GRID_COLS);
      if (this.gridTrack) setTranslate3d(this.gridTrack, 0, -Math.max(0, row * 412));
    }
  }

  public handleAction(action: RemoteAction): boolean {
    const list = this.filteredItems();
    if (this.focusZone === 'tabs') {
      if (action === 'LEFT') {
        if (this.tabIdx > 0) this.tabIdx -= 1;
        else {
          this.blurToSidebar();
          this.onExitLeft();
          return true;
        }
      } else if (action === 'RIGHT' && this.tabIdx + 1 < this.tabNodes.length) {
        this.tabIdx += 1;
      } else if (action === 'DOWN' && list.length > 0) {
        this.focusZone = 'grid';
        this.gridIdx = 0;
      } else if (action === 'ENTER') {
        this.filter = (['all', 'movie', 'series'] as const)[this.tabIdx] || 'all';
        this.gridIdx = 0;
        this.render();
      }
      this.syncFocus();
      return true;
    }

    if (action === 'LEFT') {
      if (this.gridIdx % GRID_COLS === 0) {
        this.blurToSidebar();
        this.onExitLeft();
        return true;
      }
      this.gridIdx -= 1;
    } else if (action === 'RIGHT' && this.gridIdx + 1 < list.length) {
      this.gridIdx += 1;
    } else if (action === 'UP') {
      if (this.gridIdx - GRID_COLS >= 0) this.gridIdx -= GRID_COLS;
      else this.focusZone = 'tabs';
    } else if (action === 'DOWN' && this.gridIdx + GRID_COLS < list.length) {
      this.gridIdx += GRID_COLS;
    } else if (action === 'ENTER' && list[this.gridIdx]) {
      const e = list[this.gridIdx];
      this.onOpenItem({
        id: e.content_id,
        type: e.content_type,
        name: e.name,
        poster: e.poster || undefined,
        background: e.background || undefined,
        logo: e.logo || undefined,
        description: e.description || undefined,
        releaseInfo: e.release_info || undefined,
        imdbRating: e.imdb_rating ? String(e.imdb_rating) : undefined,
      });
      return true;
    }
    this.syncFocus();
    return true;
  }
}

export class AddonsSettingsView {
  private container: HTMLElement;
  private cloud: NuvioCloudClient;
  private addons: LoadedAddon[] = [];
  private healthMap: Record<string, string> = {};
  private rows: HTMLElement[][] = [];
  private rowIdx = 0;
  private colIdx = 0;
  private trackEl: HTMLElement | null = null;
  private onRefreshCloud: () => void;
  private onSwitchProfile: () => void;
  private onSignOut: () => void;
  private onExitLeft: () => void;

  constructor(
    container: HTMLElement,
    cloud: NuvioCloudClient,
    handlers: {
      onRefreshCloud: () => void;
      onSwitchProfile: () => void;
      onSignOut: () => void;
      onExitLeft: () => void;
    }
  ) {
    this.container = container;
    this.cloud = cloud;
    this.onRefreshCloud = handlers.onRefreshCloud;
    this.onSwitchProfile = handlers.onSwitchProfile;
    this.onSignOut = handlers.onSignOut;
    this.onExitLeft = handlers.onExitLeft;
  }

  public mount(addons: LoadedAddon[]): void {
    this.addons = addons;
    this.rowIdx = 0;
    this.colIdx = 0;
    this.render();
  }

  private async runHealthCheck(): Promise<void> {
    this.healthMap = {};
    for (let i = 0; i < this.addons.length; i++) {
      this.healthMap[this.addons[i].manifestUrl] = 'Checking…';
    }
    this.render();
    await Promise.all(
      this.addons.map(async (a) => {
        const res = await measureAddonLatency(a.manifestUrl);
        this.healthMap[a.manifestUrl] = res.ok
          ? res.latencyMs + 'ms OK'
          : 'Error (' + (res.error || 'Timeout') + ')';
        this.render();
      })
    );
  }

  private async testServerUrl(url: string): Promise<void> {
    const clean = url.trim().replace(/\/+$/, '');
    const s = loadSettings();
    s.streamingServerUrl = clean;
    saveSettings(s);
    if (!clean) {
      showToast('Streaming server URL cleared');
      return;
    }
    showToast('Probing ' + clean + '…');
    const res = await probeStreamingServer(clean);
    showToast(res.ok ? 'Connected to PC Streaming Server!' : 'Could not reach ' + clean);
  }

  public render(): void {
    this.container.innerHTML = '';
    this.rows = [];
    const settings = loadSettings();

    const screen = createEl('div', 'page-screen');
    screen.appendChild(createEl('div', 'page-title', 'Addons & TV Settings'));

    const box = createEl('div', 'list-scroll-box');
    const track = createEl('div', 'list-track');
    this.trackEl = track;

    // Row 0: Action buttons
    const bar = createEl('div', 'details-actions');
    bar.style.marginBottom = '26px';
    const actionRow: HTMLElement[] = [];
    const makeAction = (label: string, primary: boolean, onClick: () => void) => {
      const btn = createEl(
        'div',
        'nuvio-pill-btn focusable' + (primary ? ' primary' : ''),
        label
      );
      btn.addEventListener('click', onClick);
      bar.appendChild(btn);
      actionRow.push(btn);
    };
    makeAction('Sync Account Now', true, () => {
      showToast('Syncing Nuvio Cloud…');
      this.onRefreshCloud();
    });
    makeAction('Check Addon Speed', false, () => this.runHealthCheck());
    makeAction('Switch Profile', false, () => this.onSwitchProfile());
    makeAction('Clear Cache', false, () => {
      clearHttpCache();
      showToast('Cleared TV cache');
      this.onRefreshCloud();
    });
    makeAction('Sign Out', false, () => this.onSignOut());
    this.rows.push(actionRow);
    track.appendChild(bar);

    // Row 1: Nuvio Appearance Theme Picker
    track.appendChild(createEl('div', 'shelf-title', 'Theme Palette'));
    const themeWrap = createEl('div', 'theme-swatches');
    const themeRow: HTMLElement[] = [];
    for (let i = 0; i < NUVIO_THEMES.length; i++) {
      const t = NUVIO_THEMES[i];
      const sw = createEl(
        'div',
        'theme-swatch-btn focusable' + (settings.themeId === t.id ? ' active' : '')
      );
      const dot = createEl('span', 'theme-dot');
      dot.style.backgroundColor = t.swatchHex;
      sw.appendChild(dot);
      sw.appendChild(document.createTextNode(t.name));
      sw.addEventListener('click', () => {
        const s = loadSettings();
        s.themeId = t.id;
        saveSettings(s);
        applyTheme(t.id);
        showToast('Theme: ' + t.name);
        this.render();
      });
      themeWrap.appendChild(sw);
      themeRow.push(sw);
    }
    this.rows.push(themeRow);
    track.appendChild(themeWrap);

    // Row 2: Built-in TV Streaming Engine status & optional Server URL override
    const engineStatus = getStreamingServerStatus();
    const engineStatusCard = createEl('div', 'setting-card');
    const engInfo = createEl('div', '');
    engInfo.appendChild(createEl('div', 'row-title', 'TV P2P Streaming Engine'));
    const engSubText = engineStatus.online
      ? 'Online (' +
        (engineStatus.mode === 'builtin'
          ? 'Built-in Nuvio TV Engine'
          : engineStatus.mode === 'stremio-local'
            ? 'Local TV Server'
            : 'Custom LAN Server') +
        ') · ' +
        engineStatus.url
      : 'Standing by (starts automatically on TV when opening a P2P stream)';
    engInfo.appendChild(createEl('div', 'row-sub', engSubText));
    engineStatusCard.appendChild(engInfo);
    const engRight = createEl('div', 'details-actions');
    engRight.appendChild(
      createEl(
        'span',
        'pill ' + (engineStatus.online ? 'pill-green' : ''),
        engineStatus.online ? 'ONLINE' : 'STANDBY'
      )
    );
    const restartBtn = createEl('div', 'nuvio-pill-btn focusable', 'Start / Check Engine');
    restartBtn.addEventListener('click', async () => {
      showToast('Starting built-in streaming engine…');
      const res = await ensureLocalStreamingServer(true);
      showToast(res.online ? 'Engine Online (' + res.url + ')' : 'Engine offline in browser preview');
      this.render();
    });
    engRight.appendChild(restartBtn);
    engineStatusCard.appendChild(engRight);
    this.rows.push([restartBtn]);
    track.appendChild(engineStatusCard);

    // Row 3: Optional custom Server URL override
    const srvCard = createEl('div', 'setting-card');
    const srvInfo = createEl('div', '');
    srvInfo.style.flex = '1';
    srvInfo.style.marginRight = '20px';
    srvInfo.appendChild(createEl('div', 'row-title', 'External Server Override (Optional)'));
    srvInfo.appendChild(
      createEl(
        'div',
        'row-sub',
        'Leave blank to use Nuvio TV built-in P2P engine automatically. Set a PC LAN URL only to relay via another device.'
      )
    );
    srvCard.appendChild(srvInfo);

    const srvRight = createEl('div', 'details-actions');
    const srvInput = document.createElement('input');
    srvInput.type = 'text';
    srvInput.className = 'tv-input focusable';
    srvInput.style.width = '360px';
    srvInput.style.marginBottom = '0';
    srvInput.style.marginRight = '14px';
    srvInput.placeholder = 'Auto (http://127.0.0.1:11471)';
    srvInput.value = settings.streamingServerUrl;
    srvInput.addEventListener('change', () => {
      const s = loadSettings();
      s.streamingServerUrl = srvInput.value.trim();
      saveSettings(s);
    });
    const testBtn = createEl('div', 'nuvio-pill-btn focusable', 'Test URL');
    testBtn.addEventListener('click', () => this.testServerUrl(srvInput.value));
    srvRight.appendChild(srvInput);
    srvRight.appendChild(testBtn);
    srvCard.appendChild(srvRight);
    this.rows.push([srvInput, testBtn]);
    track.appendChild(srvCard);

    // Rows 3+: Synced Addons
    track.appendChild(createEl('div', 'shelf-title', 'Synced Addons (' + this.addons.length + ')'));
    for (let i = 0; i < this.addons.length; i++) {
      const a = this.addons[i];
      const card = createEl('div', 'setting-card focusable');
      const left = createEl('div', '');
      left.appendChild(
        createEl('div', 'row-title', (a.userName || a.manifest.name) + ' v' + a.manifest.version)
      );
      left.appendChild(createEl('div', 'row-sub', a.manifestUrl));
      card.appendChild(left);
      const statusText =
        this.healthMap[a.manifestUrl] || (a.latencyMs ? a.latencyMs + 'ms' : 'Active');
      card.appendChild(createEl('span', 'pill pill-green', statusText));
      card.addEventListener('click', () => this.runHealthCheck());
      this.rows.push([card]);
      track.appendChild(card);
    }

    box.appendChild(track);
    screen.appendChild(box);
    this.container.appendChild(screen);
    this.syncFocus();
  }

  public focusFromSidebar(): void {
    this.syncFocus();
  }

  public blurToSidebar(): void {
    const all = this.container.querySelectorAll('.is-focused');
    for (let i = 0; i < all.length; i++) {
      all[i].classList.remove('is-focused');
      if (all[i].tagName === 'INPUT') (all[i] as HTMLElement).blur();
    }
  }

  private syncFocus(): void {
    this.blurToSidebar();
    this.rowIdx = Math.min(this.rowIdx, Math.max(0, this.rows.length - 1));
    const row = this.rows[this.rowIdx];
    if (!row || row.length === 0) return;
    this.colIdx = Math.min(this.colIdx, row.length - 1);
    const node = row[this.colIdx];
    node.classList.add('is-focused');
    if (node.tagName === 'INPUT') {
      (node as HTMLInputElement).focus();
    }
    if (this.trackEl) {
      const y = this.rowIdx <= 3 ? 0 : (this.rowIdx - 3) * 100;
      setTranslate3d(this.trackEl, 0, -y);
    }
  }

  public handleAction(action: RemoteAction): boolean {
    if (action === 'LEFT') {
      if (this.colIdx > 0) {
        this.colIdx -= 1;
        this.syncFocus();
      } else {
        this.blurToSidebar();
        this.onExitLeft();
      }
      return true;
    }
    if (action === 'RIGHT') {
      const row = this.rows[this.rowIdx];
      if (row && this.colIdx + 1 < row.length) {
        this.colIdx += 1;
        this.syncFocus();
      }
      return true;
    }
    if (action === 'UP') {
      if (this.rowIdx > 0) {
        this.rowIdx -= 1;
        this.syncFocus();
      }
      return true;
    }
    if (action === 'DOWN') {
      if (this.rowIdx + 1 < this.rows.length) {
        this.rowIdx += 1;
        this.syncFocus();
      }
      return true;
    }
    if (action === 'ENTER') {
      const row = this.rows[this.rowIdx];
      const node = row ? row[this.colIdx] : null;
      if (node) node.click();
      return true;
    }
    return false;
  }
}
