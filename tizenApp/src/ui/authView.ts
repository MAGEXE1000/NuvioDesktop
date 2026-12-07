import {
  DeviceLinkSession,
  NuvioCloudClient,
  NuvioProfile,
} from '../api/nuvioCloud';
import { NUVIO_CLOUD_CONFIG } from '../config';
import { generateQrSvg } from '../core/qr';
import { RemoteAction } from '../core/remote';
import { createEl } from './dom';

export interface AuthViewHandlers {
  onAuthenticated: () => void;
  onProfileSelected: () => void;
}

export class AuthView {
  private root: HTMLElement;
  private cloud: NuvioCloudClient;
  private handlers: AuthViewHandlers;
  private mode: 'link' | 'email' | 'profiles' = 'link';
  private focusItems: HTMLElement[] = [];
  private focusIdx = 0;
  private pollTimer: number | null = null;
  private linkSession: DeviceLinkSession | null = null;
  private statusText = 'Generating link code…';
  private errorText = '';
  private emailVal = '';
  private passwordVal = '';
  private isSubmitting = false;

  constructor(root: HTMLElement, cloud: NuvioCloudClient, handlers: AuthViewHandlers) {
    this.root = root;
    this.cloud = cloud;
    this.handlers = handlers;
  }

  public mount(initialMode: 'link' | 'email' | 'profiles'): void {
    this.dispose();
    this.mode = initialMode;
    this.focusIdx = 0;
    this.errorText = '';
    this.render();
    if (this.mode === 'link') {
      this.startDeviceLinkFlow();
    }
  }

  public dispose(): void {
    if (this.pollTimer !== null) {
      window.clearTimeout(this.pollTimer);
      this.pollTimer = null;
    }
  }

  private async startDeviceLinkFlow(): Promise<void> {
    this.statusText = 'Creating Nuvio TV link code…';
    this.linkSession = null;
    this.render();
    try {
      const session = await this.cloud.startDeviceLink();
      if (!session) {
        this.statusText = 'Could not reach Nuvio link service. Try Email sign-in or Refresh.';
        this.render();
        return;
      }
      this.linkSession = session;
      this.statusText = 'Scan QR or open nuvio.tv/link on phone or PC and enter the code above.';
      this.render();
      this.schedulePoll();
    } catch (_e) {
      this.statusText = 'Unable to reach api.nuvio.tv. Check TV internet or try Refresh.';
      this.render();
    }
  }

  private schedulePoll(): void {
    if (!this.linkSession || this.mode !== 'link') return;
    const session = this.linkSession;
    const self = this;
    this.pollTimer = window.setTimeout(async function () {
      try {
        const res = await self.cloud.pollDeviceLink(session);
        if (res === 'approved') {
          self.handlers.onAuthenticated();
          return;
        }
        if (res === 'expired') {
          self.statusText = 'Code expired. Select Refresh Link Code to generate a new one.';
          self.render();
          return;
        }
      } catch (_e) {
        // continue polling briefly
      }
      self.schedulePoll();
    }, session.pollIntervalMs);
  }

  private async submitEmailLogin(): Promise<void> {
    if (this.isSubmitting) return;
    if (!this.emailVal.trim() || !this.passwordVal) {
      this.errorText = 'Please enter your email and password.';
      this.render();
      return;
    }
    this.isSubmitting = true;
    this.errorText = '';
    this.render();
    const res = await this.cloud.signInWithEmail(this.emailVal, this.passwordVal);
    this.isSubmitting = false;
    if (res.ok) {
      this.handlers.onAuthenticated();
    } else {
      this.errorText = res.error || 'Sign-in failed.';
      this.render();
    }
  }

