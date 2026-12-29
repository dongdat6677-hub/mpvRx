// Watches every network request (all frames, workers, service workers) for media.
"use strict";

// Everything the page sent is replayed, except what only fits that one request.
const SKIP = ["host", "connection", "content-length", "content-type", "range", "if-range",
  "if-modified-since", "if-none-match", "accept-encoding", "te", "priority",
  "cache-control", "pragma", "upgrade-insecure-requests"];
const requestHeaders = new Map(); // requestId -> headers to replay in the player
const ports = new Set();          // one port per top frame
let waiting = [];                 // streams found before their page had a port
const ALL = { urls: ["http://*/*", "https://*/*"] };

function extensionType(path) {
  if (/\.(m3u8|m3u)$/.test(path)) return "HLS";
  if (/\.mpd$/.test(path)) return "DASH";
  if (/\.(mp4|m4v|webm|mkv|mov|flv|avi|wmv|3gp|ogv)$/.test(path)) return "PROGRESSIVE";
  if (/\.(mp3|m4a|aac|flac|ogg|opus|wav)$/.test(path)) return "AUDIO";
  return null;
}

function classify(rawUrl, contentType) {
  let url;
  try { url = new URL(rawUrl); } catch (_) { return null; }
  const path = url.pathname.toLowerCase();
  const type = (contentType || "").split(";")[0].trim().toLowerCase();

  // Single segments of an adaptive stream are useless on their own; so are YouTube chunks
  // (the app resolves YouTube pages itself).
  if (/\.(ts|m4s|cmfv|cmfa)$/.test(path)) return null;
  if (type === "video/mp2t" || type === "video/iso.segment") return null;
  if (url.hostname.endsWith(".googlevideo.com")) return null;

  if (/mpegurl/.test(type)) return "HLS";
  if (type === "application/dash+xml") return "DASH";
  if (type.startsWith("video/")) return "PROGRESSIVE";
  if (type.startsWith("audio/")) return "AUDIO";
  if (/^(text\/html|image\/|font\/|text\/css)/.test(type) || /javascript|json/.test(type)) return null;

  const byPath = extensionType(path);
  if (byPath) return byPath;
  for (const key of ["format", "type", "ext", "mime"]) {
    const value = (url.searchParams.get(key) || "").toLowerCase().replace(/^(video|audio)\//, "");
    const found = value && extensionType("." + value);
    if (found) return found;
  }
  return null;
}

function headerValue(headers, name) {
  const found = (headers || []).find((h) => h.name.toLowerCase() === name);
  return found ? found.value || "" : "";
}

function totalSize(headers) {
  const range = /\/(\d+)\s*$/.exec(headerValue(headers, "content-range"));
  return Number(range ? range[1] : headerValue(headers, "content-length")) || 0;
}

function originOf(url) {
  try { return new URL(url).origin; } catch (_) { return ""; }
}

// The tab id is the reliable match; some requests have none, so fall back to the site
// of the top page the request came from.
function belongsTo(port, target) {
  const tab = port.sender.tab;
  if (tab && target.tabId >= 0) return tab.id === target.tabId;
  return !!target.origin && originOf(port.sender.url) === target.origin;
}

function deliver(target, message) {
  let sent = false;
  ports.forEach((port) => {
    if (!belongsTo(port, target)) return;
    try { port.postMessage(message); sent = true; } catch (_) { ports.delete(port); }
  });
  if (!sent) {
    waiting.push({ target, message });
    if (waiting.length > 100) waiting.shift();
  }
}

function topUrl(details) {
  const ancestors = details.frameAncestors;
  if (ancestors && ancestors.length) return ancestors[ancestors.length - 1].url;
  return details.documentUrl || details.originUrl || details.url;
}

function report(details, url, mediaType, size) {
  deliver({ tabId: details.tabId, origin: originOf(topUrl(details)) }, {
    type: "media_found",
    url,
    mediaType,
    size: size || 0,
    headers: requestHeaders.get(details.requestId) || {},
  });
}

// ---- Vietnamese subtitles ----
const SUBTITLE_PATH = /\.(vtt|srt|ass|ssa)$/i;
const VI_NAME = /(^|[^a-z])(vi|vie|vi[-_]vn|vn|vietnamese|vietsub)([^a-z]|$)/i;
const VI_LABEL = /ti[eế]ng\s*vi[eệ]t|vietnam|vietsub|^\s*(vi|vie|vi-vn)\s*$/i;
const VI_LETTERS = /[ăđơưạảấầẩẫậắằẳẵặẹẻẽếềểễệỉịọỏốồổỗộớờởỡợụủứừửữựỳỵỷỹ]/gi;

function reportSubtitle(details, url, label) {
  deliver({ tabId: details.tabId, origin: originOf(topUrl(details)) }, {
    type: "subtitle_found", url, label: label || "",
  });
}

// Preview thumbnails also use .vtt, and HLS subtitle segments are useless one by one.
function isRealSubtitle(url, text) {
  if (/thumb|sprite|storyboard|preview/i.test(url)) return false;
  return !/#xywh=|\.(jpg|jpeg|png|webp)\b|X-TIMESTAMP-MAP/i.test(text);
}

function subtitleBody(details, text) {
  if (!isRealSubtitle(details.url, text)) return;
  const letters = (text.normalize("NFC").match(VI_LETTERS) || []).length;
  if (letters >= 15) reportSubtitle(details, details.url, "");
}

// Subtitle lists in player JSON: {"file": "...vtt", "label": "Tiếng Việt"}
function subtitlesInJson(details, node, depth) {
  if (!node || typeof node !== "object" || depth > 8) return;
  const values = Object.values(node).filter((v) => typeof v === "string");
  const link = values.find((v) => /\.(vtt|srt|ass|ssa)(\?|$)/i.test(v));
  if (link) {
    const label = values.find((v) => v !== link && VI_LABEL.test(v));
    let url;
    try { url = new URL(link, details.url); } catch (_) { url = null; }
    if (url && /^https?:$/.test(url.protocol) && (label || VI_NAME.test(url.pathname))) {
      reportSubtitle(details, url.href, label);
    }
  }
  Object.values(node).slice(0, 500).forEach((child) => subtitlesInJson(details, child, depth + 1));
}

// Manifests served under a disguised name or content type.
function sniffText(details, text) {
  const start = text.replace(/^\uFEFF/, "").trimStart();
  if (start.startsWith("#EXTM3U")) return report(details, details.url, "HLS");
  if (/^(<\?xml[^>]*>\s*)?(<!--[\s\S]*?-->\s*)*<MPD[\s>]/.test(start)) {
    return report(details, details.url, "DASH");
  }
  // Player APIs usually answer with JSON that holds the real addresses.
  if (start.startsWith("{") || start.startsWith("[")) {
    try { subtitlesInJson(details, JSON.parse(start), 0); } catch (_) {}
    const found = start.replace(/\\u0026/gi, "&").replace(/\\\//g, "/")
      .match(/https?:\/\/[^"'\\\s<>]+?\.(?:m3u8|mpd|mp4)(?:\?[^"'\\\s<>]*)?(?=["'\\\s<>]|$)/gi);
    (found || []).slice(0, 10).forEach((url) => {
      const type = classify(url, "");
      if (type) report(details, url, type);
    });
  }
}

function sniffBody(details, inspect) {
  let filter;
  try {
    filter = browser.webRequest.filterResponseData(details.requestId);
  } catch (_) {
    return;
  }
  const headers = requestHeaders.get(details.requestId);
  const decoder = new TextDecoder();
  let text = "";
  filter.ondata = (event) => {
    // Always pass the data on unchanged before looking at it.
    filter.write(event.data);
    if (text.length < 262144) text += decoder.decode(event.data, { stream: true });
  };
  filter.onstop = () => {
    filter.close();
    if (headers) requestHeaders.set(details.requestId, headers);
    try { inspect(details, text); } finally { requestHeaders.delete(details.requestId); }
  };
  filter.onerror = () => {};
}

// A new page: drop what was still waiting for the previous one.
browser.webRequest.onBeforeRequest.addListener(
  (details) => {
    const origin = originOf(details.url);
    waiting = waiting.filter(({ target }) =>
      details.tabId >= 0 ? target.tabId !== details.tabId : target.origin !== origin);
  },
  { urls: ALL.urls, types: ["main_frame"] },
);

browser.webRequest.onSendHeaders.addListener(
  (details) => {
    const headers = {};
    (details.requestHeaders || []).forEach((header) => {
      const name = header.name.toLowerCase();
      if (!SKIP.includes(name)) {
        headers[name.replace(/(^|-)[a-z]/g, (c) => c.toUpperCase())] = header.value;
      }
    });
    requestHeaders.set(details.requestId, headers);
    if (requestHeaders.size > 500) requestHeaders.delete(requestHeaders.keys().next().value);
  },
  ALL,
  ["requestHeaders"],
);

browser.webRequest.onHeadersReceived.addListener(
  (details) => {
    if (details.statusCode < 200 || details.statusCode >= 300) return {};
    const contentType = headerValue(details.responseHeaders, "content-type");
    const type = classify(details.url, contentType);
    let path = "";
    try { path = new URL(details.url).pathname; } catch (_) {}
    const subtitle = /text\/vtt|subrip/i.test(contentType) || SUBTITLE_PATH.test(path);
    if (subtitle) {
      if (totalSize(details.responseHeaders) < 2000000) sniffBody(details, subtitleBody);
    } else if (type) {
      const size = totalSize(details.responseHeaders);
      // Tiny files are previews, beeps and adverts.
      const tiny = (type === "PROGRESSIVE" || type === "AUDIO") && size > 0 && size < 200000;
      if (!tiny) report(details, details.url, type, size);
    } else if (
      details.type === "xmlhttprequest" &&
      details.statusCode === 200 &&
      /^($|text\/plain|application\/(json|octet-stream|xml|x-www-form)|text\/(xml|json)|binary\/)/i
        .test(contentType) &&
      totalSize(details.responseHeaders) < 2000000
    ) {
      sniffBody(details, sniffText);
    }
    return {};
  },
  { urls: ALL.urls, types: ["xmlhttprequest", "media", "other", "object", "main_frame", "sub_frame"] },
  ["blocking", "responseHeaders"],
);

browser.runtime.onConnect.addListener((port) => {
  ports.add(port);
  port.onDisconnect.addListener(() => ports.delete(port));
  const pending = waiting;
  waiting = [];
  pending.forEach(({ target, message }) => {
    if (belongsTo(port, target)) port.postMessage(message);
    else waiting.push({ target, message });
  });
});
