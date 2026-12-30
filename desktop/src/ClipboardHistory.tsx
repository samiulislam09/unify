import { useEffect, useState } from "react";
import { invoke } from "@tauri-apps/api/core";
import {
  ClipboardList,
  Copy,
  Check,
  LockKeyhole,
  Search,
  Trash2,
  FileText,
  Pin,
  PinOff,
} from "lucide-react";
import { useApp } from "./store";
import { Switch } from "./components/ui/switch";

interface Entry {
  kind: "phone" | "code" | "link" | "address" | "";
  pinned: boolean;
  id: string;
  text: string;
  preview: string | null;
  at: number;
}
export function ClipboardHistory() {
  const { data, run } = useApp();
  const [query, search] = useState("");
  const [items, set] = useState<Entry[]>([]);
  const [error, fail] = useState(false);
  const [confirm, ask] = useState<"off" | "clear" | null>(null);
  const [copied, mark] = useState("");
  const enabled = data?.settings.history ?? false;
  const revision = data?.revision;
  useEffect(() => {
    if (!enabled) {
      set([]);
      search("");
      return;
    }
    let current = true;
    const timer = setTimeout(() => {
      void invoke<Entry[]>("request", {
        action: "clips",
        args: { id: query.trim() },
      })
        .then((list) => {
          if (current) {
            set(list);
            fail(false);
          }
        })
        .catch(() => {
          if (current) {
            set([]);
            fail(true);
          }
        });
    }, 170);
    return () => {
      current = false;
      clearTimeout(timer);
    };
  }, [enabled, revision, query]);
  useEffect(() => {
    if (copied) {
      const t = setTimeout(() => mark(""), 1800);
      return () => clearTimeout(t);
    }
  }, [copied]);
  const configure = (history: boolean) =>
    run("settings", { settings: { ...data?.settings, history } });
  return (
    <section className="card shelf">
      <div className="row">
        <div className="grow">
          <h2>Clipboard history</h2>
          <p className="secure">
            <LockKeyhole size={13} /> Keep 20 recent copies and up to 20 pins
            encrypted on this computer.
          </p>
        </div>
        <Switch
          aria-label="Clipboard history"
          checked={enabled}
          onCheckedChange={(on) => (on ? void configure(true) : ask("off"))}
        />
      </div>
      {enabled && (
        <>
          <div className="row">
            <div className="grow">
              <strong>Menu bar previews</strong>
              <p>
                Show the first 36 characters in Copy recent. Hidden by default.
              </p>
            </div>
            <Switch
              aria-label="Menu bar previews"
              checked={!!data?.settings.previews}
              onCheckedChange={(previews) =>
                void run("settings", {
                  settings: { ...data?.settings, previews },
                })
              }
            />
          </div>
          <div className="shelf-tools">
            <label>
              <Search size={16} />
              <input
                type="search"
                placeholder="Search text or type Image"
                aria-label="Search clipboard history"
                value={query}
                onChange={(e) => search(e.target.value)}
              />
            </label>
            <button className="link" onClick={() => ask("clear")}>
              Clear history
            </button>
          </div>
          {confirm && (
            <div className="row">
              <strong className="grow">
                {confirm === "off"
                  ? "Turn off history and delete all entries?"
                  : "Delete all clipboard entries?"}
              </strong>
              <button className="button" onClick={() => ask(null)}>
                Cancel
              </button>
              <button
                className="button danger"
                onClick={async () => {
                  if (
                    await (confirm === "off"
                      ? configure(false)
                      : run("forget_clip"))
                  )
                    ask(null);
                }}
              >
                Delete all
              </button>
            </div>
          )}
          {error ? (
            <p role="alert">
              Could not decrypt history. Check access to your device key.
            </p>
          ) : !items.length ? (
            <div className="empty">
              <ClipboardList />
              <p>
                {query
                  ? "No matching entries"
                  : "New copies will appear here when sync is on."}
              </p>
            </div>
          ) : (
            items.map((c) => (
              <div className="row" key={c.id}>
                {c.preview ? (
                  <img
                    className="clip-thumb"
                    src={c.preview}
                    alt="Clipboard preview"
                  />
                ) : (
                  <span className="tile">
                    <FileText size={19} />
                  </span>
                )}
                <div className="grow">
                  <div className="clip-text">{c.text}</div>
                  <p>{new Date(c.at).toLocaleString()}</p>
                  {c.kind === "phone"
                    ? data?.peers
                        .filter(
                          (p) =>
                            p.online &&
                            p.device.os === "Android" &&
                            p.device.calls,
                        )
                        .map((p) => (
                          <button
                            key={p.device.id}
                            className="link"
                            onClick={() =>
                              run("smart", {
                                id: c.id,
                                kind: c.kind,
                                target: p.device.id,
                              })
                            }
                          >
                            Dial on {p.device.name}
                          </button>
                        ))
                    : c.kind && (
                        <button
                          className="link"
                          onClick={async () => {
                            if (
                              (await run("smart", {
                                id: c.id,
                                kind: c.kind,
                              })) &&
                              c.kind === "code"
                            )
                              mark(c.id);
                          }}
                        >
                          {c.kind === "link"
                            ? "Open in browser"
                            : c.kind === "address"
                              ? "Search Google Maps"
                              : "Copy clean code"}
                        </button>
                      )}
                </div>
                <button
                  className="button"
                  onClick={async () => {
                    if (await run("copy_clip", { id: c.id })) mark(c.id);
                  }}
                >
                  {copied === c.id ? (
                    <>
                      <Check />
                      Copied
                    </>
                  ) : (
                    <>
                      <Copy />
                      Copy
                    </>
                  )}
                </button>
                <button
                  className="icon"
                  title={c.pinned ? "Unpin" : "Pin"}
                  aria-label={c.pinned ? "Unpin" : "Pin"}
                  onClick={() => run("pin_clip", { id: c.id })}
                >
                  {c.pinned ? <PinOff /> : <Pin />}
                </button>
                <button
                  aria-label="Delete entry"
                  className="icon"
                  onClick={() => run("forget_clip", { id: c.id })}
                >
                  <Trash2 />
                </button>
              </div>
            ))
          )}
          <p>
            Copy restores an entry locally. Turning off history deletes saved
            copies.
          </p>
        </>
      )}
    </section>
  );
}
