import { useEffect, useMemo, useState } from "react";
import { API_METHOD_NAMES, IApiMethods } from "./types";

export const useEffectFix: typeof useEffect = (f, deps) => {
  useEffect(() => {
    const abort = new AbortController();
    Promise.resolve().then(() => {
      if (abort.signal.aborted) return;
      const d = f();
      if (d) {
        if (abort.signal.aborted) {
          d();
        } else {
          abort.signal.addEventListener("abort", d, { once: true });
        }
      }
    });
    return () => abort.abort();
  }, deps);
};

type PromiseType<T> = T extends Promise<infer K> ? K : never;

enum FutureState {
  pending,
  error,
  ok,
}
class Future<T> {
  static as<T>(v: T | Future<T>): Future<T> {
    return v instanceof Future ? v : new Future(FutureState.ok, v);
  }
  static pending<T>(): Future<T> {
    return new Future(FutureState.pending, null!);
  }
  static error<T>(): Future<T> {
    return new Future(FutureState.error, null!);
  }
  constructor(public state: FutureState, private _v: T) {}
  get pending() {
    return this.state === FutureState.pending;
  }
  get error() {
    return this.state === FutureState.error;
  }
  get ok() {
    return this.state === FutureState.ok;
  }
  get v() {
    if (!this.ok) throw new Error();
    return this._v;
  }
  or(d: T) {
    return this.ok ? this.v : d;
  }
  map<U>(f: (v: T) => U): Future<U> {
    return Future.map(f, this);
  }
  static map<T1, U>(
    f: (v1: T1) => U | Future<U>,
    v1: Future<T1>,
  ): Future<U>;
  static map(f: any, ...vs: Future<any>[]): Future<any> {
    return vs.find((v) => v.error) ?? vs.find((v) => v.pending) ??
      Future.as(f());
  }
}
export function useApiGet<K extends keyof IApiMethods>(
  api: IApiMethods,
  method: K,
) {
  type T = PromiseType<ReturnType<IApiMethods[K]>>;
  const [state, setState] = useState<
    {
      args: any[] | null;
      v: Future<T>;
    }
  >({ args: null, v: Future.pending() });
  useEffectFix(() => {
    const { args } = state;
    if (args === null) return;
    (api[method] as any)(...args).then(Future.as).catch(Future.error)
      .then((v: any) => setState((state) => ({ ...state, v })));
  }, [state.args]);
  function reload(...args: Parameters<IApiMethods[K]>) {
    setState((state) => ({ ...state, args, v: Future.pending() }));
  }
  return {
    reset() {
      setState((state) => ({ ...state, args: null, v: Future.pending() }));
    },
    reload,
    load(...args: Parameters<IApiMethods[K]>) {
      if (JSON.stringify(args) !== JSON.stringify(state.args)) {
        reload(...args);
      }
      return this;
    },
    set(v: T) {
      setState((state) => ({ ...state, v: Future.as(v) }));
    },
    v: state.v,
  };
}

function clientApi(): IApiMethods {
  return Object.fromEntries(
    API_METHOD_NAMES.map((name) => [name, async (...args: any[]) => {
      const res = await fetch("/api", {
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

export function useApi() {
  return useMemo(() => clientApi(), []);
}
