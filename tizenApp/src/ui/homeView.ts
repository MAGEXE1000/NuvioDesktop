import { MetaPreview, optimizeImageUrl } from '../api/addons';
import { RemoteAction } from '../core/remote';
import {
  activateLazyImages,
  createEl,
  createLandscapeCard,
  createPosterCard,
  createSkeletonRow,
  formatRuntimeText,
  setTranslate3d,
} from './dom';

export interface HomeShelfItem {
  meta: MetaPreview;
  progressFraction: number | null;
  resumeMs: number;
  videoId?: string;
  season?: number | null;
  episode?: number | null;
  badgeText?: string;
}

export interface HomeShelf {
  id: string;
  title: string;
  isContinueWatching?: boolean;
  items: HomeShelfItem[];
}

const POSTER_ROW_HEIGHT = 466;
const CW_ROW_HEIGHT = 324;
const POSTER_STEP_PX = 282; // 256 + 26 margin-right
const CW_STEP_PX = 446; // 420 + 26 margin-right
const RAIL_VISIBLE_WIDTH = 1760;

export class HomeView {
  private shelves: HomeShelf[] = [];
  private isLoading = true;
  private activeRow = 0;
  private colByRow: number[] = [];
  private rowNodes: HTMLElement[] = [];
  private railNodes: HTMLElement[] = [];
  private cardNodesByRow: HTMLElement[][] = [];
  private rowHeights: number[] = [];
  private shelvesTrack: HTMLElement | null = null;

  private heroForeground: HTMLElement | null = null;
  private heroBgA: HTMLImageElement | null = null;
  private heroBgB: HTMLImageElement | null = null;
  private heroUseA = true;
  private currentHeroBgUrl = '';
  private heroDebounceTimer: number | null = null;

  private container: HTMLElement;
  private onOpenItem: (item: HomeShelfItem) => void;
  private onExitLeftToSidebar: () => void;

  constructor(
    container: HTMLElement,
    onOpenItem: (item: HomeShelfItem) => void,
    onExitLeftToSidebar: () => void
  ) {
    this.container = container;
    this.onOpenItem = onOpenItem;
    this.onExitLeftToSidebar = onExitLeftToSidebar;
  }

  public setLoading(loading: boolean): void {
    this.isLoading = loading;
    if (this.shelves.length === 0) {
      this.render();
    }
  }

  public setShelves(shelves: HomeShelf[], keepPosition: boolean): void {
    this.shelves = shelves.filter((s) => s.items.length > 0);
    if (this.shelves.length > 0) this.isLoading = false;
    if (!keepPosition) {
      this.activeRow = 0;
      this.colByRow = this.shelves.map(() => 0);
    } else {
      this.activeRow = Math.min(this.activeRow, Math.max(0, this.shelves.length - 1));
      this.colByRow = this.shelves.map((s, idx) =>
        Math.min(this.colByRow[idx] || 0, Math.max(0, s.items.length - 1))
      );
    }
    this.render();
  }

  public render(): void {
    this.container.innerHTML = '';
    this.rowNodes = [];
    this.railNodes = [];
    this.cardNodesByRow = [];
    this.rowHeights = [];
    this.currentHeroBgUrl = '';
    this.heroUseA = true;

    const screen = createEl('div', 'home-screen');

    const bgStage = createEl('div', 'home-backdrop-stage');
    const bgA = document.createElement('img');
    bgA.className = 'hero-bg-layer';
    bgA.alt = '';
    const bgB = document.createElement('img');
    bgB.className = 'hero-bg-layer';
    bgB.alt = '';
    this.heroBgA = bgA;
    this.heroBgB = bgB;
    bgStage.appendChild(bgA);
    bgStage.appendChild(bgB);
    bgStage.appendChild(createEl('div', 'hero-grad-h'));
    bgStage.appendChild(createEl('div', 'hero-grad-v'));
    screen.appendChild(bgStage);

    const fg = createEl('div', 'hero-foreground');
    this.heroForeground = fg;
    screen.appendChild(fg);

    const viewport = createEl('div', 'shelves-viewport');
    const track = createEl('div', 'shelves-track');
    this.shelvesTrack = track;

    if (this.shelves.length === 0) {
      if (this.isLoading) {
        track.appendChild(createSkeletonRow('Loading Your Catalogs…'));
        track.appendChild(createSkeletonRow('Recommended For You'));
      } else {
        const emptyRow = createEl('div', 'shelf-row');
        emptyRow.appendChild(createEl('div', 'shelf-title', 'No Catalogs Found'));
        emptyRow.appendChild(
          createEl(
            'div',
            'hero-overview',
            'Sign in with your Nuvio account or install catalog addons from Addons.'
          )
        );
        track.appendChild(emptyRow);
      }
    } else {
      for (let r = 0; r < this.shelves.length; r++) {
        const shelf = this.shelves[r];
        const isCw = Boolean(shelf.isContinueWatching);
        const rowEl = createEl('div', 'shelf-row ' + (isCw ? 'cw-row' : 'poster-row'));
        rowEl.appendChild(createEl('div', 'shelf-title', shelf.title));

        const railEl = createEl('div', 'cards-rail');
        const cardNodes: HTMLElement[] = [];
        const lazy = r > 1;
        for (let c = 0; c < shelf.items.length; c++) {
          const entry = shelf.items[c];
          const card = isCw
            ? createLandscapeCard(
                entry.meta,
                entry.progressFraction,
                entry.badgeText,
                lazy && c > 4,
                () => this.onOpenItem(entry)
              )
            : createPosterCard(entry.meta, lazy && c > 6, () => this.onOpenItem(entry));
          railEl.appendChild(card);
          cardNodes.push(card);
        }
        rowEl.appendChild(railEl);
        track.appendChild(rowEl);
        this.rowNodes.push(rowEl);
        this.railNodes.push(railEl);
        this.cardNodesByRow.push(cardNodes);
        this.rowHeights.push(isCw ? CW_ROW_HEIGHT : POSTER_ROW_HEIGHT);
      }
    }

    viewport.appendChild(track);
    screen.appendChild(viewport);
    this.container.appendChild(screen);
    this.syncFocusAndScroll(false, true);
  }

