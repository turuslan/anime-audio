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
} from "@/api/types";

export default function Home() {
  const api = useApi();
  const [state, setState] = useState<{
    selected: HomeItem | null;
    showRoot: boolean;
  }>({ selected: null, showRoot: false });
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
    const selected = listListening[0] ?? listNew[0] ?? listCompleted[0] ?? null;
    if (selected === null) return;
    onHomeItemClick(selected);
  }, [rootUid, listListening, listNew, listCompleted]);

  const apiRoot = useApiGet(api, "mediaRoot");
  useEffect(() => {
    if (rootUid === null) return;
    apiRoot.load(rootUid);
  }, [rootUid]);

  async function apiUpdateTime() {
    const audio = refAudio.current;
    if (audio === null) return;
    await api.updateTime(
      audio.dataset.root_uid!,
      audio.dataset.play_uid!,
      audio.ended ? null : Math.floor(audio.currentTime * 1000),
    );
  }

  useEffect(() => {
    if (refAudio.current === null) return;
    if (state.selected === null) return;
    refAudio.current.currentTime = state.selected.time / 1000;
  }, [refAudio.current, playUid]);

  function onHomeItemClick(item: HomeItem) {
    if (item.stack[0].uid === rootUid) return;
    apiUpdateTime();
    setState((state) => ({ ...state, selected: item }));
  }

  function onBottomTitleClick() {
    setState((state) => ({ ...state, showRoot: !state.showRoot }));
  }

  function onAudioPause() {
    apiUpdateTime();
  }
  function onAudioEnded() {
    apiUpdateTime();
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
  const root = apiRoot.v.or(null);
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
          <audio
            key={playUid}
            data-root_uid={rootUid}
            data-play_uid={playUid}
            controls
            src={`/media/${playUid}.mp3`}
            ref={refAudio}
            onPause={onAudioPause}
            onEnded={onAudioEnded}
          />
        </div>
      )}
    </div>
  );
}
