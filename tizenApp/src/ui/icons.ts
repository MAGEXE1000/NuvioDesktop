export type IconName =
  | 'home'
  | 'search'
  | 'library'
  | 'addons'
  | 'settings'
  | 'play'
  | 'pause'
  | 'rw10'
  | 'ff10'
  | 'subtitles'
  | 'audio'
  | 'sources'
  | 'episodes'
  | 'aspect'
  | 'back'
  | 'plus'
  | 'check'
  | 'watched'
  | 'star'
  | 'refresh'
  | 'server'
  | 'chevronRight'
  | 'close'
  | 'bolt'
  | 'info';

const ICON_PATHS: Record<IconName, string> = {
  home: '<path d="M12 3.2 3 10.6v9.9a1 1 0 0 0 1 1h5.5v-6.5h5V21.5H20a1 1 0 0 0 1-1v-9.9L12 3.2z" fill="currentColor"/>',
  search:
    '<circle cx="10.8" cy="10.8" r="6.8" fill="none" stroke="currentColor" stroke-width="2.2"/><path d="M16 16l4.8 4.8" stroke="currentColor" stroke-width="2.4" stroke-linecap="round"/>',
  library:
    '<path d="M6.2 3.5h11.6a1.5 1.5 0 0 1 1.5 1.5v16l-7.3-4.3L4.7 21V5a1.5 1.5 0 0 1 1.5-1.5z" fill="currentColor"/>',
  addons:
    '<path d="M10.5 3.5a2 2 0 0 1 4 0h3.5a1.5 1.5 0 0 1 1.5 1.5v3.5a2 2 0 0 1 0 4V16a1.5 1.5 0 0 1-1.5 1.5h-3.5a2 2 0 0 1-4 0H7A1.5 1.5 0 0 1 5.5 16v-3.5a2 2 0 0 1 0-4V5A1.5 1.5 0 0 1 7 3.5h3.5z" fill="none" stroke="currentColor" stroke-width="2" stroke-linejoin="round"/>',
  settings:
    '<circle cx="12" cy="12" r="3.2" fill="none" stroke="currentColor" stroke-width="2"/><path d="M19.4 13.5v-3l-2.1-.6a5.8 5.8 0 0 0-.6-1.4l1.1-1.9-2.1-2.1-1.9 1.1a5.8 5.8 0 0 0-1.4-.6L13.5 3h-3l-.6 2.1a5.8 5.8 0 0 0-1.4.6L6.6 4.6 4.5 6.7l1.1 1.9a5.8 5.8 0 0 0-.6 1.4L3 10.5v3l2.1.6a5.8 5.8 0 0 0 .6 1.4l-1.1 1.9 2.1 2.1 1.9-1.1a5.8 5.8 0 0 0 1.4.6l.6 2.1h3l.6-2.1a5.8 5.8 0 0 0 1.4-.6l1.9 1.1 2.1-2.1-1.1-1.9a5.8 5.8 0 0 0 .6-1.4l2.1-.6z" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linejoin="round"/>',
  play: '<path d="M7 5.2v13.6a.9.9 0 0 0 1.4.77l11-6.8a.9.9 0 0 0 0-1.54l-11-6.8A.9.9 0 0 0 7 5.2z" fill="currentColor"/>',
  pause:
    '<rect x="6.5" y="5" width="4" height="14" rx="1.2" fill="currentColor"/><rect x="13.5" y="5" width="4" height="14" rx="1.2" fill="currentColor"/>',
  rw10: '<path d="M11 7.2 5.2 12 11 16.8V7.2zm8 0L13.2 12 19 16.8V7.2z" fill="currentColor"/>',
  ff10: '<path d="M13 7.2 18.8 12 13 16.8V7.2zm-8 0L10.8 12 5 16.8V7.2z" fill="currentColor"/>',
  subtitles:
    '<rect x="3" y="5" width="18" height="14" rx="2.5" fill="none" stroke="currentColor" stroke-width="2"/><path d="M7 11.5h4M7 14.8h6M13.5 11.5h3.5M15 14.8h2" stroke="currentColor" stroke-width="2" stroke-linecap="round"/>',
  audio:
    '<path d="M5 9.5v5h3.6l4.9 4.2V5.3L8.6 9.5H5z" fill="currentColor"/><path d="M16.5 8.5a5 5 0 0 1 0 7M19 6a8.5 8.5 0 0 1 0 12" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"/>',
  sources:
    '<path d="M4 7h16M4 12h16M4 17h10" stroke="currentColor" stroke-width="2.2" stroke-linecap="round"/><circle cx="18" cy="17" r="2.2" fill="currentColor"/>',
  episodes:
    '<rect x="4" y="5" width="16" height="4.2" rx="1.3" fill="currentColor"/><rect x="4" y="10.8" width="16" height="4.2" rx="1.3" fill="currentColor"/><rect x="4" y="16.6" width="11" height="3.2" rx="1.2" fill="currentColor"/>',
  aspect:
    '<path d="M4 9V5h4M20 9V5h-4M4 15v4h4M20 15v4h-4" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round"/>',
  back: '<path d="M15.5 5.5 8.5 12l7 6.5" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round"/>',
  plus: '<path d="M12 5v14M5 12h14" stroke="currentColor" stroke-width="2.4" stroke-linecap="round"/>',
  check: '<path d="m5.5 12.5 4.2 4.2 8.8-9" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round"/>',
  watched:
    '<path d="M2.8 12s3.4-6 9.2-6 9.2 6 9.2 6-3.4 6-9.2 6-9.2-6-9.2-6z" fill="none" stroke="currentColor" stroke-width="2"/><circle cx="12" cy="12" r="2.8" fill="currentColor"/>',
  star: '<path d="m12 3.3 2.7 5.5 6.1.9-4.4 4.3 1 6.1-5.4-2.9-5.4 2.9 1-6.1-4.4-4.3 6.1-.9L12 3.3z" fill="currentColor"/>',
  refresh:
    '<path d="M19.5 12a7.5 7.5 0 1 1-2.2-5.3L19.5 9M19.5 4.5V9H15" fill="none" stroke="currentColor" stroke-width="2.1" stroke-linecap="round" stroke-linejoin="round"/>',
  server:
    '<rect x="4" y="4.5" width="16" height="6" rx="1.6" fill="none" stroke="currentColor" stroke-width="2"/><rect x="4" y="13.5" width="16" height="6" rx="1.6" fill="none" stroke="currentColor" stroke-width="2"/><circle cx="8" cy="7.5" r="1" fill="currentColor"/><circle cx="8" cy="16.5" r="1" fill="currentColor"/>',
  chevronRight:
    '<path d="m9 6 6 6-6 6" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round"/>',
  close:
    '<path d="m6.5 6.5 11 11M17.5 6.5l-11 11" stroke="currentColor" stroke-width="2.4" stroke-linecap="round"/>',
  bolt: '<path d="M13.2 2.8 5.5 13h5.7l-.4 8.2L18.5 11h-5.7l.4-8.2z" fill="currentColor"/>',
  info: '<circle cx="12" cy="12" r="9" fill="none" stroke="currentColor" stroke-width="2"/><path d="M12 10.8v5.2" stroke="currentColor" stroke-width="2.2" stroke-linecap="round"/><circle cx="12" cy="7.6" r="1.2" fill="currentColor"/>',
};

export function svgIconHtml(name: IconName, sizePx = 24): string {
  const inner = ICON_PATHS[name] || '';
  return (
    '<svg width="' +
    sizePx +
    '" height="' +
    sizePx +
    '" viewBox="0 0 24 24" aria-hidden="true" style="display:block;flex-shrink:0">' +
    inner +
    '</svg>'
  );
}

export function createIconEl(name: IconName, sizePx = 24, className?: string): HTMLElement {
  const wrap = document.createElement('span');
  wrap.className = className ? 'nuvio-svg-icon ' + className : 'nuvio-svg-icon';
  wrap.innerHTML = svgIconHtml(name, sizePx);
  return wrap;
}
