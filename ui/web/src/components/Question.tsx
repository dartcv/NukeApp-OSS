import { useState } from "react";
import type { DialogContent } from "../bridge/protocol";
import { useApp } from "../context";
import { type Action, CheckRow, Dialog, Group, Icon, Progress, Row, TextField } from "../nukeui";
import { copy } from "./copy";
import { search } from "./details";

/** The page as one dialog over Douyin. A feature says what is in it and gets the answer. */
export function Question({ dialog }: { dialog: DialogContent }) {
  const { store } = useApp();
  const { title, text, items, limit, sections, note, buttons, progress } = dialog;
  const [chosen, setChosen] = useState<number[]>([]);
  const toggle = (i: number, on: boolean) => setChosen(on ? [...chosen, i] : chosen.filter((c) => c !== i));
  const actions = buttons.map((b, i): Action => ({
    text: b.text, tone: b.main ? "accent" : undefined, disabled: b.main && limit > 0 && chosen.length === 0, run: () => store.answer(i, chosen),
  }));
  return (
    <Dialog title={title} onClose={store.close} actions={actions}>
      {(leave) => (
        <>
          {text && <p className="nk-say said">{text}</p>}
          {typeof progress === "number" && <Progress value={progress} />}
          {items.length > 0 && (
            <Group lines={14}>
              {items.map((item, i) => {
                if (limit === 0) return <Row key={i} title={item} onClick={() => void store.answer(null, [i]).then((done) => done && leave())} />;
                const on = chosen.includes(i);
                return <CheckRow key={i} title={item} on={on} disabled={!on && chosen.length >= limit} onChange={(now) => toggle(i, now)} />;
              })}
            </Group>
          )}
          {sections.length > 0 && <Details sections={sections} note={note} />}
        </>
      )}
    </Dialog>
  );
}

/** A tap copies a value; a long one is cut until it is opened. */
function Details({ sections, note }: Pick<DialogContent, "sections" | "note">) {
  const { store, t } = useApp();
  const [query, setQuery] = useState("");
  const [open, setOpen] = useState<string[]>([]);
  const found = search(sections, query);
  const copyIt = (value: string) => store.notify(copy(value) ? "web_copied" : "web_copy_failed");
  return (
    <>
      <TextField label={t("notice_details_search")} placeholder={t("notice_details_search")} icon="search" value={query} onChange={setQuery} />
      {found.length === 0 && <p className="nk-say">{t("notice_details_none")}</p>}
      {found.map((s) => (
        <Group key={s.title} title={s.title} lines={14}>
          {s.rows.map(([label, value], i) => {
            const key = `${s.title} ${label} ${i}`;
            const isOpen = open.includes(key);
            const isLong = value.length > 120 || value.split("\n").length > 3;
            return (
              <Row
                key={key} title={label} onClick={() => copyIt(value)} more={<span className="value" data-cut={(isLong && !isOpen) || undefined}>{value}</span>}
                aside={isLong && (
                  <button type="button" className="unfold" data-press data-open={isOpen || undefined} aria-label={label} aria-expanded={isOpen} onClick={() => setOpen(isOpen ? open.filter((k) => k !== key) : [...open, key])}>
                    <Icon name="chevron" size={18} />
                  </button>
                )}
              />
            );
          })}
        </Group>
      ))}
      {note && <p className="nk-say">{note}</p>}
    </>
  );
}
