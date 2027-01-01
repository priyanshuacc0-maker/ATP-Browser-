(() => {
  "use strict";

  try {
    if (window.__horizonIdleInjected) return;
    window.__horizonIdleInjected = true;
  } catch (_) {
    return;
  }

  const DEFAULT_CONFIG = Object.freeze({
    enabled: true,
    lazyImages: true,
    mediaGating: true,
    audioFirst: false,
  });

  const config = { ...DEFAULT_CONFIG };
  const extApi =
    typeof browser !== "undefined" && browser && browser.runtime
      ? browser
      : typeof chrome !== "undefined" && chrome && chrome.runtime
        ? chrome
        : null;

  // ---------------------------------------------------------------------------
  // 1. Native Image Deferral
  // ---------------------------------------------------------------------------
  function processImage(img) {
    try {
      if (!img || img.tagName !== "IMG") return;
      if (!config.enabled || !config.lazyImages) return;

      if (!img.hasAttribute("decoding")) {
        img.setAttribute("decoding", "async");
      }

      if (img.hasAttribute("loading")) return;
      const priority = (img.getAttribute("fetchpriority") || "").toLowerCase();
      if (priority === "high") return;

      const vh = window.innerHeight || document.documentElement.clientHeight || 800;
      const rect = img.getBoundingClientRect();
      if (rect && rect.top > vh * 1.2) {
        img.setAttribute("loading", "lazy");
      }
    } catch (_) {}
  }

  // ---------------------------------------------------------------------------
  // 2. GIF & Hero Video Preload Gating
  // ---------------------------------------------------------------------------
  function isNonEssentialAutoplayMedia(el) {
    try {
      const hasAutoplay = el.hasAttribute("autoplay") || el.autoplay === true;
      if (!hasAutoplay) return false;
      // Preserve media already actively playing with sound and user controls.
      if (el.currentTime > 0 && !el.muted && el.controls) return false;
      return true;
    } catch (_) {
      return false;
    }
  }

  function attachTapToPlayGate(video) {
    try {
      if (!video || video.dataset.horizonGated === "1") return;
      video.dataset.horizonGated = "1";

      const unlock = (ev) => {
        try {
          if (video.dataset.horizonUnlocked === "1") return;
          video.dataset.horizonUnlocked = "1";
          video.removeEventListener("click", unlock, true);
          video.removeEventListener("touchend", unlock, true);
          video.setAttribute("preload", "auto");
          video.preload = "auto";
          const p = video.play();
          if (p && typeof p.catch === "function") p.catch(() => {});
          if (ev && ev.type === "click") return;
        } catch (_) {}
      };

      video.addEventListener("click", unlock, true);
      video.addEventListener("touchend", unlock, { capture: true, passive: true });
    } catch (_) {}
  }

  function processMediaElement(el) {
    try {
      if (!el || (el.tagName !== "VIDEO" && el.tagName !== "AUDIO")) return;
      if (!config.enabled) return;

      if (config.mediaGating) {
        const isHeroOrBg =
          el.tagName === "VIDEO" &&
          (el.muted || el.hasAttribute("muted") || el.loop || !el.controls);

        if (isNonEssentialAutoplayMedia(el) || (isHeroOrBg && el.preload !== "none" && el.paused)) {
          el.removeAttribute("autoplay");
          el.autoplay = false;
          if (!el.dataset.horizonUnlocked) {
            el.setAttribute("preload", "none");
            el.preload = "none";
            if (!el.paused) {
              try {
                el.pause();
              } catch (_) {}
            }
            if (el.tagName === "VIDEO") {
              attachTapToPlayGate(el);
            }
          }
        }
      }

      if (config.audioFirst && el.tagName === "VIDEO") {
        attachAudioOnlyPill(el);
      }
    } catch (_) {}
  }

  // ---------------------------------------------------------------------------
  // 3. Static-Scene Audio-First Detector (opt-in via config.audioFirst)
  // ---------------------------------------------------------------------------
  function attachAudioOnlyPill(video) {
    try {
      if (!video || video.dataset.horizonAudioPill === "1") return;
      const rect = video.getBoundingClientRect();
      const isLarge = (rect.width >= 240 && rect.height >= 140) || video.controls;
      if (!isLarge) return;

      const parent = video.parentElement;
      if (!parent) return;

      video.dataset.horizonAudioPill = "1";

      try {
        const cs = window.getComputedStyle(parent);
        if (cs && cs.position === "static") {
          parent.style.position = "relative";
        }
      } catch (_) {}

      const pill = document.createElement("button");
      pill.type = "button";
      pill.textContent = "Audio Only";
      pill.setAttribute("data-horizon-audio-pill", "1");
      pill.setAttribute("aria-pressed", "false");
      pill.style.cssText = [
        "position:absolute",
        "top:8px",
        "right:8px",
        "z-index:2147483640",
        "padding:4px 10px",
        "border-radius:999px",
        "border:1px solid rgba(255,255,255,0.28)",
        "background:rgba(15,23,42,0.78)",
        "color:#f8fafc",
        "font:600 11px/1.2 Roboto,sans-serif",
        "cursor:pointer",
        "backdrop-filter:blur(6px)",
        "box-shadow:0 2px 8px rgba(0,0,0,0.3)",
        "transition:background 0.15s ease,opacity 0.15s ease",
      ].join(";");

      let audioOnlyActive = false;
      const prevOpacity = video.style.opacity || "";
      const prevFilter = video.style.filter || "";

      pill.addEventListener("click", (ev) => {
        try {
          ev.stopPropagation();
          ev.preventDefault();
          audioOnlyActive = !audioOnlyActive;
          pill.setAttribute("aria-pressed", audioOnlyActive ? "true" : "false");
          if (audioOnlyActive) {
            video.style.filter = "brightness(0)";
            video.style.opacity = "0.08";
            pill.textContent = "Show Video";
            pill.style.background = "rgba(16,185,129,0.88)";
            video.muted = false;
          } else {
            video.style.filter = prevFilter;
            video.style.opacity = prevOpacity;
            pill.textContent = "Audio Only";
            pill.style.background = "rgba(15,23,42,0.78)";
          }
        } catch (_) {}
      });

      parent.appendChild(pill);
    } catch (_) {}
  }

  function scanRoot(root) {
    try {
      const scope = root && root.querySelectorAll ? root : document;
      if (scope.tagName === "IMG") {
        processImage(scope);
      } else if (scope.tagName === "VIDEO" || scope.tagName === "AUDIO") {
        processMediaElement(scope);
      }
      const imgs = scope.querySelectorAll("img");
      for (let i = 0; i < imgs.length; i++) processImage(imgs[i]);
      const media = scope.querySelectorAll("video, audio");
      for (let i = 0; i < media.length; i++) processMediaElement(media[i]);
    } catch (_) {}
  }

  // Throttled MutationObserver for dynamically added media
  let observerTimer = null;
  const pendingNodes = new Set();

  function scheduleFlush() {
    if (observerTimer !== null) return;
    observerTimer = setTimeout(() => {
      observerTimer = null;
      const nodes = Array.from(pendingNodes);
      pendingNodes.clear();
      for (const n of nodes) {
        if (n && n.nodeType === 1) scanRoot(n);
      }
    }, 250);
  }

  function startObserver() {
    try {
      if (typeof MutationObserver === "undefined" || !document.documentElement) return;
      const obs = new MutationObserver((mutations) => {
        for (let i = 0; i < mutations.length; i++) {
          const added = mutations[i].addedNodes;
          for (let j = 0; j < added.length; j++) {
            const node = added[j];
            if (node && node.nodeType === 1) {
              pendingNodes.add(node);
            }
          }
        }
        if (pendingNodes.size > 0) scheduleFlush();
      });
      obs.observe(document.documentElement, { childList: true, subtree: true });
    } catch (_) {}
  }

  // ---------------------------------------------------------------------------
  // 4. Clean Reader Extraction Handler (zero external libs)
  // ---------------------------------------------------------------------------
  const NEGATIVE_HINT_RE =
    /\b(nav|navigation|footer|header|sidebar|comment|comments|menu|ad|ads|advert|promo|modal|cookie|consent|share|social|related|recommend|breadcrumb|popup|banner|subscribe|newsletter)\b/i;
  const POSITIVE_HINT_RE =
    /\b(article|main|content|entry|post|story|body|text|prose|blog|news)\b/i;

  function getMetaContent(selector) {
    try {
      const el = document.querySelector(selector);
      return el ? (el.getAttribute("content") || el.textContent || "").trim() : "";
    } catch (_) {
      return "";
    }
  }

  function extractTitle() {
    const og = getMetaContent('meta[property="og:title"]');
    if (og) return og;
    const h1 = document.querySelector("article h1, main h1, h1");
    if (h1 && h1.textContent.trim()) return h1.textContent.trim();
    return (document.title || "").trim();
  }

  function extractByline() {
    const meta =
      getMetaContent('meta[name="author"]') ||
      getMetaContent('meta[property="article:author"]');
    if (meta && meta.length <= 120) return meta;
    const el = document.querySelector(
      '[rel="author"], [itemprop="author"], .author, .byline, .post-author'
    );
    if (el) {
      const txt = (el.textContent || "").replace(/\s+/g, " ").trim();
      if (txt && txt.length <= 120) return txt;
    }
    return "";
  }

  function scoreContainer(el) {
    try {
      const tag = el.tagName.toLowerCase();
      const idClass = `${el.id || ""} ${typeof el.className === "string" ? el.className : ""}`;
      if (NEGATIVE_HINT_RE.test(idClass) && tag !== "article" && tag !== "main") {
        return -50;
      }

      const paras = el.querySelectorAll("p");
      if (paras.length === 0) return 0;

      let textLen = 0;
      let commaCount = 0;
      let linkLen = 0;

      for (let i = 0; i < paras.length; i++) {
        const pText = (paras[i].textContent || "").trim();
        if (pText.length < 20) continue;
        textLen += pText.length;
        commaCount += (pText.match(/,/g) || []).length;
        const links = paras[i].querySelectorAll("a");
        for (let j = 0; j < links.length; j++) {
          linkLen += (links[j].textContent || "").length;
        }
      }

      if (textLen < 80) return 0;

      let score = textLen / 20 + commaCount * 1.5;
      const linkDensity = textLen > 0 ? linkLen / textLen : 1;
      score *= Math.max(0.1, 1 - linkDensity);

      if (tag === "article") score += 40;
      else if (tag === "main" || el.getAttribute("role") === "main") score += 25;
      if (POSITIVE_HINT_RE.test(idClass)) score += 15;
      if (NEGATIVE_HINT_RE.test(idClass)) score -= 25;

      return score;
    } catch (_) {
      return 0;
    }
  }

  function extractReader() {
    const title = extractTitle();
    const byline = extractByline();
    const url = window.location.href;

    let bestEl = null;
    let bestScore = 0;

    try {
      const candidates = document.querySelectorAll(
        'article, main, [role="main"], section, div'
      );
      for (let i = 0; i < candidates.length; i++) {
        const el = candidates[i];
        const s = scoreContainer(el);
        if (s > bestScore) {
          bestScore = s;
          bestEl = el;
        }
      }
    } catch (_) {}

    const root = bestEl || document.body || document.documentElement;
    const paragraphs = [];
    const seenP = new Set();

    try {
      const pNodes = root.querySelectorAll("p");
      for (let i = 0; i < pNodes.length; i++) {
        const text = (pNodes[i].textContent || "").replace(/\s+/g, " ").trim();
        if (text.length < 25 || seenP.has(text)) continue;
        seenP.add(text);
        paragraphs.push(text);
      }
    } catch (_) {}

    const images = [];
    const seenImg = new Set();

    try {
      const imgNodes = root.querySelectorAll("img");
      for (let i = 0; i < imgNodes.length && images.length < 20; i++) {
        const img = imgNodes[i];
        const rawSrc = img.currentSrc || img.getAttribute("src") || "";
        if (!rawSrc || /^data:/i.test(rawSrc) || /\.svg(\?|$)/i.test(rawSrc)) continue;
        const w = img.naturalWidth || img.width || 0;
        const h = img.naturalHeight || img.height || 0;
        if ((w > 0 && w < 120) || (h > 0 && h < 80)) continue;
        let absUrl = rawSrc;
        try {
          absUrl = new URL(rawSrc, url).href;
        } catch (_) {}
        if (!seenImg.has(absUrl)) {
          seenImg.add(absUrl);
          images.push(absUrl);
        }
      }
    } catch (_) {}

    return { title, byline, paragraphs, images, url };
  }

  try {
    if (extApi && extApi.runtime && extApi.runtime.onMessage) {
      extApi.runtime.onMessage.addListener((message, _sender, sendResponse) => {
        try {
          if (message && message.type === "extractReader") {
            const payload = extractReader();
            if (typeof sendResponse === "function") {
              sendResponse(payload);
            }
            return Promise.resolve(payload);
          }
        } catch (_) {}
        return undefined;
      });
    }
  } catch (_) {}

  // ---------------------------------------------------------------------------
  // 5. Predictive Link Harvester & Instant Snapshot Emitter (Path A)
  // ---------------------------------------------------------------------------
  let lastHarvestUrl = "";
  let harvestTimer = null;

  function collectPredictiveLinks() {
    try {
      const anchors = document.querySelectorAll("article a[href], main a[href], a[href]");
      const ranked = [];
      const seen = new Set();
      const curOrigin = window.location.origin;
      const curHref = window.location.href.split("#")[0];

      for (let i = 0; i < anchors.length && ranked.length < 6; i++) {
        const a = anchors[i];
        const rawHref = a.getAttribute("href") || "";
        if (!rawHref || rawHref.startsWith("#") || /^(mailto|tel|javascript):/i.test(rawHref)) continue;
        let abs = "";
        try {
          abs = new URL(rawHref, window.location.href).href.split("#")[0];
        } catch (_) {
          continue;
        }
        if (!abs.startsWith("http") || abs === curHref || seen.has(abs)) continue;
        if (/(login|logout|signin|signup|auth|checkout|pay|cart)/i.test(abs)) continue;
        const text = (a.textContent || "").trim();
        if (text.length < 4 && !a.closest("article, main")) continue;
        seen.add(abs);
        // Prefer same-origin article links first
        if (abs.startsWith(curOrigin)) {
          ranked.unshift(abs);
        } else {
          ranked.push(abs);
        }
      }
      return ranked.slice(0, 5);
    } catch (_) {
      return [];
    }
  }

  function schedulePredictiveHarvest() {
    if (harvestTimer !== null) clearTimeout(harvestTimer);
    harvestTimer = setTimeout(() => {
      harvestTimer = null;
      try {
        if (!config.enabled || document.hidden) return;
        const pageUrl = window.location.href;
        if (!pageUrl || !pageUrl.startsWith("http") || pageUrl === lastHarvestUrl) return;
        lastHarvestUrl = pageUrl;

        const links = collectPredictiveLinks();
        if (links.length > 0 && extApi && extApi.runtime && extApi.runtime.sendMessage) {
          extApi.runtime.sendMessage({
            type: "prefetchCandidates",
            urls: links,
          }).catch(() => {});
        }

        // Capture lightweight text/HTML genome snapshot for instant repeat loads
        const rootEl = document.querySelector("article, main") || document.body;
        const htmlSnippet = rootEl ? rootEl.innerHTML : "";
        if (htmlSnippet && htmlSnippet.length >= 256 && htmlSnippet.length <= 450000) {
          if (extApi && extApi.runtime && extApi.runtime.sendMessage) {
            extApi.runtime.sendMessage({
              type: "cachePageSnapshot",
              url: pageUrl,
              title: document.title || "",
              html: htmlSnippet,
            }).catch(() => {});
          }
        }
      } catch (_) {}
    }, 1800);
  }

  // ---------------------------------------------------------------------------
  // Init + Soft Config Load
  // ---------------------------------------------------------------------------
  function applyRemoteConfig(remote) {
    if (!remote || typeof remote !== "object") return;
    const next = remote.config && typeof remote.config === 'object' ? remote.config : remote;
      Object.assign(config, next);
    if (config.enabled) {
      scanRoot(document);
    }
  }

  scanRoot(document);
  startObserver();
  schedulePredictiveHarvest();

  try {
    if (extApi && extApi.runtime && typeof extApi.runtime.sendMessage === "function") {
      const maybePromise = extApi.runtime.sendMessage({ type: "getConfig" });
      if (maybePromise && typeof maybePromise.then === "function") {
        maybePromise.then(applyRemoteConfig).catch(() => {});
      }
    }
  } catch (_) {}
})();
