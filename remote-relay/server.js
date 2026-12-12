const http = require("http");
const fs = require("fs");
const path = require("path");
const crypto = require("crypto");
const WebSocket = require("ws");

const PORT = Number(process.env.PORT || 8080);
const DATA_DIR = process.env.DATA_DIR || path.join(__dirname, "data");
const DB_FILE = path.join(DATA_DIR, "devices.json");
const rooms = new Map();
const sockets = new Map();
const attempts = new Map();
const pendingPairs = new Map();
const MAX_PAYLOAD = 64 * 1024;
let db = { devices: {}, pendingPairs: {}, sessions: [] };

function loadDb() {
  try {
    fs.mkdirSync(DATA_DIR, { recursive: true });
    if (fs.existsSync(DB_FILE)) db = JSON.parse(fs.readFileSync(DB_FILE, "utf8"));
  } catch (e) { console.error("Database load failed:", e.message); }
  if (!db || typeof db.devices !== "object") db = { devices: {}, pendingPairs: {}, sessions: [] };
  if (!db.pendingPairs || typeof db.pendingPairs !== "object") db.pendingPairs = {};
  if (!Array.isArray(db.sessions)) db.sessions = [];
  for (const [id, request] of Object.entries(db.pendingPairs)) {
    if (request && request.expiresAt > Date.now()) pendingPairs.set(id, request);
    else delete db.pendingPairs[id];
  }
  for (const session of db.sessions) {
    if (session && session.id && session.expiresAt > Date.now()) rooms.set(session.id, session);
  }
}
function saveDb() {
  db.pendingPairs = Object.fromEntries(pendingPairs.entries());
  db.sessions = Array.from(rooms.values());
  fs.mkdirSync(DATA_DIR, { recursive: true });
  const tmp = DB_FILE + ".tmp";
  fs.writeFileSync(tmp, JSON.stringify(db), { mode: 0o600 });
  fs.renameSync(tmp, DB_FILE);
}
function randomToken() { return crypto.randomBytes(32).toString("base64url"); }
function iceServersFromEnv() {
  const servers = [{ urls: ["stun:stun.l.google.com:19302"] }];
  const urls = String(process.env.TURN_URLS || "").split(",").map(v => v.trim()).filter(Boolean);
  const username = String(process.env.TURN_USERNAME || "");
  const credential = String(process.env.TURN_CREDENTIAL || "");
  if (urls.length && username && credential) servers.push({ urls, username, credential });
  return servers;
}
function hash(v) { return crypto.createHash("sha256").update(v).digest("hex"); }
function send(ws, data) { if (ws && ws.readyState === WebSocket.OPEN) ws.send(JSON.stringify(data)); }
function validId(id) { return typeof id === "string" && /^[A-F0-9]{12}$/.test(id); }
function deviceFor(ws) { return ws.deviceId && db.devices[ws.deviceId] ? { ...db.devices[ws.deviceId], deviceId: ws.deviceId } : null; }
function emitDevice(id, data) { const ws = sockets.get(id); if (ws) send(ws, data); }
function bindDeviceSocket(id, ws) {
  const previous = sockets.get(id);
  if (previous && previous !== ws && previous.readyState === WebSocket.OPEN) {
    // A device has one active signaling connection. Closing the old socket must
    // not make peers believe the newly connected device went offline.
    previous.close(4001, "Replaced by a newer device connection");
  }
  ws.deviceId = id;
  sockets.set(id, ws);
}
function queueDevice(id, data, ttlMs = 24 * 60 * 60 * 1000) {
  const ws = sockets.get(id);
  if (ws) { send(ws, data); return true; }
  const record = db.devices[id];
  if (!record) return false;
  if (!Array.isArray(record.inbox)) record.inbox = [];
  record.inbox.push({ data, expiresAt: Date.now() + ttlMs });
  record.inbox = record.inbox.slice(-30);
  saveDb();
  return false;
}
function closeSession(session, reason) {
  if (!session) return;
  for (const id of [session.ownerId, session.viewerId]) emitDevice(id, { type: "session_ended", reason });
  rooms.delete(session.id);
  saveDb();
}
function makeSessionId() { return crypto.randomBytes(18).toString("hex"); }
function flushInbox(id) {
  const record = db.devices[id];
  if (!record || !Array.isArray(record.inbox) || !record.inbox.length) return;
  const now = Date.now();
  const pending = record.inbox.filter(item => item && item.expiresAt > now);
  record.inbox = [];
  saveDb();
  for (const item of pending) send(sockets.get(id), item.data);
}

