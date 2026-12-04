import React, { useEffect, useMemo, useRef, useState } from "react";
import {
  BUILT_IN_TEMPLATES,
  DEFAULT_CLEANUP_POLICY,
  VideoTranscriptDexieDB,
  composeMultiVideoMaterial,
  composeSingleVideoMaterial,
  countReadableUnits,
  curateComments,
  deduplicateAndCleanCues,
  deleteCollectionKeepVideos,
  deriveRecordStatus,
  estimateTokens,
  exportTransferBundle,
  formatClock,
  importTransferBundle,
  isLoopbackBaseUrl,
  parseRawSubtitle,
  runDexieAutoCleanup,
  runOptionalLlmChat,
  splitIntoChunks,
  testOptionalLlmConnection,
  type AutoCleanupPolicy,
  type LibraryCollection,
  type VideoComment,
  type VideoPlatform,
  type VideoRecord,
} from "@shared/index.ts";

const db = new VideoTranscriptDexieDB("VideoTranscriptWebDB");

type ViewTab = "extract" | "library" | "settings";

export function App() {
  const [tab, setTab] = useState<ViewTab>("extract");
  const [backendAvailable, setBackendAvailable] = useState(false);
  const [backendInfo, setBackendInfo] = useState("");
  const [backendBaseUrl, setBackendBaseUrl] = useState(() => localStorage.getItem("vt_backend_url") ?? "");
  const [backendToken, setBackendToken] = useState(() => localStorage.getItem("vt_backend_token") ?? "");

  // Extraction / Import state
  const [videoUrl, setVideoUrl] = useState("");
  const [extractIncludeComments, setExtractIncludeComments] = useState(true);
  const [activeTaskId, setActiveTaskId] = useState<string | null>(null);
  const [extracting, setExtracting] = useState(false);

  // Pure-frontend manual import state
  const [manualTitle, setManualTitle] = useState("");
  const [manualUrl, setManualUrl] = useState("");
  const [manualPlatform, setManualPlatform] = useState<VideoPlatform>("YOUTUBE");
  const [manualSubRaw, setManualSubRaw] = useState("");
  const [manualCommentsRaw, setManualCommentsRaw] = useState("");

  // Library state (Dexie.js IndexedDB)
  const [records, setRecords] = useState<VideoRecord[]>([]);
  const [collections, setCollections] = useState<LibraryCollection[]>([]);
  const [activeRecord, setActiveRecord] = useState<VideoRecord | null>(null);
  const [selectedIds, setSelectedIds] = useState<Set<string>>(new Set());
  const [search, setSearch] = useState("");
  const [filterCol, setFilterCol] = useState("");
  const [sortBy, setSortBy] = useState<"updated" | "used" | "title">("updated");
  const [newColName, setNewColName] = useState("");

  // Prompt & AI template state
  const [templateId, setTemplateId] = useState("default_comprehensive");
  const [viewingPurpose, setViewingPurpose] = useState("");
  const [includePrompt, setIncludePrompt] = useState(true);
  const [includeCommentsInPrompt, setIncludeCommentsInPrompt] = useState(true);
  const [statusMsg, setStatusMsg] = useState("");
  const [errorMsg, setErrorMsg] = useState("");

  // Optional API & Auto-cleanup
  const [llmBaseUrl, setLlmBaseUrl] = useState(() => localStorage.getItem("vt_llm_base") ?? "https://api.deepseek.com");
  const [llmModel, setLlmModel] = useState(() => localStorage.getItem("vt_llm_model") ?? "deepseek-flash");
  const [llmApiKey, setLlmApiKey] = useState(() => localStorage.getItem("vt_llm_key") ?? "");
  const [llmOutput, setLlmOutput] = useState("");
  const [llmBusy, setLlmBusy] = useState(false);
  const [cleanupPolicy, setCleanupPolicy] = useState<AutoCleanupPolicy>(() => {
    try {
      const saved = localStorage.getItem("vt_cleanup_policy");
      return saved ? { ...DEFAULT_CLEANUP_POLICY, ...JSON.parse(saved) } : DEFAULT_CLEANUP_POLICY;
    } catch {
      return DEFAULT_CLEANUP_POLICY;
    }
  });
  const [maxRecordsDraft, setMaxRecordsDraft] = useState(() => String(cleanupPolicy.maxNormalRecords));
  const pollTimerRef = useRef<number | null>(null);
  const pollAbortRef = useRef<AbortController | null>(null);
  const probeAbortRef = useRef<AbortController | null>(null);
  const llmAbortRef = useRef<AbortController | null>(null);
  const cleanupPolicyRef = useRef<AutoCleanupPolicy>(cleanupPolicy);
  cleanupPolicyRef.current = cleanupPolicy;
  const activeRecordIdRef = useRef<string | null>(null);
  activeRecordIdRef.current = activeRecord?.recordId ?? null;

  const apiRoot = backendBaseUrl.trim().replace(/\/+$/, "");

  async function refreshDb() {
    const [recs, cols] = await Promise.all([
      db.records.toArray(),
      db.collections.orderBy("createdAtMs").toArray(),
    ]);
    setRecords(recs);
    setCollections(cols);
  }

  async function probeBackend(overrideRoot?: string, overrideToken?: string) {
    probeAbortRef.current?.abort();
    const controller = new AbortController();
    probeAbortRef.current = controller;
    const root = (overrideRoot ?? backendBaseUrl).trim().replace(/\/+$/, "");
    const tok = (overrideToken ?? backendToken).trim();
    try {
      const headers: Record<string, string> = {};
      if (tok) headers.Authorization = `Bearer ${tok}`;
      const resp = await fetch(`${root}/api/health`, { headers, signal: controller.signal });
      if (!resp.ok) throw new Error(`HTTP ${resp.status}`);
      const data = await resp.json();
      if (controller.signal.aborted) return;
      setBackendAvailable(true);
      if (data.auth_required && !tok) {
        setBackendInfo(`已检测到自部署后端（已开启 ACCESS_TOKEN 保护）· 请先在「设置与清理」填入访问令牌后再提取`);
      } else {
        setBackendInfo(`已连接自部署后端 · yt-dlp ${data.yt_dlp_version ?? "unknown"} · ${data.arch ?? ""}`);
      }
    } catch (e) {
      if ((e as Error).name === "AbortError") return;
      setBackendAvailable(false);
      setBackendInfo("纯前端模式（未检测到自部署后端：支持字幕/评论导入清洗、资料库管理、多视频联合提示词拼接与跨端 JSON 交换）");
    }
  }

  function stopPolling() {
    if (pollTimerRef.current !== null) {
      window.clearTimeout(pollTimerRef.current);
      pollTimerRef.current = null;
    }
    pollAbortRef.current?.abort();
    pollAbortRef.current = null;
  }

  useEffect(() => {
    refreshDb();
    probeBackend();
    return () => {
      stopPolling();
      probeAbortRef.current?.abort();
      llmAbortRef.current?.abort();
    };
  }, []);

  useEffect(() => {
    llmAbortRef.current?.abort();
    setLlmOutput("");
  }, [activeRecord?.recordId]);

  async function saveRecordToDb(rec: VideoRecord): Promise<number> {
    await db.records.put(rec);
    let removedCount = 0;
    const policy = cleanupPolicyRef.current;
    if (policy.enabled) {
      const removed = await runDexieAutoCleanup(db, policy, new Set([rec.recordId]));
      removedCount = removed.length;
      if (removedCount > 0) {
        const removedSet = new Set(removed);
        setSelectedIds((prev) => {
          const next = new Set(prev);
          for (const id of removedSet) next.delete(id);
          return next;
        });
      }
    }
    setActiveRecord(rec);
    await refreshDb();
    return removedCount;
  }

  async function handleBackendExtract() {
    if (!videoUrl.trim()) return;
    stopPolling();
    setErrorMsg("");
    setExtracting(true);
    setStatusMsg("正在提交给自部署后端提取真实字幕与评论…");
    const submitRoot = apiRoot;
    const submitToken = backendToken.trim();
    try {
      const headers: Record<string, string> = { "Content-Type": "application/json" };
      if (submitToken) headers.Authorization = `Bearer ${submitToken}`;
      const resp = await fetch(`${submitRoot}/api/extract`, {
        method: "POST",
        headers,
        body: JSON.stringify({ url: videoUrl.trim(), include_comments: extractIncludeComments }),
      });
      const rawText = await resp.text();
      let data: any = {};
      try {
        data = rawText ? JSON.parse(rawText) : {};
      } catch {
        data = {};
      }
      if (!resp.ok) throw new Error(data.detail || rawText.slice(0, 160) || `HTTP ${resp.status}`);
      const taskId: string = data.task_id;
      setActiveTaskId(taskId);

      const controller = new AbortController();
      pollAbortRef.current = controller;

      const scheduleNextPoll = () => {
        if (controller.signal.aborted) return;
        pollTimerRef.current = window.setTimeout(async () => {
          if (controller.signal.aborted) return;
          try {
            const stResp = await fetch(`${submitRoot}/api/tasks/${encodeURIComponent(taskId)}`, {
              headers,
              signal: controller.signal,
            });
            const stText = await stResp.text();
            let st: any = {};
            try {
              st = stText ? JSON.parse(stText) : {};
            } catch {
              st = {};
            }
            if (!stResp.ok) {
              stopPolling();
              setExtracting(false);
              setActiveTaskId(null);
              setErrorMsg(st.detail || `轮询任务状态失败：HTTP ${stResp.status}`);
              return;
            }
            if (st.stage) setStatusMsg(st.stage);
            if (st.status === "done" && st.result) {
              stopPolling();
              setExtracting(false);
              setActiveTaskId(null);
              const r = st.result;
              const now = Date.now();
              const videoKey = `${r.metadata.platform}:${r.metadata.videoId}:p${r.metadata.pageNumber || 1}`;
              const existing = await db.records.where("videoKey").equals(videoKey).first();
              const record: VideoRecord = {
                recordId: existing?.recordId ?? `web_${crypto.randomUUID().slice(0, 12)}`,
                videoKey,
                metadata: r.metadata,
                recordStatus: existing?.recordStatus ?? "NORMAL",
                isFavorite: existing?.isFavorite ?? false,
                isWatchLater: existing?.isWatchLater ?? false,
                isLocked: existing?.isLocked ?? false,
                collectionIds: existing?.collectionIds ?? [],
                tagNames: existing?.tagNames ?? [],
                createdAtMs: existing?.createdAtMs ?? now,
                updatedAtMs: now,
                lastUsedAtMs: now,
                transcript: r.transcript ?? existing?.transcript,
                comments: r.comments ?? existing?.comments,
                analysis: existing?.analysis,
              };
              const cleaned = await saveRecordToDb(record);
              const cleanSuffix = cleaned > 0 ? `（已按 LRU 自动清理 ${cleaned} 条普通记录）` : "";
              setStatusMsg(
                `提取成功：${record.metadata.title}（字幕 ${record.transcript?.wordCount ?? 0} 字 · 精选评论 ${record.comments?.curatedComments?.length ?? 0} 条）${cleanSuffix}`,
              );
              return;
            }
            if (st.status === "failed" || st.status === "cancelled") {
              stopPolling();
              setExtracting(false);
              setActiveTaskId(null);
              setErrorMsg(st.error || (st.status === "cancelled" ? "任务已取消" : "提取失败"));
              return;
            }
            scheduleNextPoll();
          } catch (err) {
            if ((err as Error).name === "AbortError") return;
            stopPolling();
            setExtracting(false);
            setActiveTaskId(null);
            setErrorMsg(`轮询任务状态失败：${(err as Error).message}`);
          }
        }, 1500);
      };

      scheduleNextPoll();
    } catch (e) {
      setExtracting(false);
      setErrorMsg(`提交失败：${(e as Error).message}`);
    }
  }

  async function handleCancelTask() {
    if (!activeTaskId) return;
    try {
      const headers: Record<string, string> = {};
      if (backendToken.trim()) headers.Authorization = `Bearer ${backendToken.trim()}`;
      await fetch(`${apiRoot}/api/tasks/${activeTaskId}/cancel`, { method: "POST", headers });
      setStatusMsg("已发送取消请求…");
    } catch {
      // ignore
    }
  }

  async function handleManualImport() {
    if (!manualSubRaw.trim() && !manualCommentsRaw.trim()) {
      setErrorMsg("请至少粘贴字幕正文（SRT/VTT/JSON/纯文本）或评论文本。");
      return;
    }
    setErrorMsg("");
    const now = Date.now();
    const vid = `imp_${now.toString(36)}`;
    const parsedCues = manualSubRaw.trim() ? parseRawSubtitle(manualSubRaw) : [];
    const cleaned = deduplicateAndCleanCues(parsedCues);
    const rawCommentLines = manualCommentsRaw
      .split(/\n+/)
      .map((l) => l.trim())
      .filter(Boolean)
      .map<VideoComment>((line, idx) => ({
        commentId: `imp_c_${idx + 1}`,
        videoId: vid,
        author: "导入评论",
        text: line,
        likes: 0,
        replyCount: 0,
      }));
    const curated = curateComments(rawCommentLines, 40);

    const rec: VideoRecord = {
      recordId: `web_${crypto.randomUUID().slice(0, 12)}`,
      videoKey: `${manualPlatform}:${vid}:p1`,
      metadata: {
        platform: manualPlatform,
        videoId: vid,
        pageNumber: 1,
        canonicalUrl: manualUrl.trim() || `local://${vid}`,
        title: manualTitle.trim() || `手动导入字幕 ${new Date(now).toLocaleTimeString()}`,
      },
      recordStatus: "NORMAL",
      isFavorite: false,
      isWatchLater: false,
      isLocked: false,
      collectionIds: [],
      tagNames: [],
      createdAtMs: now,
      updatedAtMs: now,
      lastUsedAtMs: now,
      transcript: cleaned.cleanText
        ? {
            languageCode: "auto",
            languageName: "导入字幕",
            isAutoGenerated: false,
            cleanText: cleaned.cleanText,
            rawSubtitle: manualSubRaw,
            cues: cleaned.cues,
            wordCount: countReadableUnits(cleaned.cleanText),
          }
        : undefined,
      comments: rawCommentLines.length
        ? {
            platform: manualPlatform,
            videoId: vid,
            sourceMethod: "纯前端导入与规则精选",
            statusNote: `导入 ${rawCommentLines.length} 条，规则精选 ${curated.length} 条`,
            rawFetchedCount: rawCommentLines.length,
            filteredCount: curated.length,
            fetchedAtMs: now,
            rawComments: rawCommentLines,
            curatedComments: curated,
          }
        : undefined,
    };
    const lruRemovedCount = await saveRecordToDb(rec);
    setManualTitle("");
    setManualUrl("");
    setManualSubRaw("");
    setManualCommentsRaw("");
    const cleanSuffix = lruRemovedCount > 0 ? `（已按 LRU 自动清理 ${lruRemovedCount} 条普通记录）` : "";
    setStatusMsg(`已清洗并保存到本地 IndexedDB 资料库：${rec.metadata.title}${cleanSuffix}`);
  }

  const singleMaterial = useMemo(() => {
    if (!activeRecord) return "";
    return composeSingleVideoMaterial(activeRecord, {
      templateId,
      includePrompt,
      includeComments: includeCommentsInPrompt,
      viewingPurpose,
    });
  }, [activeRecord, templateId, includePrompt, includeCommentsInPrompt, viewingPurpose]);

  const singleEstimate = useMemo(() => estimateTokens(singleMaterial), [singleMaterial]);

  const multiBundle = useMemo(() => {
    const picked = records.filter((r) => selectedIds.has(r.recordId));
    if (picked.length === 0) return null;
    return composeMultiVideoMaterial(picked, {
      includeSubtitles: true,
      includeCuratedComments: includeCommentsInPrompt,
      includeMetadata: true,
      includeExistingAnalysis: false,
      includePrompt,
      templateId: templateId === "default_comprehensive" ? "multi_video_compare" : templateId,
      viewingPurpose,
    });
  }, [records, selectedIds, includeCommentsInPrompt, includePrompt, templateId, viewingPurpose]);

  const filteredRecords = useMemo(() => {
    const q = search.trim().toLowerCase();
    const list = records.filter((r) => {
      if (filterCol && !r.collectionIds.includes(filterCol)) return false;
      if (!q) return true;
      return (
        r.metadata.title.toLowerCase().includes(q) ||
        r.tagNames.some((t) => t.toLowerCase().includes(q)) ||
        (r.transcript?.cleanText.toLowerCase().includes(q) ?? false)
      );
    });
    return [...list].sort((a, b) => {
      if (sortBy === "title") return a.metadata.title.localeCompare(b.metadata.title);
      if (sortBy === "used") return (b.lastUsedAtMs || 0) - (a.lastUsedAtMs || 0);
      return (b.updatedAtMs || 0) - (a.updatedAtMs || 0);
    });
  }, [records, search, filterCol, sortBy]);

  async function copyToClipboard(text: string, label: string) {
    if (!text.trim()) return;
    setErrorMsg("");
    try {
      if (navigator.clipboard?.writeText) {
        await navigator.clipboard.writeText(text);
      } else {
        throw new Error("clipboard unavailable");
      }
      setStatusMsg(`已复制${label}（${text.length} 字符），可直接粘贴到任意 AI 客户端。`);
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
          setStatusMsg(`已复制${label}（${text.length} 字符），可直接粘贴到任意 AI 客户端。`);
        } else {
          setErrorMsg(`复制${label}失败：当前浏览器限制剪贴板权限，请手动全选复制。`);
        }
      } catch {
        setErrorMsg(`复制${label}失败：当前非 HTTPS 环境不支持自动复制，请手动全选复制。`);
      }
    }
  }

  function downloadFile(name: string, content: string, mime = "text/plain;charset=utf-8") {
    const blob = new Blob([content], { type: mime });
    const url = URL.createObjectURL(blob);
    const a = document.createElement("a");
    a.href = url;
    a.download = name;
    document.body.appendChild(a);
    a.click();
    document.body.removeChild(a);
    setTimeout(() => URL.revokeObjectURL(url), 1000);
  }

  const canRunOptionalLlm = Boolean(llmApiKey.trim() || isLoopbackBaseUrl(llmBaseUrl));

  return (
    <div className="app-shell">
      <header className="topbar">
        <div className="brand">
          <h1>VideoTranscript Web</h1>
          <span className={backendAvailable ? "pill ok" : "pill"}>{backendAvailable ? "自部署完整模式" : "纯前端本地模式"}</span>
        </div>
        <nav className="tabs">
          <button className={tab === "extract" ? "active" : ""} onClick={() => setTab("extract")}>提取 / 导入</button>
          <button className={tab === "library" ? "active" : ""} onClick={() => setTab("library")}>资料库 ({records.length})</button>
          <button className={tab === "settings" ? "active" : ""} onClick={() => setTab("settings")}>设置与清理</button>
        </nav>
      </header>

      <div className="banner">{backendInfo}</div>
      {statusMsg && <div className="msg ok">{statusMsg}</div>}
      {errorMsg && <div className="msg err">{errorMsg}</div>}

      {tab === "extract" && (
        <div className="grid">
          <section className="card">
            <h2>1. 链接自动提取（需自部署后端）</h2>
            {!backendAvailable && (
              <p className="hint">
                受浏览器跨域限制，纯前端静态页无法直接抓 B站/YouTube 原始接口。请通过 <code>docker compose up -d</code> 启动本地后端，或使用下方纯前端导入 / 浏览器扩展。
              </p>
            )}
            <div className="row">
              <input
                className="input"
                placeholder="粘贴 Bilibili 或 YouTube 视频链接…"
                value={videoUrl}
                onChange={(e) => setVideoUrl(e.target.value)}
                disabled={!backendAvailable || extracting}
              />
              {!extracting ? (
                <button className="btn primary" disabled={!backendAvailable || !videoUrl.trim()} onClick={handleBackendExtract}>
                  开始提取
                </button>
              ) : (
                <button className="btn danger" onClick={handleCancelTask}>取消任务</button>
              )}
            </div>
            <label className="check">
              <input type="checkbox" checked={extractIncludeComments} onChange={(e) => setExtractIncludeComments(e.target.checked)} />
              同时采集精选评论
            </label>

            <hr />
            <h2>2. 纯前端字幕与评论导入清洗（免后端）</h2>
            <div className="row">
              <select className="input small" value={manualPlatform} onChange={(e) => setManualPlatform(e.target.value as VideoPlatform)}>
                <option value="YOUTUBE">YouTube</option>
                <option value="BILIBILI">Bilibili</option>
              </select>
              <input className="input" placeholder="视频标题" value={manualTitle} onChange={(e) => setManualTitle(e.target.value)} />
            </div>
            <input className="input" placeholder="视频链接（可选）" value={manualUrl} onChange={(e) => setManualUrl(e.target.value)} />
            <div className="row">
              <label className="btn">
                上传 SRT / VTT / JSON / TXT 文件
                <input
                  type="file"
                  accept=".srt,.vtt,.txt,.json,.xml"
                  hidden
                  onChange={async (e) => {
                    const file = e.target.files?.[0];
                    if (!file) return;
                    if (!manualTitle) setManualTitle(file.name.replace(/\.[^.]+$/, ""));
                    setManualSubRaw(await file.text());
                    e.target.value = "";
                  }}
                />
              </label>
            </div>
            <textarea
              className="textarea"
              rows={5}
              placeholder="粘贴 SRT / VTT / Bilibili JSON / YouTube JSON3 / 纯文本字幕…"
              value={manualSubRaw}
              onChange={(e) => setManualSubRaw(e.target.value)}
            />
            <textarea
              className="textarea"
              rows={3}
              placeholder="可选：每行粘贴一条评论，自动执行广告过滤与精选评分…"
              value={manualCommentsRaw}
              onChange={(e) => setManualCommentsRaw(e.target.value)}
            />
            <button className="btn primary" onClick={handleManualImport}>清洗并保存到本地资料库</button>
          </section>

          <section className="card">
            <h2>3. 提示词模板拼接与一键复制（免登录 AI）</h2>
            {!activeRecord ? (
              <p className="hint">提取、导入或在「资料库」点击任意视频后，这里会自动组合提示词、字幕与精选评论，一键复制即可粘贴给任意 AI 客户端。</p>
            ) : (
              <>
                <div className="row between">
                  <strong>{activeRecord.metadata.title}</strong>
                  <span className="hint">约 {singleEstimate.charCount} 字 · ~{singleEstimate.estimatedTokens} tokens (±20%)</span>
                </div>
                <select className="input" value={templateId} onChange={(e) => setTemplateId(e.target.value)}>
                  {BUILT_IN_TEMPLATES.map((t) => (
                    <option key={t.id} value={t.id}>{t.name} — {t.description}</option>
                  ))}
                </select>
                <input
                  className="input"
                  placeholder="本次观看目的（可选）"
                  value={viewingPurpose}
                  onChange={(e) => setViewingPurpose(e.target.value)}
                />
                <div className="row">
                  <label className="check"><input type="checkbox" checked={includePrompt} onChange={(e) => setIncludePrompt(e.target.checked)} /> 附加提示词</label>
                  <label className="check"><input type="checkbox" checked={includeCommentsInPrompt} onChange={(e) => setIncludeCommentsInPrompt(e.target.checked)} /> 附精选评论</label>
                </div>
                <div className="row wrap">
                  <button className="btn primary" onClick={() => copyToClipboard(singleMaterial, "完整分析材料")}>一键复制完整材料</button>
                  <button className="btn" onClick={() => downloadFile(`${activeRecord.metadata.videoId}.md`, singleMaterial, "text/markdown")}>导出 MD</button>
                  <button className="btn" onClick={() => downloadFile(`${activeRecord.metadata.videoId}.txt`, activeRecord.transcript?.cleanText ?? "")}>导出 TXT</button>
                  {canRunOptionalLlm && (
                    <button
                      className="btn"
                      disabled={llmBusy}
                      onClick={async () => {
                        llmAbortRef.current?.abort();
                        const controller = new AbortController();
                        llmAbortRef.current = controller;
                        const targetRecordId = activeRecord.recordId;
                        setErrorMsg("");
                        setLlmBusy(true);
                        setLlmOutput("");
                        try {
                          const res = await runOptionalLlmChat(
                            { baseUrl: llmBaseUrl, apiKey: llmApiKey, model: llmModel },
                            "你是严谨的视频分析助手，严格基于提供的数据作答。",
                            singleMaterial,
                            controller.signal,
                          );
                          if (controller.signal.aborted || activeRecordIdRef.current !== targetRecordId) return;
                          setLlmOutput(res.content);
                          setStatusMsg(`可选 API 分析完成（${res.modelUsed}，${res.promptTokens + res.completionTokens} tokens）`);
                        } catch (e) {
                          if ((e as Error).name === "AbortError") return;
                          setErrorMsg(`可选 API 调用失败：${(e as Error).message}`);
                        } finally {
                          if (llmAbortRef.current === controller) setLlmBusy(false);
                        }
                      }}
                    >
                      {llmBusy ? "分析中…" : "可选 API 分析"}
                    </button>
                  )}
                </div>
                {llmOutput && <pre className="output">{llmOutput}</pre>}
                <details open>
                  <summary>清洗后字幕预览（{activeRecord.transcript?.wordCount ?? 0} 字/词）</summary>
                  <pre className="output">
                    {activeRecord.transcript?.cues?.length
                      ? activeRecord.transcript.cues.slice(0, 120).map((c) => `[${formatClock(c.startMs)}] ${c.text}`).join("\n")
                      : activeRecord.transcript?.cleanText || "无字幕"}
                  </pre>
                </details>
                {activeRecord.comments?.curatedComments?.length ? (
                  <details>
                    <summary>精选评论（{activeRecord.comments.curatedComments.length} 条 · 每条可复制）</summary>
                    <div className="comment-list">
                      {activeRecord.comments.curatedComments.map((c) => (
                        <div key={c.commentId} className="comment-row">
                          <div className="row between">
                            <strong>@{c.author}</strong>
                            <div>
                              <span className="hint">👍 {c.likes}</span>{" "}
                              <button className="btn tiny" onClick={() => copyToClipboard(c.text, "单条评论")}>复制</button>
                            </div>
                          </div>
                          <div>{c.text}</div>
                        </div>
                      ))}
                    </div>
                  </details>
                ) : null}
              </>
            )}
          </section>
        </div>
      )}

      {tab === "library" && (
        <section className="card">
          <div className="row wrap between">
            <h2>本地字幕资料库（IndexedDB · 共 {records.length} 条）</h2>
            <div className="row wrap">
              <button
                className="btn"
                onClick={async () => {
                  const bundle = await exportTransferBundle(db, "VideoTranscript-Web");
                  downloadFile("videotranscript_library_v1.json", JSON.stringify(bundle, null, 2), "application/json");
                }}
              >
                导出跨端 JSON (Schema v1)
              </button>
              <label className="btn">
                导入跨端 JSON
                <input
                  type="file"
                  accept=".json"
                  hidden
                  onChange={async (e) => {
                    const f = e.target.files?.[0];
                    if (!f) return;
                    setErrorMsg("");
                    try {
                      const n = await importTransferBundle(db, await f.text());
                      await refreshDb();
                      setStatusMsg(`成功导入 ${n} 条跨端视频记录`);
                    } catch (err) {
                      setErrorMsg(`导入失败：${(err as Error).message}`);
                    } finally {
                      e.target.value = "";
                    }
                  }}
                />
              </label>
            </div>
          </div>

          <div className="row wrap">
            <input className="input" placeholder="全文搜索标题、标签或字幕正文…" value={search} onChange={(e) => setSearch(e.target.value)} />
            <select className="input small" value={sortBy} onChange={(e) => setSortBy(e.target.value as "updated" | "used" | "title")}>
              <option value="updated">最近提取</option>
              <option value="used">最近使用</option>
              <option value="title">标题排序</option>
            </select>
            <select className="input small" value={filterCol} onChange={(e) => setFilterCol(e.target.value)}>
              <option value="">全部分组</option>
              {collections.map((c) => (
                <option key={c.id} value={c.id}>{c.name}</option>
              ))}
            </select>
            <input className="input small" placeholder="新建分组名" value={newColName} onChange={(e) => setNewColName(e.target.value)} />
            <button
              className="btn"
              onClick={async () => {
                if (!newColName.trim()) return;
                await db.collections.put({ id: `col_${Date.now()}`, name: newColName.trim(), createdAtMs: Date.now() });
                setNewColName("");
                refreshDb();
              }}
            >
              + 分组
            </button>
            {filterCol && (
              <button
                className="btn danger"
                onClick={async () => {
                  await deleteCollectionKeepVideos(db, filterCol);
                  setFilterCol("");
                  refreshDb();
                  setStatusMsg("已删除分组（视频记录完整保留）");
                }}
              >
                删除当前分组
              </button>
            )}
          </div>

          {multiBundle && (
            <div className="multi-box">
              <div className="row wrap between">
                <strong>多视频联合处理（已选 {selectedIds.size} 个 · 约 {multiBundle.estimate.charCount} 字 / ~{multiBundle.estimate.estimatedTokens} tokens ±20%）</strong>
                <div className="row wrap">
                  <button className="btn primary" onClick={() => copyToClipboard(multiBundle.fullText, "多视频联合材料")}>一键复制</button>
                  <button className="btn" onClick={() => downloadFile(`multi_${selectedIds.size}.md`, multiBundle.fullText, "text/markdown")}>导出 MD</button>
                  {multiBundle.needsChunkedDelivery &&
                    splitIntoChunks(multiBundle.fullText).map((chunk, i, arr) => (
                      <button key={i} className="btn tiny" onClick={() => copyToClipboard(chunk, `第 ${i + 1}/${arr.length} 段`)}>
                        复制第 {i + 1}/{arr.length} 段
                      </button>
                    ))}
                  {collections.length > 0 && (
                    <select
                      className="input small"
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
                    className="btn danger"
                    onClick={async () => {
                      if (!confirm(`确认删除选中的 ${selectedIds.size} 条记录？`)) return;
                      const ids = Array.from(selectedIds);
                      await db.records.bulkDelete(ids);
                      if (activeRecord && selectedIds.has(activeRecord.recordId)) setActiveRecord(null);
                      setSelectedIds(new Set());
                      refreshDb();
                    }}
                  >
                    批量删除 ({selectedIds.size})
                  </button>
                </div>
              </div>
            </div>
          )}

          <div className="record-list">
            {filteredRecords.map((rec) => (
              <div key={rec.recordId} className="record-item">
                <div className="row between">
                  <div className="check">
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
                      className="link"
                      onClick={async () => {
                        const now = Date.now();
                        await db.records.update(rec.recordId, { lastUsedAtMs: now });
                        setActiveRecord({ ...rec, lastUsedAtMs: now });
                        refreshDb();
                        setTab("extract");
                      }}
                    >
                      {rec.metadata.title}
                    </span>
                  </div>
                  <div className="row wrap">
                    {collections.length > 0 && (
                      <select
                        className="input small"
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
                        <option value="">分组 ({(rec.collectionIds ?? []).length})</option>
                        {collections.map((c) => (
                          <option key={c.id} value={c.id}>
                            {(rec.collectionIds ?? []).includes(c.id) ? "✓ 移出：" : "+ 加入："}
                            {c.name}
                          </option>
                        ))}
                      </select>
                    )}
                    <button
                      className="btn tiny"
                      onClick={async () => {
                        const nextFav = !rec.isFavorite;
                        await db.records.update(rec.recordId, {
                          isFavorite: nextFav,
                          recordStatus: deriveRecordStatus(nextFav, rec.isWatchLater, rec.isLocked, rec.recordStatus),
                        });
                        refreshDb();
                      }}
                    >
                      {rec.isFavorite ? "★ 已收藏" : "☆ 收藏"}
                    </button>
                    <button
                      className="btn tiny"
                      onClick={async () => {
                        const nextLocked = !rec.isLocked;
                        await db.records.update(rec.recordId, {
                          isLocked: nextLocked,
                          recordStatus: deriveRecordStatus(rec.isFavorite, rec.isWatchLater, nextLocked, rec.recordStatus),
                        });
                        refreshDb();
                      }}
                    >
                      {rec.isLocked ? "🔒 已锁" : "锁定"}
                    </button>
                    <button
                      className="btn tiny danger"
                      onClick={async () => {
                        await db.records.delete(rec.recordId);
                        if (selectedIds.has(rec.recordId)) {
                          const next = new Set(selectedIds);
                          next.delete(rec.recordId);
                          setSelectedIds(next);
                        }
                        if (activeRecord?.recordId === rec.recordId) setActiveRecord(null);
                        refreshDb();
                      }}
                    >
                      删除
                    </button>
                  </div>
                </div>
                <div className="hint">
                  {rec.metadata.platform} · {rec.transcript?.wordCount ?? 0} 字 · 精选评论 {rec.comments?.curatedComments?.length ?? 0} 条 · 更新于 {new Date(rec.updatedAtMs).toLocaleString()}
                </div>
              </div>
            ))}
          </div>
        </section>
      )}

      {tab === "settings" && (
        <div className="grid">
          <section className="card">
            <h2>自部署后端与可选 API 配置</h2>
            <label className="field">
              <span>自部署后端地址（同域部署时留空即可）</span>
              <input className="input" value={backendBaseUrl} onChange={(e) => setBackendBaseUrl(e.target.value)} placeholder="例如 http://127.0.0.1:8765" />
            </label>
            <label className="field">
              <span>后端访问令牌 ACCESS_TOKEN（公网部署时填写，本地留空）</span>
              <input className="input" type="password" value={backendToken} onChange={(e) => setBackendToken(e.target.value)} />
            </label>
            <hr />
            <label className="field">
              <span>可选 OpenAI 兼容 Base URL（需目标服务支持浏览器 CORS）</span>
              <input className="input" value={llmBaseUrl} onChange={(e) => setLlmBaseUrl(e.target.value)} />
            </label>
            <label className="field">
              <span>模型名称</span>
              <input className="input" value={llmModel} onChange={(e) => setLlmModel(e.target.value)} />
            </label>
            <label className="field">
              <span>API Key（仅保存在当前浏览器 localStorage）</span>
              <input className="input" type="password" value={llmApiKey} onChange={(e) => setLlmApiKey(e.target.value)} />
            </label>
            <div className="row wrap">
              <button
                className="btn primary"
                onClick={() => {
                  localStorage.setItem("vt_backend_url", backendBaseUrl.trim());
                  localStorage.setItem("vt_backend_token", backendToken.trim());
                  localStorage.setItem("vt_llm_base", llmBaseUrl.trim());
                  localStorage.setItem("vt_llm_model", llmModel.trim());
                  localStorage.setItem("vt_llm_key", llmApiKey.trim());
                  probeBackend();
                  setStatusMsg("本地设置已保存");
                }}
              >
                保存配置
              </button>
              <button
                className="btn"
                onClick={async () => {
                  setErrorMsg("");
                  try {
                    const msg = await testOptionalLlmConnection({ baseUrl: llmBaseUrl, apiKey: llmApiKey, model: llmModel });
                    setStatusMsg(msg);
                  } catch (e) {
                    setErrorMsg(`测试失败：${(e as Error).message}`);
                  }
                }}
              >
                测试可选 API
              </button>
            </div>
          </section>

          <section className="card">
            <h2>本地资料库自动清理（LRU · 默认关闭）</h2>
            <p className="hint">收藏、待看、手动锁定记录默认受保护，不计入普通记录上限。</p>
            <label className="check">
              <input
                type="checkbox"
                checked={cleanupPolicy.enabled}
                onChange={(e) => {
                  const next = { ...cleanupPolicy, enabled: e.target.checked };
                  setCleanupPolicy(next);
                  localStorage.setItem("vt_cleanup_policy", JSON.stringify(next));
                }}
              />
              启用自动清理
            </label>
            <div className="row">
              <label className="field">
                <span>最多保留普通记录数</span>
                <input
                  className="input"
                  type="number"
                  min={1}
                  value={maxRecordsDraft}
                  onChange={(e) => {
                    const raw = e.target.value;
                    setMaxRecordsDraft(raw);
                    const parsed = parseInt(raw, 10);
                    if (Number.isFinite(parsed) && parsed >= 1) {
                      const next = { ...cleanupPolicy, maxNormalRecords: parsed };
                      setCleanupPolicy(next);
                      localStorage.setItem("vt_cleanup_policy", JSON.stringify(next));
                    }
                  }}
                  onBlur={() => {
                    const parsed = parseInt(maxRecordsDraft, 10);
                    const clamped = Number.isFinite(parsed) && parsed >= 1 ? parsed : cleanupPolicy.maxNormalRecords;
                    setMaxRecordsDraft(String(clamped));
                    const next = { ...cleanupPolicy, maxNormalRecords: clamped };
                    setCleanupPolicy(next);
                    localStorage.setItem("vt_cleanup_policy", JSON.stringify(next));
                  }}
                />
              </label>
            </div>
            <button
              className="btn"
              disabled={!cleanupPolicy.enabled}
              onClick={async () => {
                const activeProtected = activeRecord ? new Set([activeRecord.recordId]) : new Set<string>();
                const removed = await runDexieAutoCleanup(db, cleanupPolicy, activeProtected);
                if (removed.length > 0) {
                  const removedSet = new Set(removed);
                  setSelectedIds((prev) => {
                    const next = new Set(prev);
                    for (const id of removedSet) next.delete(id);
                    return next;
                  });
                }
                await refreshDb();
                setStatusMsg(`已按 LRU 清理 ${removed.length} 条普通记录`);
              }}
            >
              立即执行一次 LRU 清理
            </button>
          </section>

          <section className="card">
            <h2>关于、分享与开源共建</h2>
            <p className="hint">
              <strong>VideoTranscript v3.1.0</strong>（GPL-3.0 免费开源 · 本地优先 · 无广告无付费墙）<br />
              开发者：<strong>Raelon Veritas Lee (@roclee2692)</strong>
            </p>
            <p className="hint">
              欢迎转发分享给需要的朋友，也欢迎通过 GitHub Star、Issue 或 Pull Request 参与共建；如觉得省时好用，欢迎通过 GitHub Sponsors 自愿捐赠支持维护。
            </p>
            <div className="row wrap">
              <button
                className="btn primary"
                onClick={() => {
                  const shareText =
                    "推荐免费开源（GPL-3.0）、本地优先的 B站/YouTube 字幕资料库与 AI 观看决策助手 VideoTranscript：\n" +
                    "项目主页：https://github.com/roclee2692/VideoTranscript\n" +
                    "发行版下载：https://github.com/roclee2692/VideoTranscript/releases/latest";
                  copyToClipboard(shareText, "项目分享文案与下载链接");
                }}
              >
                复制分享链接
              </button>
              <a className="btn" href="https://github.com/roclee2692/VideoTranscript/releases/latest" target="_blank" rel="noreferrer">
                最新发行版下载
              </a>
              <a className="btn" href="https://github.com/roclee2692/VideoTranscript/blob/main/CONTRIBUTING.md" target="_blank" rel="noreferrer">
                参与开源贡献 (PR)
              </a>
              <a className="btn" href="https://github.com/roclee2692" target="_blank" rel="noreferrer">
                开发者主页
              </a>
              <a className="btn" href="https://github.com/sponsors/roclee2692" target="_blank" rel="noreferrer">
                ♥ 捐赠支持 (Sponsors)
              </a>
            </div>
          </section>
        </div>
      )}
    </div>
  );
}
