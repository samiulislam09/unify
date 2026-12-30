import { useEffect, useRef, useState, type PointerEvent } from "react";
import { invoke } from "@tauri-apps/api/core";
import { open } from "@tauri-apps/plugin-dialog";
import {
  Camera,
  MonitorSmartphone,
  Search,
  Folder,
  File,
  ArrowUp,
  Download,
  Upload,
  RefreshCw,
  SkipBack,
  SkipForward,
  Play,
  Pause,
  ArrowUpRight,
  Maximize2,
  Copy,
  X,
} from "lucide-react";
import { useApp, type Peer } from "./store";

type Entry = {
  name: string;
  directory: boolean;
  token: string;
  size: number;
  modified: number;
};
type Snapshot = {
  mounted: boolean;
  session: string;
  camera: boolean;
  control: boolean;
  typing: boolean;
  seq: number;
  jpeg?: string;
  folder?: { entries?: Entry[]; root?: string; error?: string; more?: boolean };
  message: string;
  link: string;
  call: string;
};
type Clip = { text: string; preview: string | null; id: string };
const phone = <T,>(id: string, op: string, data: object = {}, seq?: number) =>
  invoke<T>("request", { action: "phone", args: { id, op, data, seq } });
const size = (n: number) =>
  n < 0
    ? "File"
    : n < 1024
      ? n + " B"
      : n < 1048576
        ? (n / 1024).toFixed(1) + " KB"
        : (n / 1048576).toFixed(1) + " MB";
const sections = ["Files", "Live view", "Controls", "Search"];
export function PhoneTools({ calls = false }: { calls?: boolean }) {
  const { data } = useApp();
  const phones = data!.peers.filter(
    (p) =>
      p.online &&
      p.device.caps.includes("phone.v1") &&
      p.device.os === "Android",
  );
  const [chosen, select] = useState("");
  const target = phones.find((p) => p.device.id === chosen) ?? phones[0];
  if (!target)
    return (
      <div className="card">
        <h2>Connect your Android phone</h2>
        <p>
          Update both apps, pair your phone, then tap Start sync. Phone tools
          appear when the connection is ready.
        </p>
      </div>
    );
  return (
    <>
      <div className="row">
        <strong className="grow">
          {calls ? "Call controls" : "Connected phone"}
        </strong>
        <select
          value={target.device.id}
          onChange={(e) => select(e.target.value)}
          aria-label="Phone"
        >
          {phones.map((p) => (
            <option value={p.device.id} key={p.device.id}>
              {p.device.name}
            </option>
          ))}
        </select>
      </div>
      <Tools key={target.device.id} peer={target} calls={calls} />
    </>
  );
}