loadDb();
const server = http.createServer((req, res) => {
  if (req.url === "/health") {
    res.writeHead(200, { "content-type": "application/json" });
    return res.end(JSON.stringify({ ok: true, service: "clicknoor-relay", onlineDevices: sockets.size }));
  }
  res.writeHead(404); res.end("Not found");
});
const wss = new WebSocket.Server({ server, maxPayload: MAX_PAYLOAD });
wss.on("connection", (ws, req) => {
  const ip = req.socket.remoteAddress || "unknown";
  const now = Date.now();
  let rate = attempts.get(ip) || { count: 0, at: now };
  if (now - rate.at > 60000) rate = { count: 0, at: now };
  if (++rate.count > 60) return ws.close(1008, "Rate limited");
  attempts.set(ip, rate);
  ws.isAlive = true;
  ws.on("pong", () => ws.isAlive = true);

  ws.on("message", raw => {
    let m;
    try { m = JSON.parse(raw.toString()); } catch (_) { return send(ws, { type: "error", message: "Invalid JSON" }); }
    if (!m || typeof m.type !== "string") return;
    if (m.type === "register_device") {
      const id = crypto.randomBytes(6).toString("hex").toUpperCase();
      const token = randomToken();
      db.devices[id] = { tokenHash: hash(token), createdAt: Date.now(), label: String(m.label || "ClickNoor device").slice(0, 48), pairedWith: [] };
      saveDb();
      bindDeviceSocket(id, ws);
      send(ws, { type: "device_registered", deviceId: id, deviceToken: token });
      return send(ws, { type: "ice_config", servers: iceServersFromEnv() });
    }
    if (m.type === "authenticate") {
      const id = String(m.deviceId || "").toUpperCase();
      const record = validId(id) && db.devices[id];
      if (!record || typeof m.deviceToken !== "string" || hash(m.deviceToken) !== record.tokenHash) {
        return send(ws, { type: "error", message: "Device authentication failed" });
      }
      bindDeviceSocket(id, ws);
      send(ws, { type: "authenticated", deviceId: id });
      send(ws, { type: "ice_config", servers: iceServersFromEnv() });
      flushInbox(id);
      for (const session of rooms.values()) {
        if (session.ownerId === id || session.viewerId === id) {
          emitDevice(id, { type: "session_restore", sessionId: session.id, role: session.ownerId === id ? "owner" : "viewer", peerOnline: sockets.has(session.ownerId === id ? session.viewerId : session.ownerId), approved: session.approved });
        }
      }
      return;
    }
    const own = deviceFor(ws);
    if (!own) return send(ws, { type: "error", message: "Authenticate this device first" });

    if (m.type === "pair_request") {
      const targetId = String(m.targetId || "").toUpperCase();
      if (!validId(targetId) || !db.devices[targetId] || targetId === own.deviceId) return send(ws, { type: "error", message: "Unknown device ID" });
      const requestId = crypto.randomBytes(16).toString("hex");
      pendingPairs.set(requestId, { fromId: own.deviceId, toId: targetId, expiresAt: Date.now() + 120000 });
      saveDb();
      queueDevice(targetId, { type: "pair_request", requestId, fromId: own.deviceId, fromLabel: own.label, expiresIn: 120000 }, 120000);
      return send(ws, { type: "pair_request_sent", requestId, targetOnline: sockets.has(targetId) });
    }
    if (m.type === "pair_decision") {
      const requestId = String(m.requestId || "");
      const peerId = String(m.peerId || "").toUpperCase();
      const pending = pendingPairs.get(requestId);
      if (m.accept !== true && m.accept !== false) return;
      if (!pending || pending.expiresAt < Date.now() || pending.toId !== own.deviceId || pending.fromId !== peerId || !validId(peerId) || !db.devices[peerId]) return send(ws, { type: "error", message: "Pair request expired or invalid" });
      pendingPairs.delete(requestId);
      if (m.accept) {
        for (const id of [own.deviceId, peerId]) {
          const rec = db.devices[id];
          if (!rec.pairedWith.includes(id === own.deviceId ? peerId : own.deviceId)) rec.pairedWith.push(id === own.deviceId ? peerId : own.deviceId);
        }
        saveDb();
      }
      queueDevice(peerId, { type: "pair_decision", requestId, accepted: m.accept, byId: own.deviceId });
      saveDb();
      return send(ws, { type: "pair_decision_saved", accepted: m.accept });
    }
    if (m.type === "start_session") {
      const peerId = String(m.peerId || "").toUpperCase();
      if (!own.pairedWith.includes(peerId)) return send(ws, { type: "error", message: "Devices are not paired" });
      const id = makeSessionId();
      const session = { id, ownerId: peerId, viewerId: own.deviceId, approved: false, createdAt: Date.now(), expiresAt: Date.now() + 24 * 60 * 60 * 1000 };
      rooms.set(id, session);
      saveDb();
      queueDevice(peerId, { type: "incoming_session", sessionId: id, fromId: own.deviceId, fromLabel: own.label });
      return send(ws, { type: "session_requested", sessionId: id, targetOnline: sockets.has(peerId) });
    }
    const session = rooms.get(String(m.sessionId || ""));
    if (!session || (own.deviceId !== session.ownerId && own.deviceId !== session.viewerId)) return send(ws, { type: "error", message: "Session unavailable" });
    if (m.type === "session_decision" && own.deviceId === session.ownerId) {
      session.approved = m.accept === true;
      saveDb();
      queueDevice(session.viewerId, { type: session.approved ? "session_approved" : "session_rejected", sessionId: session.id, role: "viewer" });
      if (!session.approved) closeSession(session, "rejected");
      else send(ws, { type: "session_approved", sessionId: session.id, role: "owner" });
      return;
    }
    if (m.type === "signal" && session.approved) {
      queueDevice(own.deviceId === session.ownerId ? session.viewerId : session.ownerId, { type: "signal", sessionId: session.id, data: m.data }, 2 * 60 * 1000);
      return;
    }
    if (m.type === "end_session") return closeSession(session, "ended");
    send(ws, { type: "error", message: "Action not allowed" });
  });
  ws.on("close", () => {
    // Ignore close events from superseded sockets. Only the currently registered
    // socket is allowed to publish an offline transition for this device.
    if (!ws.deviceId || sockets.get(ws.deviceId) !== ws) return;
    sockets.delete(ws.deviceId);
    // Keep approved sessions alive across transient network loss; peers reconnect with their device token.
    for (const session of rooms.values()) {
      if (session.ownerId === ws.deviceId || session.viewerId === ws.deviceId) {
        emitDevice(session.ownerId === ws.deviceId ? session.viewerId : session.ownerId, { type: "peer_temporarily_offline", sessionId: session.id });
      }
    }
  });
});
const heartbeat = setInterval(() => {
  for (const ws of wss.clients) {
    if (!ws.isAlive) { ws.terminate(); continue; }
    ws.isAlive = false; ws.ping();
  }
  const now = Date.now();
  for (const [id, session] of rooms) if (session.expiresAt < now) closeSession(session, "expired");
  for (const [ip, value] of attempts) if (now - value.at > 120000) attempts.delete(ip);
  for (const [id, value] of pendingPairs) if (value.expiresAt < now) pendingPairs.delete(id);
  saveDb();
}, 30000);
server.listen(PORT, "0.0.0.0", () => console.log("ClickNoor remote relay listening on " + PORT));
process.on("SIGTERM", () => { clearInterval(heartbeat); server.close(() => process.exit(0)); });
