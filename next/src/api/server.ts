import { IApiMethods, MediaRoot, mediaRootHome } from "./types";

import items_json from "../../items.json" with { type: "json" };

const media_roots: MediaRoot[] = items_json.map((item) => ({
  lastItemUid: null,
  lastItemTime: null,
  lastListenTime: null,
  item,
}));

export const api: IApiMethods = {
  async mediaRoots() {
    return media_roots;
  },
  async mediaRoot(uid) {
    return media_roots.find((root) => root.item.uid === uid) ?? null;
  },
  async home() {
    return media_roots.map(mediaRootHome);
  },
};