function Tools({ peer, calls }: { peer: Peer; calls: boolean }) {
  const { data, run, go } = useApp();
  const settings = data!.settings;
  const p = peer.device,
    id = p.id;
  const [section, tab] = useState(calls ? "Calls" : "Files");
  const [s, set] = useState<Snapshot>();
  const [error, fail] = useState("");
  const [clean, full] = useState(false);
  const [query, search] = useState("");
  const [clips, found] = useState<Clip[]>([]);
  const [path, enter] = useState<Entry[]>([]);
  const [offset, page] = useState(0);
  const [url, address] = useState("");
  const [number, dial] = useState("");
  const [text, type] = useState("");
  const entering = useRef<Entry[] | null>(null);
  const [pending, wait] = useState(false);
  const touch = useRef<number[]>([]);
  const watch = settings.watch[id];
  const send = async (op: string, args: object = {}) => {
    try {
      fail("");
      await phone(id, op, args);
      return true;
    } catch {
      fail("Action unavailable. Check the connection and device permissions.");
      return false;
    }
  };
  useEffect(() => {
    let alive = true,
      timer = 0,
      seq = -1,
      last = 0;
    const poll = async () => {
      let ms = 650;
      try {
        if (!document.hidden) {
          const next = await phone<Snapshot>(id, "state", {}, seq);
          if (!alive) return;
          seq = next.seq;
          set((old) => ({
            ...next,
            jpeg: next.session
              ? next.jpeg ||
                (old?.session === next.session ? old.jpeg : undefined)
              : undefined,
          }));
          if (next.folder) wait(false);
          if (!next.session) full(false);
          if (section === "Live view" && next.session) {
            ms = 125;
            if (Date.now() - last > 2500) {
              last = Date.now();
              await phone(id, "screen.watch", { session: next.session });
            }
          }
        }
      } catch {
        if (alive) {
          full(false);
          set(undefined);
        }
      }
      if (alive) timer = window.setTimeout(poll, ms);
    };
    void poll();
    const leave = (e: KeyboardEvent) => {
      if (e.key === "Escape") full(false);
    };
    window.addEventListener("keydown", leave);
    return () => {
      alive = false;
      clearTimeout(timer);
      window.removeEventListener("keydown", leave);
    };
  }, [id, section]);
  const list = (trail: Entry[] = [], offset = 0, q = "") => {
    enter(trail);
    page(offset);
    wait(true);
    void send("folder.list", {
      token: trail[trail.length - 1]?.token ?? "",
      offset,
      query: q,
    }).then((ok) => {
      if (!ok) wait(false);
    });
  };
  useEffect(() => {
    if (section === "Files" && p.files) {
      list(entering.current ?? []);
      entering.current = null;
    }
  }, [section, p.files]);
  useEffect(() => {
    if (!pending) return;
    const timer = setTimeout(() => {
      wait(false);
      fail("The folder request timed out. Try refreshing.");
    }, 15000);
    return () => clearTimeout(timer);
  }, [pending]);
  const lookup = async () => {
    if (!query.trim()) return;
    if (p.files) list([], 0, query.trim());
    if (settings.history)
      found(
        await invoke<Clip[]>("request", {
          action: "clips",
          args: { id: query.trim() },
        }).catch(() => []),
      );
  };
  const point = (e: PointerEvent<HTMLImageElement>) => {
    const box = e.currentTarget.getBoundingClientRect();
    return [
      (e.clientX - box.left) / box.width,
      (e.clientY - box.top) / box.height,
    ];
  };
  const entries = s?.folder?.entries;
  const browser = (
    <div className="card">
      <div className="row">
        {section === "Files" && path.length > 0 && (
          <button
            className="icon"
            aria-label="Parent folder"
            onClick={() => list(path.slice(0, -1))}
          >
            <ArrowUp />
          </button>
        )}
        <div className="grow">
          <h2>
            {section === "Search"
              ? "Phone files"
              : [
                  s?.folder?.root || "Shared folder",
                  ...path.map((f) => f.name),
                ].join(" / ")}
          </h2>
        </div>
        {section === "Files" && (
          <button
            className="icon"
            aria-label="Refresh folder"
            onClick={() => list(path, offset)}
          >
            <RefreshCw />
          </button>
        )}
      </div>
      {pending ? (
        <p>Reading phone folder…</p>
      ) : s?.folder?.error ? (
        <p>{s.folder.error}</p>
      ) : !entries ? (
        <p>On Android, open Devices and choose a folder for this computer.</p>
      ) : !entries.length ? (
        <p>No files found.</p>
      ) : (
        entries.map((f) => (
          <div className="row" key={f.token}>
            {f.directory ? <Folder size={19} /> : <File size={19} />}
            <div className="grow">
              <strong>{f.name}</strong>
              <p>
                {f.directory ? "Folder" : size(f.size)}{" "}
                {f.modified > 0 &&
                  " · " + new Date(f.modified).toLocaleDateString()}
              </p>
            </div>
            <button
              className="button"
              onClick={() => {
                if (f.directory) {
                  if (section === "Files") list([...path, f]);
                  else {
                    entering.current = [f];
                    tab("Files");
                  }
                } else void send("folder.get", { token: f.token });
              }}
            >
              {f.directory ? (
                "Open"
              ) : (
                <>
                  <Download />
                  Download
                </>
              )}
            </button>
          </div>
        ))
      )}
      {section === "Files" && (offset > 0 || s?.folder?.more) && (
        <div className="row">
          <button
            className="button"
            disabled={offset === 0}
            onClick={() => list(path, offset - 80)}
          >
            Previous
          </button>
          <button
            className="button"
            disabled={!s?.folder?.more}
            onClick={() => list(path, offset + 80)}
          >
            Next
          </button>
        </div>
      )}
    </div>
  );
  return (
    <div className="tools">
      {!calls && (
        <div className="tabs">
          {sections.map((name) => (
            <button
              className={"button " + (section === name ? "primary" : "")}
              key={name}
              onClick={() => tab(name)}
            >
              {name}
            </button>
          ))}
        </div>
      )}
      {!calls && s?.session && section !== "Live view" && (
        <button className="button primary" onClick={() => tab("Live view")}>
          View shared {s.camera ? "camera" : "screen"}
        </button>
      )}
      {error && <p role="alert">{error}</p>}
      {s?.message && (
        <div className="row">
          <span className="grow">{s.message}</span>
          <button
            className="icon"
            aria-label="Dismiss status"
            onClick={() => send("dismissMessage")}
          >
            <X />
          </button>
        </div>
      )}
      {s?.link && (
        <div className="card">
          <h2>Continue browsing</h2>
          <p>{s.link}</p>
          <div className="row">
            <button
              className="button"
              onClick={() => send("openLink", { value: s.link })}
            >
              Open in browser <ArrowUpRight />
            </button>
            <button className="link" onClick={() => send("dismiss")}>
              Dismiss
            </button>
          </div>
        </div>
      )}
      {section === "Files" &&
        (p.files ? (
          <>
            {browser}
            {data?.os === "macos" && (
              <div className="card">
                <h2>Browse in Finder</h2>
                <p>
                  {s?.mounted
                    ? "In Finder press ⌘ K, paste the private address and click Connect. Eject the volume before stopping. The address works only on this Mac during this connection."
                    : "Open the shared folder as a read-only Finder volume. This copies a private address to your clipboard. Keep it private. To upload, use Finder’s Quick Share action."}
                </p>
                <div className="row">
                  <button
                    disabled={!entries && !s?.mounted}
                    className="button"
                    onClick={() => send("finder", { enabled: true })}
                  >
                    {s?.mounted
                      ? "Copy address again"
                      : "Enable and copy address"}
                  </button>
                  {s?.mounted && (
                    <button
                      className="button danger"
                      onClick={() => send("finder", { enabled: false })}
                    >
                      Stop Finder access
                    </button>
                  )}
                </div>
              </div>
            )}
            <div className="card">
              <h2>Transfers</h2>
              <div className="row wrap">
                <button
                  className="button"
                  onClick={async () => {
                    const paths = await open({
                      multiple: true,
                      directory: false,
                    });
                    if (paths?.length) await run("send", { id, paths });
                  }}
                >
                  <Upload />
                  Send to phone
                </button>
                <button className="button" onClick={() => send("downloads")}>
                  Open downloads
                </button>
                <button className="link" onClick={() => go("Transfers")}>
                  Review transfers
                </button>
              </div>
              <p>
                Uploads go to Download/Unify. Select your Screenshots folder on
                the phone for automatic offers. Enable auto-accept in Devices
                only for a trusted phone.
              </p>
            </div>
            <div className="card">
              <h2>Sync new files to phone</h2>
              <p>
                {watch ||
                  "Choose a folder to automatically offer new files while connected. Existing files, edits, subfolders and deletions stay local."}
              </p>
              <button
                className="button"
                onClick={async () => {
                  const paths = { ...settings.watch };
                  if (watch) delete paths[id];
                  else {
                    const folder = await open({ directory: true });
                    if (!folder) return;
                    paths[id] = folder;
                  }
                  await run("settings", {
                    settings: { ...settings, watch: paths },
                  });
                }}
              >
                {watch ? "Stop watching" : "Choose folder"}
              </button>
            </div>
          </>
        ) : (
          <p>Enable file sharing for this phone under Devices.</p>
        ))}
      {section === "Search" && (
        <>
          <form
            className="row"
            onSubmit={(e) => {
              e.preventDefault();
              void lookup();
            }}
          >
            <input
              className="grow"
              type="search"
              maxLength={120}
              placeholder="Search phone filenames and local clipboard"
              value={query}
              onChange={(e) => search(e.target.value)}
            />
            <button className="button primary">
              <Search />
              Search
            </button>
          </form>
          <p>
            Searches up to 5,000 items across 100 folders on the phone. The
            first 80 matches appear here.
          </p>
          {settings.history && (
            <div className="card">
              <h2>Clipboard history</h2>
              {!clips.length && <p>No matching copies</p>}
              {clips.map((c) => (
                <div className="row" key={c.id}>
                  {c.preview && (
                    <img className="clip-thumb" src={c.preview} alt="Image" />
                  )}
                  <div className="grow">{c.text}</div>
                  <button
                    className="button"
                    onClick={() => run("copy_clip", { id: c.id })}
                  >
                    <Copy /> Copy
                  </button>
                </div>
              ))}
            </div>
          )}
          {p.files && browser}
        </>
      )}
      {section === "Live view" && (
        <>
          {s?.session ? (
            <div className="card">
              <div className="row">
                <div className="grow">
                  <h2>
                    {s.camera
                      ? "Phone camera"
                      : s.control
                        ? "Screen · taps and swipes enabled"
                        : s.typing
                          ? "Screen · typing enabled"
                          : "Screen · view only"}
                  </h2>
                </div>
                <button className="button" onClick={() => full(true)}>
                  <Maximize2 />
                  Clean view
                </button>
                <button
                  className="button danger"
                  onClick={() => send("screen.stop", { session: s.session })}
                >
                  Stop
                </button>
              </div>
              <div
                className={"livefeed" + (clean ? " cinema" : "")}
                onDoubleClick={() => full(false)}
              >
                {s.jpeg ? (
                  <img
                    alt="Live feed"
                    draggable={false}
                    src={"data:image/jpeg;base64," + s.jpeg}
                    onPointerDown={(e) => {
                      if (s.control) {
                        touch.current = point(e);
                        e.currentTarget.setPointerCapture(e.pointerId);
                      }
                    }}
                    onPointerUp={(e) => {
                      if (s.control && touch.current.length) {
                        const [x, y] = touch.current;
                        touch.current = [];
                        const [endX, endY] = point(e);
                        void send("screen.gesture", {
                          session: s.session,
                          x,
                          y,
                          endX,
                          endY,
                        });
                      }
                    }}
                  />
                ) : (
                  <p>Waiting for the first frame…</p>
                )}
              </div>
              <p>
                Press Escape to leave clean view. Leaving Live view stops the
                stream after a short timeout.
              </p>
              {s.typing && (
                <form
                  className="row"
                  onSubmit={async (e) => {
                    e.preventDefault();
                    if (await send("screen.type", { session: s.session, text }))
                      type("");
                  }}
                >
                  <input
                    required
                    className="grow"
                    placeholder="Type into the active phone field"
                    value={text}
                    onChange={(e) => type(e.target.value)}
                    maxLength={512}
                  />
                  <button className="button">Send text</button>
                </form>
              )}
            </div>
          ) : (
            <div className="card">
              <div className="row">
                <MonitorSmartphone />
                <h2>Start on your phone</h2>
              </div>
              <p>
                Under Devices, find this computer and tap Mirror screen. Approve
                Android’s prompt. Taps and swipes require a separate approval.
                For remote typing, enable it under Device permissions, allow it
                for this session and select Unify Keyboard.
              </p>
            </div>
          )}
          <div className="card">
            <div className="row">
              <Camera />
              <h2>Use your phone as a webcam</h2>
            </div>
            <p>
              Tap Webcam on the phone. Choose Clean view here, then capture this
              window in OBS and start Virtual Camera. Select OBS Virtual Camera
              in the meeting app. Audio comes from your usual microphone.
            </p>
          </div>
        </>
      )}
      {section === "Controls" && (
        <>
          <div className="card">
            <h2>Media playback</h2>
            <div className="row wrap">
              {(
                [
                  ["previous", SkipBack],
                  ["play", Play],
                  ["pause", Pause],
                  ["next", SkipForward],
                ] as const
              ).map(([action, Icon]) => (
                <button
                  className="button"
                  aria-label={action}
                  key={action}
                  onClick={() => send("phone.media", { action })}
                >
                  <Icon />
                  {action}
                </button>
              ))}
            </div>
            <p>
              Allow media controls for this computer and notification access on
              Android.
            </p>
          </div>
          <div className="card">
            <h2>Browser handoff</h2>
            <form
              className="row"
              onSubmit={async (e) => {
                e.preventDefault();
                if (await send("phone.link", { value: url })) address("");
              }}
            >
              <input
                required
                className="grow"
                type="url"
                maxLength={4096}
                placeholder="https://…"
                value={url}
                onChange={(e) => address(e.target.value)}
              />
              <button className="button">Send link</button>
            </form>
            <p>
              Review the link on your phone. To send a page back, choose Share →
              Unify in your phone browser.
            </p>
          </div>
          <button className="button" onClick={() => go("Calls")}>
            Call controls
          </button>
        </>
      )}
      {calls && (
        <div className="card">
          <h2>
            {s?.call === "call.incoming"
              ? "Ringing"
              : s?.call === "call.active"
                ? "In call"
                : "Phone calls"}
          </h2>
          {p.calls ? (
            <>
              <div className="row">
                {s?.call === "call.incoming" && (
                  <>
                    <button
                      className="button primary"
                      onClick={() => send("phone.call", { action: "answer" })}
                    >
                      Answer
                    </button>
                    <button
                      className="button danger"
                      onClick={() => send("phone.call", { action: "reject" })}
                    >
                      Reject
                    </button>
                  </>
                )}
                {s?.call === "call.active" && (
                  <button
                    className="button danger"
                    onClick={() => send("phone.call", { action: "hangup" })}
                  >
                    End call
                  </button>
                )}
              </div>
              <form
                className="row"
                onSubmit={(e) => {
                  e.preventDefault();
                  void send("phone.call", {
                    action: "dial",
                    value: number.replace(/[ ()-]/g, ""),
                  });
                }}
              >
                <input
                  required
                  className="grow"
                  type="tel"
                  placeholder="Phone number"
                  value={number}
                  onChange={(e) => dial(e.target.value)}
                />
                <button className="button">Request dialer</button>
              </form>
            </>
          ) : (
            <button className="button" onClick={() => go("Devices")}>
              Enable call state in Devices
            </button>
          )}
          <p>
            Enable call state on both ends. Allow call controls separately under
            Android device permissions. Your phone confirms outgoing calls.
            Android and carrier support vary. Audio stays on the phone.
          </p>
        </div>
      )}
    </div>
  );
}
