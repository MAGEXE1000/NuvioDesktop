import { MetaPreview, optimizeImageUrl } from '../api/addons';

export function escapeHtml(str: string): string {
  return str
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;');
}

export function formatDurationMs(ms: number): string {
  const totalSec = Math.max(0, Math.floor(ms / 1000));
  const h = Math.floor(totalSec / 3600);
  const m = Math.floor((totalSec % 3600) / 60);
  const s = totalSec % 60;
  const pad = function (n: number): string {
    return n < 10 ? '0' + n : String(n);
  };
  return h > 0 ? h + ':' + pad(m) + ':' + pad(s) : pad(m) + ':' + pad(s);
}

export function formatRuntimeText(raw?: string): string {
  if (!raw) return '';
  const mins = parseInt(raw.replace(/[^\d]/g, ''), 10);
  if (isNaN(mins) || mins <= 0) return raw;
  const h = Math.floor(mins / 60);
  const m = mins % 60;
  if (h > 0 && m > 0) return h + 'h ' + m + 'm';
  if (h > 0) return h + 'h';
  return m + 'm';
}

export function clearNode(node: HTMLElement): void {
  while (node.firstChild) {
    node.removeChild(node.firstChild);
  }
}

export function createEl(
  tag: string,
  className?: string,
  textContent?: string
): HTMLElement {
  const node = document.createElement(tag);
  if (className) node.className = className;
  if (textContent !== undefined) node.textContent = textContent;
  return node;
}

export function createPosterCard(
  meta: MetaPreview,
  lazyImage: boolean,
  onClick?: () => void
): HTMLElement {
  const card = createEl('div', 'poster-card focusable');
  const titleText = meta.name || meta.id;
  const img = document.createElement('img');
  img.className = 'poster-img';
  img.alt = titleText;
  img.decoding = 'async';

  const showFallback = function (): void {
    if (!card.querySelector('.poster-fallback-label')) {
      card.appendChild(createEl('div', 'poster-fallback-label', titleText));
    }
  };

  img.onerror = function () {
    img.style.display = 'none';
    showFallback();
  };

  const optimized = optimizeImageUrl(meta.poster || meta.background, 'poster');
  if (optimized) {
    if (lazyImage) img.setAttribute('data-src', optimized);
    else img.src = optimized;
    card.appendChild(img);
  } else {
    showFallback();
  }

  if (onClick) {
    card.addEventListener('click', onClick);
  }
  return card;
}

export function createLandscapeCard(
  meta: MetaPreview,
  progressFraction: number | null,
  badgeText?: string,
  lazyImage?: boolean,
  onClick?: () => void
): HTMLElement {
  const card = createEl('div', 'cw-card focusable');
  const img = document.createElement('img');
  img.className = 'cw-img';
  img.alt = meta.name || '';
  img.decoding = 'async';
  const optimized = optimizeImageUrl(meta.background || meta.poster, 'backdrop');
  if (optimized) {
    if (lazyImage) img.setAttribute('data-src', optimized);
    else img.src = optimized;
  }
  card.appendChild(img);
  card.appendChild(createEl('div', 'cw-scrim'));

  const overlay = createEl('div', 'cw-overlay');
  if (badgeText) {
    overlay.appendChild(createEl('div', 'cw-sub', badgeText));
  }
  overlay.appendChild(createEl('div', 'cw-title', meta.name || meta.id));
  if (progressFraction !== null && progressFraction > 0) {
    const bar = createEl('div', 'cw-bar');
    const fill = createEl('div', 'cw-bar-fill');
    fill.style.width = Math.min(100, Math.max(4, Math.round(progressFraction * 100))) + '%';
    bar.appendChild(fill);
    overlay.appendChild(bar);
  }
  card.appendChild(overlay);
  if (onClick) {
    card.addEventListener('click', onClick);
  }
  return card;
}

export function createSkeletonRow(title: string, count = 7): HTMLElement {
  const row = createEl('div', 'shelf-row poster-row');
  row.appendChild(createEl('div', 'shelf-title', title));
  const rail = createEl('div', 'cards-rail');
  for (let i = 0; i < count; i++) {
    rail.appendChild(createEl('div', 'skeleton-frame'));
  }
  row.appendChild(rail);
  return row;
}

export function activateLazyImages(container: HTMLElement): void {
  const imgs = container.querySelectorAll('img[data-src]');
  for (let i = 0; i < imgs.length; i++) {
    const img = imgs[i] as HTMLImageElement;
    const src = img.getAttribute('data-src');
    if (src && !img.getAttribute('src')) {
      img.src = src;
      img.removeAttribute('data-src');
    }
  }
}

export function setTranslate3d(node: HTMLElement, xPx: number, yPx: number): void {
  node.style.transform = 'translate3d(' + Math.round(xPx) + 'px, ' + Math.round(yPx) + 'px, 0)';
}

let activeToastTimer: number | null = null;
export function showToast(message: string): void {
  if (typeof document === 'undefined' || !document.body) return;
  let toast = document.getElementById('nuvio-toast');
  if (!toast) {
    toast = createEl('div', 'nuvio-toast');
    toast.id = 'nuvio-toast';
    document.body.appendChild(toast);
  }
  toast.textContent = message;
  toast.classList.add('visible');
  if (activeToastTimer !== null) {
    window.clearTimeout(activeToastTimer);
  }
  activeToastTimer = window.setTimeout(function () {
    if (toast) toast.classList.remove('visible');
  }, 2600);
}
