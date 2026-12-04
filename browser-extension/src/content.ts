/**
 * VideoTranscript Content Script (Chrome / Edge / Firefox)
 * Recognizes Bilibili (BV / av / WatchLater / Medialist) & YouTube (watch / shorts / live)
 * video pages (including SPA route transitions) and only reads metadata upon explicit user action.
 */
import { detectVideoFromUrl } from "../../packages/shared-core/src/url.ts";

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
  const ref = detectVideoFromUrl(location.href);
  if (!ref) return null;
  if (ref.platform === "BILIBILI") {
    const h1 = document.querySelector("h1.video-title, .video-title, h1[title]");
    const title = (h1?.textContent || document.title.replace(/_哔哩哔哩.*$/, "")).trim() || ref.videoId;
    return { ...ref, title };
  }
  const h1 = document.querySelector(
    "h1.ytd-watch-metadata yt-formatted-string, h1.ytd-watch-metadata, ytd-reel-video-renderer[is-active] h2.title, #title h1",
  );
  const title = (h1?.textContent || document.title.replace(/\s*-\s*YouTube$/, "")).trim() || ref.videoId;
  return { ...ref, title };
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
