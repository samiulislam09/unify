import { invoke } from "@tauri-apps/api/core";
import { PhoneTools } from "./PhoneTools";
import { ClipboardHistory } from "./ClipboardHistory";
import { createRoot } from "react-dom/client";
import { useState, useEffect, type ReactNode } from "react";
import { listen } from "@tauri-apps/api/event";
import { getCurrentWebview } from "@tauri-apps/api/webview";
import { open } from "@tauri-apps/plugin-dialog";
import { enable, disable, isEnabled } from "@tauri-apps/plugin-autostart";
import { QRCodeSVG } from "qrcode.react";
import {
  LayoutGrid,
  Smartphone,
  Monitor,
  ClipboardList,
  ArrowLeftRight,
  Bell,
  Phone,
  MessageSquare,
  Settings2,
  ShieldCheck,
  Activity,
  Plus,
  ArrowUpRight,
  ArrowDownLeft,
  ChevronRight,
  Wifi,
  FolderOpen,
  LockKeyhole,
  FileUp,
  Check,
  X,
  ScanLine,
  Laptop,
  RefreshCw,
  type LucideIcon,
} from "lucide-react";
import { useApp, type Job, type Settings, type Peer } from "./store";
import { Switch } from "./components/ui/switch";
import logo from "../logo.svg";
import "./style.css";
const pages: [string, LucideIcon][] = [
  ["Dashboard", LayoutGrid],
  ["Devices", Smartphone],
  ["Clipboard", ClipboardList],
  ["Transfers", ArrowLeftRight],
  ["Phone tools", Monitor],
  ["Notifications", Bell],
  ["Calls", Phone],
  ["Messages", MessageSquare],
  ["Settings", Settings2],
  ["Privacy", ShieldCheck],
  ["Diagnostics", Activity],
];
const when = (t: number) =>
  new Date(t).toLocaleString(undefined, {
    month: "short",
    day: "numeric",
    hour: "numeric",
    minute: "2-digit",
  });
const bytes = (v: number) =>
  v < 1024
    ? v + " B"
    : v < 1048576
      ? (v / 1024).toFixed(1) + " KB"
      : (v / 1048576).toFixed(1) + " MB";
