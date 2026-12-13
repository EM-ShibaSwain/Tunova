// Tunova Music Room relay: a tiny Cloudflare Worker. Each room is one Durable Object that holds
// the seats (max 3), who the host is and the last playback state. No audio passes through here:
// every phone streams the song itself, the room only relays small JSON messages.
//
// Routes
//   POST /rooms                 -> { code, hostToken }   creates a room with a fresh 6-character code
//   GET  /rooms/:code/ws?...    -> WebSocket              joins a room (404 unknown code, 409 full)
//   GET  /health                -> "ok"

export interface Env {
  ROOMS: DurableObjectNamespace;
}

// no 0/O, 1/I/L so a code read aloud or off a screen can't be mistyped
const CODE_ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";
const CODE_LENGTH = 6;
const CODE_PATTERN = new RegExp(`^[${CODE_ALPHABET}]{${CODE_LENGTH}}$`);

const MAX_MEMBERS = 3;
const EMPTY_ROOM_TTL_MS = 10 * 60 * 1000; // an empty room is removed after 10 minutes
const MAX_ROOM_AGE_MS = 12 * 60 * 60 * 1000; // and every room after 12 hours
const MAX_MESSAGE_BYTES = 64 * 1024;
const MAX_NAME_LENGTH = 32;

// uniform random code: bytes >= 248 are thrown away so every character is equally likely
function newRoomCode(): string {
  const limit = 256 - (256 % CODE_ALPHABET.length);
  let code = "";
  while (code.length < CODE_LENGTH) {
    const bytes = crypto.getRandomValues(new Uint8Array(16));
    for (const b of bytes) {
      if (b < limit && code.length < CODE_LENGTH) code += CODE_ALPHABET[b % CODE_ALPHABET.length];
    }
  }
  return code;
}

function randomToken(): string {
  const bytes = crypto.getRandomValues(new Uint8Array(24));
  return [...bytes].map((b) => b.toString(16).padStart(2, "0")).join("");
}

function json(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), { status, headers: { "content-type": "application/json" } });
}

export default {
  async fetch(request: Request, env: Env): Promise<Response> {
    const url = new URL(request.url);

    if (url.pathname === "/health") return new Response("ok");

    if (url.pathname === "/rooms" && request.method === "POST") {
      // a fresh code; if one is somehow taken already, try another
      for (let attempt = 0; attempt < 5; attempt++) {
        const code = newRoomCode();
        const stub = env.ROOMS.get(env.ROOMS.idFromName(code));
        const res = await stub.fetch(`https://room/init?code=${code}`, { method: "POST" });
        if (res.status === 201) {
          const { hostToken } = (await res.json()) as { hostToken: string };
          return json({ code, hostToken }, 201);
        }
      }
      return json({ error: "busy" }, 503);
    }

    const match = url.pathname.match(/^\/rooms\/([^/]+)\/ws$/);
    if (match) {
      const code = match[1].toUpperCase();
      if (!CODE_PATTERN.test(code)) return json({ error: "bad_code" }, 400);
      const stub = env.ROOMS.get(env.ROOMS.idFromName(code));
      const inner = new URL(`https://room/ws${url.search}`);
      return stub.fetch(new Request(inner.toString(), request));
    }

    return json({ error: "not_found" }, 404);
  },
};

interface Meta {
  code: string;
  hostToken: string;
  hostId: string | null;
  guestsCanControl: boolean;
  createdAt: number;
  expiresAt: number;
}

interface Seat {
  clientId: string;
  name: string;
  joinedAt: number;
}

type Incoming = { type?: string; [key: string]: unknown };

export class Room {
  private meta: Meta | null = null;

  constructor(private ctx: DurableObjectState, private env: Env) {
    // read the room once on wake-up, before any message is handled
    ctx.blockConcurrencyWhile(async () => {
      this.meta = (await ctx.storage.get<Meta>("meta")) ?? null;
    });
  }

