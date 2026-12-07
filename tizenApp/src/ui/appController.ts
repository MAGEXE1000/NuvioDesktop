import {
  fetchCatalog,
  fetchMeta,
  LoadedAddon,
  loadManifest,
  MetaPreview,
} from '../api/addons';
import { AddonRecord, NuvioCloudClient, WatchProgressRecord } from '../api/nuvioCloud';
import { ensureLocalStreamingServer } from '../core/localServer';
import {
  attachRemoteListener,
  exitTizenApplication,
  registerTizenRemoteKeys,
  RemoteAction,
} from '../core/remote';
import { createEl } from './dom';
import { createIconEl, IconName } from './icons';
import { AuthView } from './authView';
import { DetailsView, PlayRequest } from './detailsView';
import { HomeShelf, HomeShelfItem, HomeView } from './homeView';
import { PlayerView } from './playerView';
import { AddonsSettingsView, LibraryView, SearchView } from './secondaryViews';

type NavTab = 'home' | 'search' | 'library' | 'addons';
type ActiveScreen = 'auth' | 'main' | 'details' | 'player';

const NAV_ITEMS: Array<{ id: NavTab; icon: IconName; label: string }> = [
  { id: 'home', icon: 'home', label: 'Home' },
  { id: 'search', icon: 'search', label: 'Search' },
  { id: 'library', icon: 'library', label: 'Library' },
  { id: 'addons', icon: 'settings', label: 'Addons & Settings' },
];

export class AppController {
  private root: HTMLElement;
  private cloud = new NuvioCloudClient();
  private screen: ActiveScreen = 'auth';
  private activeTab: NavTab = 'home';
  private sidebarFocused = false;
  private sidebarIdx = 0;

  private loadedAddons: LoadedAddon[] = [];
  private homeShelves: HomeShelf[] = [];

  private shellEl: HTMLElement | null = null;
  private sidebarEl: HTMLElement | null = null;
  private sidebarFadeEl: HTMLElement | null = null;
  private mainPaneEl: HTMLElement | null = null;
  private navNodes: HTMLElement[] = [];

  private authView: AuthView;
  private homeView: HomeView | null = null;
  private detailsView: DetailsView | null = null;
  private searchView: SearchView | null = null;
  private libraryView: LibraryView | null = null;
  private settingsView: AddonsSettingsView | null = null;
  private playerView: PlayerView;

  private lastDetailsState: {
    preview: MetaPreview;
    resumeMs: number;
    videoId?: string;
  } | null = null;

  constructor(root: HTMLElement) {
    this.root = root;
    this.authView = new AuthView(this.root, this.cloud, {
      onAuthenticated: () => this.afterAccountSignedIn(),
      onProfileSelected: () => this.enterMainShell(),
    });
    this.playerView = new PlayerView(this.cloud, (nextEpId) => {
      if (nextEpId && this.lastDetailsState) {
        this.lastDetailsState = {
          preview: this.lastDetailsState.preview,
          resumeMs: 0,
          videoId: nextEpId,
        };
      }
      this.returnFromPlayer();
    });
  }

  public start(): void {
    registerTizenRemoteKeys();
    attachRemoteListener((action) => this.handleAction(action));
    ensureLocalStreamingServer().catch(() => {});

    if (this.cloud.hasEntryMode()) {
      this.enterMainShell();
    } else {
      this.screen = 'auth';
      this.authView.mount('link');
    }
  }

  private async afterAccountSignedIn(): Promise<void> {
    const profiles = await this.cloud.pullProfiles();
    if (profiles.length > 1) {
      this.screen = 'auth';
      this.authView.mount('profiles');
    } else {
      this.enterMainShell();
    }
  }

  private enterMainShell(): void {
    this.authView.dispose();
    this.screen = 'main';
    this.activeTab = 'home';
    this.sidebarFocused = false;
    this.sidebarIdx = 0;

    this.buildShellDom();
    this.mountActiveTab();
    this.hydrateFromCacheThenSync();
  }

