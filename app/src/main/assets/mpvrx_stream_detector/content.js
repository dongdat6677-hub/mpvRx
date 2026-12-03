(() => {
  "use strict";

  const sent = new Set();
  const MAX_ITEMS = 150;

  function classify(rawUrl) {
    try {
      const url = new URL(rawUrl, document.baseURI);
      if (url.protocol !== "http:" && url.protocol !== "https:") return null;

      const path = url.pathname.toLowerCase();

      if (/\.m3u8$/.test(path)) return "HLS";
      if (/\.mpd$/.test(path)) return "DASH";
      if (/\.(mp4|m4v|webm|mkv|mov|flv|avi)$/.test(path)) {
        return "PROGRESSIVE";
      }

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

  function report(rawUrl) {
    const type = classify(rawUrl);
    if (!type || sent.has(rawUrl) || sent.size >= MAX_ITEMS) return;

    sent.add(rawUrl);

    try {
      browser.runtime.sendNativeMessage("browser", {
        type: "media_found",
        url: rawUrl,
        mediaType: type,
        pageUrl: location.href,
        pageTitle: document.title || ""
      }).catch(() => {});
    } catch (_) {}
  }

  function scanVideoElements() {
    document.querySelectorAll("video, audio, source").forEach((element) => {
      if (element.currentSrc) report(element.currentSrc);
      if (element.src) report(element.src);

      const parent = element.closest("video, audio");
      if (parent && parent.currentSrc) report(parent.currentSrc);
    });
  }

  function scanResources() {
    performance.getEntriesByType("resource").forEach((entry) => {
      report(entry.name);
    });
    scanVideoElements();
  }

  try {
    const observer = new PerformanceObserver((list) => {
      list.getEntries().forEach((entry) => report(entry.name));
    });
    observer.observe({ type: "resource", buffered: true });
  } catch (_) {}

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
