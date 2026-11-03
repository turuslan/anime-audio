import { join } from "jsr:@std/path/join";
import { MediaItem, Uid } from "./next/src/api/types.ts";
import { existsSync } from "jsr:@std/fs/exists";

const items_json_path = join(import.meta.dirname!, "next/items.json");
const media_dir = join(import.meta.dirname!, "next/public/media");

function mediaPath(uid: Uid) {
  return join(media_dir, `${uid}.mp3`);
}

function cmp<T extends number | string>(l: T, r: T) {
  return l < r ? -1 : l > r ? +1 : 0;
}
function cmpk<T>(f: (x: T) => number | string) {
  return (a: T, b: T) => cmp(f(a), f(b));
}

function updateSize(items: MediaItem | MediaItem[]): number {
  if (Array.isArray(items)) {
    return items.reduce((size, item) => size + updateSize(item), 0);
  }
  const item = items;
  item.size = item.children === null
    ? Deno.statSync(mediaPath(item.uid)).size
    : updateSize(item.children);
  return item.size;
}

export function modifyItemsJson(f: (roots: MediaItem[]) => void) {
  const text1 = Deno.readTextFileSync(items_json_path);
  const roots = JSON.parse(text1);
  f(roots);
  updateSize(roots);
  const text2 = JSON.stringify(roots, null, 2) + "\n";
  if (text2 === text1) return console.info("no changes");
  Deno.writeTextFileSync(items_json_path, text2);
}

function ensure(items: MediaItem[], name: string, children: [] | null) {
  let item = items.find((item) => item.name === name);
  if (item === undefined) {
    item = { uid: crypto.randomUUID(), name, children };
    items.push(item);
  }
  return item;
}

interface At {
  media(path: string, name: string): At;
  episodes(dir: string): At;
  seasons(prefix: string, seasons: number[]): At;
  group(name: string, f: (group: At) => void): At;
}
export function at(roots: MediaItem[], name: string): At {
  const root = ensure(roots, name, []);
  return {
    media(path, name) {
      const item = ensure(root.children!, name, null);
      const path2 = mediaPath(item.uid);
      if (!existsSync(path2)) {
        Deno.linkSync(path, path2);
      }
      return this;
    },
    episodes(dir) {
      for (const e of Deno.readDirSync(dir)) {
        if (e.isDirectory) continue;
        if (e.name === ".DS_Store") continue;
        if (e.name.endsWith("-srt.zip")) continue;
        if (/- (Opening|Ending)( \d+)?\.mp3$/.test(e.name)) continue;
        const path = join(dir, e.name);
        if (!e.name.endsWith(".mp3")) throw new Error(path);
        const m = e.name.match(/s\d+e(\d+(:?\.5)?)/i) ??
          e.name.match(/ - (\d+)(?: v\d+)?\.mp3$/i) ??
          e.name.match(/ - (\d+)(?:v\d+)? \((?:1080p|WebRip)/i) ??
          e.name.match(/-_(\d+)_\(Dual Audio/i);
        if (!m) throw new Error(path);
        if (+m[1] == 0) throw new Error(path);
        this.media(path, `e${+m[1]}`);
      }
      root.children!.sort(cmpk((x) => +x.name.match(/^e(\d+(:?\.5)?)$/)![1]));
      return this;
    },
    seasons(prefix, seasons) {
      for (const season of seasons) {
        const dir = `${prefix}-${season}`;
        if (!existsSync(dir)) throw new Error(dir);
        at(root.children!, `s${season}`).episodes(dir);
      }
      return this;
    },
    group(name, f) {
      f(at(root.children!, name));
      return this;
    },
  };
}

if (import.meta.main) {
  modifyItemsJson(() => {});
}