  private buildShellDom(): void {
    this.root.innerHTML = '';
    this.navNodes = [];

    const shell = createEl('div', 'shell');
    this.shellEl = shell;

    const fade = createEl('div', 'sidebar-backdrop-fade');
    this.sidebarFadeEl = fade;

    const sidebar = createEl('div', 'sidebar');
    this.sidebarEl = sidebar;

    const topGroup = createEl('div', 'sidebar-top');
    const brand = createEl('div', 'sidebar-brand');
    const logoIcon = document.createElement('img');
    logoIcon.src = 'assets/nuvio-icon.png';
    logoIcon.alt = 'Nuvio';
    logoIcon.className = 'sidebar-logo-icon';
    const wordmark = document.createElement('img');
    wordmark.src = 'assets/nuvio-wordmark.png';
    wordmark.alt = 'Nuvio';
    wordmark.className = 'sidebar-wordmark';
    brand.appendChild(logoIcon);
    brand.appendChild(wordmark);
    topGroup.appendChild(brand);

    for (let i = 0; i < NAV_ITEMS.length; i++) {
      const item = NAV_ITEMS[i];
      const nav = createEl(
        'div',
        'nav-item focusable' + (item.id === this.activeTab ? ' active' : '')
      );
      nav.appendChild(createIconEl(item.icon, 22, 'nav-icon'));
      nav.appendChild(createEl('div', 'nav-label', item.label));
      nav.addEventListener('click', () => {
        this.activeTab = item.id;
        this.sidebarIdx = i;
        this.mountActiveTab();
        this.focusMainContent();
      });
      topGroup.appendChild(nav);
      this.navNodes.push(nav);
    }
    sidebar.appendChild(topGroup);

    // Bottom active profile switcher tile
    const profiles = this.cloud.getCachedProfiles();
    const activeProf =
      profiles.find((p) => p.profile_index === this.cloud.getActiveProfileIndex()) ||
      profiles[0];
    const profChip = createEl('div', 'sidebar-profile-chip focusable');
    const miniAv = createEl(
      'div',
      'mini-avatar',
      ((activeProf && activeProf.name) || 'N').slice(0, 1).toUpperCase()
    );
    miniAv.style.backgroundColor = (activeProf && activeProf.avatar_color_hex) || '#2F7CFF';
    profChip.appendChild(miniAv);
    profChip.appendChild(
      createEl('div', 'nav-label', (activeProf && activeProf.name) || 'Profile')
    );
    profChip.addEventListener('click', () => {
      this.screen = 'auth';
      this.authView.mount('profiles');
    });
    sidebar.appendChild(profChip);
    this.navNodes.push(profChip);

    const pane = createEl('div', 'main-pane');
    this.mainPaneEl = pane;

    this.homeView = new HomeView(
      pane,
      (item) => this.openDetails(item.meta, item.resumeMs, item.videoId),
      () => this.focusSidebar()
    );
    this.searchView = new SearchView(
      pane,
      (meta) => this.openDetails(meta, 0),
      () => this.focusSidebar()
    );
    this.libraryView = new LibraryView(
      pane,
      this.cloud,
      (meta) => this.openDetails(meta, 0),
      () => this.focusSidebar()
    );
    this.settingsView = new AddonsSettingsView(pane, this.cloud, {
      onRefreshCloud: () => this.hydrateFromCacheThenSync(),
      onSwitchProfile: () => {
        this.screen = 'auth';
        this.authView.mount('profiles');
      },
      onSignOut: () => {
        this.cloud.signOut();
        this.screen = 'auth';
        this.authView.mount('link');
      },
      onExitLeft: () => this.focusSidebar(),
    });
    this.detailsView = new DetailsView(
      pane,
      this.cloud,
      (req) => this.startPlayback(req),
      () => this.closeDetails()
    );

    shell.appendChild(pane);
    shell.appendChild(fade);
    shell.appendChild(sidebar);
    this.root.appendChild(shell);
  }

  private async hydrateFromCacheThenSync(): Promise<void> {
    if (this.homeView) this.homeView.setLoading(true);
    const cachedAddons = this.cloud.getCachedAddons().filter((a) => a.enabled);
    await this.loadAllAddonsAndCatalogs(cachedAddons);

    if (this.cloud.isSignedIn()) {
      await Promise.all([
        this.cloud.pullProfiles(),
        this.cloud.pullLibrary(),
        this.cloud.pullWatchProgress(),
      ]);
      const freshAddons = (await this.cloud.pullAddons()).filter((a) => a.enabled);
      await this.loadAllAddonsAndCatalogs(freshAddons);
    }
    if (this.homeView) this.homeView.setLoading(false);
  }

