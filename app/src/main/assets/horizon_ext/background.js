/* global browser */
"use strict";

(() => {
  const NATIVE_APP_ID = "horizon";
  const STATS_FLUSH_INTERVAL_MS = 1500;
  const MAX_REDIRECT_UNWRAP_HOPS = 3;

  const VALID_MODES = new Set([
    "ULTRA_CONSERVATIVE",
    "DEFERRED",
    "BALANCED",
    "FULL",
  ]);

  const MODE_PROFILES = {
    ULTRA_CONSERVATIVE: { width: 360, quality: 50, ytThumb: "mqdefault.jpg" },
    DEFERRED: { width: 480, quality: 58, ytThumb: "mqdefault.jpg" },
    BALANCED: { width: 720, quality: 65, ytThumb: "hqdefault.jpg" },
  };

  // Default runtime config; overridden by storage and live native messages.
  let config = {
    mode: "BALANCED",
    cdnDownscale: true,
    zeroByteFonts: true,
    blockTelemetry: true,
    audioFirst: false,
    forceLazyMedia: true,
  };

  // Cumulative session stats flushed to native Kotlin layer every 1.5s.
  const stats = {
    bytesSaved: 0,
    requestsBlocked: 0,
    cdnRewrites: 0,
    fontBytesSaved: 0,
  };
  let statsDirty = false;
  let flushTimer = null;

  // Pending rewritten image metadata keyed by requestId for Content-Length delta estimation.
  const pendingRewrites = new Map();
  const MAX_PENDING_REWRITES = 512;

  // Conservative byte estimates when Content-Length is absent on blocked/rewritten resources.
  const ESTIMATED_BYTES = {
    blockedScript: 48 * 1024,
    blockedOther: 8 * 1024,
    blockedFont: 42 * 1024,
    cdnRewriteFallback: 65 * 1024,
  };

  // NEVER block anti-bot, auth, or payment hosts.
  const PROTECTED_HOST_PATTERNS = [
    /(?:^|\.)challenges\.cloudflare\.com$/i,
    /akamai/i,
    /datadome/i,
    /perimeterx/i,
    /(?:^|\.)stripe\.com$/i,
    /(?:^|\.)razorpay\.com$/i,
    /(?:^|\.)accounts\.google\.com$/i,
    /(?:^|\.)hcaptcha\.com$/i,
    /(?:^|\.)recaptcha\.net$/i,
  ];

  // Heavy telemetry, session-replay, and ad hosts.
  const BLOCKED_HOSTS = [
    "doubleclick.net",
    "googlesyndication.com",
    "google-analytics.com",
    "googletagmanager.com",
    "connect.facebook.net",
    "static.hotjar.com",
    "script.hotjar.com",
    "edge.fullstory.com",
    "rs.fullstory.com",
    "clarity.ms",
    "contentsquare.net",
    "cdn.heapanalytics.com",
    "cdn.mxpnl.com",
    "outbrain.com",
    "taboola.com",
    "scorecardresearch.com",
    "quantserve.com",
    "criteo.com",
    "pubmatic.com",
    "rubiconproject.com",
    "adnxs.com",
    "posthog.com",
    "analytics.tiktok.com",
    "static.ads-twitter.com",
    "bat.bing.com",
    "cdn.segment.com",
    "api.segment.io",
    "js-agent.newrelic.com",
    "bam.nr-data.net",
    "cdn.amplitude.com",
    "api.amplitude.com",
    "snap.licdn.com",
    "px.ads.linkedin.com",
  ];

  // Safe no-op JS shims so blocked analytics/replay scripts do not throw TypeError.
  const NOOP_SHIM_SOURCE =
    "(()=>{var n=function(){},o={capture:n,identify:n,reset:n,init:n,on:n,setUserVars:n,consent:n};" +
    "window.ga=window.ga||n;window.gtag=window.gtag||n;window.dataLayer=window.dataLayer||[];" +
    "window.FS=window.FS||o;window.hj=window.hj||n;window.clarity=window.clarity||n;" +
    "window.posthog=window.posthog||o;})();";
  const NOOP_SHIM_DATA_URL =
    "data:application/javascript;charset=utf-8," +
    encodeURIComponent(NOOP_SHIM_SOURCE);

  const REPLAY_ANALYTICS_HINT_RE =
    /(?:google-analytics|googletagmanager|hotjar|fullstory|clarity\.ms|posthog|contentsquare|heapanalytics|mxpnl|segment|amplitude|newrelic|facebook\.net)/i;

  // Image skip pattern: preserve logos, icons, charts, diagrams, captchas, screenshots, svgs, avatars.
  const IMAGE_SKIP_RE =
    /(?:logo|icon|chart|diagram|captcha|screenshot|svg|avatar)/i;

  // Font extension & icon-font preservation patterns.
  const FONT_EXT_RE = /\.(?:woff2?|ttf|otf)(?:$|[?#])/i;
  const ICON_FONT_RE =
    /(?:icon|fa-|material|glyph|symbol|emoji|icomoon|lucide)/i;

  // 32 tracking query parameters to strip on main_frame navigations.
  const TRACKING_PARAMS = new Set([
    "utm_source",
    "utm_medium",
    "utm_campaign",
    "utm_term",
    "utm_content",
    "utm_id",
    "utm_name",
    "utm_reader",
    "fbclid",
    "gclid",
    "gclsrc",
    "dclid",
    "msclkid",
    "twclid",
    "ttclid",
    "li_fat_id",
    "yclid",
    "mc_cid",
    "mc_eid",
    "igshid",
    "igsh",
    "si",
    "spm",
    "ref_src",
    "ref_url",
    "_hsenc",
    "_hsmi",
    "hsctatracking",
    "mkt_tok",
    "vero_id",
    "oly_anon_id",
    "oly_enc_id",
  ]);

  // Never strip tracking params if any protected auth/signed parameter is present.
  const PROTECTED_QUERY_PARAMS = new Set([
    "signature",
    "x-amz-signature",
    "x-goog-signature",
    "policy",
    "code",
    "state",
    "token",
    "redirect_uri",
  ]);

  // Known redirect wrapper rules for multi-hop unwrap.
  const REDIRECT_WRAPPERS = [
    { host: /(?:^|\.)google\.[a-z.]+$/i, path: /^\/url$/i, params: ["q", "url"] },
    { host: /^(?:l|lm)\.facebook\.com$/i, path: /^\/l\.php$/i, params: ["u"] },
    { host: /^out\.reddit\.com$/i, path: /^\/?$/, params: ["url"] },
    {
      host: /(?:^|\.)safelinks\.protection\.outlook\.com$/i,
      path: /.*/,
      params: ["url"],
    },
    { host: /(?:^|\.)youtube\.com$/i, path: /^\/redirect$/i, params: ["q"] },
    {
      host: /(?:^|\.)linkedin\.com$/i,
      path: /^\/redir\/redirect$/i,
      params: ["url"],
    },
  ];

  // Native messaging port management.
  let nativePort = null;
  let reconnectTimer = null;

  function applyConfig(next) {
    if (!next || typeof next !== "object") return;
    const updated = { ...config };
    if (typeof next.mode === "string" && VALID_MODES.has(next.mode)) {
      updated.mode = next.mode;
    }
    for (const key of [
      "cdnDownscale",
      "zeroByteFonts",
      "blockTelemetry",
      "audioFirst",
      "forceLazyMedia",
    ]) {
      if (typeof next[key] === "boolean") {
        updated[key] = next[key];
      }
    }
    config = updated;
    if (browser.storage && browser.storage.local) {
      browser.storage.local.set({ horizonConfig: config }).catch(() => {});
    }
  }

  function flushStats() {
    if (!statsDirty || !nativePort) return;
    const payload = {
      type: "stats",
      bytesSaved: Math.round(stats.bytesSaved),
      requestsBlocked: stats.requestsBlocked,
      cdnRewrites: stats.cdnRewrites,
      fontBytesSaved: Math.round(stats.fontBytesSaved),
    };
    try {
      nativePort.postMessage(payload);
      statsDirty = false;
    } catch (_err) {
      // Port closed; reconnect handler will recover.
    }
  }

  function scheduleFlush() {
    statsDirty = true;
    if (flushTimer === null) {
      flushTimer = setTimeout(() => {
        flushTimer = null;
        flushStats();
      }, STATS_FLUSH_INTERVAL_MS);
    }
  }

  function connectNative() {
    if (reconnectTimer !== null) {
      clearTimeout(reconnectTimer);
      reconnectTimer = null;
    }
    try {
      nativePort = browser.runtime.connectNative(NATIVE_APP_ID);
      nativePort.onMessage.addListener((message) => {
        if (!message || typeof message !== "object") return;
        if ((message.type === "config" || message.type === "configUpdate") && message.config) {
          applyConfig(message.config);
        } else if (message.type === "configUpdate" || message.mode || typeof message.cdnDownscale === "boolean") {
          applyConfig(message);
        } else if (message.type === "getStats") {
          statsDirty = true;
          flushStats();
        }
      });
      nativePort.onDisconnect.addListener(() => {
        nativePort = null;
        reconnectTimer = setTimeout(connectNative, 5000);
      });
      // Request initial config sync if supported.
      try {
        nativePort.postMessage({ type: "ready" });
      } catch (_err) {
        // Ignore if native listener does not expect a ready ping.
      }
    } catch (_err) {
      nativePort = null;
      reconnectTimer = setTimeout(connectNative, 5000);
    }
  }

  // Load persisted config before/alongside native sync.
  if (browser.storage && browser.storage.local) {
    browser.storage.local
      .get("horizonConfig")
      .then((res) => {
        if (res && res.horizonConfig) {
          applyConfig(res.horizonConfig);
        }
      })
      .catch(() => {});
  }

  connectNative();

  // Allow content scripts to query active config or report saved bytes.
  browser.runtime.onMessage.addListener((message, _sender, sendResponse) => {
    if (!message || typeof message !== "object") return false;
    if (message.type === "getConfig") {
      sendResponse({
        config: {
          ...config,
          enabled: config.mode !== "FULL",
          lazyImages: config.forceLazyMedia,
          zeroByteFonts: config.zeroByteFonts && (config.mode === "ULTRA_CONSERVATIVE" || config.mode === "DEFERRED"),
        },
      });
      return false;
    }
    if (message.type === "reportBytesSaved" && typeof message.bytes === "number" && message.bytes > 0) {
      stats.bytesSaved += message.bytes;
      scheduleFlush();
      return false;
    }
    if (message.type === "prefetchCandidates" && Array.isArray(message.urls) && nativePort) {
      try {
        nativePort.postMessage({
          type: "prefetchCandidates",
          urls: message.urls.slice(0, 6),
        });
      } catch (_err) {}
      return false;
    }
    if (message.type === "cachePageSnapshot" && typeof message.url === "string" && typeof message.html === "string" && nativePort) {
      try {
        nativePort.postMessage({
          type: "cachePageSnapshot",
          url: message.url,
          title: typeof message.title === "string" ? message.title : "",
          html: message.html,
        });
      } catch (_err) {}
      return false;
    }
    return false;
  });

  // Helper utilities.
  function safeParseUrl(urlStr) {
    try {
      return new URL(urlStr);
    } catch (_err) {
      return null;
    }
  }

  function isProtectedHost(hostname) {
    for (let i = 0; i < PROTECTED_HOST_PATTERNS.length; i++) {
      if (PROTECTED_HOST_PATTERNS[i].test(hostname)) return true;
    }
    return false;
  }

  function isBlockedHost(hostname) {
    const h = hostname.toLowerCase();
    for (let i = 0; i < BLOCKED_HOSTS.length; i++) {
      const blocked = BLOCKED_HOSTS[i];
      if (h === blocked || h.endsWith("." + blocked)) return true;
    }
    return false;
  }

  function getRegistrableOrigin(urlStr) {
    const parsed = safeParseUrl(urlStr);
    return parsed ? parsed.origin : null;
  }

  function isThirdParty(reqUrl, initiatorUrl) {
    if (!initiatorUrl) return false;
    const reqOrigin = getRegistrableOrigin(reqUrl);
    const initOrigin = getRegistrableOrigin(initiatorUrl);
    if (!reqOrigin || !initOrigin) return false;
    return reqOrigin !== initOrigin;
  }

  function trackPendingRewrite(requestId, url) {
    if (pendingRewrites.size >= MAX_PENDING_REWRITES) {
      const oldestKey = pendingRewrites.keys().next().value;
      if (oldestKey !== undefined) pendingRewrites.delete(oldestKey);
    }
    pendingRewrites.set(requestId, url);
  }

  // Multi-hop redirect unwrap + 32 tracking query param strip.
  function rewriteMainFrameUrl(urlStr) {
    let current = safeParseUrl(urlStr);
    if (!current || (current.protocol !== "http:" && current.protocol !== "https:")) {
      return null;
    }

    let changed = false;

    // 1. Multi-hop redirect unwrap.
    for (let hop = 0; hop < MAX_REDIRECT_UNWRAP_HOPS; hop++) {
      let unwrapped = null;
      for (let i = 0; i < REDIRECT_WRAPPERS.length; i++) {
        const rule = REDIRECT_WRAPPERS[i];
        if (rule.host.test(current.hostname) && rule.path.test(current.pathname)) {
          for (let j = 0; j < rule.params.length; j++) {
            const val = current.searchParams.get(rule.params[j]);
            if (val && /^https?:\/\//i.test(val)) {
              const target = safeParseUrl(val);
              if (target && (target.protocol === "http:" || target.protocol === "https:")) {
                unwrapped = target;
                break;
              }
            }
          }
        }
        if (unwrapped) break;
      }
      if (!unwrapped) break;
      current = unwrapped;
      changed = true;
    }

    // 2. Strip tracking params unless protected auth/signed params exist.
    if (current.search && !isProtectedHost(current.hostname)) {
      let hasProtectedParam = false;
      for (const key of current.searchParams.keys()) {
        if (PROTECTED_QUERY_PARAMS.has(key.toLowerCase())) {
          hasProtectedParam = true;
          break;
        }
      }

      if (!hasProtectedParam) {
        const keysToDelete = [];
        for (const key of current.searchParams.keys()) {
          if (TRACKING_PARAMS.has(key.toLowerCase())) {
            keysToDelete.push(key);
          }
        }
        if (keysToDelete.length > 0) {
          for (let i = 0; i < keysToDelete.length; i++) {
            current.searchParams.delete(keysToDelete[i]);
          }
          changed = true;
        }
      }
    }

    return changed && current.href !== urlStr ? current.href : null;
  }

  // CDN Image Rewriter.
  function rewriteImageUrl(urlStr, mode) {
    const profile = MODE_PROFILES[mode];
    if (!profile) return null;

    if (IMAGE_SKIP_RE.test(urlStr)) return null;

    const parsed = safeParseUrl(urlStr);
    if (!parsed || (parsed.protocol !== "http:" && parsed.protocol !== "https:")) {
      return null;
    }

    const host = parsed.hostname.toLowerCase();
    const path = parsed.pathname;
    const targetW = profile.width;
    const targetQ = profile.quality;
    let rewritten = null;

    // 1. Cloudinary (/image/upload/)
    if (
      host.includes("cloudinary.com") &&
      path.includes("/image/upload/")
    ) {
      const marker = "/image/upload/";
      const idx = path.indexOf(marker);
      const after = path.slice(idx + marker.length);
      const transform = `w_${targetW},dpr_1,q_${targetQ},f_auto`;
      if (!after.startsWith(transform + "/")) {
        const firstSeg = after.split("/")[0] || "";
        const hasTransform =
          /^(?:[a-z]{1,2}_[^/]+)(?:,[a-z]{1,2}_[^/]+)*$/i.test(firstSeg);
        // Avoid upscaling already smaller Cloudinary widths.
        const wMatch = firstSeg.match(/(?:^|,)w_(\d+)(?:,|$)/);
        if (wMatch && Number(wMatch[1]) <= targetW && firstSeg.includes("f_auto")) {
          return null;
        }
        if (hasTransform) {
          const rest = after.slice(firstSeg.length + 1);
          parsed.pathname = path.slice(0, idx + marker.length) + transform + "/" + rest;
        } else {
          parsed.pathname = path.slice(0, idx + marker.length) + transform + "/" + after;
        }
        rewritten = parsed.href;
      }
    }
    // 2. Imgix
    else if (host.endsWith("imgix.net") || host.endsWith("imgix.com")) {
      const curW = Number(parsed.searchParams.get("w") || 0);
      if (!(curW > 0 && curW <= targetW && parsed.searchParams.get("auto"))) {
        parsed.searchParams.set("w", String(targetW));
        parsed.searchParams.set("dpr", "1");
        parsed.searchParams.set("q", String(targetQ));
        parsed.searchParams.set("auto", "format,compress");
        parsed.searchParams.set("fit", "max");
        rewritten = parsed.href;
      }
    }
    // 3. Cloudflare /cdn-cgi/image/
    else if (path.startsWith("/cdn-cgi/image/")) {
      const prefix = "/cdn-cgi/image/";
      const rest = path.slice(prefix.length);
      const slashIdx = rest.indexOf("/");
      if (slashIdx > 0) {
        const curOpts = rest.slice(0, slashIdx);
        const targetOpts = `width=${targetW},dpr=1,quality=${targetQ},format=auto`;
        if (curOpts !== targetOpts) {
          const wMatch = curOpts.match(/(?:^|,)width=(\d+)(?:,|$)/);
          if (!(wMatch && Number(wMatch[1]) <= targetW && curOpts.includes("format=auto"))) {
            parsed.pathname = prefix + targetOpts + rest.slice(slashIdx);
            rewritten = parsed.href;
          }
        }
      }
    }
    // 4. Fastly IO
    else if (
      host.includes("fastly.net") ||
      (parsed.searchParams.has("auto") &&
        (parsed.searchParams.get("auto") || "").includes("webp"))
    ) {
      const curW = Number(parsed.searchParams.get("width") || 0);
      if (!(curW > 0 && curW <= targetW && parsed.searchParams.get("quality"))) {
        parsed.searchParams.set("width", String(targetW));
        parsed.searchParams.set("dpr", "1");
        parsed.searchParams.set("quality", String(targetQ));
        parsed.searchParams.set("auto", "webp");
        rewritten = parsed.href;
      }
    }
    // 5. Shopify
    else if (host === "cdn.shopify.com" || path.includes("/cdn/shop/")) {
      const curW = Number(parsed.searchParams.get("width") || 0);
      if (!(curW > 0 && curW <= targetW && parsed.searchParams.get("format"))) {
        parsed.searchParams.set("width", String(targetW));
        parsed.searchParams.set("format", "webp");
        rewritten = parsed.href;
      }
    }
    // 6. Unsplash (strictly preserve ixid and ixlib)
    else if (host === "images.unsplash.com") {
      const curW = Number(parsed.searchParams.get("w") || 0);
      if (!(curW > 0 && curW <= targetW && parsed.searchParams.get("q"))) {
        const ixid = parsed.searchParams.get("ixid");
        const ixlib = parsed.searchParams.get("ixlib");
        parsed.searchParams.set("w", String(targetW));
        parsed.searchParams.set("dpr", "1");
        parsed.searchParams.set("q", String(targetQ));
        parsed.searchParams.set("auto", "format");
        parsed.searchParams.set("fit", "max");
        if (ixid !== null) parsed.searchParams.set("ixid", ixid);
        if (ixlib !== null) parsed.searchParams.set("ixlib", ixlib);
        rewritten = parsed.href;
      }
    }
    // 7. YouTube thumbnails
    else if (host === "i.ytimg.com" || host === "img.youtube.com") {
      if (/(?:maxresdefault|sddefault)\.jpg$/i.test(path)) {
        parsed.pathname = path.replace(
          /(?:maxresdefault|sddefault)\.jpg$/i,
          profile.ytThumb
        );
        rewritten = parsed.href;
      }
    }
    // 8. Wikimedia thumbnails (<N>px-)
    else if (host === "upload.wikimedia.org") {
      const match = path.match(/\/(\d+)px-([^/]+)$/);
      if (match) {
        const curW = Number(match[1]);
        if (curW > targetW) {
          parsed.pathname = path.replace(
            /\/(\d+)px-([^/]+)$/,
            `/${targetW}px-$2`
          );
          rewritten = parsed.href;
        }
      }
    }

    return rewritten && rewritten !== urlStr ? rewritten : null;
  }

  // 1. webRequest.onBeforeSendHeaders
  browser.webRequest.onBeforeSendHeaders.addListener(
    (details) => {
      const headers = details.requestHeaders || [];
      const reqUrl = details.url;
      const initiator = details.originUrl || details.documentUrl || "";
      const crossOrigin = isThirdParty(reqUrl, initiator);

      let hasSaveData = false;
      let hasDnt = false;
      let hasGpc = false;
      let acceptIdx = -1;
      let refererIdx = -1;

      for (let i = 0; i < headers.length; i++) {
        const name = headers[i].name.toLowerCase();
        if (name === "save-data") {
          hasSaveData = true;
          if (config.mode !== "FULL") headers[i].value = "on";
        } else if (name === "dnt") {
          hasDnt = true;
          headers[i].value = "1";
        } else if (name === "sec-gpc") {
          hasGpc = true;
          headers[i].value = "1";
        } else if (name === "accept") {
          acceptIdx = i;
        } else if (name === "referer") {
          refererIdx = i;
        }
      }

      if (config.mode !== "FULL" && !hasSaveData) {
        headers.push({ name: "Save-Data", value: "on" });
      }
      if (!hasDnt) {
        headers.push({ name: "DNT", value: "1" });
      }
      if (!hasGpc) {
        headers.push({ name: "Sec-GPC", value: "1" });
      }

      // Upgrade Accept header on image requests to prefer modern compact codecs.
      if (details.type === "image") {
        const preferredAccept = "image/jxl,image/avif,image/webp,*/*;q=0.8";
        if (acceptIdx >= 0) {
          headers[acceptIdx].value = preferredAccept;
        } else {
          headers.push({ name: "Accept", value: preferredAccept });
        }
      }

      // Strip cross-origin Referer to origin-only on third-party requests.
      if (crossOrigin && refererIdx >= 0 && headers[refererIdx].value) {
        const refOrigin = getRegistrableOrigin(headers[refererIdx].value);
        if (refOrigin) {
          headers[refererIdx].value = refOrigin + "/";
        }
      }

      return { requestHeaders: headers };
    },
    { urls: ["<all_urls>"] },
    ["blocking", "requestHeaders"]
  );

  // 2. webRequest.onBeforeRequest
  browser.webRequest.onBeforeRequest.addListener(
    (details) => {
      const urlStr = details.url;
      if (!urlStr || (!urlStr.startsWith("http://") && !urlStr.startsWith("https://"))) {
        return {};
      }

      const parsed = safeParseUrl(urlStr);
      if (!parsed) return {};

      // Always protect anti-bot, auth, and payment requests.
      if (isProtectedHost(parsed.hostname)) {
        return {};
      }

      // Multi-hop redirect unwrap + 32 tracking query param strip on main_frame.
      if (details.type === "main_frame") {
        const cleaned = rewriteMainFrameUrl(urlStr);
        if (cleaned) {
          return { redirectUrl: cleaned };
        }
        return {};
      }

      // Telemetry, session-replay & ad blocker.
      if (config.blockTelemetry && isBlockedHost(parsed.hostname)) {
        stats.requestsBlocked += 1;
        if (
          details.type === "script" &&
          REPLAY_ANALYTICS_HINT_RE.test(urlStr)
        ) {
          stats.bytesSaved += ESTIMATED_BYTES.blockedScript;
          scheduleFlush();
          return { redirectUrl: NOOP_SHIM_DATA_URL };
        }
        stats.bytesSaved +=
          details.type === "script"
            ? ESTIMATED_BYTES.blockedScript
            : ESTIMATED_BYTES.blockedOther;
        scheduleFlush();
        return { cancel: true };
      }

      // Zero-byte font blocker (ULTRA_CONSERVATIVE or DEFERRED only).
      if (
        config.zeroByteFonts &&
        (config.mode === "ULTRA_CONSERVATIVE" || config.mode === "DEFERRED") &&
        (details.type === "font" || FONT_EXT_RE.test(urlStr)) &&
        !ICON_FONT_RE.test(urlStr)
      ) {
        stats.requestsBlocked += 1;
        stats.fontBytesSaved += ESTIMATED_BYTES.blockedFont;
        stats.bytesSaved += ESTIMATED_BYTES.blockedFont;
        scheduleFlush();
        return { cancel: true };
      }

      // CDN Image Rewriter.
      if (
        config.cdnDownscale &&
        config.mode !== "FULL" &&
        details.type === "image"
      ) {
        const rewritten = rewriteImageUrl(urlStr, config.mode);
        if (rewritten) {
          stats.cdnRewrites += 1;
          trackPendingRewrite(details.requestId, rewritten);
          scheduleFlush();
          return { redirectUrl: rewritten };
        }
      }

      return {};
    },
    { urls: ["<all_urls>"] },
    ["blocking"]
  );

  // 3. webRequest.onHeadersReceived - estimate saved bytes from Content-Length.
  browser.webRequest.onHeadersReceived.addListener(
    (details) => {
      if (!pendingRewrites.has(details.requestId)) return;
      pendingRewrites.delete(details.requestId);

      let contentLength = 0;
      const headers = details.responseHeaders || [];
      for (let i = 0; i < headers.length; i++) {
        if (headers[i].name.toLowerCase() === "content-length") {
          const parsedLen = parseInt(headers[i].value, 10);
          if (Number.isFinite(parsedLen) && parsedLen > 0) {
            contentLength = parsedLen;
          }
          break;
        }
      }

      // Conservative savings model: if rewritten asset reports Content-Length L,
      // assume unoptimized original was ~2.5x larger (saving ~1.5 * L), else fallback.
      const estimatedSaved =
        contentLength > 0
          ? Math.round(contentLength * 1.5)
          : ESTIMATED_BYTES.cdnRewriteFallback;

      stats.bytesSaved += estimatedSaved;
      scheduleFlush();
    },
    { urls: ["<all_urls>"], types: ["image"] },
    ["responseHeaders"]
  );
})();
