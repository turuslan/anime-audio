import {
  arrayLast,
  IApiMethods,
  mediaItemIter,
  MediaRoot,
  mediaRootAdvance,
  mediaRootHome,
  Uid,
} from "./types";

import items_json from "../../items.json" with { type: "json" };

const media_roots: MediaRoot[] = items_json.map((item) => ({
  lastItemUid: null,
  lastItemTime: null,
  lastListenTime: null,
  item,
}));

function findRoot(uid: Uid) {
  return media_roots.find((root) => root.item.uid === uid) ?? null;
}

export const api: IApiMethods = {
  async mediaRoots() {
    return media_roots;
  },
  async mediaRoot(uid) {
    return findRoot(uid);
  },
  async home() {
    return media_roots.map(mediaRootHome);
  },
  async updateTime(rootUid, playUid, time) {
    const root = findRoot(rootUid);
    if (root === null) throw new Error();
    const root_i = media_roots.indexOf(root);
    if (playUid === root.lastItemUid && time === root.lastItemTime) return null;
    const play = mediaItemIter(root.item).map(arrayLast)
      .find((item) => item!.uid === playUid) ?? null;
    if (play === null) throw new Error();
    if (play.children !== null) throw new Error();
    media_roots[root_i] = mediaRootAdvance({
      ...root,
      lastItemUid: playUid,
      lastItemTime: time,
      lastListenTime: Date.now(),
    });
    return null;
  },
};
