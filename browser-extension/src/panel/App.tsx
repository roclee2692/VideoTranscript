import React, { useCallback, useEffect, useMemo, useRef, useState } from "react";
import {
  BUILT_IN_TEMPLATES,
  VideoTranscriptDexieDB,
  composeMultiVideoMaterial,
  composeSingleVideoMaterial,
  deleteCollectionKeepVideos,
  deriveRecordStatus,
  detectVideoFromUrl,
  estimateTokens,
  exportTransferBundle,
  formatClock,
  importTransferBundle,
  isLoopbackBaseUrl,
  runOptionalLlmChat,
  testOptionalLlmConnection,
  type LibraryCollection,
  type VideoRecord,
} from "@shared/index.ts";

const db = new VideoTranscriptDexieDB("VideoTranscriptExtensionDB");
const hasBrowserPromiseApi = typeof (globalThis as { browser?: typeof chrome }).browser !== "undefined";
const extApi: typeof chrome = hasBrowserPromiseApi
  ? (globalThis as unknown as { browser: typeof chrome }).browser
  : chrome;

function storageLocalGet(keys: string[]): Promise<Record<string, any>> {
  if (!extApi.storage?.local) return Promise.resolve({});
  if (hasBrowserPromiseApi) {
    return (extApi.storage.local.get as unknown as (k: string[]) => Promise<Record<string, any>>)(keys);
  }
  return new Promise((resolve) => extApi.storage.local.get(keys, (res) => resolve(res ?? {})));
}

function storageLocalSet(items: Record<string, any>): Promise<void> {
  if (!extApi.storage?.local) return Promise.resolve();
  if (hasBrowserPromiseApi) {
    return (extApi.storage.local.set as unknown as (i: Record<string, any>) => Promise<void>)(items);
  }
  return new Promise((resolve) => extApi.storage.local.set(items, () => resolve()));
}

function storageLocalRemove(keys: string[]): Promise<void> {
  if (!extApi.storage?.local) return Promise.resolve();
  if (hasBrowserPromiseApi) {
    return (extApi.storage.local.remove as unknown as (k: string[]) => Promise<void>)(keys);
  }
  return new Promise((resolve) => extApi.storage.local.remove(keys, () => resolve()));
}

function tabsQueryActive(): Promise<chrome.tabs.Tab[]> {
  if (!extApi.tabs?.query) return Promise.resolve([]);
  const queryInfo = { active: true, currentWindow: true };
  if (hasBrowserPromiseApi) {
    return (extApi.tabs.query as unknown as (q: typeof queryInfo) => Promise<chrome.tabs.Tab[]>)(queryInfo);
  }
  return new Promise((resolve) => extApi.tabs.query(queryInfo, (tabs) => resolve(tabs ?? [])));
}

function tabsSendMessage<T = any>(tabId: number, payload: unknown): Promise<T | null> {
  if (!extApi.tabs?.sendMessage) return Promise.resolve(null);
  if (hasBrowserPromiseApi) {
    return (extApi.tabs.sendMessage as unknown as (id: number, msg: unknown) => Promise<T>)(tabId, payload).catch(
      () => null,
    );
  }
  return new Promise((resolve) => {
    extApi.tabs.sendMessage(tabId, payload, (resp) => {
      if (extApi.runtime?.lastError) resolve(null);
      else resolve((resp as T) ?? null);
    });
  });
}

function runtimeSendMessage<T = any>(payload: unknown): Promise<{ data?: T; error?: string }> {
  if (!extApi.runtime?.sendMessage) return Promise.resolve({ error: "扩展运行时不可用" });
  if (hasBrowserPromiseApi) {
    return (extApi.runtime.sendMessage as unknown as (msg: unknown) => Promise<T>)(payload)
      .then((data) => ({ data }))
      .catch((err) => ({ error: (err as Error)?.message || String(err) }));
  }
  return new Promise((resolve) => {
    extApi.runtime.sendMessage(payload, (resp) => {
      if (extApi.runtime?.lastError) resolve({ error: extApi.runtime.lastError.message });
      else resolve({ data: resp as T });
    });
  });
}