  public focusFromSidebar(): void {
    this.syncFocusAndScroll(true, false);
  }

  public blurToSidebar(): void {
    this.clearCardFocus();
  }

  private clearCardFocus(): void {
    for (let r = 0; r < this.cardNodesByRow.length; r++) {
      const cards = this.cardNodesByRow[r];
      for (let c = 0; c < cards.length; c++) {
        cards[c].classList.remove('is-focused');
      }
    }
  }

  private applyHeroForItem(entry: HomeShelfItem, immediate: boolean): void {
    if (!this.heroForeground) return;
    const fg = this.heroForeground;
    const meta = entry.meta;

    const renderText = () => {
      fg.innerHTML = '';
      const logoUrl = optimizeImageUrl(meta.logo, 'logo');
      if (logoUrl) {
        const logoImg = document.createElement('img');
        logoImg.className = 'hero-clearlogo';
        logoImg.src = logoUrl;
        logoImg.alt = meta.name || '';
        logoImg.onerror = function () {
          if (logoImg.parentNode === fg) {
            fg.replaceChild(createEl('div', 'hero-title', meta.name || meta.id), logoImg);
          }
        };
        fg.appendChild(logoImg);
      } else {
        fg.appendChild(createEl('div', 'hero-title', meta.name || meta.id));
      }

      // Clean inline Stremio/Nuvio-PC style meta row (zero pill clutter)
      const metaLine = createEl('div', 'hero-meta-line');
      const parts: Array<string | HTMLElement> = [];
      const runtimeStr = formatRuntimeText(meta.runtime);
      if (runtimeStr) parts.push(runtimeStr);
      if (meta.releaseInfo) parts.push(String(meta.releaseInfo));
      if (meta.imdbRating) {
        const badge = createEl('span', 'imdb-badge');
        badge.appendChild(document.createTextNode(String(meta.imdbRating)));
        const imdbImg = document.createElement('img');
        imdbImg.src = 'assets/rating-imdb.png';
        imdbImg.alt = 'IMDb';
        imdbImg.className = 'imdb-logo';
        badge.appendChild(imdbImg);
        parts.push(badge);
      }
      if (entry.badgeText) parts.push(entry.badgeText);

      for (let i = 0; i < parts.length; i++) {
        if (i > 0) metaLine.appendChild(createEl('span', 'hero-meta-sep', '•'));
        const p = parts[i];
        if (typeof p === 'string') metaLine.appendChild(document.createTextNode(p));
        else metaLine.appendChild(p);
      }
      if (parts.length > 0) fg.appendChild(metaLine);

      if (meta.description) {
        fg.appendChild(createEl('div', 'hero-overview', meta.description));
      }

      const subParts: string[] = [];
      if (meta.genres && meta.genres.length > 0) {
        subParts.push(meta.genres.slice(0, 3).join(' · '));
      }
      if (meta.cast && meta.cast.length > 0) {
        subParts.push(meta.cast.slice(0, 3).join(', '));
      }
      if (subParts.length > 0) {
        fg.appendChild(createEl('div', 'hero-subline', subParts.join('   •   ')));
      }
      fg.classList.remove('swapping');
    };

    const bgUrl = optimizeImageUrl(meta.background || meta.poster, 'backdrop');
    const applyBackdrop = () => {
      if (!bgUrl || bgUrl === this.currentHeroBgUrl) return;
      this.currentHeroBgUrl = bgUrl;
      const incoming = this.heroUseA ? this.heroBgA : this.heroBgB;
      const outgoing = this.heroUseA ? this.heroBgB : this.heroBgA;
      this.heroUseA = !this.heroUseA;
      if (!incoming) return;
      incoming.onload = function () {
        incoming.classList.add('active');
        if (outgoing) outgoing.classList.remove('active');
      };
      incoming.src = bgUrl;
      if (incoming.complete) {
        incoming.classList.add('active');
        if (outgoing) outgoing.classList.remove('active');
      }
    };

    if (immediate) {
      renderText();
      applyBackdrop();
      return;
    }

    fg.classList.add('swapping');
    if (this.heroDebounceTimer !== null) {
      window.clearTimeout(this.heroDebounceTimer);
    }
    this.heroDebounceTimer = window.setTimeout(() => {
      renderText();
      applyBackdrop();
    }, 100);
  }

