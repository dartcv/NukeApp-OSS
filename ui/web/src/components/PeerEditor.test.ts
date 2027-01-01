import { expect, test } from "vitest";
import { entriesOf, numbersOf, peerRows } from "./PeerEditor";

const peers = [
  { id: "0:1:1:2", name: "Alice", group: false, streakDays: 3 },
  { id: "0:1:1:3", name: "Bob", group: false, streakDays: 30 },
  { id: "0:1:1:4", name: "Cat", group: false, streakDays: 0 },
  { id: "7", name: "Family", group: true, streakDays: 0 },
];
const names = (rows: { name: string }[]) => rows.map((r) => r.name);

test("friends sort by streak days, those without one after them", () => {
  expect(names(peerRows(peers, [], true, "", "days", "friends"))).toEqual(["Bob", "Alice", "Cat"]);
  expect(names(peerRows(peers, [], true, "", "days", "groups"))).toEqual(["Family"]);
});

test("the chosen can come first, also those that are gone", () => {
  expect(names(peerRows(peers, ["0:1:1:4"], true, "", "selected", "friends"))).toEqual(["Cat", "Bob", "Alice"]);
  const rows = peerRows(peers, ["0:1:1:9"], true, "", "days", "friends");
  expect(rows[rows.length - 1]).toMatchObject({ name: "0:1:1:9", known: false, group: false, streakDays: 0 });
  expect(peerRows([], ["7001"], true, "", "days", "groups")).toEqual([{ id: "7001", name: "7001", group: true, streakDays: 0, known: false }]);
});

test("without groups there are only friends, and a chosen group can still be cleared", () => {
  expect(names(peerRows(peers, [], false, "", "name", "friends"))).toEqual(["Alice", "Bob", "Cat"]);
  expect(names(peerRows(peers, ["7"], false, "", "days", "friends"))).toEqual(["Bob", "Alice", "Cat", "Family"]);
});

test("the search matches names and IDs, ignoring case", () => {
  expect(names(peerRows(peers, [], true, " FAM", "days", "groups"))).toEqual(["Family"]);
  expect(names(peerRows(peers, [], true, "0:1:1:3", "days", "friends"))).toEqual(["Bob"]);
  expect(peerRows(peers, [], true, "nothing", "days", "friends")).toEqual([]);
});

test("names sort in a stable order", () => {
  expect(names(peerRows(peers, [], false, "", "name", "friends"))).toEqual(["Alice", "Bob", "Cat"]);
});

test("numbers become entries and back", () => {
  expect(numbersOf(["*=7", "0:1:1:3=120"])).toEqual({ "*": "7", "0:1:1:3": "120" });
  expect(entriesOf({ "*": " 7 ", "0:1:1:3": "", "7": "007" }, 0, 99)).toEqual(expect.arrayContaining(["*=7", "7=7"]));
  expect(entriesOf({ "*": "100" }, 0, 99)).toBeNull();
  expect(entriesOf({ "*": "-1" }, 0, 99)).toBeNull();
  expect(entriesOf({ "*": "x" }, 0, 99)).toBeNull();
});
