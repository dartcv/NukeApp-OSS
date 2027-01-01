import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import type { FeatureOption, PeerEntry } from "../bridge/protocol";
import { useApp } from "../context";
import { CheckRow, Dialog, Group, Row, SelectRow, TextField } from "../nukeui";
import { describe } from "../state";
import { type EditorProps, useTexts } from "./Options";

type PeerOption = Extract<FeatureOption, { kind: "peer_list" }>;
type PeerNumbersOption = Extract<FeatureOption, { kind: "peer_numbers" }>;

export type PeerSort = "days" | "selected";
export type PeerTab = "friends" | "groups";
export type PeerRow = PeerEntry & { known: boolean };

const compare = (a: string, b: string) => (a < b ? -1 : a > b ? 1 : 0);

/**
 * One tab of a picker: friends or groups, narrowed by the search and in the chosen order. A chosen ID that Douyin
 * does not list any more stays in the tab its ID points to, so it can still be cleared.
 */
export function peerRows(
  peers: PeerEntry[],
  chosen: string[],
  groups: boolean,
  search: string,
  sort: PeerSort = "days",
  tab: PeerTab = "friends",
): PeerRow[] {
  const chosenSet = new Set(chosen);
  const known = new Set(peers.map((p) => p.id));
  const orphans: PeerRow[] = [...chosenSet].filter((id) => !known.has(id)).map((id) => ({
    id, name: id, group: !id.includes(":"), streakDays: 0, avatarUrl: null, known: false,
  }));
  const all: PeerRow[] = [...peers.map((p) => ({ ...p, known: true })), ...orphans];
  const needle = search.trim().toLowerCase();
  const matches = (p: PeerRow) => needle === "" || p.name.toLowerCase().includes(needle) || p.id.toLowerCase().includes(needle);
  const inTab = (p: PeerRow) => groups ? p.group === (tab === "groups") : !p.group || chosenSet.has(p.id);
  const days = (p: PeerRow) => (p.known ? p.streakDays : -1);
  const byName = (a: PeerRow, b: PeerRow) => compare(a.name, b.name) || compare(a.id, b.id);
  const byDays = (a: PeerRow, b: PeerRow) => days(b) - days(a) || byName(a, b);
  const comparator = sort === "days" ? byDays
    : (a: PeerRow, b: PeerRow) => Number(chosenSet.has(b.id)) - Number(chosenSet.has(a.id)) || byDays(a, b);
  return all.filter((p) => inTab(p) && matches(p)).sort(comparator);
}

const SHOWN = 200;

/** The user's friends and groups, and the rows for what may go wrong with them. */
function usePeers() {
  const { store, t } = useApp();
  const [peers, setPeers] = useState<PeerEntry[] | null>(null);
  const [error, setError] = useState<string | null>(null);
  const load = () => {
    setError(null);
    store.loadPeers().then(setPeers, (e: unknown) => setError(describe(e)));
  };
  useEffect(load, [store]);
  const notice = error !== null ? <Row title={t("web_load_failed")} subtitle={`${t("web_peers_failed")} ${error}`} onClick={load} />
    : peers === null && <Row title={t("web_peers_loading")} />;
  return { peers: peers ?? [], loaded: peers !== null, notice };
}

function useAbout() {
  const { t } = useApp();
  return (p: PeerRow) =>
    !p.known ? t("web_peers_unknown") : p.group ? t("web_peers_group") : p.streakDays > 0 && t("web_peers_streak", p.streakDays);
}

const Search = ({ value, onChange }: { value: string; onChange(value: string): void }) => {
  const { t } = useApp();
  return <TextField label={t("web_peers_search")} placeholder={t("web_peers_search")} icon="search" value={value} onChange={onChange} clear={t("web_clear")} />;
};

/** The list and sort menus and the search above a list of friends and groups, as in the old picker. */
function PeerTools({ groups, tab, onTab, sort, onSort, search, onSearch }: {
  groups: boolean;
  tab: PeerTab;
  onTab(tab: PeerTab): void;
  sort: PeerSort;
  onSort(sort: PeerSort): void;
  search: string;
  onSearch(search: string): void;
}) {
  const { t } = useApp();
  const tabs: { value: PeerTab; text: string }[] = [
    { value: "friends", text: t("web_peers_friends") },
    { value: "groups", text: t("web_peers_groups") },
  ];
  const sorts: { value: PeerSort; text: string }[] = [
    { value: "days", text: t("web_peers_sort_days") },
    { value: "selected", text: t("web_peers_sort_selected") },
  ];
  return (
    <>
      <Group>
        {groups && <SelectRow title={t("web_peers_list")} value={tab} options={tabs} onChange={onTab} />}
        {tab === "friends" && <SelectRow title={t("web_peers_sort")} value={sort} options={sorts} onChange={onSort} />}
      </Group>
      <Search value={search} onChange={onSearch} />
    </>
  );
}