  async fetch(request: Request): Promise<Response> {
    const url = new URL(request.url);

    if (url.pathname === "/init" && request.method === "POST") {
      if (this.meta) return json({ error: "taken" }, 409);
      const now = Date.now();
      this.meta = {
        code: url.searchParams.get("code") ?? "",
        hostToken: randomToken(),
        hostId: null,
        guestsCanControl: false,
        createdAt: now,
        expiresAt: now + MAX_ROOM_AGE_MS,
      };
      await this.ctx.storage.put("meta", this.meta);
      // nobody has connected yet: if the host never shows up, the room cleans itself up
      await this.ctx.storage.setAlarm(now + EMPTY_ROOM_TTL_MS);
      return json({ hostToken: this.meta.hostToken }, 201);
    }

    if (url.pathname === "/ws") return this.join(request, url);

    return json({ error: "not_found" }, 404);
  }

  private async join(request: Request, url: URL): Promise<Response> {
    const meta = this.meta;
    if (!meta || Date.now() > meta.expiresAt) return json({ error: "not_found" }, 404);

    const clientId = (url.searchParams.get("clientId") ?? "").slice(0, 64);
    if (!/^[A-Za-z0-9_-]{8,64}$/.test(clientId)) return json({ error: "bad_client" }, 400);
    const name = (url.searchParams.get("name") ?? "").trim().slice(0, MAX_NAME_LENGTH) || "Listener";
    const hostToken = url.searchParams.get("hostToken");

    // the same phone coming back (a reconnect) takes its old seat instead of a new one
    const existing = this.sockets().filter((s) => this.seat(s)?.clientId === clientId);
    const others = new Set(this.sockets().map((s) => this.seat(s)?.clientId).filter((id) => id && id !== clientId));
    if (existing.length === 0 && others.size >= MAX_MEMBERS) return json({ error: "full" }, 409);

    // the creator's token is the only way to become host; until the host has arrived nobody else gets in
    const becomesHost = !!hostToken && hostToken === meta.hostToken && (meta.hostId === null || meta.hostId === clientId);
    if (!becomesHost && meta.hostId === null) return json({ error: "no_host_yet" }, 409);

    if (request.headers.get("Upgrade")?.toLowerCase() !== "websocket") return json({ error: "expected_websocket" }, 426);

    for (const old of existing) {
      try {
        old.close(4001, "replaced");
      } catch {
        // already closed
      }
    }
    if (becomesHost) meta.hostId = clientId;

    const pair = new WebSocketPair();
    const [client, server] = [pair[0], pair[1]];
    this.ctx.acceptWebSocket(server);
    const seat: Seat = { clientId, name, joinedAt: existing.length ? this.seat(existing[0])?.joinedAt ?? Date.now() : Date.now() };
    server.serializeAttachment(seat);
    await this.ctx.storage.put("meta", meta);
    await this.ctx.storage.setAlarm(meta.expiresAt);

    const state = await this.ctx.storage.get<string>("state");
    this.send(server, {
      type: "welcome",
      code: meta.code,
      you: clientId,
      hostId: meta.hostId,
      members: this.members(),
      settings: { guestsCanControl: meta.guestsCanControl },
      state: state ? JSON.parse(state) : null,
      serverTime: Date.now(),
      maxMembers: MAX_MEMBERS,
    });
    this.broadcast({ type: "members", members: this.members(), hostId: meta.hostId }, server);

    return new Response(null, { status: 101, webSocket: client });
  }

  async webSocketMessage(ws: WebSocket, raw: string | ArrayBuffer): Promise<void> {
    const meta = this.meta;
    const seat = this.seat(ws);
    if (!meta || !seat) return;
    if (typeof raw !== "string" || raw.length > MAX_MESSAGE_BYTES) return;

    let msg: Incoming;
    try {
      msg = JSON.parse(raw);
    } catch {
      return;
    }
    const isHost = seat.clientId === meta.hostId;

    switch (msg.type) {
      case "ping":
        this.send(ws, { type: "pong", id: msg.id ?? null, serverTime: Date.now() });
        return;

      // the host's player: what's playing, the queue and where it is; kept for anyone who joins later
      case "state": {
        if (!isHost) return;
        const state = { ...msg, type: "state" };
        await this.ctx.storage.put("state", JSON.stringify(state));
        this.broadcast(state, ws);
        return;
      }

      // anyone can add to the shared queue; the host's phone owns the queue, so it goes there
      case "add": {
        if (!msg.song || typeof msg.song !== "object") return;
        if (isHost) return;
        this.sendToHost({ type: "add", song: msg.song, next: msg.next === true, by: seat.name, byId: seat.clientId });
        return;
      }

      // play, pause, skip and seek from a guest only count when the host allows it
      case "control": {
        if (isHost || !meta.guestsCanControl) return;
        const action = String(msg.action ?? "");
        if (!["play", "pause", "next", "previous", "seek"].includes(action)) return;
        this.sendToHost({ type: "control", action, positionMs: Number(msg.positionMs ?? 0), by: seat.name });
        return;
      }

      case "settings": {
        if (!isHost) return;
        meta.guestsCanControl = msg.guestsCanControl === true;
        await this.ctx.storage.put("meta", meta);
        this.broadcast({ type: "settings", settings: { guestsCanControl: meta.guestsCanControl } });
        return;
      }

      case "leave":
        ws.close(1000, "left");
        await this.left(ws);
        return;
    }
  }