async function requestOriginPermissionIfNeeded(rawUrl: string): Promise<void> {
  const perms = (extApi as unknown as { permissions?: typeof chrome.permissions }).permissions;
  if (!perms?.request || !rawUrl.trim()) return;
  try {
    const u = new URL(rawUrl.trim());
    const origin = `${u.protocol}//${u.hostname}/*`;
    if (hasBrowserPromiseApi) {
      await (perms.request as unknown as (p: { origins: string[] }) => Promise<boolean>)({ origins: [origin] }).catch(() => false);
    } else {
      await new Promise<void>((resolve) => perms.request({ origins: [origin] }, () => resolve()));
    }
  } catch {
    // ignore malformed URL or unsupported permission prompt
  }
}

interface DetectedVideo {
  platform: "BILIBILI" | "YOUTUBE";
  videoId: string;
  pageNumber: number;
  title: string;
  url: string;
}

type TabId = "current" | "library" | "settings";

export function App() {
  const [tab, setTab] = useState<TabId>("current");
  const [detected, setDetected] = useState<DetectedVideo | null>(null);
  const [records, setRecords] = useState<VideoRecord[]>([]);
  const [collections, setCollections] = useState<LibraryCollection[]>([]);
  const [activeRecord, setActiveRecord] = useState<VideoRecord | null>(null);
  const [selectedIds, setSelectedIds] = useState<Set<string>>(new Set());
  const [search, setSearch] = useState("");
  const [filterCol, setFilterCol] = useState<string>("");
  const [templateId, setTemplateId] = useState("default_comprehensive");
  const [viewingPurpose, setViewingPurpose] = useState("");
  const [includePrompt, setIncludePrompt] = useState(true);
  const [includeComments, setIncludeComments] = useState(true);
  const [statusMsg, setStatusMsg] = useState("");
  const [warnings, setWarnings] = useState<string[]>([]);
  const [extracting, setExtracting] = useState(false);
  const [llmBusy, setLlmBusy] = useState(false);

  // Settings (stored locally in extension storage; zero external telemetry)
  const [ytApiKey, setYtApiKey] = useState("");
  const [backendUrl, setBackendUrl] = useState("");
  const [backendToken, setBackendToken] = useState("");
  const [llmBaseUrl, setLlmBaseUrl] = useState("https://api.deepseek.com");
  const [llmModel, setLlmModel] = useState("deepseek-flash");
  const [llmApiKey, setLlmApiKey] = useState("");
  const [llmResult, setLlmResult] = useState("");
  const [newColName, setNewColName] = useState("");
  const [showImportBox, setShowImportBox] = useState(false);
  const [importJsonDraft, setImportJsonDraft] = useState("");
  const llmAbortRef = useRef<AbortController | null>(null);
  const activeRecordIdRef = useRef<string | null>(null);
  activeRecordIdRef.current = activeRecord?.recordId ?? null;

  function detectFromTabUrl(url?: string, title?: string): DetectedVideo | null {
    if (!url) return null;
    const ref = detectVideoFromUrl(url);
    if (!ref) return null;
    const cleanTitle =
      ref.platform === "BILIBILI"
        ? (title ?? ref.videoId).replace(/_哔哩哔哩.*$/, "").trim()
        : (title ?? ref.videoId).replace(/\s*-\s*YouTube$/, "").trim();
    return { ...ref, title: cleanTitle || ref.videoId };
  }

  async function refreshDb() {
    const [recs, cols] = await Promise.all([
      db.records.orderBy("updatedAtMs").reverse().toArray(),
      db.collections.orderBy("createdAtMs").toArray(),
    ]);
    setRecords(recs);
    setCollections(cols);
  }

  const refreshActiveTab = useCallback(async () => {
    try {
      const tabs = await tabsQueryActive();
      const activeTab = tabs[0];
      if (!activeTab?.id) {
        setDetected(null);
        return;
      }
      const resp = await tabsSendMessage<DetectedVideo>(activeTab.id, { action: "getCurrentVideo" });
      if (resp?.videoId) {
        setDetected(resp);
      } else {
        setDetected(detectFromTabUrl(activeTab.url, activeTab.title));
      }
    } catch {
      setDetected(null);
    }
  }, []);

  useEffect(() => {
    refreshDb();
    storageLocalGet(["vt_yt_key", "vt_backend_url", "vt_backend_token", "vt_llm_base", "vt_llm_model", "vt_llm_key"]).then(
      (res) => {
        if (res?.vt_yt_key) setYtApiKey(res.vt_yt_key);
        if (res?.vt_backend_url) setBackendUrl(res.vt_backend_url);
        if (res?.vt_backend_token) setBackendToken(res.vt_backend_token);
        if (res?.vt_llm_base) setLlmBaseUrl(res.vt_llm_base);
        if (res?.vt_llm_model) setLlmModel(res.vt_llm_model);
        if (res?.vt_llm_key) setLlmApiKey(res.vt_llm_key);
      },
    );
    refreshActiveTab();

    const onActivated = () => {
      refreshActiveTab();
    };
    const onUpdated = (_tabId: number, changeInfo: chrome.tabs.TabChangeInfo, updatedTab: chrome.tabs.Tab) => {
      if (updatedTab.active && (changeInfo.url || changeInfo.status === "complete" || changeInfo.title)) {
        refreshActiveTab();
      }
    };
    extApi.tabs?.onActivated?.addListener(onActivated);
    extApi.tabs?.onUpdated?.addListener(onUpdated);
    return () => {
      extApi.tabs?.onActivated?.removeListener(onActivated);
      extApi.tabs?.onUpdated?.removeListener(onUpdated);
      llmAbortRef.current?.abort();
    };
  }, [refreshActiveTab]);

  useEffect(() => {
    llmAbortRef.current?.abort();
    setLlmResult("");
  }, [activeRecord?.recordId]);

  async function handleExtractCurrent() {
    if (!detected) {
      setStatusMsg("当前标签页不是 B站 或 YouTube 视频播放页。");
      return;
    }
    setExtracting(true);
    setWarnings([]);
    setLlmResult("");
    setStatusMsg(`正在提取 ${detected.platform} 字幕与评论…`);
    try {
      const { data: resp, error } = await runtimeSendMessage<{ ok: boolean; data?: any; error?: string }>({
        action: "extractVideo",
        platform: detected.platform,
        videoId: detected.videoId,
        pageNumber: detected.pageNumber,
        youtubeApiKey: ytApiKey,
        backendUrl,
        backendToken,
      });
      if (error || !resp?.ok) {
        setStatusMsg(`提取失败：${error || resp?.error || "未知错误（请检查扩展主机权限）"}`);
        return;
      }
      const { metadata, transcript, comments, warnings: warns } = resp.data;
      setWarnings(warns ?? []);
      const now = Date.now();
      const videoKey = `${metadata.platform}:${metadata.videoId}:p${metadata.pageNumber}`;
      const existing = await db.records.where("videoKey").equals(videoKey).first();
      const record: VideoRecord = {
        recordId: existing?.recordId ?? `ext_${crypto.randomUUID().slice(0, 12)}`,
        videoKey,
        metadata,
        recordStatus: existing?.recordStatus ?? "NORMAL",
        isFavorite: existing?.isFavorite ?? false,
        isWatchLater: existing?.isWatchLater ?? false,
        isLocked: existing?.isLocked ?? false,
        collectionIds: existing?.collectionIds ?? [],
        tagNames: existing?.tagNames ?? [],
        createdAtMs: existing?.createdAtMs ?? now,
        updatedAtMs: now,
        lastUsedAtMs: now,
        transcript: transcript ?? existing?.transcript,
        comments: comments ?? existing?.comments,
        analysis: existing?.analysis,
      };
      await db.records.put(record);
      setActiveRecord(record);
      await refreshDb();
      setStatusMsg(
        `提取完成：字幕 ${record.transcript?.wordCount ?? 0} 字 · 精选评论 ${record.comments?.curatedComments?.length ?? 0} 条`,
      );
    } catch (e) {
      setStatusMsg(`提取或保存失败：${(e as Error).message}`);
    } finally {
      setExtracting(false);
    }
  }

  const composedSingle = useMemo(() => {
    if (!activeRecord) return "";
    return composeSingleVideoMaterial(activeRecord, {
      templateId,
      includePrompt,
      includeComments,
      viewingPurpose,
    });
  }, [activeRecord, templateId, includePrompt, includeComments, viewingPurpose]);

  const singleEstimate = useMemo(() => estimateTokens(composedSingle), [composedSingle]);

  async function copyText(text: string, label: string) {
    if (!text.trim()) return;
    try {
      if (navigator.clipboard?.writeText) {
        await navigator.clipboard.writeText(text);
      } else {
        throw new Error("clipboard unavailable");
      }
      setStatusMsg(`已复制${label}（${text.length} 字符）— 直接粘贴到你正在使用的 AI 即可`);
    } catch {
      try {
        const ta = document.createElement("textarea");
        ta.value = text;
        ta.style.position = "fixed";
        ta.style.opacity = "0";
        document.body.appendChild(ta);
        ta.select();
        const ok = document.execCommand("copy");
        document.body.removeChild(ta);
        if (ok) {
          setStatusMsg(`已复制${label}（${text.length} 字符）— 直接粘贴到你正在使用的 AI 即可`);
        } else {
          setStatusMsg(`复制${label}失败，请先点击面板使其获得焦点后重试`);
        }
      } catch {
        setStatusMsg(`复制${label}失败，请手动选中复制`);
      }
    }
  }

  function downloadFile(filename: string, content: string, mime = "text/plain;charset=utf-8") {
    const blob = new Blob([content], { type: mime });
    const url = URL.createObjectURL(blob);
    const a = document.createElement("a");
    a.href = url;
    a.download = filename;
    document.body.appendChild(a);
    a.click();
    document.body.removeChild(a);
    setTimeout(() => URL.revokeObjectURL(url), 1000);
  }

  async function handleCopyMultiVideo() {
    const picked = records.filter((r) => selectedIds.has(r.recordId));
    if (picked.length === 0) return;
    const { fullText, estimate } = composeMultiVideoMaterial(picked, {
      includeSubtitles: true,
      includeCuratedComments: includeComments,
      includeMetadata: true,
      includeExistingAnalysis: false,
      includePrompt,
      templateId: templateId === "default_comprehensive" ? "multi_video_compare" : templateId,
      viewingPurpose,
    });
    await copyText(fullText, `多视频联合材料（${picked.length} 个视频，约 ${estimate.estimatedTokens} Tokens）`);
  }

  async function handleOptionalLlmRun() {
    if (!composedSingle || !activeRecord) return;
    llmAbortRef.current?.abort();
    const controller = new AbortController();
    llmAbortRef.current = controller;
    const targetRecordId = activeRecord.recordId;
    setLlmBusy(true);
    setLlmResult("");
    try {
      const res = await runOptionalLlmChat(
        { baseUrl: llmBaseUrl, apiKey: llmApiKey, model: llmModel },
        "你是一名严谨的视频内容分析与观看决策助手，严格基于提供的数据回答，禁止编造。",
        composedSingle,
        controller.signal,
      );
      if (controller.signal.aborted || activeRecordIdRef.current !== targetRecordId) return;
      setLlmResult(res.content);
      setStatusMsg(`可选 API 分析完成（${res.modelUsed}，${res.promptTokens + res.completionTokens} tokens）`);
    } catch (e) {
      if ((e as Error).name === "AbortError") return;
      setStatusMsg(`可选 API 调用失败：${(e as Error).message}`);
    } finally {
      if (llmAbortRef.current === controller) setLlmBusy(false);
    }
  }

  async function saveSettings() {
    if (backendUrl.trim()) await requestOriginPermissionIfNeeded(backendUrl);
    if (llmBaseUrl.trim()) await requestOriginPermissionIfNeeded(llmBaseUrl);
    await storageLocalSet({
      vt_yt_key: ytApiKey.trim(),
      vt_backend_url: backendUrl.trim(),
      vt_backend_token: backendToken.trim(),
      vt_llm_base: llmBaseUrl.trim(),
      vt_llm_model: llmModel.trim(),
      vt_llm_key: llmApiKey.trim(),
    });
    setStatusMsg("扩展本地设置已保存");
  }

  const canRunOptionalLlm = Boolean(llmApiKey.trim() || isLoopbackBaseUrl(llmBaseUrl));

  const filteredRecords = useMemo(() => {
    const q = search.trim().toLowerCase();
    return records.filter((r) => {
      if (filterCol && !r.collectionIds.includes(filterCol)) return false;
      if (!q) return true;
      return (
        r.metadata.title.toLowerCase().includes(q) ||
        r.tagNames.some((t) => t.toLowerCase().includes(q)) ||
        (r.transcript?.cleanText.toLowerCase().includes(q) ?? false)
      );
    });
  }, [records, search, filterCol]);

  return (
    <div className="vt-root">
      <header className="vt-header">
        <div>
          <strong>VideoTranscript</strong>
          <span className="vt-badge">本地优先 · 免登录 AI</span>
        </div>
        <nav className="vt-nav">
          <button className={tab === "current" ? "active" : ""} onClick={() => setTab("current")}>当前视频</button>
          <button className={tab === "library" ? "active" : ""} onClick={() => setTab("library")}>资料库 ({records.length})</button>
          <button className={tab === "settings" ? "active" : ""} onClick={() => setTab("settings")}>设置</button>
        </nav>
      </header>

      {statusMsg && <div className="vt-status">{statusMsg}</div>}
      {warnings.map((w, i) => (
        <div key={i} className="vt-warn">{w}</div>
      ))}

      {tab === "current" && (
        <main className="vt-section">
          <div className="vt-card">
            {detected ? (
              <>
                <div className="vt-row-between">
                  <div className="vt-title">{detected.title || detected.videoId}</div>
                  <button className="vt-mini" onClick={refreshActiveTab}>刷新页</button>
                </div>
                <div className="vt-meta">{detected.platform} · {detected.videoId}{detected.pageNumber > 1 ? ` P${detected.pageNumber}` : ""}</div>
                <button className="vt-primary" disabled={extracting} onClick={handleExtractCurrent}>
                  {extracting ? "正在提取…" : "提取当前视频字幕与评论"}
                </button>
              </>
            ) : (
              <div className="vt-row-between">
                <div className="vt-meta">请打开 B站 或 YouTube 视频播放页（含 Shorts / Live / av / 稍后再看）后点击提取。</div>
                <button className="vt-mini" onClick={refreshActiveTab}>刷新检测</button>
              </div>
            )}
          </div>

          {activeRecord && (
            <div className="vt-card">
              <div className="vt-row-between">
                <strong>AI 提示词拼接与一键复制</strong>
                <span className="vt-meta">约 {singleEstimate.charCount} 字 · ~{singleEstimate.estimatedTokens} tokens (±20%)</span>
              </div>
              <select value={templateId} onChange={(e) => setTemplateId(e.target.value)} className="vt-input">
                {BUILT_IN_TEMPLATES.map((t) => (
                  <option key={t.id} value={t.id}>{t.name} — {t.description}</option>
                ))}
              </select>
              <input
                className="vt-input"
                placeholder="本次观看目的（可选，留空默认核验标题是否兑现）"
                value={viewingPurpose}
                onChange={(e) => setViewingPurpose(e.target.value)}
              />
              <div className="vt-checks">
                <label><input type="checkbox" checked={includePrompt} onChange={(e) => setIncludePrompt(e.target.checked)} /> 附加提示词</label>
                <label><input type="checkbox" checked={includeComments} onChange={(e) => setIncludeComments(e.target.checked)} /> 包含精选评论</label>
              </div>
              <div className="vt-actions">
                <button className="vt-primary" onClick={() => copyText(composedSingle, "完整分析材料")}>一键复制完整材料</button>
                <button onClick={() => downloadFile(`${activeRecord.metadata.videoId}.md`, composedSingle, "text/markdown")}>导出 MD</button>
                <button onClick={() => downloadFile(`${activeRecord.metadata.videoId}.txt`, activeRecord.transcript?.cleanText ?? "")}>导出 TXT</button>
                {canRunOptionalLlm && (
                  <button disabled={llmBusy} onClick={handleOptionalLlmRun}>
                    {llmBusy ? "分析中…" : "可选 API 分析"}
                  </button>
                )}
              </div>
              {llmResult && <pre className="vt-preview">{llmResult}</pre>}

              {activeRecord.transcript?.cues?.length ? (
                <details open>
                  <summary>字幕预览（{activeRecord.transcript.wordCount} 字/词 · 点击时间戳跳转）</summary>
                  <div className="vt-scroll-list">
                    {activeRecord.transcript.cues.slice(0, 80).map((c, idx) => (
                      <div key={idx} className="vt-cue">
                        <button
                          className="vt-ts"
                          onClick={async () => {
                            const tabs = await tabsQueryActive();
                            const curTab = tabs[0];
                            if (!curTab?.id) return;
                            const tabRef = detectVideoFromUrl(curTab.url ?? "");
                            if (!tabRef || tabRef.videoId !== activeRecord.metadata.videoId) {
                              setStatusMsg("当前标签页不是该视频播放页，无法跳转时间戳");
                              return;
                            }
                            const res = await tabsSendMessage<{ ok?: boolean }>(curTab.id, {
                              action: "seekVideo",
                              seconds: c.startMs / 1000,
                            });
                            if (!res?.ok) setStatusMsg("未能定位当前页面的视频播放器");
                          }}
                        >
                          {formatClock(c.startMs)}
                        </button>
                        <span>{c.text}</span>
                      </div>
                    ))}
                  </div>
                </details>
              ) : null}

              {activeRecord.comments?.curatedComments?.length ? (
                <details>
                  <summary>精选评论（{activeRecord.comments.curatedComments.length} / 原始 {activeRecord.comments.rawFetchedCount} 条）</summary>
                  <div className="vt-scroll-list">
                    {activeRecord.comments.curatedComments.map((c) => (
                      <div key={c.commentId} className="vt-comment">
                        <div className="vt-row-between">
                          <strong>@{c.author}</strong>
                          <div>
                            <span className="vt-meta">👍 {c.likes}</span>{" "}
                            <button className="vt-mini" onClick={() => copyText(c.text, "单条评论")}>复制</button>
                          </div>
                        </div>
                        <div>{c.text}</div>
                      </div>
                    ))}
                  </div>
                </details>
              ) : null}
            </div>
          )}
        </main>
      )}

      {tab === "library" && (
        <main className="vt-section">
          <div className="vt-card">
            <input
              className="vt-input"
              placeholder="搜索标题、标签或字幕正文…"
              value={search}
              onChange={(e) => setSearch(e.target.value)}
            />
            <div className="vt-actions">
              <select className="vt-input" value={filterCol} onChange={(e) => setFilterCol(e.target.value)}>
                <option value="">全部分组</option>
                {collections.map((c) => (
                  <option key={c.id} value={c.id}>{c.name}</option>
                ))}
              </select>
              <input
                className="vt-input"
                placeholder="新分组名"
                value={newColName}
                onChange={(e) => setNewColName(e.target.value)}
              />
              <button
                onClick={async () => {
                  if (!newColName.trim()) return;
                  await db.collections.put({ id: `col_${Date.now()}`, name: newColName.trim(), createdAtMs: Date.now() });
                  setNewColName("");
                  refreshDb();
                }}
              >
                新建分组
              </button>
              {filterCol && (
                <button
                  onClick={async () => {
                    await deleteCollectionKeepVideos(db, filterCol);
                    setFilterCol("");
                    refreshDb();
                    setStatusMsg("已删除分组（组内视频均已保留）");
                  }}
                >
                  删当前组
                </button>
              )}
            </div>
            <div className="vt-actions">
              <button
                disabled={selectedIds.size === 0}
                className="vt-primary"
                onClick={handleCopyMultiVideo}
              >
                多视频联合复制 ({selectedIds.size})
              </button>
              {selectedIds.size > 0 && collections.length > 0 && (
                <select
                  className="vt-input"
                  defaultValue=""
                  onChange={async (e) => {
                    const colId = e.target.value;
                    if (!colId) return;
                    for (const id of Array.from(selectedIds)) {
                      const target = records.find((r) => r.recordId === id);
                      if (!target) continue;
                      const nextCols = Array.from(new Set([...(target.collectionIds ?? []), colId]));
                      await db.records.update(id, { collectionIds: nextCols });
                    }
                    e.target.value = "";
                    await refreshDb();
                    setStatusMsg(`已将 ${selectedIds.size} 条记录加入所选分组`);
                  }}
                >
                  <option value="">批量移入分组…</option>
                  {collections.map((c) => (
                    <option key={c.id} value={c.id}>{c.name}</option>
                  ))}
                </select>
              )}
              <button
                onClick={async () => {
                  const bundle = await exportTransferBundle(db, "VideoTranscript-Extension");
                  downloadFile("videotranscript_library_v1.json", JSON.stringify(bundle, null, 2), "application/json");
                }}
              >
                导出跨端 JSON
              </button>
              <button onClick={() => setShowImportBox((v) => !v)}>
                {showImportBox ? "收起导入" : "导入 JSON"}
              </button>
            </div>
            {showImportBox && (
              <div className="vt-field" style={{ marginTop: 8 }}>
                <label className="vt-meta">
                  选择 JSON 文件或直接粘贴（避免弹窗失焦截断）：
                  <input
                    type="file"
                    accept=".json"
                    onChange={async (e) => {
                      const f = e.target.files?.[0];
                      if (!f) return;
                      try {
                        const n = await importTransferBundle(db, await f.text());
                        await refreshDb();
                        setShowImportBox(false);
                        setImportJsonDraft("");
                        setStatusMsg(`已导入 ${n} 条记录`);
                      } catch (err) {
                        setStatusMsg(`导入失败：${(err as Error).message}`);
                      } finally {
                        e.target.value = "";
                      }
                    }}
                  />
                </label>
                <textarea
                  className="vt-input"
                  rows={4}
                  placeholder='{"schemaVersion": 1, "records": [...]}'
                  value={importJsonDraft}
                  onChange={(e) => setImportJsonDraft(e.target.value)}
                />
                <button
                  className="vt-primary"
                  disabled={!importJsonDraft.trim().startsWith("{")}
                  onClick={async () => {
                    try {
                      const n = await importTransferBundle(db, importJsonDraft);
                      await refreshDb();
                      setShowImportBox(false);
                      setImportJsonDraft("");
                      setStatusMsg(`已导入 ${n} 条记录`);
                    } catch (err) {
                      setStatusMsg(`导入失败：${(err as Error).message}`);
                    }
                  }}
                >
                  确认导入 JSON
                </button>
              </div>
            )}
          </div>

          <div className="vt-list">
            {filteredRecords.length === 0 ? (
              <div className="vt-meta">暂无匹配记录。</div>
            ) : (
              filteredRecords.map((rec) => (
                <div key={rec.recordId} className="vt-card vt-item">
                  <div className="vt-row-between">
                    <div className="vt-title-check">
                      <input
                        type="checkbox"
                        checked={selectedIds.has(rec.recordId)}
                        onChange={() => {
                          const next = new Set(selectedIds);
                          if (next.has(rec.recordId)) next.delete(rec.recordId);
                          else next.add(rec.recordId);
                          setSelectedIds(next);
                        }}
                      />
                      <span
                        className="vt-link"
                        onClick={async () => {
                          const now = Date.now();
                          await db.records.update(rec.recordId, { lastUsedAtMs: now });
                          setActiveRecord({ ...rec, lastUsedAtMs: now });
                          setWarnings([]);
                          refreshDb();
                          setTab("current");
                        }}
                      >
                        {rec.metadata.title || rec.metadata.videoId}
                      </span>
                    </div>
                    <div className="vt-actions">
                      {collections.length > 0 && (
                        <select
                          className="vt-mini"
                          defaultValue=""
                          onChange={async (e) => {
                            const colId = e.target.value;
                            if (!colId) return;
                            const existingCols = rec.collectionIds ?? [];
                            const nextCols = existingCols.includes(colId)
                              ? existingCols.filter((c) => c !== colId)
                              : [...existingCols, colId];
                            await db.records.update(rec.recordId, { collectionIds: nextCols });
                            e.target.value = "";
                            refreshDb();
                          }}
                        >
                          <option value="">组({(rec.collectionIds ?? []).length})</option>
                          {collections.map((c) => (
                            <option key={c.id} value={c.id}>
                              {(rec.collectionIds ?? []).includes(c.id) ? "✓ " : "+ "}
                              {c.name}
                            </option>
                          ))}
                        </select>
                      )}
                      <button
                        className="vt-mini"
                        onClick={async () => {
                          const nextFav = !rec.isFavorite;
                          await db.records.update(rec.recordId, {
                            isFavorite: nextFav,
                            recordStatus: deriveRecordStatus(nextFav, rec.isWatchLater, rec.isLocked, rec.recordStatus),
                          });
                          refreshDb();
                        }}
                      >
                        {rec.isFavorite ? "★" : "☆"}
                      </button>
                      <button
                        className="vt-mini"
                        onClick={async () => {
                          await db.records.delete(rec.recordId);
                          if (selectedIds.has(rec.recordId)) {
                            const next = new Set(selectedIds);
                            next.delete(rec.recordId);
                            setSelectedIds(next);
                          }
                          if (activeRecord?.recordId === rec.recordId) {
                            setActiveRecord(null);
                            setWarnings([]);
                          }
                          refreshDb();
                        }}
                      >
                        删
                      </button>
                    </div>
                  </div>
                  <div className="vt-meta">
                    {rec.metadata.platform} · {rec.transcript?.wordCount ?? 0} 字 · 评论 {rec.comments?.curatedComments?.length ?? 0} 条
                  </div>
                </div>
              ))
            )}
          </div>
        </main>
      )}

      {tab === "settings" && (
        <main className="vt-section">
          <div className="vt-card">
            <strong>无后端与可选后端配置</strong>
            <label className="vt-field">
              <span>YouTube Data API v3 Key（可选，用于免后端抓 YouTube 评论）</span>
              <input className="vt-input" type="password" value={ytApiKey} onChange={(e) => setYtApiKey(e.target.value)} />
            </label>
            <label className="vt-field">
              <span>自部署后端地址（可选，如 http://127.0.0.1:8765）</span>
              <input className="vt-input" value={backendUrl} onChange={(e) => setBackendUrl(e.target.value)} placeholder="留空即纯本地运行" />
            </label>
            <label className="vt-field">
              <span>自部署后端访问令牌 ACCESS_TOKEN（可选，本地留空）</span>
              <input className="vt-input" type="password" value={backendToken} onChange={(e) => setBackendToken(e.target.value)} />
            </label>
            <hr />
            <strong>可选 OpenAI 兼容 / DeepSeek API（可留空，不影响一键复制）</strong>
            <label className="vt-field">
              <span>API Base URL</span>
              <input className="vt-input" value={llmBaseUrl} onChange={(e) => setLlmBaseUrl(e.target.value)} />
            </label>
            <label className="vt-field">
              <span>模型名称</span>
              <input className="vt-input" value={llmModel} onChange={(e) => setLlmModel(e.target.value)} />
            </label>
            <label className="vt-field">
              <span>API Key（仅存本机 browser.storage.local）</span>
              <input className="vt-input" type="password" value={llmApiKey} onChange={(e) => setLlmApiKey(e.target.value)} />
            </label>
            <div className="vt-actions">
              <button className="vt-primary" onClick={saveSettings}>保存设置</button>
              <button
                onClick={async () => {
                  try {
                    const msg = await testOptionalLlmConnection({ baseUrl: llmBaseUrl, apiKey: llmApiKey, model: llmModel });
                    setStatusMsg(msg);
                  } catch (e) {
                    setStatusMsg(`连接失败：${(e as Error).message}`);
                  }
                }}
              >
                测试连接
              </button>
              <button
                onClick={async () => {
                  setLlmApiKey("");
                  setYtApiKey("");
                  setBackendToken("");
                  await storageLocalRemove(["vt_llm_key", "vt_yt_key", "vt_backend_token"]);
                  setStatusMsg("已清除本地保存的全部 Key 与令牌");
                }}
              >
                清除全部 Key
              </button>
            </div>
          </div>

          <div className="vt-card">
            <strong>关于、分享与开源共建</strong>
            <div className="vt-meta">
              VideoTranscript v3.1.0 · GPL-3.0 免费开源 · 开发者：Raelon Veritas Lee (@roclee2692)
            </div>
            <div className="vt-meta">
              本地优先、无广告、无付费墙。欢迎 Star、提交 Issue / PR 参与开源共建，或通过 GitHub Sponsors 自愿赞助支持持续维护。
            </div>
            <div className="vt-actions">
              <button
                className="vt-primary"
                onClick={() => {
                  const shareText =
                    "推荐免费开源（GPL-3.0）、本地优先的 B站/YouTube 字幕资料库与 AI 观看决策助手 VideoTranscript：\n" +
                    "项目主页：https://github.com/roclee2692/VideoTranscript\n" +
                    "发行版下载：https://github.com/roclee2692/VideoTranscript/releases/latest";
                  copyText(shareText, "项目分享文案与下载链接");
                }}
              >
                复制分享链接
              </button>
              <a href="https://github.com/roclee2692/VideoTranscript/releases/latest" target="_blank" rel="noreferrer">
                <button type="button">发行版下载</button>
              </a>
              <a href="https://github.com/roclee2692/VideoTranscript/blob/main/CONTRIBUTING.md" target="_blank" rel="noreferrer">
                <button type="button">参与贡献 (PR)</button>
              </a>
              <a href="https://github.com/roclee2692" target="_blank" rel="noreferrer">
                <button type="button">开发者主页</button>
              </a>
              <a href="https://github.com/sponsors/roclee2692" target="_blank" rel="noreferrer">
                <button type="button">♥ 捐赠支持</button>
              </a>
            </div>
          </div>
        </main>
      )}
    </div>
  );
}
