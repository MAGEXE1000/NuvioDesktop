export interface PlayerAudioTrack {
  index: number;
  label: string;
  language: string;
}

export interface PlayerSubtitleTrack {
  index: number;
  label: string;
  language: string;
}

export interface PlaybackCallbacks {
  onState: (
    state: 'loading' | 'playing' | 'paused' | 'buffering' | 'ended' | 'error',
    detail?: string
  ) => void;
  onProgress: (positionMs: number, durationMs: number, bufferPct: number) => void;
  onTracksChanged: (audioTracks: PlayerAudioTrack[], embeddedSubs: PlayerSubtitleTrack[]) => void;
  onEmbeddedSubtitleText: (text: string) => void;
}

interface AvPlayApi {
  open: (url: string) => void;
  close: () => void;
  prepareAsync: (onOk: () => void, onErr: (err: unknown) => void) => void;
  play: () => void;
  pause: () => void;
  stop: () => void;
  seekTo: (ms: number, onOk?: () => void, onErr?: (err: unknown) => void) => void;
  getDuration: () => number;
  getCurrentTime: () => number;
  getState: () => string;
  setDisplayRect: (x: number, y: number, w: number, h: number) => void;
  setDisplayMethod: (mode: string) => void;
  setStreamingProperty?: (type: string, param: string) => void;
  setListener: (listener: Record<string, (...args: unknown[]) => void>) => void;
  getTotalTrackInfo: () => Array<{ type?: string; index?: number; extra_info?: string }>;
  setSelectTrack: (type: string, index: number) => void;
  setSilentSubtitle?: (silent: boolean) => void;
}

declare global {
  interface Window {
    webapis?: {
      avplay?: AvPlayApi;
    };
  }
}

const ASPECT_MODES: Array<{ avplay: string; cssFit: 'contain' | 'cover'; label: string }> = [
  { avplay: 'PLAYER_DISPLAY_MODE_LETTER_BOX', cssFit: 'contain', label: 'Fit' },
  { avplay: 'PLAYER_DISPLAY_MODE_FULL_SCREEN', cssFit: 'cover', label: 'Fill' },
  { avplay: 'PLAYER_DISPLAY_MODE_AUTO_ASPECT_RATIO', cssFit: 'contain', label: 'Auto' },
];

function getAvPlay(): AvPlayApi | null {
  try {
    return window.webapis && window.webapis.avplay ? window.webapis.avplay : null;
  } catch (_e) {
    return null;
  }
}

function parseExtraInfo(raw: string | undefined): { language?: string; label?: string } {
  if (!raw) return {};
  try {
    const obj = JSON.parse(raw) as { language?: string; track_lang?: string; name?: string };
    return {
      language: (obj.language || obj.track_lang || '').toUpperCase(),
      label: obj.name || obj.language || obj.track_lang || '',
    };
  } catch (_e) {
    return {};
  }
}

export class NuvioTvPlayer {
  private isAvPlay = false;
  private isOpen = false;
  private isPlaying = false;
  private currentPosMs = 0;
  private durationMs = 0;
  private bufferPct = 100;
  private pendingResumeMs = 0;
  private aspectIdx = 0;
  private pollTimer: number | null = null;
  private callbacks: PlaybackCallbacks | null = null;
  private htmlVideo: HTMLVideoElement | null = null;

  public start(
    url: string,
    headers: Record<string, string>,
    resumeMs: number,
    callbacks: PlaybackCallbacks
  ): void {
    this.stop();
    if (!url || !/^https?:\/\//i.test(url)) {
      callbacks.onState('error', 'No direct stream URL available for this source.');
      return;
    }

    this.callbacks = callbacks;
    this.currentPosMs = Math.max(0, resumeMs);
    this.pendingResumeMs = Math.max(0, resumeMs);
    this.durationMs = 0;
    this.bufferPct = 0;
    this.aspectIdx = 0;
    document.body.classList.add('video-active');
    callbacks.onState('loading');

    const avplay = getAvPlay();
    if (avplay) {
      this.startAvPlay(avplay, url, headers);
    } else {
      this.startHtmlFallback(url, resumeMs);
    }
  }

