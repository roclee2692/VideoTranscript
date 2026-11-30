import { build } from "esbuild";
import { cpSync, mkdirSync, rmSync, existsSync } from "node:fs";
import { resolve } from "node:path";
import { execSync } from "node:child_process";

const root = resolve(import.meta.dirname, "..");
const baseDir = resolve(root, "dist/base");
const chromiumDir = resolve(root, "dist/chromium");
const firefoxDir = resolve(root, "dist/firefox");

// Bundle background.ts & content.ts cleanly with esbuild (zero runtime external deps)
await build({
  entryPoints: [resolve(root, "src/background.ts")],
  bundle: true,
  format: "esm",
  target: "es2022",
  outfile: resolve(baseDir, "background.js"),
});

await build({
  entryPoints: [resolve(root, "src/content.ts")],
  bundle: true,
  format: "iife",
  target: "es2022",
  outfile: resolve(baseDir, "content.js"),
});

for (const [targetDir, manifestFile, zipName] of [
  [chromiumDir, "manifest.chromium.json", "videotranscript-extension-chromium.zip"],
  [firefoxDir, "manifest.firefox.json", "videotranscript-extension-firefox.zip"],
]) {
  if (existsSync(targetDir)) rmSync(targetDir, { recursive: true, force: true });
  mkdirSync(targetDir, { recursive: true });
  cpSync(baseDir, targetDir, { recursive: true });
  cpSync(resolve(root, "icons"), resolve(targetDir, "icons"), { recursive: true });
  cpSync(resolve(root, manifestFile), resolve(targetDir, "manifest.json"));
  const zipPath = resolve(root, "dist", zipName);
  if (existsSync(zipPath)) rmSync(zipPath);
  execSync(`zip -rq "${zipPath}" .`, { cwd: targetDir });
  console.log(`Built ${zipPath}`);
}
