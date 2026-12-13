// end-to-end checks against a running relay: start it with `npm run dev`, then `npm test`
// (set ROOM_URL to test a deployed one)
import assert from "node:assert/strict";

const BASE = process.env.ROOM_URL ?? "http://127.0.0.1:8787";
const WS_BASE = BASE.replace(/^http/, "ws");
let passed = 0;

async function step(name, fn) {
  await fn();
  passed++;
  console.log(`  ok  ${name}`);
}

async function createRoom() {
  const res = await fetch(`${BASE}/rooms`, { method: "POST" });
  assert.equal(res.status, 201);
  return res.json();
}

// a websocket client that remembers every message and can wait for one
function connect(code, clientId, name, hostToken) {
  const params = new URLSearchParams({ clientId, name });
  if (hostToken) params.set("hostToken", hostToken);
  const ws = new WebSocket(`${WS_BASE}/rooms/${code}/ws?${params}`);
  const inbox = [];
  const waiters = [];
  ws.addEventListener("message", (e) => {
    const msg = JSON.parse(e.data);
    inbox.push(msg);
    for (const w of [...waiters]) if (w.match(msg)) { waiters.splice(waiters.indexOf(w), 1); w.resolve(msg); }
  });
  const client = {
    ws,
    inbox,
    send: (msg) => ws.send(JSON.stringify(msg)),
    next(type, pred = () => true, ms = 3000) {
      const found = inbox.find((m) => m.type === type && pred(m) && !m._taken);
      if (found) { found._taken = true; return Promise.resolve(found); }
      return new Promise((resolve, reject) => {
        const timer = setTimeout(() => reject(new Error(`${name}: no "${type}" within ${ms} ms`)), ms);
        waiters.push({ match: (m) => m.type === type && pred(m), resolve: (m) => { clearTimeout(timer); m._taken = true; resolve(m); } });
      });
    },
    none(type, ms = 600) {
      return new Promise((resolve, reject) => setTimeout(() => {
        inbox.some((m) => m.type === type && !m._taken) ? reject(new Error(`${name}: unexpected "${type}"`)) : resolve();
      }, ms));
    },
    close: () => new Promise((resolve) => { ws.addEventListener("close", resolve); ws.close(1000); }),
  };
  return new Promise((resolve, reject) => {
    ws.addEventListener("open", () => resolve(client));
    ws.addEventListener("error", () => reject(new Error(`${name}: could not connect`)));
  });
}

const status = async (code, clientId) =>
  (await fetch(`${BASE}/rooms/${code}/ws?clientId=${clientId}&name=x`)).status;

console.log(`Music Room relay tests against ${BASE}`);

const { code, hostToken } = await createRoom();

await step("creates a 6-character code without look-alike characters", () => {
  assert.match(code, /^[ABCDEFGHJKMNPQRSTUVWXYZ23456789]{6}$/);
  assert.ok(hostToken.length >= 32);
});

await step("rejects a badly formed code (400) and an unknown code (404)", async () => {
  assert.equal(await status("abc", "client-aaaaaaaa"), 400);
  assert.equal(await status("ZZZZZZ", "client-aaaaaaaa"), 404);
});

await step("a guest can't open a room before its host arrives", async () => {
  assert.equal(await status(code, "guest-early-1"), 409);
});

const host = await connect(code, "host-11111111", "Shiba", hostToken);
const hostWelcome = await host.next("welcome");

await step("the creator joins as host", () => {
  assert.equal(hostWelcome.hostId, "host-11111111");
  assert.equal(hostWelcome.members.length, 1);
  assert.equal(hostWelcome.maxMembers, 3);
});

await step("codes are case-insensitive", async () => {
  assert.equal(await status(code.toLowerCase(), "guest-probe-1"), 426); // found and has a seat, just not a websocket
});

const guestA = await connect(code, "guest-aaaaaaaa", "Asha");
await guestA.next("welcome");
const guestB = await connect(code.toLowerCase(), "guest-bbbbbbbb", "Ravi");
const welcomeB = await guestB.next("welcome");

await step("two guests join and everyone sees 3 members", async () => {
  assert.equal(welcomeB.members.length, 3);
  const update = await host.next("members", (m) => m.members.length === 3);
  assert.deepEqual(update.members.map((m) => m.name), ["Shiba", "Asha", "Ravi"]);
});

await step("a 4th person is turned away: room full (409)", async () => {
  assert.equal(await status(code, "guest-cccccccc"), 409);
});

await step("a reconnecting member keeps their seat instead of taking a new one", async () => {
  const again = await connect(code, "guest-aaaaaaaa", "Asha");
  const w = await again.next("welcome");
  assert.equal(w.members.length, 3);
  guestA.ws = again.ws; guestA.send = again.send; guestA.next = again.next; guestA.none = again.none; guestA.close = again.close;
});

await step("ping answers with the server clock", async () => {
  const before = Date.now();
  host.send({ type: "ping", id: 7 });
  const pong = await host.next("pong");
  assert.equal(pong.id, 7);
  assert.ok(Math.abs(pong.serverTime - before) < 5000);
});

const state = { type: "state", song: { id: "dQw4w9WgXcQ", title: "Song" }, queue: [], playing: true, positionMs: 1000, at: Date.now() };
await step("the host's playback state reaches both guests", async () => {
  host.send(state);
  const a = await guestA.next("state");
  const b = await guestB.next("state");
  assert.equal(a.song.id, "dQw4w9WgXcQ");
  assert.equal(b.positionMs, 1000);
});

await step("a guest's state message is ignored (only the host drives playback)", async () => {
  guestA.send({ ...state, positionMs: 99999 });
  await guestB.none("state");
});

await step("a late joiner gets the current state in its welcome", async () => {
  await guestB.close();
  const late = await connect(code, "guest-dddddddd", "Meera");
  const w = await late.next("welcome");
  assert.equal(w.state.song.id, "dQw4w9WgXcQ");
  guestB.ws = late.ws; guestB.next = late.next; guestB.send = late.send; guestB.none = late.none; guestB.close = late.close;
});

await step("a guest adding a song reaches the host with who added it", async () => {
  guestA.send({ type: "add", song: { id: "abc123", title: "Added" } });
  const add = await host.next("add");
  assert.equal(add.song.id, "abc123");
  assert.equal(add.by, "Asha");
});

await step("guest play/pause is blocked until the host allows it", async () => {
  guestA.send({ type: "control", action: "pause" });
  await host.none("control");
  host.send({ type: "settings", guestsCanControl: true });
  await guestA.next("settings", (m) => m.settings.guestsCanControl === true);
  guestA.send({ type: "control", action: "pause" });
  const c = await host.next("control");
  assert.equal(c.action, "pause");
  assert.equal(c.by, "Asha");
});

await step("when the host leaves, the next member becomes host", async () => {
  host.send({ type: "leave" });
  const h = await guestA.next("host");
  assert.equal(h.hostId, "guest-aaaaaaaa");
  assert.equal(h.settings.guestsCanControl, false);
  const m = await guestB.next("members", (x) => x.members.length === 2);
  assert.equal(m.members.find((x) => x.host).name, "Asha");
});

await step("the old host's token can't take the room back", async () => {
  const back = await connect(code, "host-11111111", "Shiba", hostToken);
  const w = await back.next("welcome");
  assert.equal(w.hostId, "guest-aaaaaaaa");
  await back.close();
});

await guestA.close();
await guestB.close();
console.log(`\n${passed} checks passed`);
process.exit(0);
