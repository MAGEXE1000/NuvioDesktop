export interface NuvioThemePreset {
  id: string;
  name: string;
  swatchHex: string;
  background: string;
  backgroundElevated: string;
  backgroundCard: string;
  accent: string;
  accentFg: string;
  focusRing: string;
  focusBg: string;
}

export const NUVIO_THEMES: NuvioThemePreset[] = [
  {
    id: 'white',
    name: 'Obsidian White',
    swatchHex: '#F5F5F5',
    background: '#0D0D0D',
    backgroundElevated: '#1A1A1A',
    backgroundCard: '#222222',
    accent: '#F5F5F5',
    accentFg: '#111111',
    focusRing: '#FFFFFF',
    focusBg: '#303030',
  },
  {
    id: 'amoled',
    name: 'Pure AMOLED',
    swatchHex: '#18181C',
    background: '#000000',
    backgroundElevated: '#0C0C0E',
    backgroundCard: '#141418',
    accent: '#FFFFFF',
    accentFg: '#0A0A0A',
    focusRing: '#FFFFFF',
    focusBg: '#222228',
  },
  {
    id: 'arctic',
    name: 'Arctic Blue',
    swatchHex: '#4DE3FF',
    background: '#0B0E14',
    backgroundElevated: '#141A24',
    backgroundCard: '#161E2A',
    accent: '#3185F5',
    accentFg: '#FFFFFF',
    focusRing: '#4DE3FF',
    focusBg: '#172844',
  },
  {
    id: 'gold',
    name: 'Nuvio Gold',
    swatchHex: '#FFD45C',
    background: '#0F0E0B',
    backgroundElevated: '#1D1A14',
    backgroundCard: '#262116',
    accent: '#E8A91C',
    accentFg: '#111111',
    focusRing: '#FFD45C',
    focusBg: '#3D2D1A',
  },
  {
    id: 'jade',
    name: 'Emerald Jade',
    swatchHex: '#22D37C',
    background: '#0B0F0D',
    backgroundElevated: '#141D18',
    backgroundCard: '#16251D',
    accent: '#22D37C',
    accentFg: '#111111',
    focusRing: '#7BF08D',
    focusBg: '#153A2C',
  },
  {
    id: 'rosegold',
    name: 'Rose Gold',
    swatchHex: '#EC70A9',
    background: '#100C0F',
    backgroundElevated: '#1F161D',
    backgroundCard: '#281A24',
    accent: '#EC70A9',
    accentFg: '#111111',
    focusRing: '#FFB37A',
    focusBg: '#442037',
  },
  {
    id: 'crimson',
    name: 'Crimson Red',
    swatchHex: '#E53935',
    background: '#0D0D0D',
    backgroundElevated: '#1A1414',
    backgroundCard: '#241A1A',
    accent: '#E53935',
    accentFg: '#FFFFFF',
    focusRing: '#FF5252',
    focusBg: '#3D1A1A',
  },
  {
    id: 'violet',
    name: 'Royal Violet',
    swatchHex: '#9C42C8',
    background: '#0D0D0F',
    backgroundElevated: '#1A1A1E',
    backgroundCard: '#1F1A24',
    accent: '#8E24AA',
    accentFg: '#FFFFFF',
    focusRing: '#CE78FF',
    focusBg: '#2D1A3D',
  },
  {
    id: 'graphite',
    name: 'Graphite',
    swatchHex: '#AAB2BE',
    background: '#0C0D0F',
    backgroundElevated: '#17191D',
    backgroundCard: '#20242A',
    accent: '#AAB2BE',
    accentFg: '#111111',
    focusRing: '#F3F5F7',
    focusBg: '#30343A',
  },
];

export function getThemePreset(themeId: string): NuvioThemePreset {
  for (let i = 0; i < NUVIO_THEMES.length; i++) {
    if (NUVIO_THEMES[i].id === themeId) return NUVIO_THEMES[i];
  }
  return NUVIO_THEMES[0];
}

export function applyTheme(themeId: string): NuvioThemePreset {
  const theme = getThemePreset(themeId);
  if (typeof document !== 'undefined' && document.documentElement) {
    const s = document.documentElement.style;
    s.setProperty('--bg', theme.background);
    s.setProperty('--bg-elevated', theme.backgroundElevated);
    s.setProperty('--bg-card', theme.backgroundCard);
    s.setProperty('--accent', theme.accent);
    s.setProperty('--accent-fg', theme.accentFg);
    s.setProperty('--focus-ring', theme.focusRing);
    s.setProperty('--focus-bg', theme.focusBg);
  }
  return theme;
}
