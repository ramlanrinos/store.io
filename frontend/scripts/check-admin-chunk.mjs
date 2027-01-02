// Run after `vite build` (part of `npm run build`). The admin area must be its own file that the first page does not
// load: customers and visitors must never download the admin code. A marker text from the admin dashboard is looked
// for in every built script; it must be in exactly the chunks that are NOT loaded by index.html.
import { readdirSync, readFileSync } from "node:fs";
import { join } from "node:path";

const MARKER = "This part is not available right now"; // text that only the admin dashboard contains
const dist = new URL("../dist/", import.meta.url).pathname;
const assets = join(dist, "assets");
const scripts = readdirSync(assets).filter((f) => f.endsWith(".js"));
const html = readFileSync(join(dist, "index.html"), "utf8");

// Scripts the first page loads: the entry and what it imports (modulepreload links). Lazy chunks are not listed.
const loadedUpFront = new Set(
  [...html.matchAll(/(?:src|href)="\/assets\/([^"]+\.js)"/g)].map((m) => m[1]),
);
const withMarker = scripts.filter((f) => readFileSync(join(assets, f), "utf8").includes(MARKER));

const problems = [];
if (withMarker.length === 0) problems.push("the admin dashboard code was not found in any built file");
for (const f of withMarker) {
  if (loadedUpFront.has(f)) problems.push(`${f} holds the admin code but index.html loads it up front`);
}
if (problems.length > 0) {
  console.error(`Admin chunk check failed:\n- ${problems.join("\n- ")}`);
  process.exit(1);
}
console.log(`Admin chunk check passed: admin code is in ${withMarker.join(", ")} (lazy, not loaded by index.html).`);
