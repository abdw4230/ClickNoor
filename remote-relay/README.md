# ClickNoor Remote Relay

WebSocket signaling service foundation for paired-device remote support.

## What this service currently implements
- A permanent random 12-character hexadecimal device ID and a separate 256-bit device token at registration.
- Device-token authentication after reconnect.
- Pair requests by fixed ID; the target device must explicitly accept.
- Pair relationships persisted in `DATA_DIR/devices.json`.
- Incoming-session approval by the receiving device.
- Signaling relay only after session approval.
- A transient socket disconnect does not immediately delete the session; an authenticated reconnect can restore session metadata.

## Run locally
```sh
npm install
DATA_DIR=./data npm start
```
Health endpoint: `/health`. Use a persistent mounted volume for `DATA_DIR`; ephemeral hosting storage will lose device IDs on redeploy.

## Important limitations
This is **not yet a complete remote-control product**. The Android app still needs the client implementation for device registration/token storage, background notifications, incoming approval UI, WebRTC screen capture/viewer, touch-control data channel, and reconnect negotiation. This server does not send push notifications by itself. To notify a device while its app process is asleep or offline, integrate Firebase Cloud Messaging (FCM) with project credentials and Android notification channels. The receiving person must tap/approve; no silent screen capture or unattended control is allowed.

The relay also does not carry video. Production cross-network WebRTC needs configured STUN/TURN infrastructure and WSS/TLS. Android MediaProjection may require renewed user consent if Android revokes the capture session or the service/process is stopped; reconnecting the network alone should not require pairing again, but it cannot override Android's screen-capture consent.

## Security
- Device ID is an address, not a secret. Protect the device token as a credential; store it using Android Keystore-backed encrypted storage.
- Never log device tokens, push tokens, screen frames, or control payloads.
- Deploy behind HTTPS/WSS, use a persistent private volume, and add production-grade abuse controls and token rotation/revocation before public deployment.