  private async loadAllAddonsAndCatalogs(records: AddonRecord[]): Promise<void> {
    const manifestResults = await Promise.all(
      records.map(async (r) => {
        try {
          return await loadManifest(r.url, r.name || undefined);
        } catch (_e) {
          return null;
        }
      })
    );
    this.loadedAddons = manifestResults.filter((x): x is LoadedAddon => x !== null);

    if (this.activeTab === 'addons' && this.screen === 'main' && this.settingsView) {
      this.settingsView.mount(this.loadedAddons);
    }

    const progressRows = this.cloud.getCachedProgress().filter((p) => p.position > 5000);
    const continueShelf = await this.buildContinueWatchingShelf(progressRows.slice(0, 12));

    const catalogJobs: Array<{ addon: LoadedAddon; title: string; type: string; id: string }> = [];
    for (let i = 0; i < this.loadedAddons.length; i++) {
      const a = this.loadedAddons[i];
      const cats = a.manifest.catalogs || [];
      for (let j = 0; j < cats.length; j++) {
        const c = cats[j];
        const hasRequiredExtra = (c.extra || []).some((e) => e.isRequired);
        if (hasRequiredExtra) continue;
        const baseTitle = (c.name || c.id).trim();
        const typeLabel = c.type === 'series' ? 'Series' : 'Movies';
        const hasTypeWord = /\b(movie|movies|series|show|shows|film|films|tv|anime)\b/i.test(baseTitle);
        catalogJobs.push({
          addon: a,
          title: hasTypeWord ? baseTitle : baseTitle + ' · ' + typeLabel,
          type: c.type,
          id: c.id,
        });
      }
    }

    const fetchedShelves = await Promise.all(
      catalogJobs.slice(0, 14).map(async (job) => {
        try {
          const metas = await fetchCatalog(job.addon, { type: job.type, id: job.id });
          const shelf: HomeShelf = {
            id: job.addon.manifest.id + ':' + job.type + ':' + job.id,
            title: job.title,
            items: metas.slice(0, 24).map((m) => ({
              meta: m,
              progressFraction: null,
              resumeMs: 0,
            })),
          };
          return shelf;
        } catch (_e) {
          return null;
        }
      })
    );

    const nextShelves: HomeShelf[] = [];
    if (continueShelf.items.length > 0) nextShelves.push(continueShelf);
    for (let i = 0; i < fetchedShelves.length; i++) {
      const s = fetchedShelves[i];
      if (s && s.items.length > 0) nextShelves.push(s);
    }
    this.homeShelves = nextShelves;

    if (this.screen === 'main' && this.activeTab === 'home' && this.homeView) {
      this.homeView.setShelves(this.homeShelves, true);
      if (!this.sidebarFocused) this.homeView.focusFromSidebar();
    }
  }

  private async buildContinueWatchingShelf(rows: WatchProgressRecord[]): Promise<HomeShelf> {
    const items: HomeShelfItem[] = [];
    const library = this.cloud.getCachedLibrary();
    await Promise.all(
      rows.map(async (row) => {
        const libMatch = library.find(
          (l) => l.content_id === row.content_id && l.content_type === row.content_type
        );
        let meta: MetaPreview | null = libMatch
          ? {
              id: libMatch.content_id,
              type: libMatch.content_type,
              name: libMatch.name,
              poster: libMatch.poster || undefined,
              background: libMatch.background || undefined,
              logo: libMatch.logo || undefined,
              description: libMatch.description || undefined,
            }
          : null;
        if (!meta) {
          meta = await fetchMeta(this.loadedAddons, row.content_type, row.content_id);
        }
        if (!meta) {
          meta = {
            id: row.content_id,
            type: row.content_type,
            name: row.content_id,
          };
        }
        const frac = row.duration > 0 ? Math.min(0.98, row.position / row.duration) : 0.1;
        const badge =
          typeof row.season === 'number' && typeof row.episode === 'number'
            ? 'S' + row.season + ' • E' + row.episode
            : 'Resume';
        items.push({
          meta: meta,
          progressFraction: frac,
          resumeMs: row.position,
          videoId: row.video_id,
          season: row.season,
          episode: row.episode,
          badgeText: badge,
        });
      })
    );
    return {
      id: 'continue-watching',
      title: 'Continue Watching',
      isContinueWatching: true,
      items: items,
    };
  }

  private focusSidebar(): void {
    this.sidebarFocused = true;
    if (this.sidebarEl) this.sidebarEl.classList.add('expanded');
    if (this.sidebarFadeEl) this.sidebarFadeEl.classList.add('visible');
    this.syncSidebarFocus();
  }

  private focusMainContent(): void {
    this.sidebarFocused = false;
    if (this.sidebarEl) this.sidebarEl.classList.remove('expanded');
    if (this.sidebarFadeEl) this.sidebarFadeEl.classList.remove('visible');
    this.syncSidebarFocus();
    if (this.activeTab === 'home' && this.homeView) this.homeView.focusFromSidebar();
    else if (this.activeTab === 'search' && this.searchView) this.searchView.focusFromSidebar();
    else if (this.activeTab === 'library' && this.libraryView) this.libraryView.focusFromSidebar();
    else if (this.activeTab === 'addons' && this.settingsView) this.settingsView.focusFromSidebar();
  }

