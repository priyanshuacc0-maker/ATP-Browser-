(() => {
  "use strict";

  try {
    if (window.__horizonStartInjected) return;
    window.__horizonStartInjected = true;
  } catch (_) {
    return;
  }

  const DEFAULT_CONFIG = Object.freeze({
    enabled: true,
    zeroByteFonts: true,
    apiSingleflight: true,
    pollingBackoff: true,
    hlsCaps: true,
    audioFirst: false,
    mediaGating: true,
    lazyImages: true,
  });

  const config = { ...DEFAULT_CONFIG };
  const extApi =
    typeof browser !== "undefined" && browser && browser.runtime
      ? browser
      : typeof chrome !== "undefined" && chrome && chrome.runtime
        ? chrome
        : null;

  // ---------------------------------------------------------------------------
  // 1. Zero-Byte Metric-Compatible System Font Substitution (Top 25 Fonts)
  // ---------------------------------------------------------------------------
  const FONT_STYLE_ID = "horizon-font-metrics";

  // Metric overrides tuned to minimize CLS against Android system stacks:
  // Roboto (sans), Noto Serif (serif), Noto Sans Mono (mono).
  // Icon fonts (Material Icons, Font Awesome, Glyphicons, etc.) are never touched.
  const FONT_MAP = [
    // Sans-serif -> Roboto
    { family: "Inter", stack: 'local("Roboto"), local("Roboto Regular"), local("Roboto-Regular"), local("sans-serif")', sizeAdjust: "100%", ascent: "96.8%", descent: "24.1%", lineGap: "0%" },
    { family: "Roboto", stack: 'local("Roboto"), local("Roboto Regular"), local("Roboto-Regular"), local("sans-serif")', sizeAdjust: "100%", ascent: "92.8%", descent: "24.4%", lineGap: "0%" },
    { family: "Open Sans", stack: 'local("Roboto"), local("Roboto Regular"), local("Roboto-Regular"), local("sans-serif")', sizeAdjust: "105%", ascent: "101.8%", descent: "27.9%", lineGap: "0%" },
    { family: "Lato", stack: 'local("Roboto"), local("Roboto Regular"), local("Roboto-Regular"), local("sans-serif")', sizeAdjust: "97%", ascent: "98.7%", descent: "21.3%", lineGap: "0%" },
    { family: "Montserrat", stack: 'local("Roboto"), local("Roboto Regular"), local("Roboto-Regular"), local("sans-serif")', sizeAdjust: "110%", ascent: "96.8%", descent: "25.1%", lineGap: "0%" },
    { family: "Poppins", stack: 'local("Roboto"), local("Roboto Regular"), local("Roboto-Regular"), local("sans-serif")', sizeAdjust: "108%", ascent: "105%", descent: "35%", lineGap: "10%" },
    { family: "Nunito", stack: 'local("Roboto"), local("Roboto Regular"), local("Roboto-Regular"), local("sans-serif")', sizeAdjust: "101%", ascent: "101.1%", descent: "35.3%", lineGap: "0%" },
    { family: "Raleway", stack: 'local("Roboto"), local("Roboto Regular"), local("Roboto-Regular"), local("sans-serif")', sizeAdjust: "102%", ascent: "94%", descent: "23.4%", lineGap: "0%" },
    { family: "Source Sans 3", stack: 'local("Roboto"), local("Roboto Regular"), local("Roboto-Regular"), local("sans-serif")', sizeAdjust: "94%", ascent: "102.4%", descent: "40.4%", lineGap: "0%" },
    { family: "Source Sans Pro", stack: 'local("Roboto"), local("Roboto Regular"), local("Roboto-Regular"), local("sans-serif")', sizeAdjust: "94%", ascent: "101.6%", descent: "29.3%", lineGap: "0%" },
    { family: "Work Sans", stack: 'local("Roboto"), local("Roboto Regular"), local("Roboto-Regular"), local("sans-serif")', sizeAdjust: "106%", ascent: "93%", descent: "24.3%", lineGap: "0%" },
    { family: "DM Sans", stack: 'local("Roboto"), local("Roboto Regular"), local("Roboto-Regular"), local("sans-serif")', sizeAdjust: "103%", ascent: "99.2%", descent: "31%", lineGap: "0%" },
    { family: "Plus Jakarta Sans", stack: 'local("Roboto"), local("Roboto Regular"), local("Roboto-Regular"), local("sans-serif")', sizeAdjust: "104%", ascent: "98.2%", descent: "27.8%", lineGap: "0%" },
    { family: "Manrope", stack: 'local("Roboto"), local("Roboto Regular"), local("Roboto-Regular"), local("sans-serif")', sizeAdjust: "103%", ascent: "106.6%", descent: "30%", lineGap: "0%" },
    { family: "Outfit", stack: 'local("Roboto"), local("Roboto Regular"), local("Roboto-Regular"), local("sans-serif")', sizeAdjust: "101%", ascent: "100%", descent: "26%", lineGap: "0%" },
    { family: "Rubik", stack: 'local("Roboto"), local("Roboto Regular"), local("Roboto-Regular"), local("sans-serif")', sizeAdjust: "103%", ascent: "93.5%", descent: "25%", lineGap: "0%" },
    { family: "Ubuntu", stack: 'local("Roboto"), local("Roboto Regular"), local("Roboto-Regular"), local("sans-serif")', sizeAdjust: "99%", ascent: "93.2%", descent: "18.9%", lineGap: "0%" },
    { family: "Noto Sans", stack: 'local("Roboto"), local("Noto Sans"), local("sans-serif")', sizeAdjust: "101%", ascent: "106.9%", descent: "29.3%", lineGap: "0%" },
    { family: "Noto Sans Devanagari", stack: 'local("Noto Sans Devanagari"), local("NotoSansDevanagari-Regular"), local("Lohit Devanagari"), local("Roboto")', sizeAdjust: "100%", ascent: "106.9%", descent: "39.4%", lineGap: "0%" },
    // Serif -> Noto Serif
    { family: "Merriweather", stack: 'local("Noto Serif"), local("NotoSerif-Regular"), local("Droid Serif"), local("serif")', sizeAdjust: "104%", ascent: "98.4%", descent: "27.3%", lineGap: "0%" },
    { family: "Playfair Display", stack: 'local("Noto Serif"), local("NotoSerif-Regular"), local("Droid Serif"), local("serif")', sizeAdjust: "98%", ascent: "108.2%", descent: "25.1%", lineGap: "0%" },
    { family: "Lora", stack: 'local("Noto Serif"), local("NotoSerif-Regular"), local("Droid Serif"), local("serif")', sizeAdjust: "100%", ascent: "100.6%", descent: "27.4%", lineGap: "0%" },
    { family: "PT Serif", stack: 'local("Noto Serif"), local("NotoSerif-Regular"), local("Droid Serif"), local("serif")', sizeAdjust: "99%", ascent: "103.9%", descent: "28.6%", lineGap: "0%" },
    // Monospace -> Noto Sans Mono
    { family: "Fira Code", stack: 'local("Noto Sans Mono"), local("NotoSansMono-Regular"), local("Droid Sans Mono"), local("monospace")', sizeAdjust: "100%", ascent: "93.5%", descent: "26.5%", lineGap: "0%" },
    { family: "JetBrains Mono", stack: 'local("Noto Sans Mono"), local("NotoSansMono-Regular"), local("Droid Sans Mono"), local("monospace")', sizeAdjust: "100%", ascent: "102%", descent: "30%", lineGap: "0%" },
  ];

  function buildFontMetricsCss() {
    const rules = FONT_MAP.map(
      (f) =>
        `@font-face{font-family:"${f.family}";font-style:normal;font-weight:100 900;font-display:swap;src:${f.stack};size-adjust:${f.sizeAdjust};ascent-override:${f.ascent};descent-override:${f.descent};line-gap-override:${f.lineGap};}` +
        `@font-face{font-family:"${f.family}";font-style:italic;font-weight:100 900;font-display:swap;src:${f.stack};size-adjust:${f.sizeAdjust};ascent-override:${f.ascent};descent-override:${f.descent};line-gap-override:${f.lineGap};}`
    );
    return rules.join("\n");
  }

  function injectFontMetrics() {
    try {
      if (!config.enabled || !config.zeroByteFonts) {
        removeFontMetrics();
        return;
      }
      if (document.getElementById(FONT_STYLE_ID)) return;
      const target = document.head || document.documentElement;
      if (!target) {
        document.addEventListener("DOMContentLoaded", injectFontMetrics, { once: true });
        return;
      }
      const style = document.createElement("style");
      style.id = FONT_STYLE_ID;
      style.setAttribute("data-horizon", "font-metrics");
      style.textContent = buildFontMetricsCss();
      target.appendChild(style);
    } catch (_) {}
  }

  function removeFontMetrics() {
    try {
      const existing = document.getElementById(FONT_STYLE_ID);
      if (existing && existing.parentNode) {
        existing.parentNode.removeChild(existing);
      }
    } catch (_) {}
  }

  // Apply immediately at document_start to eliminate font-fetch CLS.
  injectFontMetrics();

  // ---------------------------------------------------------------------------
  // 2. API Singleflight GET Coalescing + Background Polling Backoff
  // ---------------------------------------------------------------------------
  const EXCLUDED_URL_RE =
    /\/(auth|login|logout|token|oauth|pay|payment|checkout|billing|ws|websocket|socket\.io|sse|stream)(\/|\?|$)/i;
  const EXCLUDED_SCHEME_RE = /^(ws|wss|data|blob|chrome-extension|moz-extension|about|javascript):/i;
  const POLL_REPEAT_WINDOW_MS = 60000;
  const POLL_BASE_BACKOFF_MS = 15000;
  const POLL_MAX_BACKOFF_MS = 60000;

  const inFlightGets = new Map();
  const pollTracker = new Map();
  const pendingFlushers = new Set();

  function resolveUrlString(input) {
    try {
      if (typeof input === "string") {
        return new URL(input, window.location.href).href;
      }
      if (input && typeof input.url === "string") {
        return new URL(input.url, window.location.href).href;
      }
      if (input && typeof URL !== "undefined" && input instanceof URL) {
        return input.href;
      }
    } catch (_) {}
    return "";
  }

  function getRequestMethod(input, init) {
    try {
      if (init && init.method) return String(init.method).toUpperCase();
      if (input && input.method) return String(input.method).toUpperCase();
    } catch (_) {}
    return "GET";
  }

  function isSafeGetUrl(urlStr) {
    if (!urlStr) return false;
    if (EXCLUDED_SCHEME_RE.test(urlStr)) return false;
    if (EXCLUDED_URL_RE.test(urlStr)) return false;
    return true;
  }

  function buildFlightKey(urlStr, input, init) {
    const credentials =
      (init && init.credentials) || (input && input.credentials) || "same-origin";
    let accept = "";
    try {
      const h = (init && init.headers) || (input && input.headers);
      if (h) {
        if (typeof Headers !== "undefined" && h instanceof Headers) {
          accept = h.get("accept") || "";
        } else if (Array.isArray(h)) {
          const found = h.find((pair) => pair && String(pair[0]).toLowerCase() === "accept");
          if (found) accept = String(found[1]);
        } else if (typeof h === "object") {
          for (const k of Object.keys(h)) {
            if (k.toLowerCase() === "accept") {
              accept = String(h[k]);
              break;
            }
          }
        }
      }
    } catch (_) {}
    return `GET|${credentials}|${accept}|${urlStr}`;
  }

  function flushBackgroundPolls() {
    if (pendingFlushers.size === 0) return;
    const tasks = Array.from(pendingFlushers);
    pendingFlushers.clear();
    for (const flush of tasks) {
      try {
        flush();
      } catch (_) {}
    }
  }

  try {
    document.addEventListener(
      "visibilitychange",
      () => {
        if (!document.hidden) {
          flushBackgroundPolls();
        }
      },
      { passive: true }
    );
  } catch (_) {}

  function waitWithVisibilityFlush(delayMs) {
    return new Promise((resolve) => {
      let settled = false;
      const done = () => {
        if (settled) return;
        settled = true;
        clearTimeout(timer);
        pendingFlushers.delete(done);
        resolve();
      };
      const timer = setTimeout(done, delayMs);
      pendingFlushers.add(done);
    });
  }

  function installFetchHook() {
    try {
      const origFetch = window.fetch;
      if (typeof origFetch !== "function" || origFetch.__horizonWrapped) return;

      const wrappedFetch = function horizonFetch(input, init) {
        try {
          if (!config.enabled || (!config.apiSingleflight && !config.pollingBackoff)) {
            return origFetch.call(this, input, init);
          }

          const method = getRequestMethod(input, init);
          if (method !== "GET") {
            return origFetch.call(this, input, init);
          }

          const urlStr = resolveUrlString(input);
          if (!isSafeGetUrl(urlStr)) {
            return origFetch.call(this, input, init);
          }

          // Respect caller-provided AbortSignal without breaking shared flights.
          const hasSignal = Boolean((init && init.signal) || (input && input.signal));
          const now = Date.now();

          let backoffDelay = 0;
          if (config.pollingBackoff) {
            const entry = pollTracker.get(urlStr);
            if (entry && now - entry.lastAt < POLL_REPEAT_WINDOW_MS) {
              entry.count += 1;
              entry.lastAt = now;
              if (document.hidden && entry.count >= 2) {
                backoffDelay = Math.min(
                  POLL_BASE_BACKOFF_MS * Math.pow(2, entry.count - 2),
                  POLL_MAX_BACKOFF_MS
                );
              }
            } else {
              if (pollTracker.size > 200) {
                const oldestKey = pollTracker.keys().next().value;
                if (oldestKey) pollTracker.delete(oldestKey);
              }
              pollTracker.set(urlStr, { count: 1, lastAt: now });
            }
          }

          const runUpstream = () => {
            if (!config.apiSingleflight || hasSignal) {
              return origFetch.call(this, input, init);
            }
            const key = buildFlightKey(urlStr, input, init);
            const existing = inFlightGets.get(key);
            if (existing) {
              return existing.then((res) => res.clone());
            }
            const flight = origFetch.call(this, input, init).then(
              (res) => res,
              (err) => {
                inFlightGets.delete(key);
                throw err;
              }
            );
            inFlightGets.set(key, flight);
            flight.finally(() => {
              inFlightGets.delete(key);
            });
            return flight.then((res) => res.clone());
          };

          if (backoffDelay > 0) {
            return waitWithVisibilityFlush(backoffDelay).then(runUpstream);
          }
          return runUpstream();
        } catch (_) {
          return origFetch.call(this, input, init);
        }
      };

      wrappedFetch.__horizonWrapped = true;
      window.fetch = wrappedFetch;
    } catch (_) {}
  }

  installFetchHook();

  // ---------------------------------------------------------------------------
  // 3. Adaptive hls.js / Video Config Hook
  // ---------------------------------------------------------------------------
  const HLS_CAPS = Object.freeze({
    maxBufferLength: 10,
    maxBufferSize: 8000000,
    startLevel: 0,
  });

  function wrapHlsConstructor(OriginalHls) {
    if (
      typeof OriginalHls !== "function" ||
      OriginalHls.__horizonWrapped
    ) {
      return OriginalHls;
    }
    try {
      const ProxiedHls = new Proxy(OriginalHls, {
        construct(target, args, newTarget) {
          try {
            if (config.enabled && config.hlsCaps) {
              const userCfg =
                args[0] && typeof args[0] === "object" ? { ...args[0] } : {};
              userCfg.maxBufferLength =
                typeof userCfg.maxBufferLength === "number"
                  ? Math.min(userCfg.maxBufferLength, HLS_CAPS.maxBufferLength)
                  : HLS_CAPS.maxBufferLength;
              userCfg.maxBufferSize =
                typeof userCfg.maxBufferSize === "number"
                  ? Math.min(userCfg.maxBufferSize, HLS_CAPS.maxBufferSize)
                  : HLS_CAPS.maxBufferSize;
              userCfg.startLevel = HLS_CAPS.startLevel;
              return Reflect.construct(target, [userCfg, ...args.slice(1)], newTarget);
            }
          } catch (_) {}
          return Reflect.construct(target, args, newTarget);
        },
        get(target, prop, receiver) {
          if (prop === "__horizonWrapped") return true;
          return Reflect.get(target, prop, receiver);
        },
      });
      return ProxiedHls;
    } catch (_) {
      return OriginalHls;
    }
  }

  function installHlsHook() {
    try {
      let currentHls = window.Hls ? wrapHlsConstructor(window.Hls) : undefined;
      const desc = Object.getOwnPropertyDescriptor(window, "Hls");
      if (desc && desc.configurable === false) {
        if (window.Hls) {
          window.Hls = wrapHlsConstructor(window.Hls);
        }
        return;
      }
      Object.defineProperty(window, "Hls", {
        configurable: true,
        enumerable: true,
        get() {
          return currentHls;
        },
        set(val) {
          currentHls = val ? wrapHlsConstructor(val) : val;
        },
      });
    } catch (_) {}
  }

  installHlsHook();

  // ---------------------------------------------------------------------------
  // Soft Config Fetch from Background Service Worker
  // ---------------------------------------------------------------------------
  function applyRemoteConfig(remote) {
    if (!remote || typeof remote !== "object") return;
    const next = remote.config && typeof remote.config === 'object' ? remote.config : remote;
      Object.assign(config, next);
    if (!config.enabled || !config.zeroByteFonts) {
      removeFontMetrics();
    } else {
      injectFontMetrics();
    }
  }

  try {
    if (extApi && extApi.runtime && typeof extApi.runtime.sendMessage === "function") {
      const maybePromise = extApi.runtime.sendMessage({ type: "getConfig" });
      if (maybePromise && typeof maybePromise.then === "function") {
        maybePromise.then(applyRemoteConfig).catch(() => {});
      }
    }
  } catch (_) {}
})();
