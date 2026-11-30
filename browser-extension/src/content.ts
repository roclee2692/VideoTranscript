/**
 * VideoTranscript Content Script (Chrome / Edge / Firefox)
 * Recognizes Bilibili & YouTube video pages (including SPA route transitions) and only reads
 * metadata upon explicit user action. Adapted from CommentMiner `extension/content.js`.
 */
const extApi: typeof chrome =
  typeof (globalThis as { browser?: typeof chrome }).browser !== "undefined"
    ? (globalThis as unknown as { browser: typeof chrome }).browser
    : chrome;

export interface DetectedPageVideo {
  platform: "BILIBILI" | "YOUTUBE";
  videoId: string;
  pageNumber: number;
  title: string;
  url: string;
}

function detectCurrentVideo(): DetectedPageVideo | null {
  const href = location.href;
  if (href.includes("bilibili.com/video/")) {
    const bv = href.match(/(BV[A-Za-z0-9]{10,12})/)?.[1];
    if (!bv) return null;
    const p = Number(new URL(href).searchParams.get("p") ?? "1") || 1;
    const h1 = document.querySelector("h1.video-title, .video-title, h1[title]");
    const title = (h1?.textContent || document.title.replace(/_哔哩哔哩.*$/, "")).trim();
    return {
      platform: "BILIBILI",
      videoId: bv,
      pageNumber: p,
      title,
      url: p > 1 ? `https://www.bilibili.com/video/${bv}?p=${p}` : `https://www.bilibili.com/video/${bv}`,
    };
  }
  if (href.includes("youtube.com/watch")) {
    const v = new URL(href).searchParams.get("v");
    if (!v || !/^[A-Za-z0-9_-]{11}$/.test(v)) return null;
    const h1 = document.querySelector("h1.ytd-watch-metadata yt-formatted-string, h1.ytd-watch-metadata");
    const title = (h1?.textContent || document.title.replace(/\s*-\s*YouTube$/, "")).trim();
    return {
      platform: "YOUTUBE",
      videoId: v,
      pageNumber: 1,
      title,
      url: `https://www.youtube.com/watch?v=${v}`,
    };
  }
  return null;
}

extApi.runtime.onMessage.addListener((message, _sender, sendResponse) => {
  if (message?.action === "getCurrentVideo") {
    sendResponse(detectCurrentVideo());
    return true;
  }
  if (message?.action === "seekVideo" && typeof message.seconds === "number") {
    const videoEl = document.querySelector("video");
    if (videoEl) {
      videoEl.currentTime = Math.max(0, message.seconds);
      videoEl.play?.().catch(() => {});
      sendResponse({ ok: true });
    } else {
      sendResponse({ ok: false });
    }
    return true;
  }
  return false;
});
