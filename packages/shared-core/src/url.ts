export interface DetectedVideoRef {
  platform: "BILIBILI" | "YOUTUBE";
  videoId: string;
  pageNumber: number;
  url: string;
}

/**
 * Parses Bilibili and YouTube video URLs across standard watch pages, Shorts, Live,
 * youtu.be short links, Bilibili BV/av pages, and Bilibili WatchLater/Medialist pages.
 * Pure, safe (never throws), and shared by both the content script and extension panel.
 */
export function detectVideoFromUrl(rawUrl: string): DetectedVideoRef | null {
  if (!rawUrl || typeof rawUrl !== "string") return null;
  let parsed: URL;
  try {
    parsed = new URL(rawUrl.trim());
  } catch {
    return null;
  }

  const host = parsed.hostname.toLowerCase().replace(/\.+$/, "");
  const path = parsed.pathname;

  if (host === "bilibili.com" || host.endsWith(".bilibili.com")) {
    const rawPage = Number(parsed.searchParams.get("p") ?? "1");
    const pageNumber = Number.isFinite(rawPage) && rawPage >= 1 ? Math.floor(rawPage) : 1;

    // 1. Standard /video/BV... or /video/av...
    if (path.includes("/video/")) {
      const bv = path.match(/(BV[A-Za-z0-9]{10,12})/)?.[1];
      if (bv) {
        return {
          platform: "BILIBILI",
          videoId: bv,
          pageNumber,
          url: pageNumber > 1 ? `https://www.bilibili.com/video/${bv}?p=${pageNumber}` : `https://www.bilibili.com/video/${bv}`,
        };
      }
      const av = path.match(/(?:^|\/)av(\d+)(?:\/|$)/i)?.[1];
      if (av && Number(av) > 0) {
        const avId = `av${av}`;
        return {
          platform: "BILIBILI",
          videoId: avId,
          pageNumber,
          url: pageNumber > 1 ? `https://www.bilibili.com/video/${avId}?p=${pageNumber}` : `https://www.bilibili.com/video/${avId}`,
        };
      }
    }

    // 2. WatchLater / Medialist playback pages: /list/watchlater?bvid=BV... or /list/ml...?bvid=BV...
    if (path.startsWith("/list/")) {
      const bvidParam = parsed.searchParams.get("bvid")?.trim();
      const bv = bvidParam?.match(/^(BV[A-Za-z0-9]{10,12})$/)?.[1];
      if (bv) {
        return {
          platform: "BILIBILI",
          videoId: bv,
          pageNumber,
          url: pageNumber > 1 ? `https://www.bilibili.com/video/${bv}?p=${pageNumber}` : `https://www.bilibili.com/video/${bv}`,
        };
      }
      const aidParam = parsed.searchParams.get("aid")?.trim();
      if (aidParam && /^\d+$/.test(aidParam) && Number(aidParam) > 0) {
        const avId = `av${aidParam}`;
        return {
          platform: "BILIBILI",
          videoId: avId,
          pageNumber,
          url: pageNumber > 1 ? `https://www.bilibili.com/video/${avId}?p=${pageNumber}` : `https://www.bilibili.com/video/${avId}`,
        };
      }
    }
    return null;
  }

  if (host === "youtube.com" || host.endsWith(".youtube.com")) {
    let vid: string | null = null;
    if (path === "/watch" || path.startsWith("/watch/")) {
      vid = parsed.searchParams.get("v");
    } else {
      const m = path.match(/^\/(?:shorts|live|embed)\/([A-Za-z0-9_-]{11})(?:\/|$)/);
      if (m) vid = m[1];
    }
    if (vid && /^[A-Za-z0-9_-]{11}$/.test(vid)) {
      return {
        platform: "YOUTUBE",
        videoId: vid,
        pageNumber: 1,
        url: `https://www.youtube.com/watch?v=${vid}`,
      };
    }
    return null;
  }

  if (host === "youtu.be" || host.endsWith(".youtu.be")) {
    const vid = path.replace(/^\/+/, "").split("/")[0];
    if (vid && /^[A-Za-z0-9_-]{11}$/.test(vid)) {
      return {
        platform: "YOUTUBE",
        videoId: vid,
        pageNumber: 1,
        url: `https://www.youtube.com/watch?v=${vid}`,
      };
    }
  }

  return null;
}