  private applyPendingResume(avplay: AvPlayApi): void {
    const target = this.pendingResumeMs;
    if (target <= 2000) {
      this.pendingResumeMs = 0;
      return;
    }
    if (this.durationMs > 0 && target >= this.durationMs - 5000) {
      this.pendingResumeMs = 0;
      return;
    }
    this.pendingResumeMs = 0;
    try {
      avplay.seekTo(target);
      this.currentPosMs = target;
    } catch (_e) {
      // ignore if stream does not support seek yet
    }
  }

  private startAvPlay(avplay: AvPlayApi, url: string, headers: Record<string, string>): void {
    this.isAvPlay = true;
    const self = this;
    try {
      try {
        const st = avplay.getState();
        if (st && st !== 'NONE') {
          if (st === 'PLAYING' || st === 'PAUSED') avplay.stop();
          avplay.close();
        }
      } catch (_e) {
        // ignore pre-close check
      }

      avplay.open(url);
      this.isOpen = true;

      if (avplay.setStreamingProperty) {
        const ua = headers['User-Agent'] || headers['user-agent'];
        if (ua) {
          try {
            avplay.setStreamingProperty('USER_AGENT', ua);
          } catch (_e) {
            // ignore
          }
        }
        const cookie = headers['Cookie'] || headers['cookie'];
        if (cookie) {
          try {
            avplay.setStreamingProperty('COOKIE', cookie);
          } catch (_e) {
            // ignore
          }
        }
        const headerLines: string[] = [];
        const keys = Object.keys(headers);
        for (let i = 0; i < keys.length; i++) {
          const k = keys[i];
          const kl = k.toLowerCase();
          if (kl === 'user-agent' || kl === 'cookie' || kl === 'range') continue;
          if (headers[k]) headerLines.push(k + ': ' + headers[k]);
        }
        if (headerLines.length > 0) {
          try {
            avplay.setStreamingProperty('CUSTOM_HEADER', headerLines.join('\r\n'));
          } catch (_e) {
            // ignore if firmware rejects CUSTOM_HEADER
          }
        }
      }

      avplay.setDisplayRect(0, 0, 1920, 1080);
      avplay.setDisplayMethod(ASPECT_MODES[this.aspectIdx].avplay);

      avplay.setListener({
        onbufferingstart: function () {
          self.bufferPct = 0;
          if (self.callbacks) {
            self.callbacks.onState('buffering');
            self.callbacks.onProgress(self.currentPosMs, self.durationMs, 0);
          }
        },
        onbufferingprogress: function (percent: unknown) {
          const pct = typeof percent === 'number' ? percent : 0;
          self.bufferPct = pct;
          if (self.callbacks) {
            self.callbacks.onProgress(self.currentPosMs, self.durationMs, pct);
          }
        },
        onbufferingcomplete: function () {
          self.bufferPct = 100;
          if (self.pendingResumeMs > 2000) {
            self.applyPendingResume(avplay);
          }
          if (self.callbacks) {
            self.callbacks.onState(self.isPlaying ? 'playing' : 'paused');
            self.callbacks.onProgress(self.currentPosMs, self.durationMs, 100);
          }
        },
        oncurrentplaytime: function (ms: unknown) {
          if (typeof ms === 'number' && ms >= 0) {
            if (self.pendingResumeMs > 2000 && ms > 0) {
              self.applyPendingResume(avplay);
              return;
            }
            self.currentPosMs = ms;
            if (self.callbacks) {
              self.callbacks.onProgress(self.currentPosMs, self.durationMs, self.bufferPct);
            }
          }
        },
        onstreamcompleted: function () {
          self.isPlaying = false;
          if (self.callbacks) {
            self.callbacks.onState('ended');
          }
        },
        onerror: function (err: unknown) {
          self.isPlaying = false;
          if (self.callbacks) {
            self.callbacks.onState(
              'error',
              'TV decoder could not play this stream (' + String(err || 'AVPlay error') + '). Try another source.'
            );
          }
        },
        onsubtitlechange: function (_dur: unknown, text: unknown) {
          if (self.callbacks) {
            self.callbacks.onEmbeddedSubtitleText(typeof text === 'string' ? text : '');
          }
        },
      });

      avplay.prepareAsync(
        function () {
          try {
            self.durationMs = Math.max(0, avplay.getDuration() || 0);
            self.readAvPlayTracks(avplay);
            avplay.play();
            self.isPlaying = true;
            self.bufferPct = 100;
            if (self.pendingResumeMs > 2000) {
              // Seek safely right after play begins on Tizen 5.5
              window.setTimeout(function () {
                if (self.isOpen && self.pendingResumeMs > 2000) {
                  self.applyPendingResume(avplay);
                }
              }, 350);
            }
            if (self.callbacks) {
              self.callbacks.onState('playing');
              self.callbacks.onProgress(self.currentPosMs, self.durationMs, 100);
            }
          } catch (e) {
            if (self.callbacks) {
              self.callbacks.onState('error', e instanceof Error ? e.message : 'Unable to start playback');
            }
          }
        },
        function (err: unknown) {
          if (self.callbacks) {
            self.callbacks.onState(
              'error',
              'Failed to prepare stream (' + String(err || 'network or codec error') + '). Try another source.'
            );
          }
        }
      );
    } catch (e) {
      if (this.callbacks) {
        this.callbacks.onState('error', e instanceof Error ? e.message : 'AVPlay open failed');
      }
    }
  }

