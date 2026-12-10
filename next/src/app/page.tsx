"use client";

import { useEffect, useMemo, useRef, useState } from "react";
import styles from "./page.module.css";
import { useApi, useApiGet } from "@/api/client";
import {
  arrayLast,
  HomeItem,
  homeItemListening,
  homeItemNew,
  mapNull,
  mediaRootAdvance,
  mediaRootHome,
  Uid,
} from "@/api/types";

export default function Home() {
  const api = useApi();
  const [state, setState] = useState<{
    selected: HomeItem | null;
    autoplay: boolean;
    showRoot: boolean;
  }>({ selected: null, autoplay: false, showRoot: false });
  const refAudio = useRef<HTMLAudioElement>(null);
  const rootUid = mapNull((item) => item.stack[0].uid, state.selected);
  const playUid = mapNull((item) => arrayLast(item.stack)!.uid, state.selected);

  const apiHome = useApiGet(api, "home").load();
  const [listListening, listNew, listCompleted] = useMemo(() => {
    const all = apiHome.v.or([]);
    return [
      all.filter((item) => homeItemListening(item)),
      all.filter((item) => homeItemNew(item)),
      all.filter((item) => item.completed),
    ];
  }, [apiHome.v.or(null!)]);
  useEffect(() => {
    if (state.selected !== null) return;
    const selected = listListening.reduce(
      (x1, x2) => (x1.lastListenTime ?? 0) > (x2.lastListenTime ?? 0) ? x1 : x2,
      listListening[0],
    ) ??
      listListening[0] ?? listNew[0] ?? listCompleted[0] ?? null;
    if (selected === null) {
      return;
    }
    onHomeItemClick(selected);
  }, [rootUid, listListening, listNew, listCompleted]);

  const apiRoot = useApiGet(api, "mediaRoot");
  const root = apiRoot.v.or(null);
  useEffect(() => {
    if (rootUid === null) return;
    apiRoot.load(rootUid);
  }, [rootUid]);

  const refTimeKey = useRef<string>(null);
  function shouldUpdateTime(playUid: Uid, time: number | null) {
    const key = `${playUid}:${time}`;
    if (refTimeKey.current === key) return false;
    refTimeKey.current = key;
    return true;
  }
  function updateTime(ended: boolean | null = null) {
    const audio = refAudio.current!;
    if (audio === null) return;
    ended ??= audio.ended;
    if (playUid === null) return;
    const timeAudio = Math.floor(audio.currentTime * 1000);
    const timeNull = ended ? null : timeAudio;
    if (!shouldUpdateTime(playUid!, timeNull)) return;
    api.updateTime(rootUid!, playUid!, timeNull);
    let selected2: HomeItem = {
      ...state.selected!,
      time: timeAudio,
      lastListenTime: Date.now(),
    };
    if (ended && root !== null) {
      if (root.item.uid !== rootUid) throw new Error();
      const root2 = mediaRootAdvance({ ...root, lastItemTime: null });
      selected2 = mediaRootHome(root2);
      selected2.completed = root2.lastItemTime === null;
      apiRoot.set(root2);
    }
    setState((state) => ({
      ...state,
      selected: selected2.completed ? null : selected2,
      autoplay: true,
    }));
    const home2 = [...apiHome.v.v];
    const i = home2.findIndex((item) => item.stack[0].uid === rootUid);
    if (i !== -1) {
      home2[i] = selected2;
      apiHome.set(home2);
    }
  }

  useEffect(() => {
    if (refAudio.current === null) return;
    if (state.selected === null) return;
    refAudio.current.currentTime = state.selected.time / 1000;
    shouldUpdateTime(playUid!, state.selected.time);
  }, [refAudio.current, playUid]);

  function onHomeItemClick(item: HomeItem) {
    if (item.stack[0].uid === rootUid) return;
    updateTime();
    setState((state) => ({ ...state, selected: item, autoplay: false }));
  }

  function onBottomTitleClick() {
    setState((state) => ({ ...state, showRoot: !state.showRoot }));
  }

  function onNextClick() {
    updateTime(true);
  }

  function uiList(label: string, list: HomeItem[]) {
    function isBrief(item: HomeItem) {
      return homeItemNew(item) || item.completed;
    }
    return (
      <div className={styles.homeList}>
        <div className={styles.homeListTitle}>{label}</div>
        <div className={styles.homeListItems}>
          {list.map((item) => (
            <div
              key={item.stack[0].uid}
              className={styles.homeListItem}
              onClick={() => onHomeItemClick(item)}
            >
              {isBrief(item)
                ? item.stack[0].name
                : item.stack.map((x) => x.name).join(" / ")}
            </div>
          ))}
        </div>
      </div>
    );
  }
  if (apiHome.v.pending) return <div>loading home...</div>;
  if (apiHome.v.error) return <div>error loading home</div>;
  return (
    <div className={styles.page}>
      <div className={styles.homeLists}>
        {uiList("listening", listListening)}
        {uiList("new", listNew)}
        {uiList("completed", listCompleted)}
      </div>
      {state.selected && (
        <div className={styles.bottom}>
          {apiRoot.v.pending && <div>loading root...</div>}
          {apiRoot.v.error && <div>error loading root</div>}
          {apiRoot.v.ok && root === null && (
            <div>error loading root: not found</div>
          )}
          <div className={styles.bottomTitle} onClick={onBottomTitleClick}>
            {state.selected.stack.map((x) => x.name).join(" / ")}
          </div>
          <div>
            <button onClick={onNextClick}>next</button>
          </div>
          <audio
            key={playUid}
            controls
            src={`/media/${playUid}.mp3`}
            ref={refAudio}
            autoPlay={state.autoplay}
            onPause={() => updateTime()}
          />
        </div>
      )}
    </div>
  );
}
