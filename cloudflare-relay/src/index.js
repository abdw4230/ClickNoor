export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (url.pathname === "/health") return Response.json({ ok: true, service: "clicknoor-relay" });
    if (url.pathname !== "/" || request.headers.get("Upgrade") !== "websocket") {
      return new Response("ClickNoor free relay", { status: 200 });
    }
    const id = env.RELAY.idFromName("clicknoor-global-relay");
    return env.RELAY.get(id).fetch(request);
  }
};

export class ClickNoorRelay {
  constructor(ctx, env) { this.ctx = ctx; this.env = env; }

  async fetch(request) {
    if (request.headers.get("Upgrade") !== "websocket") return new Response("WebSocket required", { status: 426 });
    const pair = new WebSocketPair();
    const client = pair[0], server = pair[1];
    this.ctx.acceptWebSocket(server);
    server.serializeAttachment({ deviceId: null, clientIp: request.headers.get("CF-Connecting-IP") || null });
    return new Response(null, { status: 101, webSocket: client });
  }

  sockets() { return this.ctx.getWebSockets(); }
  attachment(ws) { try { return ws.deserializeAttachment() || {}; } catch (_) { return {}; } }
  online(id) { return this.sockets().find(ws => this.attachment(ws).deviceId === id) || null; }
  send(ws, data) { try { ws?.send(JSON.stringify(data)); } catch (_) {} }
  async db() { return (await this.ctx.storage.get("db")) || { devices: {}, pairs: {}, sessions: {} }; }
  async save(db) { await this.ctx.storage.put("db", db); }
  token() { return Array.from(crypto.getRandomValues(new Uint8Array(32)), b => b.toString(16).padStart(2, "0")).join(""); }
  async digest(value) {
    const bytes = new TextEncoder().encode(value);
    const hash = await crypto.subtle.digest("SHA-256", bytes);
    return Array.from(new Uint8Array(hash), b => b.toString(16).padStart(2, "0")).join("");
  }
  validId(id) { return typeof id === "string" && (/^\d{6}$/.test(id) || /^[A-F0-9]{12}$/.test(id)); }
  async queue(db, id, message, ttl = 86400000) {
    const device = db.devices[id]; if (!device) return false;
    const ws = this.online(id);
    if (ws) { this.send(ws, message); return true; }
    device.inbox = Array.isArray(device.inbox) ? device.inbox : [];
    device.inbox.push({ data: message, expiresAt: Date.now() + ttl });
    device.inbox = device.inbox.slice(-30);
    return false;
  }
  async webSocketMessage(ws, raw) {
    let m; try { m = JSON.parse(raw); } catch (_) { return this.send(ws, { type: "error", message: "Invalid JSON" }); }
    if (!m || typeof m.type !== "string") return;
    const db = await this.db();
    const attachment = this.attachment(ws);
    if (m.type === "register_device") {
      let id; do { id = String(100000 + (crypto.getRandomValues(new Uint32Array(1))[0] % 900000)); } while (db.devices[id]);
      const token = this.token();
      db.devices[id] = { tokenHash: await this.digest(token), createdAt: Date.now(), label: String(m.label || "ClickNoor device").slice(0,48), pairedWith: [], inbox: [] };
      ws.serializeAttachment({ deviceId: id, clientIp: attachment.clientIp || null }); await this.save(db);
      const iceServers = await this.iceServers(attachment.clientIp);
      this.send(ws, { type: "ice_config", servers: iceServers });
      this.send(ws, { type: "device_registered", deviceId: id, deviceToken: token });
      return this.send(ws, { type: "paired_devices", devices: [] });
    }
    if (m.type === "authenticate") {
      let id = String(m.deviceId || "").toUpperCase();
      let record = this.validId(id) ? db.devices[id] : null;
      if (!record || typeof m.deviceToken !== "string" || await this.digest(m.deviceToken) !== record.tokenHash)
        return this.send(ws, { type: "error", message: "Device authentication failed" });
      // Upgrade old hexadecimal IDs to six numeric digits without losing pairings or sessions.
      if (!/^\d{6}$/.test(id)) {
        const oldId = id;
        let newId;
        do { newId = String(100000 + (crypto.getRandomValues(new Uint32Array(1))[0] % 900000)); } while (db.devices[newId]);
        db.devices[newId] = record;
        delete db.devices[oldId];
        for (const device of Object.values(db.devices)) {
          device.pairedWith = (device.pairedWith || []).map(peer => peer === oldId ? newId : peer);
        }
        for (const session of Object.values(db.sessions)) {
          if (session.ownerId === oldId) session.ownerId = newId;
          if (session.viewerId === oldId) session.viewerId = newId;
        }
        for (const pair of Object.values(db.pairs)) {
          if (pair.fromId === oldId) pair.fromId = newId;
          if (pair.toId === oldId) pair.toId = newId;
        }
        id = newId;
        this.send(ws, { type: "device_registered", deviceId: id, deviceToken: m.deviceToken });
      }
      ws.serializeAttachment({ deviceId: id, clientIp: attachment.clientIp || null });
      const iceServers = await this.iceServers(attachment.clientIp);
      this.send(ws, { type: "ice_config", servers: iceServers });
      this.send(ws, { type: "authenticated", deviceId: id });
      this.send(ws, { type: "paired_devices", devices: (record.pairedWith || []).map(peerId => ({ deviceId: peerId, label: db.devices[peerId]?.label || "ClickNoor" })) });
      for (const peerId of (record.pairedWith || [])) {
        await this.queue(db, peerId, { type: "paired_devices", devices: (db.devices[peerId]?.pairedWith || []).map(otherId => ({ deviceId: otherId, label: db.devices[otherId]?.label || "ClickNoor" })) });
      }
      const inbox = (record.inbox || []).filter(x => x.expiresAt > Date.now()); record.inbox = [];
      await this.save(db); for (const item of inbox) this.send(ws, item.data);
      for (const session of Object.values(db.sessions)) if (session.ownerId === id || session.viewerId === id)
        this.send(ws, { type: "session_restore", sessionId: session.id, role: session.ownerId === id ? "owner" : "viewer", peerOnline: !!this.online(session.ownerId === id ? session.viewerId : session.ownerId), approved: session.approved });
      return;
    }
    const ownId = attachment.deviceId, own = ownId && db.devices[ownId];
    if (!own) return this.send(ws, { type: "error", message: "Authenticate this device first" });
    if (m.type === "pair_request") {
      const targetId = String(m.targetId || "").toUpperCase();
      if (!this.validId(targetId) || !db.devices[targetId] || targetId === ownId) return this.send(ws, { type: "error", message: "Unknown device ID" });
      const requestId = this.token().slice(0,32);
      db.pairs[requestId] = { fromId: ownId, toId: targetId, expiresAt: Date.now()+120000 };
      const targetOnline = await this.queue(db, targetId, { type:"pair_request", requestId, fromId:ownId, fromLabel:own.label, expiresIn:120000 }, 120000);
      await this.save(db); return this.send(ws, { type:"pair_request_sent", requestId, targetOnline });
    }
    if (m.type === "pair_decision") {
      const requestId = String(m.requestId || ""), peerId = String(m.peerId || "").toUpperCase(), pending = db.pairs[requestId];
      if (typeof m.accept !== "boolean" || !pending || pending.expiresAt < Date.now() || pending.toId !== ownId || pending.fromId !== peerId)
        return this.send(ws, { type:"error", message:"Pair request expired or invalid" });
      delete db.pairs[requestId];
      if (m.accept) {
        for (const [a,b] of [[ownId,peerId],[peerId,ownId]]) if (!db.devices[a].pairedWith.includes(b)) db.devices[a].pairedWith.push(b);
      }
      await this.queue(db, peerId, { type:"pair_decision", requestId, accepted:m.accept, byId:ownId });
      if (m.accept) {
        await this.queue(db, ownId, { type:"paired_devices", devices: (db.devices[ownId].pairedWith || []).map(id => ({ deviceId:id, label:db.devices[id]?.label || "ClickNoor" })) });
        await this.queue(db, peerId, { type:"paired_devices", devices: (db.devices[peerId].pairedWith || []).map(id => ({ deviceId:id, label:db.devices[id]?.label || "ClickNoor" })) });
      }
      await this.save(db); return this.send(ws, { type:"pair_decision_saved", accepted:m.accept });
    }
    if (m.type === "start_session") {
      const peerId = String(m.peerId || "").toUpperCase();
      if (!own.pairedWith.includes(peerId)) return this.send(ws, { type:"error", message:"Devices are not paired" });
      const id = this.token().slice(0,36), session = { id, ownerId:peerId, viewerId:ownId, approved:false, createdAt:Date.now(), expiresAt:Date.now()+86400000 };
      db.sessions[id] = session;
      const targetOnline = await this.queue(db, peerId, { type:"incoming_session", sessionId:id, fromId:ownId, fromLabel:own.label });
      await this.save(db); return this.send(ws, { type:"session_requested", sessionId:id, targetOnline });
    }
    const session = db.sessions[String(m.sessionId || "")];
    if (!session || (ownId !== session.ownerId && ownId !== session.viewerId)) return this.send(ws, { type:"error", message:"Session unavailable" });
    if (m.type === "session_decision" && ownId === session.ownerId) {
      session.approved = m.accept === true;
      if (session.approved) {
        await this.queue(db, session.viewerId, { type:"session_approved", sessionId:session.id, role:"viewer" });
        this.send(ws, { type:"session_approved", sessionId:session.id, role:"owner" });
      } else {
        await this.queue(db, session.viewerId, { type:"session_rejected", sessionId:session.id, role:"viewer" });
        delete db.sessions[session.id];
      }
      return this.save(db);
    }
    if (m.type === "signal" && session.approved) {
      await this.queue(db, ownId === session.ownerId ? session.viewerId : session.ownerId,
        { type:"signal", sessionId:session.id, data:m.data }, 120000);
      return this.save(db);
    }
    if (m.type === "end_session") {
      this.send(this.online(session.ownerId), { type:"session_ended", reason:"ended" });
      this.send(this.online(session.viewerId), { type:"session_ended", reason:"ended" });
      delete db.sessions[session.id]; return this.save(db);
    }
    this.send(ws, { type:"error", message:"Action not allowed" });
  }

