import {
  arrayLast,
  IApiMethods,
  IDbMediaRoot,
  mapNull,
  MediaItem,
  mediaItemIter,
  MediaRoot,
  mediaRootAdvance,
  mediaRootHome,
  Uid,
} from "./types";

import items_json from "../../items.json" with { type: "json" };
import { DbMediaRoot, dbReady } from "@/db";

function findRootItem(uid: Uid) {
  return items_json.find((item) => item.uid === uid) ?? null;
}
function dbToMediaRoot(
  item: MediaItem,
  db_root: DbMediaRoot | null,
): MediaRoot {
  return {
    lastItemUid: db_root?.lastItemUid ?? null,
    lastItemTime: db_root?.lastItemTime ?? null,
    lastListenTime: db_root?.lastListenTime ?? null,
    item,
  };
}

async function syncTimeMerge(roots1: IDbMediaRoot[], roots2: IDbMediaRoot[]) {
  const map1 = new Map(roots1.map((root) => [root.rootUid, root]));
  const changes = roots2.filter((root2) =>
    mapNull(
      (root1) => root1.lastListenTime < root2.lastListenTime,
      map1.get(root2.rootUid) ?? null,
    ) ?? true
  );
  if (changes.length === 0) return;
  await (await dbReady()).updateTime(changes);
}

export const api: IApiMethods = {
  async mediaRoot(rootUid) {
    const item = findRootItem(rootUid);
    if (item === null) return null;
    return dbToMediaRoot(item, await (await dbReady()).mediaRoot(rootUid));
  },
  async home() {
    const db_roots = new Map(
      (await (await dbReady()).mediaRoots())
        .map((root) => [root.rootUid, root]),
    );
    return items_json
      .map((item) => dbToMediaRoot(item, db_roots.get(item.uid) ?? null))
      .map(mediaRootHome);
  },
  async updateTime(rootUid, lastItemUid, lastItemTime) {
    const lastListenTime = Date.now();
    const root_item = findRootItem(rootUid);
    if (root_item === null) throw new Error();
    const db_root = await (await dbReady()).mediaRoot(rootUid);
    if (
      lastItemUid === db_root?.lastItemUid &&
      lastItemTime === db_root?.lastItemTime
    ) {
      return;
    }
    const play = mediaItemIter(root_item).map(arrayLast)
      .find((item) => item!.uid === lastItemUid) ?? null;
    if (play === null) throw new Error();
    if (play.children !== null) throw new Error();
    const advanced = mediaRootAdvance({
      ...dbToMediaRoot(root_item, db_root),
      lastItemUid,
      lastItemTime,
      lastListenTime,
    });
    await (await dbReady()).updateTime([{
      rootUid,
      lastItemUid: advanced.lastItemUid!,
      lastItemTime: advanced.lastItemTime,
      lastListenTime,
    }]);
    return;
  },
  async syncTime(roots2) {
    const roots1 = await (await dbReady()).mediaRoots();
    await syncTimeMerge(roots1, roots2);
    return roots1;
  },
};