function Toggle({
  title,
  desc,
  on,
  flip,
}: {
  title: string;
  desc?: string;
  on: boolean;
  flip: () => void;
}) {
  return (
    <div className="row">
      <div className="grow">
        <strong>{title}</strong>
        {desc && <p>{desc}</p>}
      </div>
      <Switch checked={on} onCheckedChange={flip} aria-label={title} />
    </div>
  );
}
function Empty({
  icon: Icon,
  children,
}: {
  icon: LucideIcon;
  children: ReactNode;
}) {
  return (
    <div className="empty">
      <Icon size={25} strokeWidth={1.5} />
      <p>{children}</p>
    </div>
  );
}
function Art() {
  return (
    <svg viewBox="0 0 300 215" className="art" aria-hidden="true">
      <defs>
        <linearGradient id="screen" x2=".85" y2="1">
          <stop stopColor="#2eaba1" />
          <stop offset="1" stopColor="#07524f" />
        </linearGradient>
        <linearGradient id="body" x2=".2" y2="1">
          <stop stopColor="#fcfffe" />
          <stop offset="1" stopColor="#bcd5d3" />
        </linearGradient>
      </defs>
      <g fill="none" stroke="#53ab9d" strokeOpacity=".32">
        <circle cx="166" cy="111" r="94" />
        <circle cx="166" cy="111" r="122" />
        <circle cx="166" cy="111" r="151" />
      </g>
      <ellipse cx="155" cy="178" rx="116" ry="9" fill="#12655a" opacity=".09" />
      <g transform="translate(41 49) rotate(-5 87 50)">
        <rect width="181" height="119" rx="11" fill="#537472" />
        <rect x="1" y="-2" width="181" height="119" rx="11" fill="url(#body)" />
        <rect x="7" y="4" width="169" height="105" rx="6" fill="url(#screen)" />
        <path
          d="M7 98Q59 35 113 64T176 28V104Q176 109 170 109H13Q7 109 7 103Z"
          fill="#71dcc1"
          opacity=".6"
        />
        <path
          d="M7 80Q36 115 103 84T176 70V104Q176 109 170 109H13Q7 109 7 103Z"
          fill="#c9f7cf"
          opacity=".7"
        />
        <path
          d="M-13 115H194Q192 125 184 125H-3Q-12 124 -13 115"
          fill="#8bacaa"
        />
        <path d="M-13 115H194L190 121H-10Z" fill="#edf6f4" />
        <rect x="72" y="115" width="34" height="3" rx="2" fill="#a8bfbd" />
      </g>
      <g transform="translate(190 67) rotate(9 29 58)">
        <rect x="1" y="1" width="63" height="116" rx="13" fill="#5d8883" />
        <rect width="62" height="115" rx="13" fill="#fff" />
        <rect x="3" y="3" width="56" height="109" rx="10" fill="url(#screen)" />
        <path
          d="M3 69Q15 84 59 40V102Q59 112 49 112H13Q3 112 3 102"
          fill="#77d6b5"
        />
        <path
          d="M3 85Q30 59 59 80V102Q59 112 49 112H13Q3 112 3 102"
          fill="#c5f2bd"
        />
        <rect x="22" y="7" width="18" height="4" rx="2" fill="#20413c" />
      </g>
      <circle cx="179" cy="59" r="22" fill="white" />
      <path
        stroke="#087365"
        strokeWidth="3"
        fill="none"
        strokeLinecap="round"
        d="M167 56q12-11 24 0M172 61q7-6 14 0M178 66h2"
      />
    </svg>
  );
}
function Device({ item, edit = false }: { item: Peer; edit?: boolean }) {
  const { device: p, status: s, online } = item;
  const { run, go } = useApp();
  const [more, set] = useState(false);
  const [confirm, ask] = useState(false);
  const Icon = p.os === "Android" ? Smartphone : Monitor;
  return (
    <div className="device">
      <div className="row">
        <span className="tile">
          <Icon size={22} />
        </span>
        <div className="grow">
          <strong>{p.name}</strong>
          <p>
            {p.os} ·{" "}
            {online
              ? "Connected" + (s?.network ? " via " + s.network : "")
              : "Last seen " + when(p.seen)}
          </p>
        </div>
        {online && s?.battery != null && (
          <span>
            {s.charging ? "Charging · " : ""}
            {s.battery}%
          </span>
        )}
        <i className={online ? "online" : ""} />
        <button
          className="icon"
          aria-label="Device options"
          onClick={() => (edit ? set(!more) : go("Devices"))}
        >
          <ChevronRight className={more ? "rotate-90" : ""} />
        </button>
      </div>
      {edit && more && (
        <section>
          {(
            [
              ["clipboard", "Clipboard"],
              ["files", "File sharing"],
              ["auto", "Accept incoming files automatically"],
              ...(p.os === "Android"
                ? [
                    ["alerts", "Notification access and replies"],
                    ["calls", "Call state"],
                  ]
                : []),
            ] as [
              keyof Pick<
                typeof p,
                "clipboard" | "files" | "auto" | "alerts" | "calls"
              >,
              string,
            ][]
          ).map(([key, title]) => (
            <Toggle
              key={key}
              title={title}
              on={p[key]}
              flip={() => run("permission", { id: p.id, key })}
            />
          ))}
          <p className="break-all">Identity · {p.id}</p>
          <div className="row">
            {online && p.os === "Android" && (
              <button
                className="button"
                onClick={() => run("ring", { id: p.id })}
              >
                Ring phone
              </button>
            )}
            {confirm ? (
              <>
                <button className="button" onClick={() => ask(false)}>
                  Keep
                </button>
                <button
                  className="button danger"
                  onClick={() => run("revoke", { id: p.id })}
                >
                  Confirm removal
                </button>
              </>
            ) : (
              <button className="button danger" onClick={() => ask(true)}>
                Remove device
              </button>
            )}
          </div>
        </section>
      )}
    </div>
  );
}
function Transfer({ j }: { j: Job }) {
  const { run, data } = useApp();
  const speed = (j.done * 1000) / Math.max(1, Date.now() - j.started);
  const active = ["Offered", "Review", "Accepted", "Transferring"].includes(
    j.state,
  );
  return (
    <div className="row">
      {j.incoming ? <ArrowDownLeft /> : <ArrowUpRight />}
      <div className="grow">
        <strong>{j.name}</strong>
        <p>
          {bytes(j.size)} ·{" "}
          {data?.peers.find((p) => p.device.id === j.peer)?.device.name ??
            "Removed device"}{" "}
          · {j.state}
        </p>
        {j.state === "Transferring" && (
          <>
            <progress value={j.done} max={j.size || 1} />
            <p>
              {bytes(speed)}/s{" "}
              {speed > 0
                ? " · " + Math.ceil((j.size - j.done) / speed) + "s remaining"
                : ""}
            </p>
          </>
        )}
      </div>
      {j.state === "Review" && (
        <button
          className="button primary"
          onClick={() => run("accept", { id: j.id })}
        >
          Accept
        </button>
      )}
      {active && (
        <button
          className="icon"
          aria-label="Cancel transfer"
          onClick={() => run("cancel", { id: j.id })}
        >
          <X />
        </button>
      )}
    </div>
  );
}
function App() {
  const { data: d, run, go, page, error } = useApp();
  const [target, choose] = useState("");
  const [startup, launch] = useState(false);
  const [theme, mode] = useState(localStorage.theme || "system");
  const [paths, drop] = useState<string[]>([]);
  const [exported, mark] = useState(false);
  const [drag, setDrag] = useState(false);
  const [reply, setReply] = useState("");
  const [message, setMessage] = useState("");
  useEffect(() => {
    void run("state");
    let t: number;
    const poll = () => {
      window.clearTimeout(t);
      if (document.hidden) return;
      void run("state");
      const state = useApp.getState();
      const busy =
        state.data?.jobs.length ||
        state.data?.invite ||
        state.data?.pending ||
        state.data?.update?.busy ||
        state.page === "Add device";
      t = window.setTimeout(poll, busy ? 900 : 2500);
    };
    t = window.setTimeout(poll, 1250);
    document.addEventListener("visibilitychange", poll);
    void isEnabled()
      .then(launch)
      .catch(() => {});
    const events = [
      listen<string>("navigate", (e) =>
        go(
          e.payload === "files"
            ? "Transfers"
            : e.payload === "history"
              ? "Clipboard"
              : e.payload === "phone"
                ? "Phone tools"
                : "Dashboard",
        ),
      ),
      getCurrentWebview().onDragDropEvent((e) => {
        setDrag(e.payload.type === "over" || e.payload.type === "enter");
        if (e.payload.type === "drop") {
          drop(e.payload.paths.slice(0, 24));
          go("Transfers");
        }
      }),
    ];
    return () => {
      window.clearTimeout(t);
      document.removeEventListener("visibilitychange", poll);
      events.forEach((u) => u.then((f) => f()));
    };
  }, []);
  useEffect(() => {
    document.documentElement.dataset.theme = theme;
    localStorage.theme = theme;
  }, [theme]);
  useEffect(() => {
    document.querySelector("main")?.scrollTo(0, 0);
  }, [page]);
  useEffect(() => {
    if (!d?.quick) return;
    void invoke<string[]>("request", { action: "take_share", args: {} })
      .then((files) => {
        if (files.length) {
          drop((old) => Array.from(new Set([...old, ...files])).slice(0, 24));
          go("Transfers");
        }
        void run("state");
      })
      .catch(() => useApp.setState({ error: "Could not open Quick Share." }));
  }, [d?.quick]);
  if (!d)
    return (
      <div className="loading">
        <img src={logo} />
        {error || "Opening Unify…"}
      </div>
    );
  const connected = d.peers.filter((v) => v.online);
  const available = connected.filter((p) => p.device.files);
  const peer = available.find((v) => v.device.id === target) ?? available[0];
  const change = (key: keyof Settings, v: boolean | string) =>
    run("settings", { settings: { ...d.settings, [key]: v } });
  const add = (
    <button className="button primary" onClick={() => go("Add device")}>
      <Plus />
      Add device
    </button>
  );
  const devices = d.peers.length ? (
    d.peers.map((p) => (
      <Device key={p.device.id} item={p} edit={page === "Devices"} />
    ))
  ) : (
    <Empty icon={Smartphone}>Pair a phone or computer to get started.</Empty>
  );
  const transfers = [...d.jobs, ...d.history];
  const recent = transfers.length ? (
    transfers
      .slice(0, page === "Dashboard" ? 3 : 80)
      .map((j) => <Transfer key={j.id} j={j} />)
  ) : (
    <Empty icon={ArrowLeftRight}>No transfers yet</Empty>
  );
  const activity = d.activity.length ? (
    d.activity.slice(0, 5).map((a, i) => (
      <div className="row small" key={i}>
        <Check size={16} />
        <div>
          {a.text}
          <p>{when(a.at)}</p>
        </div>
      </div>
    ))
  ) : (
    <Empty icon={Activity}>No recent activity</Empty>
  );
  const settings = (
    <>
      <Toggle
        title="Universal clipboard"
        desc="Sync copies across devices with clipboard permission."
        on={d.settings.clipboard}
        flip={() => change("clipboard", !d.settings.clipboard)}
      />
      <Toggle
        title="Include images"
        desc="Enable on both devices. Images can be resized and are not scanned for secrets."
        on={d.settings.images}
        flip={() => change("images", !d.settings.images)}
      />
      <Toggle
        title="Filter likely secrets"
        desc="Skip likely passwords, codes and tokens. Detection is imperfect."
        on={d.settings.filter}
        flip={() => change("filter", !d.settings.filter)}
      />
    </>
  );
  const alerts = (
    <Toggle
      title="Phone notifications"
      desc="Also allow each phone under Devices and choose apps on Android."
      on={d.settings.alerts}
      flip={() => change("alerts", !d.settings.alerts)}
    />
  );
  const flow = async () => {
    const files = paths.length
      ? paths
      : await open({ multiple: true, directory: false });
    if (
      files?.length &&
      peer &&
      (await run("send", { id: peer.device.id, paths: files }))
    )
      drop([]);
  };
  const paired = d.peers.length > 0;
  const banner = (
    <div className="banner">
      <div>
        <span className="eyebrow">
          <Wifi size={15} /> LOCAL NETWORK
        </span>
        <h2>Bring your devices together</h2>
        <p>
          Copy text and images or share files across your phone and computers.
          No account needed.
        </p>
        {add}
      </div>
      <Art />
    </div>
  );
  return (
    <div className="shell">
      <aside>
        <div className="brand">
          <img src={logo} />
          Unify
        </div>
        <nav>
          {pages.map(([name, Icon], i) => (
            <button
              key={name}
              onClick={() => go(name)}
              className={
                (i === 8 ? "split " : "") + (page === name ? "active" : "")
              }
            >
              <Icon />
              {name}
              {name === "Transfers" && d.jobs.length > 0 && (
                <b>{d.jobs.length}</b>
              )}
            </button>
          ))}
        </nav>
        <div className="local">
          <Laptop />
          <div>
            <strong>{d.name}</strong>
            <p>{d.ips.length ? "This computer" : "Waiting for network"}</p>
          </div>
        </div>
      </aside>
      <main>
        <header>
          <div>
            <h1>{page}</h1>
            <p>
              <i className={connected.length ? "online" : ""} />
              {connected.length} connected · {d.peers.length} trusted
            </p>
          </div>
          {page === "Add device" ? (
            <button className="button" onClick={() => go("Devices")}>
              Done
            </button>
          ) : (
            (paired || page !== "Dashboard") && add
          )}
        </header>
        {error && (
          <div role="alert" className="warning">
            {error}
          </div>
        )}
        {d.pending && (
          <div className="card approval">
            <h2>Pair with {d.pending.name}?</h2>
            <p>
              {d.pending.os} · {d.pending.id}
            </p>
            <p>
              Allow clipboard sync and file offers only if you just scanned or
              opened this invitation.
            </p>
            <div className="row">
              <button
                className="button primary"
                onClick={async () => {
                  if (await run("approve", { id: d.pending!.id }))
                    go("Devices");
                }}
              >
                Approve
              </button>
              <button
                className="button"
                onClick={() => run("decline", { id: d.pending!.id })}
              >
                Decline
              </button>
            </div>
          </div>
        )}
        {page === "Dashboard" && (
          <>
            {paired ? (
              <>
                <h2>Your devices</h2>
                <div className="card">{devices}</div>
              </>
            ) : (
              banner
            )}
            <div className="quick">
              {(
                [
                  ["Transfers", "Send files", FileUp],
                  [
                    "Clipboard",
                    d.settings.clipboard ? "Clipboard on" : "Clipboard paused",
                    ClipboardList,
                  ],
                  ["Privacy", "Privacy controls", ShieldCheck],
                ] as const
              ).map(([p, label, I]) => (
                <button key={p} onClick={() => go(p)}>
                  <I />
                  {label}
                  <ChevronRight />
                </button>
              ))}
            </div>
            <div className="columns">
              <section>
                <h2>Recent transfers</h2>
                <div className="card">{recent}</div>
              </section>
              <section>
                <h2>Activity</h2>
                <div className="card">{activity}</div>
              </section>
            </div>
          </>
        )}
        {page === "Devices" && (
          <>
            <div className="card">{devices}</div>
            <p>
              Open a device to adjust its permissions. Ring requires permission
              on your phone.
            </p>
          </>
        )}
        {page === "Add device" && (
          <>
            <div className="card pairing">
              <div className="code">
                {d.invite ? (
                  <QRCodeSVG
                    value={JSON.stringify(d.invite)}
                    size={300}
                    level="M"
                    marginSize={4}
                  />
                ) : (
                  <ScanLine size={82} />
                )}
              </div>
              <section>
                <h2>Pair on your network</h2>
                <p>
                  Start sync in Unify on Android, scan this code, then approve
                  the request here.
                </p>
                {d.ips.length > 0 ? (
                  <>
                    <select
                      aria-label="Network address"
                      value={d.invite?.host ?? d.ips[0]}
                      onChange={(e) => run("invite", { id: e.target.value })}
                    >
                      {d.ips.map((ip) => (
                        <option key={ip}>{ip}</option>
                      ))}
                    </select>
                    <button
                      className="button primary"
                      disabled={!!d.pending}
                      onClick={() =>
                        run("invite", { id: d.invite?.host ?? d.ips[0] })
                      }
                    >
                      {d.invite ? <RefreshCw /> : <ScanLine />}
                      {d.invite ? "New code" : "Create pairing code"}
                    </button>
                    {d.invite && (
                      <p>
                        Expires in{" "}
                        {Math.max(
                          0,
                          Math.ceil((d.invite.expires - Date.now()) / 1000),
                        )}
                        s · One use
                      </p>
                    )}
                  </>
                ) : (
                  <p>Join a private network to create a code.</p>
                )}
              </section>
            </div>
            <div className="card">
              <h2>Pair another computer</h2>
              <p>
                Create a code, then save its invitation to Downloads. Move it
                privately to the other computer and open it there within two
                minutes. Delete the file afterward.
              </p>
              <div className="row">
                <button
                  disabled={!d.invite}
                  className="button"
                  onClick={async () => mark(await run("export"))}
                >
                  {exported ? "Saved in Downloads" : "Save invitation"}
                </button>
                <button
                  className="button"
                  onClick={async () => {
                    const path = await open({
                      filters: [
                        { name: "Unify invitation", extensions: ["unify"] },
                      ],
                    });
                    if (path && (await run("join", { id: path })))
                      go("Dashboard");
                  }}
                >
                  Open invitation…
                </button>
              </div>
            </div>
          </>
        )}
        {page === "Clipboard" && (
          <>
            <div className="card">{settings}</div>
            <div className="card">
              <Toggle
                title="Global clipboard shortcut"
                desc={
                  d.os === "macos"
                    ? "Open clipboard history with ⌘ Shift V."
                    : "Open clipboard history with Ctrl Shift V."
                }
                on={d.settings.shortcut}
                flip={() => change("shortcut", !d.settings.shortcut)}
              />
            </div>
            <ClipboardHistory />
            <div className="card">
              <h2>Copy from Android</h2>
              <p>
                With your usual keyboard, open Unify within one minute of
                copying. Select Unify Keyboard for automatic background sending.
                Use Quick Share for original files.
              </p>
            </div>
          </>
        )}
        {page === "Transfers" && (
          <>
            <div className="drop">
              <FileUp size={32} />
              <h2>
                {paths.length ? paths.length + " selected" : "Drop files here"}
              </h2>
              {!!paths.length && (
                <div className="share-files">
                  {paths.map((path, index) => (
                    <div className="row" key={path}>
                      <div className="grow">
                        <strong>{path.split(/[\\/]/).pop()}</strong>
                        <p title={path}>{path}</p>
                      </div>
                      <button
                        className="icon"
                        aria-label="Remove file"
                        onClick={() =>
                          drop(paths.filter((_, i) => i !== index))
                        }
                      >
                        <X />
                      </button>
                    </div>
                  ))}
                </div>
              )}
              {peer ? (
                <div className="row">
                  <select
                    aria-label="Destination"
                    value={peer.device.id}
                    onChange={(e) => choose(e.target.value)}
                  >
                    {available.map((p) => (
                      <option key={p.device.id} value={p.device.id}>
                        {p.device.name}
                      </option>
                    ))}
                  </select>
                  <button className="button primary" onClick={flow}>
                    {paths.length ? "Send" : "Choose files…"}
                  </button>
                </div>
              ) : (
                <p>Connect a device with file sharing enabled.</p>
              )}
              {paths.length > 0 && (
                <button className="link" onClick={() => drop([])}>
                  Clear selection
                </button>
              )}
            </div>
            <div className="card">
              {d.os === "windows" ? (
                <Toggle
                  title="Quick Share in Explorer"
                  desc="Add Quick Share with Unify to your file context menu for this account. Look under Show more options."
                  on={d.explorer}
                  flip={() => run("explorer", { enabled: !d.explorer })}
                />
              ) : (
                <>
                  <h2>Quick Share from Finder</h2>
                  <p>
                    Select files and choose Services → Quick Share with Unify,
                    or Open With → Unify. Review the selection here before
                    sending.
                  </p>
                </>
              )}
            </div>
            <h2>Transfers</h2>
            <div className="card">{recent}</div>
            {d.history.length > 0 && (
              <button className="link" onClick={() => run("clear_history")}>
                Clear history
              </button>
            )}
          </>
        )}
        {page === "Notifications" && (
          <>
            <div className="card">{alerts}</div>
            <div className="card">
              {!d.inbox.length ? (
                <Empty icon={Bell}>No phone notifications</Empty>
              ) : (
                d.inbox.map((n) => (
                  <section key={n.key}>
                    <div className="row">
                      <div className="grow">
                        <strong>{n.title}</strong>
                        <p>{n.body}</p>
                      </div>
                      {n.reply && (
                        <button
                          className="link"
                          onClick={() => {
                            setReply(n.key);
                            setMessage("");
                          }}
                        >
                          Reply
                        </button>
                      )}
                      <button
                        aria-label="Dismiss on phone"
                        className="icon"
                        onClick={() =>
                          run("dismiss", { id: n.peer, key: n.key })
                        }
                      >
                        <X />
                      </button>
                    </div>
                    {reply === n.key && (
                      <form
                        className="row"
                        onSubmit={async (e) => {
                          e.preventDefault();
                          if (
                            await run("reply", {
                              id: n.peer,
                              key: n.key,
                              text: message,
                            })
                          ) {
                            setReply("");
                            setMessage("");
                          }
                        }}
                      >
                        <input
                          value={message}
                          maxLength={1024}
                          onChange={(e) => setMessage(e.target.value)}
                          placeholder="Write a reply"
                          required
                        />
                        <button className="button">Send</button>
                      </form>
                    )}
                  </section>
                ))
              )}
            </div>
          </>
        )}
        {page === "Phone tools" && <PhoneTools />}
        {page === "Calls" && <PhoneTools calls />}
        {page === "Messages" && (
          <div className="card">
            <Empty icon={MessageSquare}>
              SMS access is unavailable. Unify does not hold the default SMS
              role.
            </Empty>
          </div>
        )}
        {page === "Settings" && (
          <>
            <div className="card">
              <div className="row">
                <strong className="grow">Appearance</strong>
                <select value={theme} onChange={(e) => mode(e.target.value)}>
                  <option value="system">System</option>
                  <option value="light">Light</option>
                  <option value="dark">Dark</option>
                </select>
              </div>
              {d.os === "macos" && (
                <Toggle
                  title="Smart Drop Zone"
                  desc="Drag up to 24 files to the right edge of a display. Drop on a connected device to send immediately."
                  on={!!d.settings.dropzone}
                  flip={() => change("dropzone", !d.settings.dropzone)}
                />
              )}
              <Toggle
                title="Private VPN connections"
                desc="Listen on private VPN interfaces, including 100.64.0.0/10. Pair on your local network first, then enter this computer’s VPN address on your phone."
                on={d.settings.vpn}
                flip={() => change("vpn", !d.settings.vpn)}
              />
              {d.settings.vpn && (
                <p>Listening addresses · {d.ips.join(" · ")}</p>
              )}
              <Toggle
                title="Launch at login"
                desc="Closing the window keeps Unify in the system tray or menu bar."
                on={startup}
                flip={async () => {
                  try {
                    await (startup ? disable() : enable());
                    launch(await isEnabled());
                  } catch {
                    useApp.setState({
                      error: "Startup permission unavailable.",
                    });
                  }
                }}
              />
              <div className="row">
                <div className="grow">
                  <strong>Download folder</strong>
                  <p>{d.settings.folder || "Downloads / Unify"}</p>
                </div>
                <button
                  className="button"
                  onClick={async () => {
                    const path = await open({ directory: true });
                    if (path) await change("folder", path);
                  }}
                >
                  <FolderOpen />
                  Choose
                </button>
              </div>
              {alerts}
            </div>
            <div className="card">
              <h2>Updates · {d.version}</h2>
              <Toggle
                title="Automatic downloads"
                desc="Check GitHub Releases daily while Unify runs. Signed updates install when you choose to restart."
                on={!!d.settings.updates}
                flip={() => change("updates", !d.settings.updates)}
              />
              <div className="row">
                <p className="grow" role="status">
                  {d.update?.version && "v" + d.update.version + " · "}
                  {d.update?.text ||
                    "Check manually or turn on automatic downloads."}
                </p>
                <button
                  disabled={d.update?.busy}
                  className="button"
                  onClick={() => void run("check_update")}
                >
                  Check now
                </button>
                {d.update?.version && (
                  <button
                    className="button primary"
                    onClick={() =>
                      void run("install_update", { version: d.update?.version })
                    }
                  >
                    Install and restart
                  </button>
                )}
              </div>
            </div>
          </>
        )}
        {page === "Privacy" && (
          <>
            <div className="card">
              {settings}
              {alerts}
            </div>
            <div className="card">
              <h2>Trusted connections</h2>
              <p>
                Local TLS connections use pinned device certificates and signed
                challenges. Permissions are set separately on each device. File
                history keeps the latest 50 entries.
              </p>
              <button className="button" onClick={() => go("Devices")}>
                <LockKeyhole />
                Manage devices
              </button>
            </div>
          </>
        )}
        {page === "Diagnostics" && (
          <>
            <div className="card">
              <div className="row">
                <div className="grow">
                  <h2>Local connection</h2>
                  <p>
                    {d.ips.length
                      ? d.discovery
                        ? "Listening and advertising on your network"
                        : "Listening · Local discovery is starting or unavailable"
                      : "Waiting for a private network"}
                  </p>
                </div>
                <button className="button" onClick={() => run("rescan")}>
                  Refresh discovery
                </button>
              </div>
              {!!d.bindErrors?.length && (
                <p role="alert">
                  Could not listen on {d.bindErrors.join(", ")}. Check whether
                  another app uses ports 46017 or 46018.
                </p>
              )}
              <p>Protocol 1 · _unify._tcp.local. · {d.nearby} discovered</p>
              <p>
                {d.ips.length
                  ? d.ips.join(" · ") + " · TCP 46017–46018"
                  : "No private network listeners. Check network access and ports 46017–46018."}
              </p>
              <p className="break-all">Identity · {d.id}</p>
            </div>
            <div className="card">
              <h2>Device checks</h2>
              {!d.peers.length && (
                <p>
                  Pair once using Add device. Future connections are automatic.
                </p>
              )}
              {d.peers.map(({ device: p, online, heartbeat }) => (
                <div className="row" key={p.id}>
                  <i className={online ? "online" : ""} />
                  <div className="grow">
                    <strong>{p.name}</strong>
                    <p>
                      {online
                        ? "Connected" +
                          (heartbeat
                            ? " · Last contact " +
                              Math.max(
                                0,
                                Math.floor((Date.now() - heartbeat) / 1000),
                              ) +
                              "s ago"
                            : "")
                        : "Offline · Last seen " + when(p.seen)}
                    </p>
                    {!online && (
                      <p>
                        {p.os === "Android"
                          ? "Start sync on the phone and tap Retry now. "
                          : "Open Unify on both computers. "}
                        Check the same private network and firewall. Guest
                        networks can isolate devices.
                      </p>
                    )}
                    {(!p.clipboard || !d.settings.clipboard) && (
                      <p>
                        Clipboard paused{" "}
                        {d.settings.clipboard
                          ? "for this device."
                          : "on this computer."}
                      </p>
                    )}
                    {!p.files && (
                      <p>File sharing is disabled for this device.</p>
                    )}
                  </div>
                  <button className="link" onClick={() => go("Devices")}>
                    Permissions
                  </button>
                </div>
              ))}
              {d.peers.some((p) => p.device.os === "Android") && (
                <p>
                  Using TypeMate AI? Tap Send Clipboard or open Unify within a
                  minute after copying on Android.
                </p>
              )}
            </div>
            <h2>Recent activity</h2>
            <div className="card">{activity}</div>
          </>
        )}
      </main>
      {drag && <div className="overlay">Drop to select files</div>}
    </div>
  );
}
createRoot(document.getElementById("root")!).render(<App />);