  public render(): void {
    this.root.innerHTML = '';
    this.focusItems = [];

    const screen = createEl('div', 'auth-screen');
    const header = createEl('div', 'auth-header');
    const brandImg = document.createElement('img');
    brandImg.src = 'assets/nuvio-wordmark.png';
    brandImg.alt = 'Nuvio';
    brandImg.className = 'auth-brand-img';
    header.appendChild(brandImg);

    if (this.mode !== 'profiles') {
      const tabs = createEl('div', 'auth-tabs');
      const linkBtn = createEl(
        'div',
        'nuvio-pill-btn focusable' + (this.mode === 'link' ? ' primary' : ''),
        'Link TV Code'
      );
      linkBtn.setAttribute('data-action', 'tab-link');
      linkBtn.addEventListener('click', () => this.mount('link'));

      const emailBtn = createEl(
        'div',
        'nuvio-pill-btn focusable' + (this.mode === 'email' ? ' primary' : ''),
        'Email Sign-In'
      );
      emailBtn.setAttribute('data-action', 'tab-email');
      emailBtn.addEventListener('click', () => this.mount('email'));

      const guestBtn = createEl('div', 'nuvio-pill-btn focusable', 'Guest Mode');
      guestBtn.setAttribute('data-action', 'guest');
      guestBtn.addEventListener('click', () => {
        this.cloud.enterGuestMode();
        this.handlers.onProfileSelected();
      });

      tabs.appendChild(linkBtn);
      tabs.appendChild(emailBtn);
      tabs.appendChild(guestBtn);
      this.focusItems.push(linkBtn, emailBtn, guestBtn);
      header.appendChild(tabs);
    } else {
      const signOutBtn = createEl('div', 'nuvio-pill-btn focusable', 'Switch Account');
      signOutBtn.setAttribute('data-action', 'signout');
      signOutBtn.addEventListener('click', () => {
        this.cloud.signOut();
        this.mount('link');
      });
      this.focusItems.push(signOutBtn);
      header.appendChild(signOutBtn);
    }
    screen.appendChild(header);

    if (this.mode === 'profiles') {
      const body = createEl('div', '');
      body.style.textAlign = 'center';
      body.appendChild(createEl('div', 'auth-title', 'Who is watching?'));
      body.appendChild(createEl('div', 'auth-desc', this.cloud.getUserEmail()));

      const profiles: NuvioProfile[] = this.cloud.getCachedProfiles();
      const row = createEl('div', 'profiles-row');
      const list =
        profiles.length > 0
          ? profiles
          : [{ id: '1', profile_index: 1, name: 'Default', avatar_color_hex: '#2F7CFF' }];
      for (let i = 0; i < list.length; i++) {
        const p = list[i];
        const tile = createEl('div', 'profile-tile focusable');
        tile.setAttribute('data-profile-idx', String(p.profile_index));
        const av = createEl('div', 'profile-avatar', (p.name || 'N').slice(0, 1).toUpperCase());
        av.style.backgroundColor = p.avatar_color_hex || '#2F7CFF';
        tile.appendChild(av);
        tile.appendChild(createEl('div', 'profile-name', p.name || 'Profile ' + p.profile_index));
        tile.addEventListener('click', () => {
          this.cloud.setActiveProfileIndex(p.profile_index || 1);
          this.handlers.onProfileSelected();
        });
        row.appendChild(tile);
        this.focusItems.push(tile);
      }
      body.appendChild(row);
      screen.appendChild(body);
      screen.appendChild(createEl('div', 'row-sub', 'Select a profile with your Samsung remote'));
      this.focusIdx = Math.min(Math.max(1, this.focusIdx), this.focusItems.length - 1);
    } else if (this.mode === 'link') {
      const grid = createEl('div', 'auth-card-grid');
      const left = createEl('div', 'auth-left');
      left.appendChild(createEl('div', 'auth-title', 'Sign in with Nuvio Account'));
      left.appendChild(
        createEl(
          'div',
          'auth-desc',
          'Open ' +
            NUVIO_CLOUD_CONFIG.deviceLinkUrl +
            ' on your phone or laptop and enter this code to sync your addons, library, and Continue Watching:'
        )
      );
      const codeBox = createEl(
        'div',
        'link-code-box',
        this.linkSession ? this.linkSession.userCode : '•••-•••'
      );
      left.appendChild(codeBox);
      left.appendChild(createEl('div', 'row-sub', this.statusText));

      const retryBtn = createEl('div', 'nuvio-pill-btn primary focusable', 'Refresh Link Code');
      retryBtn.style.marginTop = '22px';
      retryBtn.setAttribute('data-action', 'refresh-link');
      retryBtn.addEventListener('click', () => this.startDeviceLinkFlow());
      left.appendChild(retryBtn);
      this.focusItems.push(retryBtn);

      const right = createEl('div', 'auth-right');
      right.appendChild(createEl('div', 'shelf-title', 'Scan with Phone Camera'));
      const qrBox = createEl('div', 'qr-frame');
      const targetUrl = this.linkSession
        ? this.linkSession.verificationUrl
        : NUVIO_CLOUD_CONFIG.deviceLinkUrl;
      qrBox.innerHTML = generateQrSvg(targetUrl, 250);
      right.appendChild(qrBox);
      right.appendChild(createEl('div', 'row-sub', targetUrl));

      grid.appendChild(left);
      grid.appendChild(right);
      screen.appendChild(grid);
      screen.appendChild(
        createEl('div', 'row-sub', 'Samsung UN43TU8000FXZX · Optimized Nuvio TV')
      );
      this.focusIdx = Math.min(this.focusIdx, this.focusItems.length - 1);
    } else {
      const grid = createEl('div', 'auth-card-grid');
      const left = createEl('div', 'auth-left');
      left.appendChild(createEl('div', 'auth-title', 'Sign in with Email & Password'));
      left.appendChild(
        createEl('div', 'auth-desc', 'Use the same Nuvio account email and password as Desktop.')
      );

      const emailInput = document.createElement('input');
      emailInput.type = 'email';
      emailInput.className = 'tv-input focusable';
      emailInput.placeholder = 'Email address';
      emailInput.value = this.emailVal;
      emailInput.addEventListener('input', () => {
        this.emailVal = emailInput.value;
      });
      left.appendChild(emailInput);

      const passInput = document.createElement('input');
      passInput.type = 'password';
      passInput.className = 'tv-input focusable';
      passInput.placeholder = 'Password';
      passInput.value = this.passwordVal;
      passInput.addEventListener('input', () => {
        this.passwordVal = passInput.value;
      });
      left.appendChild(passInput);

      const submitBtn = createEl(
        'div',
        'nuvio-pill-btn primary focusable',
        this.isSubmitting ? 'Signing in…' : 'Sign In to Nuvio'
      );
      submitBtn.setAttribute('data-action', 'submit-email');
      submitBtn.addEventListener('click', () => this.submitEmailLogin());
      left.appendChild(submitBtn);

      if (this.errorText) {
        left.appendChild(createEl('div', 'error-text', this.errorText));
      }

      this.focusItems.push(emailInput, passInput, submitBtn);

      const right = createEl('div', 'auth-right');
      right.appendChild(createEl('div', 'auth-title', 'Synced Automatically'));
      right.appendChild(
        createEl(
          'div',
          'auth-desc',
          'All your addons (Torrentio, TMDB, Cinemeta, etc.), Watch Progress, Library, and Profiles transfer straight to your Samsung TV.'
        )
      );
      grid.appendChild(left);
      grid.appendChild(right);
      screen.appendChild(grid);
      screen.appendChild(
        createEl('div', 'row-sub', 'Tip: Link TV Code lets you sign in without typing on the TV.')
      );
    }

    this.root.appendChild(screen);
    this.applyFocusVisual();
  }