function emptyKey(groups: boolean, tab: PeerTab, search: string) {
  if (search.trim()) return "web_peers_no_match" as const;
  return groups && tab === "groups" ? "web_peers_no_groups" as const : "web_peers_no_friends" as const;
}

const avatarCache = new Map<string, string>();
const MAX_AVATARS = 128;

function rememberAvatar(url: string, data: string) {
  if (avatarCache.size >= MAX_AVATARS && !avatarCache.has(url)) {
    const oldest = avatarCache.keys().next().value;
    if (oldest !== undefined) avatarCache.delete(oldest);
  }
  avatarCache.set(url, data);
}

/** Collects the pictures that become visible into small batches, so a long list does not ask for every picture. */
function useAvatarLoader() {
  const { store } = useApp();
  const [version, setVersion] = useState(0);
  const queue = useRef(new Set<string>());
  const pending = useRef(new Set<string>());
  const timer = useRef<number | null>(null);
  const flush = useCallback(() => {
    timer.current = null;
    const urls = [...queue.current].slice(0, 16);
    for (const url of urls) queue.current.delete(url);
    if (urls.length === 0) return;
    const again = () => {
      if (queue.current.size > 0 && timer.current === null) timer.current = window.setTimeout(flush, 40);
    };
    store.loadAvatars(urls).then((found) => {
      for (const url of urls) pending.current.delete(url);
      for (const [url, data] of Object.entries(found)) rememberAvatar(url, data);
      if (Object.keys(found).length > 0) setVersion((n) => n + 1);
      again();
    }, () => {
      for (const url of urls) pending.current.delete(url);
      again();
    });
  }, [store]);
  const request = useCallback((url: string) => {
    if (avatarCache.has(url) || pending.current.has(url)) return;
    pending.current.add(url);
    queue.current.add(url);
    if (timer.current === null) timer.current = window.setTimeout(flush, 50);
  }, [flush]);
  const get = useCallback((url: string) => avatarCache.get(url), [version]);
  useEffect(() => () => {
    if (timer.current !== null) window.clearTimeout(timer.current);
  }, []);
  return useMemo(() => ({ get, request }), [get, request]);
}

type AvatarLoader = ReturnType<typeof useAvatarLoader>;

function Avatar({ name, url, loader }: { name: string; url: string | null; loader: AvatarLoader }) {
  const ref = useRef<HTMLSpanElement>(null);
  const src = url ? loader.get(url) : undefined;
  const request = loader.request;
  useEffect(() => {
    if (!url || src) return;
    const node = ref.current;
    if (!node || typeof IntersectionObserver === "undefined") {
      request(url);
      return;
    }
    const observer = new IntersectionObserver((entries) => {
      if (entries.some((entry) => entry.isIntersecting)) {
        request(url);
        observer.disconnect();
      }
    }, { rootMargin: "120px" });
    observer.observe(node);
    return () => observer.disconnect();
  }, [url, src, request]);
  return (
    <span ref={ref} className="nk-lead nk-round">
      {src ? <img src={src} alt="" /> : [...name.trim()][0]?.toUpperCase() ?? "?"}
    </span>
  );
}

/** Ticks friends and groups; what is chosen comes in the order of ticking. */
export function PeerPicker({ chosen, groups, limit, onChange }: { chosen: string[]; groups: boolean; limit: number; onChange(chosen: string[]): void }) {
  const { t } = useApp();
  const { peers, loaded, notice } = usePeers();
  const about = useAbout();
  const avatars = useAvatarLoader();
  const [search, setSearch] = useState("");
  const [sort, setSort] = useState<PeerSort>("days");
  const [tab, setTab] = useState<PeerTab>("friends");
  const rows = peerRows(peers, chosen, groups, search, sort, tab);
  const toggle = (id: string, on: boolean) => onChange(on ? [...chosen, id] : chosen.filter((x) => x !== id));
  const empty = loaded && rows.length === 0;
  return (
    <>
      <PeerTools groups={groups} tab={tab} onTab={setTab} sort={sort} onSort={setSort} search={search} onSearch={setSearch} />
      <Group>
        {notice}
        {empty && <Row title={t(emptyKey(groups, tab, search))} />}
        {rows.slice(0, SHOWN).map((p) => (
          <CheckRow
            key={p.id} title={p.name} subtitle={about(p)} icon={<Avatar name={p.name} url={p.avatarUrl} loader={avatars} />}
            on={chosen.includes(p.id)} onChange={(on) => toggle(p.id, on)}
          />
        ))}
      </Group>
      <p className={`nk-hint ${chosen.length > limit ? "wrong" : ""}`}>
        {t("web_option_chosen", chosen.length)} · {rows.length > SHOWN ? t("web_peers_more", rows.length - SHOWN) : t("web_peers_limit", limit)}
      </p>
    </>
  );
}

