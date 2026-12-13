# Music Room relay

The small server behind Tunova's **Music Room**: create a room, share its 6-character code, and up to
2 friends join from anywhere. Everyone hears the same song at the same moment.

No music passes through this server. Every phone streams the song itself; the relay only passes small
JSON messages: who is in the room, what is playing, where in the song, and the shared queue.

It runs on **Cloudflare Workers** with one **Durable Object** per room, which fits the free plan for a
hobby app. It stores nothing permanent: an empty room is deleted after 10 minutes, and every room after
12 hours.

## Rules it enforces

| Rule | How |
|---|---|
| 6-character codes | Made by the server from `ABCDEFGHJKMNPQRSTUVWXYZ23456789` (no 0/O, 1/I/L) |
| Max 3 people | A 4th join gets HTTP 409 `full`; a reconnect keeps its old seat |
| Host first | Only the creator's `hostToken` opens the room; guests get 409 `no_host_yet` until then |
| Host drives playback | Only the host's `state` messages are relayed |
| Shared queue | Anyone's `add` goes to the host's phone, which owns the queue |
| Guest controls | Guests' play / pause / skip only count when the host turns it on |
| Host leaves | The member who joined next becomes host |

## Run it locally

```bash
cd server/music-room
npm install
npm run dev        # starts on http://127.0.0.1:8787
npm test           # in a second terminal: 16 end-to-end checks
npm run typecheck
```

## Put it online (free)

1. Make a free account at https://dash.cloudflare.com.
2. Deploy:
   ```bash
   cd server/music-room
   npx wrangler login
   npx wrangler deploy
   ```
   Wrangler prints the address, like `https://tunova-music-room.<your-name>.workers.dev`.
3. Check it: `ROOM_URL=https://tunova-music-room.<your-name>.workers.dev npm test`
4. Tell the app where it is. Add this line to `local.properties` at the root of the project (never commit it):
   ```properties
   MUSIC_ROOM_URL=https://tunova-music-room.<your-name>.workers.dev
   ```
   Then rebuild the app. Without it, the Music Room page says it isn't set up in this build.

## Messages

| Message | From → to | Meaning |
|---|---|---|
| `POST /rooms` → `{code, hostToken}` | app → server | New room |
| `GET /rooms/:code/ws?clientId&name[&hostToken]` | app → server | Join (WebSocket) |
| `welcome {code, you, hostId, members, settings, state, serverTime, maxMembers}` | server → app | Joined |
| `members {members, hostId}` | server → all | Someone joined or left |
| `state {song, queue, playing, positionMs, at}` | host → guests | What's playing and where (`at` is server time) |
| `add {song, next}` → `add {song, next, by}` | guest → host | Add to the shared queue |
| `control {action}` → `control {action, by}` | guest → host | play, pause, next, previous, seek |
| `settings {guestsCanControl}` | host → all | Let guests control playback |
| `host {hostId, settings}` | server → all | The host changed |
| `ping {id}` → `pong {id, serverTime}` | app ↔ server | Clock sync |
| `leave` | app → server | Leaving |
| `closed {reason}` | server → all | The room expired |
