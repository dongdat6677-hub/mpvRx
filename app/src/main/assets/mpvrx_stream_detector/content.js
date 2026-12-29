(() => {
  "use strict";

  const sent = new Set();
  const MAX_ITEMS = 150;

  function classify(rawUrl) {
    try {
      const url = new URL(rawUrl, document.baseURI);
      if (url.protocol !== "http:" && url.protocol !== "https:") return null;
      if (url.hostname.endsWith(".googlevideo.com")) return null;

      const path = url.pathname.toLowerCase();
      if (/\.(m3u8|m3u)$/.test(path)) return "HLS";
      if (/\.mpd$/.test(path)) return "DASH";
      if (/\.(mp4|m4v|webm|mkv|mov|flv|avi|wmv|3gp|ogv)$/.test(path)) return "PROGRESSIVE";
      if (/\.(mp3|m4a|aac|flac|ogg|opus|wav)$/.test(path)) return "AUDIO";

      const format = url.searchParams.get("format")?.toLowerCase();
      if (format && /^(mp4|webm|m3u8|mpd)$/.test(format)) {
        return format === "m3u8" ? "HLS" :
          format === "mpd" ? "DASH" : "PROGRESSIVE";
      }

      return null;
    } catch (_) {
      return null;
    }
  }

  function send(message) {
    try {
      browser.runtime.sendNativeMessage("browser", message).catch(() => {});
    } catch (_) {}
  }

  // For addresses seen only in the page, not on the network.
  function headersFor(url) {
    const headers = {
      Referer: location.href,
      "User-Agent": navigator.userAgent,
      "Accept-Language": navigator.languages.join(","),
    };
    try {
      if (new URL(url).origin === location.origin && document.cookie) headers.Cookie = document.cookie;
    } catch (_) {}
    return headers;
  }

  // Vietnamese subtitle tracks declared by the page, even when not switched on.
  function scanSubtitleTracks() {
    document.querySelectorAll("track[src]").forEach((track) => {
      const vietnamese = /^vi/i.test(track.srclang) ||
        /ti[eế]ng\s*vi[eệ]t|vietnam|vietsub/i.test(track.label);
      if (!vietnamese || !/^https?:/.test(track.src) || sent.has(track.src)) return;
      sent.add(track.src);
      send({ type: "subtitle_found", url: track.src, label: track.label || "" });
    });
  }

  function report(rawUrl, knownType) {
    let url;
    try { url = new URL(rawUrl, document.baseURI).href; } catch (_) { return; }
    const type = knownType || classify(url);
    if (!type || !/^https?:/.test(url) || sent.has(url) || sent.size >= MAX_ITEMS) return;

    sent.add(url);
    send({
      type: "media_found",
      url,
      mediaType: type,
      headers: headersFor(url),
      pageTitle: document.title || ""
    });
  }

  function scanVideoElements() {
    document.querySelectorAll("video, audio, source").forEach((element) => {
      const kind = element.closest("audio") ? "AUDIO" : "PROGRESSIVE";
      // A media element's source is media even without a file extension.
      [element.currentSrc, element.src, element.getAttribute("data-src")].forEach((src) => {
        if (src && /^(https?:|\/)/.test(src)) report(src, classify(src) || kind);
      });
    });
  }

  // Addresses written into the page: meta tags, data attributes, player configuration scripts.
  const scanned = new WeakSet();
  const EMBEDDED = /(?:https?:)?\/\/[^"'\\\s<>]+?\.(?:m3u8|mpd|mp4|webm)(?:\?[^"'\\\s<>]*)?(?=["'\\\s<>]|$)/gi;

  function scanPageSource() {
    scanSubtitleTracks();
    document.querySelectorAll('meta[property^="og:video"], meta[name="twitter:player:stream"]')
      .forEach((meta) => report(meta.content));
    document.querySelectorAll("[data-video-url], [data-video-src], [data-hls], [data-mp4], a[href]")
      .forEach((element) => {
        ["data-video-url", "data-video-src", "data-hls", "data-mp4", "href"].forEach((name) => {
          const value = element.getAttribute(name);
          if (value && classify(value)) report(value);
        });
      });
    document.querySelectorAll("script:not([src])").forEach((script) => {
      if (scanned.has(script) || !script.textContent) return;
      scanned.add(script);
      const text = script.textContent.slice(0, 500000)
        .replace(/\\u002[fF]/g, "/").replace(/\\u0026/g, "&").replace(/\\\//g, "/");
      (text.match(EMBEDDED) || []).slice(0, 20).forEach((url) => report(url));
    });
  }

  function scanResources() {
    performance.getEntriesByType("resource").forEach((entry) => {
      report(entry.name);
    });
    scanVideoElements();
  }

  // The top frame relays what the background script sees on the network.
  function connect() {
    if (window !== window.top) return;
    try {
      const port = browser.runtime.connect({ name: "top" });
      port.onMessage.addListener((message) => {
        send({ ...message, pageTitle: document.title || "" });
      });
    } catch (_) {}
  }
  connect();
  window.addEventListener("pageshow", (event) => { if (event.persisted) connect(); });
  document.addEventListener("DOMContentLoaded", scanPageSource);
  window.addEventListener("load", scanPageSource);
  setInterval(scanPageSource, 4000);

  document.addEventListener("loadedmetadata", scanVideoElements, true);
  document.addEventListener("play", scanVideoElements, true);

  const mutationObserver = new MutationObserver(scanVideoElements);
  mutationObserver.observe(document, {
    childList: true,
    subtree: true,
    attributes: true,
    attributeFilter: ["src"]
  });

  scanResources();
  setInterval(scanResources, 2000);
})();
