import { create } from "zustand";
import { invoke } from "@tauri-apps/api/core";
export interface Device {
  id: string;
  name: string;
  os: string;
  clipboard: boolean;
  files: boolean;
  alerts: boolean;
  auto: boolean;
  calls: boolean;
  seen: number;
  caps: string[];
}
export interface Peer {
  heartbeat?: number;
  device: Device;
  online: boolean;
  status?: { battery?: number; charging?: boolean; network?: string };
}
export interface Job {
  id: string;
  name: string;
  peer: string;
  size: number;
  incoming: boolean;
  state: string;
  done: number;
  started: number;
}
export interface Settings {
  dropzone: boolean;
  updates: boolean;
  previews: boolean;
  history: boolean;
  images: boolean;
  shortcut: boolean;
  vpn: boolean;
  watch: Record<string, string>;
  clipboard: boolean;
  filter: boolean;
  alerts: boolean;
  folder: string;
}
export interface State {
  version: string;
  discovery: boolean;
  bindErrors: string[];
  update?: { text: string; busy: boolean; version?: string };
  os: string;
  explorer: boolean;
  quick: boolean;
  revision: number;
  name: string;
  id: string;
  peers: Peer[];
  settings: Settings;
  ips: string[];
  nearby: number;
  pending?: Device;
  invite?: { expires: number; host: string };
  activity: { at: number; text: string }[];
  jobs: Job[];
  history: Job[];
  inbox: {
    title: string;
    key: string;
    peer: string;
    body: string;
    at: number;
    reply: boolean;
  }[];
}
type Store = {
  data?: State;
  page: string;
  error: string;
  go: (p: string) => void;
  run: (action: string, args?: object) => Promise<boolean>;
};
let seq = 0;
export const useApp = create<Store>((set, get) => ({
  page: "Dashboard",
  error: "",
  go: (page) => {
    if (get().page === "Add device" && page !== "Add device")
      void get().run("stop");
    set({ page, error: "" });
  },
  run: async (action, args = {}) => {
    try {
      if (action !== "state") {
        await invoke("request", { action, args });
        set({ error: "" });
      }
      const index = ++seq;
      const data = await invoke<State>("request", {
        action: "state",
        args: {},
      });
      if (index === seq) set({ data });
      return true;
    } catch {
      set({
        error:
          action === "state"
            ? "Cannot reach the native service."
            : "Could not complete that action. Check the device and connection.",
      });
      return false;
    }
  },
}));
