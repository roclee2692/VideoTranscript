import Dexie, { type Table } from "dexie";
import type {
  AutoCleanupPolicy,
  LibraryCollection,
  LibraryTag,
  RecordStatus,
  TransferBundleV1,
  VideoRecord,
} from "./types.ts";

export class VideoTranscriptDexieDB extends Dexie {
  records!: Table<VideoRecord, string>;
  collections!: Table<LibraryCollection, string>;
  tags!: Table<LibraryTag, string>;

  constructor(name = "VideoTranscriptLibraryDB") {
    super(name);
    this.version(1).stores({
      records: "recordId, videoKey, metadata.platform, updatedAtMs, lastUsedAtMs, isFavorite, isWatchLater, isLocked, *collectionIds, *tagNames",
      collections: "id, name, createdAtMs",
      tags: "id, &name, createdAtMs",
    });
  }
}

export const DEFAULT_CLEANUP_POLICY: AutoCleanupPolicy = {
  enabled: false,
  mode: "max_count",
  maxNormalRecords: 50,
  maxAgeDays: 30,
  orderBy: "lru_last_used",
  protectFavorites: true,
  protectWatchLater: true,
  protectLocked: true,
  protectProcessed: false,
};

export function isRecordProtected(rec: VideoRecord, policy: AutoCleanupPolicy, activeIds: Set<string> = new Set()): boolean {
  if (activeIds.has(rec.recordId)) return true;
  if (policy.protectFavorites && (rec.isFavorite || rec.recordStatus === "FAVORITE")) return true;
  if (policy.protectWatchLater && (rec.isWatchLater || rec.recordStatus === "WATCH_LATER")) return true;
  if (policy.protectLocked && (rec.isLocked || rec.recordStatus === "LOCKED")) return true;
  if (policy.protectProcessed && rec.recordStatus === "PROCESSED") return true;
  return false;
}

export async function runDexieAutoCleanup(
  db: VideoTranscriptDexieDB,
  policy: AutoCleanupPolicy,
  activeIds: Set<string> = new Set(),
  nowMs = Date.now(),
): Promise<string[]> {
  if (!policy.enabled || policy.mode === "never") return [];
  const all = await db.records.toArray();
  const normal = all.filter((r) => !isRecordProtected(r, policy, activeIds));
  const sorted = [...normal].sort((a, b) => {
    const ta = policy.orderBy === "lru_last_used" ? a.lastUsedAtMs || a.updatedAtMs : a.createdAtMs || a.updatedAtMs;
    const tb = policy.orderBy === "lru_last_used" ? b.lastUsedAtMs || b.updatedAtMs : b.createdAtMs || b.updatedAtMs;
    return ta - tb;
  });

  let victims: VideoRecord[] = [];
  if (policy.mode === "max_count") {
    const overflow = Math.max(0, sorted.length - Math.max(1, policy.maxNormalRecords));
    victims = sorted.slice(0, overflow);
  } else if (policy.mode === "max_age_days") {
    const cutoff = nowMs - Math.max(1, policy.maxAgeDays) * 86_400_000;
    victims = sorted.filter((r) => {
      const ts = policy.orderBy === "lru_last_used" ? r.lastUsedAtMs || r.updatedAtMs : r.createdAtMs || r.updatedAtMs;
      return ts < cutoff;
    });
  }

  if (victims.length === 0) return [];
  const ids = victims.map((v) => v.recordId);
  await db.records.bulkDelete(ids);
  return ids;
}

export async function deleteCollectionKeepVideos(db: VideoTranscriptDexieDB, collectionId: string): Promise<void> {
  await db.transaction("rw", db.collections, db.records, async () => {
    await db.collections.delete(collectionId);
    const affected = await db.records.where("collectionIds").equals(collectionId).toArray();
    for (const rec of affected) {
      await db.records.update(rec.recordId, {
        collectionIds: rec.collectionIds.filter((id) => id !== collectionId),
      });
    }
  });
}