  private syncFocusAndScroll(showFocusRing: boolean, immediateHero: boolean): void {
    this.clearCardFocus();
    if (this.shelves.length === 0) {
      if (this.heroForeground && this.heroForeground.childNodes.length === 0) {
        this.heroForeground.appendChild(createEl('div', 'hero-title', 'Welcome to Nuvio'));
        this.heroForeground.appendChild(
          createEl(
            'div',
            'hero-overview',
            this.isLoading ? 'Loading your synced catalogs and Continue Watching…' : 'Open Settings to configure addons.'
          )
        );
      }
      return;
    }

    const r = this.activeRow;
    const c = this.colByRow[r] || 0;
    const shelf = this.shelves[r];
    const focusedEntry = shelf.items[c];

    if (showFocusRing && this.cardNodesByRow[r] && this.cardNodesByRow[r][c]) {
      this.cardNodesByRow[r][c].classList.add('is-focused');
    }

    if (this.rowNodes[r]) activateLazyImages(this.rowNodes[r]);
    if (this.rowNodes[r + 1]) activateLazyImages(this.rowNodes[r + 1]);

    if (this.shelvesTrack) {
      let targetY = 0;
      for (let i = 0; i < r; i++) {
        targetY += this.rowHeights[i] || POSTER_ROW_HEIGHT;
      }
      setTranslate3d(this.shelvesTrack, 0, -targetY);
    }

    const rail = this.railNodes[r];
    if (rail) {
      const stepPx = shelf.isContinueWatching ? CW_STEP_PX : POSTER_STEP_PX;
      const totalWidth = shelf.items.length * stepPx;
      const maxScroll = Math.max(0, totalWidth - RAIL_VISIBLE_WIDTH);
      const desiredLeft = Math.max(0, c * stepPx - 140);
      setTranslate3d(rail, -Math.min(maxScroll, desiredLeft), 0);
    }

    if (focusedEntry) {
      this.applyHeroForItem(focusedEntry, immediateHero);
    }
  }

  public handleAction(action: RemoteAction): boolean {
    if (this.shelves.length === 0) {
      if (action === 'LEFT') {
        this.onExitLeftToSidebar();
        return true;
      }
      return false;
    }

    const row = this.activeRow;
    const col = this.colByRow[row] || 0;
    const count = this.shelves[row].items.length;

    if (action === 'RIGHT') {
      if (col + 1 < count) {
        this.colByRow[row] = col + 1;
        this.syncFocusAndScroll(true, false);
      }
      return true;
    }
    if (action === 'LEFT') {
      if (col > 0) {
        this.colByRow[row] = col - 1;
        this.syncFocusAndScroll(true, false);
      } else {
        this.clearCardFocus();
        this.onExitLeftToSidebar();
      }
      return true;
    }
    if (action === 'DOWN') {
      if (row + 1 < this.shelves.length) {
        this.activeRow = row + 1;
        this.syncFocusAndScroll(true, false);
      }
      return true;
    }
    if (action === 'UP') {
      if (row > 0) {
        this.activeRow = row - 1;
        this.syncFocusAndScroll(true, false);
      }
      return true;
    }
    if (action === 'ENTER') {
      const selected = this.shelves[row].items[col];
      if (selected) {
        this.onOpenItem(selected);
      }
      return true;
    }
    return false;
  }
}