export function PeerEditor({ featureId, option, onChange, onClose }: EditorProps<PeerOption>) {
  const { t } = useApp();
  const { title, subtitle } = useTexts(featureId, option);
  const [chosen, setChosen] = useState(option.value);
  const same = chosen.length === option.value.length && chosen.every((id) => option.value.includes(id));
  const tooMany = chosen.length > option.maxItems;
  return (
    <Dialog
      title={title} onClose={onClose}
      actions={[{ text: t("web_cancel") }, { text: t("web_confirm"), tone: "accent", disabled: same || tooMany, run: () => onChange(chosen) }]}
    >
      {subtitle && <p className="nk-hint">{subtitle}</p>}
      <PeerPicker chosen={chosen} groups={option.groups} limit={option.maxItems} onChange={setChosen} />
    </Dialog>
  );
}

const EVERY = "*";

/** Splits "id=number" entries. */
export const numbersOf = (entries: string[]): Record<string, string> =>
  Object.fromEntries(entries.map((e) => [e.slice(0, e.lastIndexOf("=")), e.slice(e.lastIndexOf("=") + 1)]));

/** The entries for what was typed; null when some of it is no number in the range. Empty means none. */
export function entriesOf(numbers: Record<string, string>, min: number, max: number): string[] | null {
  const filled = Object.entries(numbers).map(([id, text]) => [id, text.trim()] as const).filter(([, text]) => text !== "");
  return filled.every(([, text]) => isNumber(text, min, max)) ? filled.map(([id, text]) => `${id}=${Number(text)}`) : null;
}

const isNumber = (text: string, min: number, max: number) => /^\d+$/.test(text) && Number(text) >= min && Number(text) <= max;

/** Takes a number for each conversation, and one for the rest. */
export function PeerNumbersEditor({ featureId, option, onChange, onClose }: EditorProps<PeerNumbersOption>) {
  const { t } = useApp();
  const { title, subtitle } = useTexts(featureId, option);
  const { peers, loaded, notice } = usePeers();
  const about = useAbout();
  const avatars = useAvatarLoader();
  const [numbers, setNumbers] = useState(() => numbersOf(option.value));
  const [search, setSearch] = useState("");
  // The chats that already have a number come first, as they do in the feature's list.
  const [sort, setSort] = useState<PeerSort>("selected");
  const [tab, setTab] = useState<PeerTab>("friends");
  const entries = entriesOf(numbers, option.min, option.max);
  const wrong = entries === null || entries.length > option.maxItems;
  const same = entries !== null && [...entries].sort().join() === [...option.value].sort().join();
  // The IDs that had a number when the dialog opened; they stay where they are while a new one is typed.
  const first = Object.keys(numbersOf(option.value)).filter((id) => id !== EVERY);
  const rows = peerRows(peers, first, option.groups, search, sort, tab);
  const filled = Object.values(numbers).filter((text) => text.trim() !== "").length;
  const empty = loaded && rows.length === 0;
  const field = (id: string, name: string, keep: string) => (
    <div className="nk-number">
      <TextField
        label={name} value={numbers[id] ?? ""} placeholder={keep} inputMode="numeric" onChange={(text) => setNumbers((all) => ({ ...all, [id]: text }))}
        wrong={!!numbers[id]?.trim() && !isNumber(numbers[id].trim(), option.min, option.max)}
      />
    </div>
  );
  return (
    <Dialog
      title={title} onClose={onClose}
      actions={[{ text: t("web_cancel") }, { text: t("web_confirm"), tone: "accent", disabled: same || wrong, run: () => onChange(entries!) }]}
    >
      {subtitle && <p className="nk-hint">{subtitle}</p>}
      <PeerTools groups={option.groups} tab={tab} onTab={setTab} sort={sort} onSort={setSort} search={search} onSearch={setSearch} />
      <Group>
        <Row title={t("web_peers_every")} tail={field(EVERY, t("web_peers_every"), t("web_peers_keep"))} />
        {notice}
        {empty && <Row title={t(emptyKey(option.groups, tab, search))} />}
        {rows.slice(0, SHOWN).map((p) => (
          <Row
            key={p.id} title={p.name} subtitle={about(p)} icon={<Avatar name={p.name} url={p.avatarUrl} loader={avatars} />}
            tail={field(p.id, p.name, numbers[EVERY]?.trim() || t("web_peers_keep"))}
          />
        ))}
      </Group>
      <p className={`nk-hint ${wrong ? "wrong" : ""}`}>
        {t("web_peers_numbers", filled)} · {rows.length > SHOWN ? t("web_peers_more", rows.length - SHOWN) : t("web_peers_number_range", option.min, option.max)}
      </p>
    </Dialog>
  );
}