  private readAvPlayTracks(avplay: AvPlayApi): void {
    try {
      const total = avplay.getTotalTrackInfo() || [];
      const audio: PlayerAudioTrack[] = [];
      const subs: PlayerSubtitleTrack[] = [];
      for (let i = 0; i < total.length; i++) {
        const t = total[i];
        const info = parseExtraInfo(t.extra_info);
        const idx = typeof t.index === 'number' ? t.index : i;
        if (t.type === 'AUDIO') {
          audio.push({
            index: idx,
            language: info.language || 'UND',
            label: info.label || 'Audio #' + (audio.length + 1),
          });
        } else if (t.type === 'TEXT') {
          subs.push({
            index: idx,
            language: info.language || 'UND',
            label: info.label || 'Track #' + (subs.length + 1),
          });
        }
      }
      if (this.callbacks) {
        this.callbacks.onTracksChanged(audio, subs);
      }
    } catch (_e) {
      // ignore track query errors
    }
  }

  private startHtmlFallback(url: string, resumeMs: number): void {
    this.isAvPlay = false;
    const video = document.getElementById('html-player') as HTMLVideoElement | null;
    if (!video) {
      if (this.callbacks) this.callbacks.onState('error', 'No video element found');
      return;
    }
    this.htmlVideo = video;
    video.style.display = 'block';
    video.style.objectFit = ASPECT_MODES[this.aspectIdx].cssFit;
    video.src = url;
    const self = this;

    video.onloadedmetadata = function () {
      self.durationMs = Math.round((video.duration || 0) * 1000);
      if (resumeMs > 2000 && (self.durationMs === 0 || resumeMs < self.durationMs - 5000)) {
        video.currentTime = resumeMs / 1000;
      }
    };
    video.onplaying = function () {
      self.isPlaying = true;
      if (self.callbacks) self.callbacks.onState('playing');
    };
    video.onpause = function () {
      self.isPlaying = false;
      if (self.callbacks) self.callbacks.onState('paused');
    };
    video.onwaiting = function () {
      if (self.callbacks) self.callbacks.onState('buffering');
    };
    video.onended = function () {
      self.isPlaying = false;
      if (self.callbacks) self.callbacks.onState('ended');
    };
    video.onerror = function () {
      if (self.callbacks) {
        self.callbacks.onState(
          'error',
          'Browser preview cannot decode this container/codec (works on TV AVPlay hardware). Try another stream.'
        );
      }
    };

    video.play().catch(function () {
      // ignore autoplay restriction
    });

    this.pollTimer = window.setInterval(function () {
      if (!self.htmlVideo || !self.callbacks) return;
      self.currentPosMs = Math.round((self.htmlVideo.currentTime || 0) * 1000);
      self.durationMs = Math.round((self.htmlVideo.duration || 0) * 1000);
      self.callbacks.onProgress(self.currentPosMs, self.durationMs, 100);
    }, 250);
  }