  private applyFocusVisual(): void {
    for (let i = 0; i < this.focusItems.length; i++) {
      const item = this.focusItems[i];
      if (i === this.focusIdx) {
        item.classList.add('is-focused');
        if (item.tagName === 'INPUT') {
          (item as HTMLInputElement).focus();
        } else if (document.activeElement && document.activeElement.tagName === 'INPUT') {
          (document.activeElement as HTMLElement).blur();
        }
      } else {
        item.classList.remove('is-focused');
      }
    }
  }

  public handleAction(action: RemoteAction): boolean {
    if (this.focusItems.length === 0) return false;
    if (action === 'LEFT' || action === 'UP') {
      this.focusIdx = (this.focusIdx - 1 + this.focusItems.length) % this.focusItems.length;
      this.applyFocusVisual();
      return true;
    }
    if (action === 'RIGHT' || action === 'DOWN') {
      this.focusIdx = (this.focusIdx + 1) % this.focusItems.length;
      this.applyFocusVisual();
      return true;
    }
    if (action === 'ENTER') {
      const target = this.focusItems[this.focusIdx];
      if (!target) return false;
      const act = target.getAttribute('data-action');
      const profileIdx = target.getAttribute('data-profile-idx');
      if (act === 'tab-link') {
        this.mount('link');
        return true;
      }
      if (act === 'tab-email') {
        this.mount('email');
        return true;
      }
      if (act === 'guest') {
        this.cloud.enterGuestMode();
        this.handlers.onProfileSelected();
        return true;
      }
      if (act === 'refresh-link') {
        this.startDeviceLinkFlow();
        return true;
      }
      if (act === 'submit-email') {
        this.submitEmailLogin();
        return true;
      }
      if (act === 'signout') {
        this.cloud.signOut();
        this.mount('link');
        return true;
      }
      if (profileIdx) {
        this.cloud.setActiveProfileIndex(parseInt(profileIdx, 10) || 1);
        this.handlers.onProfileSelected();
        return true;
      }
    }
    return false;
  }
}
