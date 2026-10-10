export function arrayLast<T>(xs: T[]) {
  return xs.length !== 0 ? xs[xs.length - 1] : null;
}

export function mapNull<T, U>(f: (v: T) => U, v: T | null) {
  return v !== null ? f(v) : null;
}

export function fmtTime(ms: number) {
  const s = ms / 1000 | 0, m = s / 60 | 0, h = m / 60 | 0;
  const m_s = `${`${m % 60}`.padStart(2, "0")}:${`${s % 60}`.padStart(2, "0")}`;
  return h ? `${h}:${m_s}` : m_s;
}

export type Uid = string;

export interface MediaItem {
  uid: Uid;
  name: string;
  children: MediaItem[] | null;
}

export interface HomeItem {
  stack: { uid: Uid; name: string }[];
  time: number;
  completed: boolean;
  lastListenTime: number | null;
}

export interface IDbMediaRoot {
  rootUid: Uid;
  lastItemUid: Uid;
  lastItemTime: number | null;
  lastListenTime: number;
}
export interface MediaRoot {
  lastItemUid: Uid | null;
  lastItemTime: number | null;
  lastListenTime: number | null;
  item: MediaItem;
}
export function* mediaItemIter(item: MediaItem): Generator<MediaItem[]> {
  if (item.children === null) return yield [item];
  for (const child of item.children) {
    for (const stack of mediaItemIter(child)) yield [item, ...stack];
  }
}
export function mediaRootAdvance(root: MediaRoot): MediaRoot {
  if (root.lastItemTime !== null) return root;
  let found = root.lastItemUid === null;
  for (const stack of mediaItemIter(root.item)) {
    const item = arrayLast(stack)!;
    if (found) return { ...root, lastItemUid: item.uid, lastItemTime: 0 };
    if (item.uid === root.lastItemUid) found = true;
  }
  if (!found && root.lastItemUid !== null) throw new Error();
  return root;
}
export function mediaRootCompleted(root: MediaRoot): boolean {
  return mediaRootAdvance(root).lastItemTime === null;
}
export function mediaRootHome(root: MediaRoot): HomeItem {
  const completed = mediaRootCompleted(root);
  const advanced = mediaRootAdvance(
    completed ? { ...root, lastItemUid: null } : root,
  );
  const stack = mediaItemIter(root.item)
    .find((stack) => arrayLast(stack)!.uid === advanced.lastItemUid)!
    .map((item) => ({ uid: item.uid, name: item.name }));
  return {
    stack,
    time: advanced.lastItemTime!,
    completed: mediaRootCompleted(root),
    lastListenTime: root.lastListenTime,
  };
}
export function homeItemListening(item: HomeItem) {
  return !item.completed && item.lastListenTime !== null;
}
export function homeItemNew(item: HomeItem) {
  return !item.completed && item.lastListenTime === null;
}

const _api_methods = {
  async mediaRoot(rootUid: Uid): Promise<MediaRoot | null> {
    return null!;
  },
  async home(): Promise<HomeItem[]> {
    return null!;
  },
  async updateTime(
    rootUid: Uid,
    playUid: Uid,
    time: number | null,
  ): Promise<void> {
    return null!;
  },
  async syncTime(roots: IDbMediaRoot[]): Promise<IDbMediaRoot[]> {
    return null!;
  },
};
export type IApiMethods = typeof _api_methods;
export const API_METHOD_NAMES = Object
  .keys(_api_methods) as (keyof IApiMethods)[];

export function fetchApi(base: string): IApiMethods {
  const url = new URL("/api", base);
  return Object.fromEntries(
    API_METHOD_NAMES.map((name) => [name, async (...args: any[]) => {
      const res = await fetch(url, {
        method: "POST",
        body: JSON.stringify({ name, args }),
      });
      if (!res.ok) {
        throw new Error(`${JSON.stringify({ name, args })} ${res.status}`);
      }
      const jres = await res.json();
      return jres.result;
    }]),
  ) as any;
}