  private syncSidebarFocus(): void {
    for (let i = 0; i < this.navNodes.length; i++) {
      if (i < NAV_ITEMS.length && NAV_ITEMS[i].id === this.activeTab) {
        this.navNodes[i].classList.add('active');
      } else {
        this.navNodes[i].classList.remove('active');
      }

      if (this.sidebarFocused && i === this.sidebarIdx) {
        this.navNodes[i].classList.add('is-focused');
      } else {
        this.navNodes[i].classList.remove('is-focused');
      }
    }
  }

  private mountActiveTab(): void {
    if (this.activeTab === 'home' && this.homeView) {
      this.homeView.setShelves(this.homeShelves, false);
      if (!this.sidebarFocused) this.homeView.focusFromSidebar();
    } else if (this.activeTab === 'search' && this.searchView) {
      this.searchView.mount(this.loadedAddons);
      if (!this.sidebarFocused) this.searchView.focusFromSidebar();
    } else if (this.activeTab === 'library' && this.libraryView) {
      this.libraryView.mount();
      if (!this.sidebarFocused) this.libraryView.focusFromSidebar();
    } else if (this.activeTab === 'addons' && this.settingsView) {
      this.settingsView.mount(this.loadedAddons);
      if (!this.sidebarFocused) this.settingsView.focusFromSidebar();
    }
    this.syncSidebarFocus();
  }

  private openDetails(
    meta: MetaPreview,
    resumeMs: number,
    preferredVideoId?: string
  ): void {
    this.screen = 'details';
    this.lastDetailsState = {
      preview: meta,
      resumeMs: resumeMs,
      videoId: preferredVideoId,
    };
    if (this.sidebarEl) this.sidebarEl.style.display = 'none';
    if (this.sidebarFadeEl) this.sidebarFadeEl.classList.remove('visible');
    if (this.detailsView) {
      this.detailsView.open(this.loadedAddons, meta, resumeMs, preferredVideoId);
    }
  }

  private closeDetails(): void {
    if (this.detailsView) this.detailsView.dispose();
    this.screen = 'main';
    if (this.sidebarEl) this.sidebarEl.style.display = 'flex';
    this.mountActiveTab();
  }

  private startPlayback(req: PlayRequest): void {
    this.screen = 'player';
    if (this.shellEl) this.shellEl.style.display = 'none';
    this.playerView.start(this.loadedAddons, req);
  }

  private returnFromPlayer(): void {
    if (this.shellEl) this.shellEl.style.display = 'block';
    if (this.lastDetailsState) {
      this.openDetails(
        this.lastDetailsState.preview,
        this.lastDetailsState.resumeMs,
        this.lastDetailsState.videoId
      );
    } else {
      this.closeDetails();
    }
  }

  private handleAction(action: RemoteAction): boolean {
    if (this.screen === 'auth') {
      return this.authView.handleAction(action);
    }
    if (this.screen === 'player') {
      return this.playerView.handleAction(action);
    }
    if (this.screen === 'details' && this.detailsView) {
      return this.detailsView.handleAction(action);
    }
    if (this.screen === 'main') {
      if (this.sidebarFocused) {
        if (action === 'UP' && this.sidebarIdx > 0) {
          this.sidebarIdx -= 1;
          this.syncSidebarFocus();
          return true;
        }
        if (action === 'DOWN' && this.sidebarIdx + 1 < this.navNodes.length) {
          this.sidebarIdx += 1;
          this.syncSidebarFocus();
          return true;
        }
        if (action === 'ENTER') {
          if (this.sidebarIdx < NAV_ITEMS.length) {
            this.activeTab = NAV_ITEMS[this.sidebarIdx].id;
            this.mountActiveTab();
            this.focusMainContent();
          } else {
            this.screen = 'auth';
            this.authView.mount('profiles');
          }
          return true;
        }
        if (action === 'RIGHT' || action === 'BACK') {
          this.focusMainContent();
          return true;
        }
        return true;
      }

      if (action === 'BACK') {
        if (this.activeTab !== 'home') {
          this.activeTab = 'home';
          this.sidebarIdx = 0;
          this.mountActiveTab();
          return true;
        }
        exitTizenApplication();
        return true;
      }

      if (this.activeTab === 'home' && this.homeView) return this.homeView.handleAction(action);
      if (this.activeTab === 'search' && this.searchView) return this.searchView.handleAction(action);
      if (this.activeTab === 'library' && this.libraryView) return this.libraryView.handleAction(action);
      if (this.activeTab === 'addons' && this.settingsView) return this.settingsView.handleAction(action);
    }
    return false;
  }
}
