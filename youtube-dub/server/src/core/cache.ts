import fs from 'node:fs/promises';
import path from 'node:path';
import { config } from '../config';
import { ensureDir, removeDir } from '../utils/fs';
import { isAnalysisActive } from './analysis';
import { forgetProcessorsForVideo, isVideoBusy } from './processor';

async function newestMtime(target: string): Promise<number> {
  try {
    const stat = await fs.stat(target);
    if (!stat.isDirectory()) return stat.mtimeMs;
    const entries = await fs.readdir(target);
    let newest = stat.mtimeMs;
    for (const entry of entries) {
      const child = await newestMtime(path.join(target, entry));
      if (child > newest) newest = child;
    }
    return newest;
  } catch {
    return 0;
  }
}

export async function cleanupCache(): Promise<void> {
  await ensureDir(config.cacheDir);
  const cutoff = Date.now() - config.cacheTtlDays * 24 * 60 * 60 * 1000;
  let entries: string[] = [];
  try {
    entries = await fs.readdir(config.cacheDir);
  } catch {
    return;
  }

  for (const entry of entries) {
    const videoId = entry;
    const dir = path.join(config.cacheDir, entry);
    if (isAnalysisActive(videoId) || isVideoBusy(videoId)) continue;
    try {
      const stat = await fs.stat(dir);
      if (!stat.isDirectory()) continue;
      const newest = await newestMtime(dir);
      if (newest > 0 && newest < cutoff) {
        forgetProcessorsForVideo(videoId);
        await removeDir(dir);
        console.log(`[cache] đã xoá cache cũ: ${videoId}`);
      }
    } catch (error) {
      console.warn(`[cache] lỗi khi kiểm tra ${entry}: ${(error as Error).message}`);
    }
  }

  // Dọn file tạm của upload cũ hơn 1 ngày.
  try {
    await ensureDir(config.tmpDir);
    const tmpEntries = await fs.readdir(config.tmpDir);
    const tmpCutoff = Date.now() - 24 * 60 * 60 * 1000;
    for (const entry of tmpEntries) {
      const file = path.join(config.tmpDir, entry);
      const stat = await fs.stat(file).catch(() => null);
      if (stat && stat.isFile() && stat.mtimeMs < tmpCutoff) {
        await fs.rm(file, { force: true });
      }
    }
  } catch (error) {
    console.warn(`[cache] lỗi dọn tmp: ${(error as Error).message}`);
  }
}

export function startCacheCleaner(): () => void {
  const initial = setTimeout(() => {
    void cleanupCache();
  }, 15_000);
  const timer = setInterval(() => {
    void cleanupCache();
  }, 6 * 60 * 60 * 1000);
  initial.unref?.();
  timer.unref?.();

  return () => {
    clearTimeout(initial);
    clearInterval(timer);
  };
}