  async webSocketClose(ws: WebSocket): Promise<void> {
    await this.left(ws);
  }

  async webSocketError(ws: WebSocket): Promise<void> {
    await this.left(ws);
  }

  // someone's gone: free the seat, hand the room to the next person if it was the host
  private async left(ws: WebSocket): Promise<void> {
    const meta = this.meta;
    if (!meta) return;
    const leaving = this.seat(ws)?.clientId;
    const remaining = this.sockets().filter((s) => s !== ws && s.readyState === WebSocket.READY_STATE_OPEN);
    // a reconnect closes the old socket while the new one is already in
    if (leaving && remaining.some((s) => this.seat(s)?.clientId === leaving)) return;

    if (remaining.length === 0) {
      await this.ctx.storage.setAlarm(Date.now() + EMPTY_ROOM_TTL_MS);
      return;
    }
    if (leaving && leaving === meta.hostId) {
      const next = remaining
        .map((s) => this.seat(s))
        .filter((s): s is Seat => !!s)
        .sort((a, b) => a.joinedAt - b.joinedAt)[0];
      meta.hostId = next?.clientId ?? null;
      meta.guestsCanControl = false;
      await this.ctx.storage.put("meta", meta);
      this.broadcast({ type: "host", hostId: meta.hostId, settings: { guestsCanControl: false } }, ws);
    }
    this.broadcast({ type: "members", members: this.members(ws), hostId: meta.hostId }, ws);
  }

  async alarm(): Promise<void> {
    const meta = this.meta;
    const open = this.sockets().filter((s) => s.readyState === WebSocket.READY_STATE_OPEN);
    const expired = !meta || Date.now() >= meta.expiresAt;
    if (open.length > 0 && !expired) {
      if (meta) await this.ctx.storage.setAlarm(meta.expiresAt);
      return;
    }
    for (const s of open) {
      try {
        this.send(s, { type: "closed", reason: expired ? "expired" : "empty" });
        s.close(4000, "room closed");
      } catch {
        // already gone
      }
    }
    this.meta = null;
    await this.ctx.storage.deleteAll();
  }

  // ---- helpers ------------------------------------------------------------------------------

  private sockets(): WebSocket[] {
    return this.ctx.getWebSockets();
  }

  private seat(ws: WebSocket): Seat | null {
    try {
      return (ws.deserializeAttachment() as Seat | null) ?? null;
    } catch {
      return null;
    }
  }

  private members(except?: WebSocket): { id: string; name: string; host: boolean }[] {
    const seen = new Map<string, Seat>();
    for (const s of this.sockets()) {
      if (s === except || s.readyState !== WebSocket.READY_STATE_OPEN) continue;
      const seat = this.seat(s);
      if (seat) seen.set(seat.clientId, seat);
    }
    return [...seen.values()]
      .sort((a, b) => a.joinedAt - b.joinedAt)
      .map((s) => ({ id: s.clientId, name: s.name, host: s.clientId === this.meta?.hostId }));
  }

  private send(ws: WebSocket, msg: unknown): void {
    try {
      ws.send(JSON.stringify(msg));
    } catch {
      // the socket closed between the check and the send
    }
  }

  private broadcast(msg: unknown, except?: WebSocket): void {
    const text = JSON.stringify(msg);
    for (const s of this.sockets()) {
      if (s === except) continue;
      try {
        s.send(text);
      } catch {
        // closed
      }
    }
  }

  private sendToHost(msg: unknown): void {
    const hostId = this.meta?.hostId;
    for (const s of this.sockets()) {
      if (this.seat(s)?.clientId === hostId) this.send(s, msg);
    }
  }
}