export async function exportTransferBundle(
  db: VideoTranscriptDexieDB,
  sourceApp: string,
  recordIds?: string[],
): Promise<TransferBundleV1> {
  const records = recordIds?.length
    ? (await db.records.bulkGet(recordIds)).filter((r): r is VideoRecord => Boolean(r))
    : await db.records.toArray();
  const collections = await db.collections.toArray();
  const tags = await db.tags.toArray();
  return {
    schemaVersion: 1,
    exportedAtMs: Date.now(),
    sourceApp,
    collections,
    tags,
    records,
  };
}

export function deriveRecordStatus(
  isFavorite: boolean,
  isWatchLater: boolean,
  isLocked: boolean,
  current: RecordStatus = "NORMAL",
): RecordStatus {
  if (isLocked) return "LOCKED";
  if (isFavorite) return "FAVORITE";
  if (isWatchLater) return "WATCH_LATER";
  if (current === "PROCESSED") return "PROCESSED";
  return "NORMAL";
}

export function normalizeImportedRecord(raw: Partial<VideoRecord>): VideoRecord {
  const now = Date.now();
  const meta = raw.metadata ?? {
    platform: "YOUTUBE" as const,
    videoId: raw.recordId || `imp_${now.toString(36)}`,
    pageNumber: 1,
    canonicalUrl: "",
    title: "未命名视频",
  };
  const pageNumber = Number(meta.pageNumber) > 0 ? Number(meta.pageNumber) : 1;
  const videoKey = raw.videoKey || `${meta.platform}:${meta.videoId}:p${pageNumber}`;
  const isFavorite = Boolean(raw.isFavorite);
  const isWatchLater = Boolean(raw.isWatchLater);
  const isLocked = Boolean(raw.isLocked);
  const recordStatus = deriveRecordStatus(isFavorite, isWatchLater, isLocked, raw.recordStatus ?? "NORMAL");
  return {
    recordId: raw.recordId || `imp_${now.toString(36)}_${Math.random().toString(36).slice(2, 7)}`,
    videoKey,
    metadata: { ...meta, pageNumber },
    recordStatus,
    isFavorite,
    isWatchLater,
    isLocked,
    collectionIds: Array.isArray(raw.collectionIds) ? raw.collectionIds.filter((x): x is string => typeof x === "string") : [],
    tagNames: Array.isArray(raw.tagNames) ? raw.tagNames.filter((x): x is string => typeof x === "string") : [],
    createdAtMs: Number(raw.createdAtMs) > 0 ? Number(raw.createdAtMs) : now,
    updatedAtMs: Number(raw.updatedAtMs) > 0 ? Number(raw.updatedAtMs) : now,
    lastUsedAtMs: Number(raw.lastUsedAtMs) > 0 ? Number(raw.lastUsedAtMs) : Number(raw.updatedAtMs) || now,
    transcript: raw.transcript,
    comments: raw.comments,
    analysis: raw.analysis,
  };
}

export async function importTransferBundle(db: VideoTranscriptDexieDB, rawJson: string): Promise<number> {
  const parsed = JSON.parse(rawJson) as Partial<TransferBundleV1>;
  if (!parsed || !Array.isArray(parsed.records)) {
    throw new Error("无效的 VideoTranscript JSON 资料包格式");
  }
  const normalizedRecords = parsed.records.map((r) => normalizeImportedRecord(r));
  await db.transaction("rw", db.collections, db.tags, db.records, async () => {
    if (Array.isArray(parsed.collections)) {
      await db.collections.bulkPut(parsed.collections);
    }
    if (Array.isArray(parsed.tags)) {
      for (const t of parsed.tags) {
        if (!t?.name) continue;
        const exists = await db.tags.where("name").equalsIgnoreCase(t.name).first();
        if (!exists) await db.tags.put(t);
      }
    }
    await db.records.bulkPut(normalizedRecords);
  });
  return normalizedRecords.length;
}