  async iceServers(clientIp = null) {
    // Turnix is optional: its project token stays exclusively in Worker secrets.
    // Credentials are short-lived and are returned only to authenticated devices.
    if (this.env.TURNIX_API_TOKEN) {
      try {
        const headers = {
          Authorization: `Bearer ${this.env.TURNIX_API_TOKEN}`,
          "Content-Type": "application/json"
        };
        if (clientIp) headers["X-TURN-CLIENT-IP"] = clientIp;
        const response = await fetch("https://turnix.io/api/v1/credentials/ice", {
          method: "POST",
          headers,
          body: JSON.stringify({ ttl: 3600 })
        });
        if (response.ok) {
          const payload = await response.json();
          if (Array.isArray(payload.iceServers) && payload.iceServers.length) {
            return payload.iceServers;
          }
        }
      } catch (_) {
        // Fall through to the configured Cloudflare TURN/STUN fallback.
      }
    }

    const servers = [
      { urls:["stun:stun.cloudflare.com:3478"] },
      { urls:["stun:stun.l.google.com:19302"] }
    ];

    // Cloudflare Realtime TURN credentials are short-lived. Keep the signing
    // key only in Worker secrets; never send it to ClickNoor devices.
    if (this.env.TURN_ENABLED === "true" && this.env.TURN_KEY_ID && this.env.TURN_KEY_API_TOKEN) {
      try {
        const response = await fetch(
          `https://rtc.live.cloudflare.com/v1/turn/keys/${encodeURIComponent(this.env.TURN_KEY_ID)}/credentials/generate-ice-servers`,
          {
            method: "POST",
            headers: {
              Authorization: `Bearer ${this.env.TURN_KEY_API_TOKEN}`,
              "Content-Type": "application/json"
            },
            body: JSON.stringify({ ttl: 86400 })
          }
        );
        if (response.ok) {
          const payload = await response.json();
          if (Array.isArray(payload.iceServers) && payload.iceServers.length) {
            return payload.iceServers;
          }
        }
      } catch (_) {
        // Keep STUN available if TURN credential generation is temporarily down.
      }
    }

    // Backward-compatible fallback for an existing self-hosted TURN server.
    const urls = String(this.env.TURN_URLS || "").split(",").map(x=>x.trim()).filter(Boolean);
    if (urls.length && this.env.TURN_USERNAME && this.env.TURN_CREDENTIAL) {
      servers.push({ urls, username:this.env.TURN_USERNAME, credential:this.env.TURN_CREDENTIAL });
    }
    return servers;
  }
  async webSocketClose(ws) {
    const id = this.attachment(ws).deviceId; if (!id) return;
    const db = await this.db();
    for (const session of Object.values(db.sessions)) if (session.ownerId === id || session.viewerId === id) {
      const peer = session.ownerId === id ? session.viewerId : session.ownerId;
      this.send(this.online(peer), { type:"peer_temporarily_offline", sessionId:session.id });
    }
  }
  async webSocketError(ws) { await this.webSocketClose(ws); }
}