  public cycleAspectMode(): string {
    this.aspectIdx = (this.aspectIdx + 1) % ASPECT_MODES.length;
    const mode = ASPECT_MODES[this.aspectIdx];
    if (this.isAvPlay) {
      const avplay = getAvPlay();
      if (avplay && this.isOpen) {
        try {
          avplay.setDisplayMethod(mode.avplay);
        } catch (_e) {
          // ignore
        }
      }
    } else if (this.htmlVideo) {
      this.htmlVideo.style.objectFit = mode.cssFit;
    }
    return mode.label;
  }

  public togglePlayPause(): boolean {
    if (this.isAvPlay) {
      const avplay = getAvPlay();
      if (!avplay || !this.isOpen) return false;
      try {
        if (this.isPlaying) {
          avplay.pause();
          this.isPlaying = false;
          if (this.callbacks) this.callbacks.onState('paused');
        } else {
          avplay.play();
          this.isPlaying = true;
          if (this.callbacks) this.callbacks.onState('playing');
        }
      } catch (_e) {
        return this.isPlaying;
      }
      return this.isPlaying;
    } else if (this.htmlVideo) {
      if (this.htmlVideo.paused) {
        this.htmlVideo.play().catch(function () {});
        this.isPlaying = true;
      } else {
        this.htmlVideo.pause();
        this.isPlaying = false;
      }
      return this.isPlaying;
    }
    return false;
  }

  public setPlaying(play: boolean): void {
    if (play !== this.isPlaying) {
      this.togglePlayPause();
    }
  }

  public seekBy(deltaMs: number): void {
    const target = Math.max(0, this.currentPosMs + deltaMs);
    this.seekTo(target);
  }

  public seekTo(targetMs: number): void {
    const clamped =
      this.durationMs > 0 ? Math.max(0, Math.min(this.durationMs - 1000, targetMs)) : Math.max(0, targetMs);
    this.currentPosMs = clamped;
    if (this.isAvPlay) {
      const avplay = getAvPlay();
      if (avplay && this.isOpen) {
        try {
          avplay.seekTo(clamped);
        } catch (_e) {
          // ignore
        }
      }
    } else if (this.htmlVideo) {
      this.htmlVideo.currentTime = clamped / 1000;
    }
    if (this.callbacks) {
      this.callbacks.onProgress(this.currentPosMs, this.durationMs, this.bufferPct);
    }
  }

  public selectAudioTrack(index: number): void {
    if (!this.isAvPlay) return;
    const avplay = getAvPlay();
    if (avplay && this.isOpen) {
      try {
        avplay.setSelectTrack('AUDIO', index);
      } catch (_e) {
        // ignore
      }
    }
  }

  public selectEmbeddedSubtitle(index: number | null): void {
    if (!this.isAvPlay) return;
    const avplay = getAvPlay();
    if (!avplay || !this.isOpen) return;
    try {
      if (avplay.setSilentSubtitle) {
        avplay.setSilentSubtitle(index === null);
      }
      if (index !== null) {
        avplay.setSelectTrack('TEXT', index);
      }
    } catch (_e) {
      // ignore
    }
  }

  public getPositionMs(): number {
    return this.currentPosMs;
  }

  public getDurationMs(): number {
    return this.durationMs;
  }

  public stop(): void {
    if (this.pollTimer !== null) {
      window.clearInterval(this.pollTimer);
      this.pollTimer = null;
    }
    this.pendingResumeMs = 0;
    const avplay = getAvPlay();
    if (this.isAvPlay && avplay && this.isOpen) {
      try {
        avplay.stop();
      } catch (_e) {
        // ignore
      }
      try {
        avplay.close();
      } catch (_e) {
        // ignore
      }
    }
    if (this.htmlVideo) {
      this.htmlVideo.pause();
      this.htmlVideo.removeAttribute('src');
      this.htmlVideo.load();
      this.htmlVideo.style.display = 'none';
      this.htmlVideo = null;
    }
    this.isAvPlay = false;
    this.isOpen = false;
    this.isPlaying = false;
    document.body.classList.remove('video-active');
  }
}
