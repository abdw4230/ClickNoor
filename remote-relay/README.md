# ClickNoor Remote Relay

WebSocket signaling service and Android pairing client foundation.

## Implemented in this repository
- Per-installation permanent 12-character hexadecimal device ID and separate 256-bit device token.
- Android token encryption at rest using an AES-GCM key held by Android Keystore.
- Token-based device authentication after reconnect.
- Pair requests by fixed ID; the receiving device explicitly accepts or rejects.
- Pair relationships, pending pair approvals, offline inbox messages, and unexpired session metadata persisted in `DATA_DIR/devices.json`.
- Offline inbox is flushed after device authentication; delayed signaling messages expire after two minutes to avoid replaying stale negotiation data.
- Incoming-session approval; signaling is only forwarded after approval.
- The Android app includes a remote pairing screen, a foreground signaling service, incoming request notifications, and exponential reconnect attempts.
- A first WebRTC flow now requests Android MediaProjection consent on the host, streams the display to a viewer, and carries tap, long-press, and swipe gestures over an encrypted DataChannel. Host gestures are injected only while the approved session DataChannel is open and the ClickNoor Accessibility Service is enabled.
- The viewer maps touches through the displayed screen aspect ratio so letterboxing does not shift tap coordinates.
- When the host signaling service reconnects while the approved RTC service is still alive, it attempts an ICE restart and SDP renegotiation.

## Run locally
```sh
npm install
DATA_DIR=./data npm start
```
Health endpoint: `/health`. Use a persistent mounted volume for `DATA_DIR`; ephemeral hosting storage loses registered IDs after redeploy.

## Deployment
Build the included Dockerfile and deploy it behind HTTPS/WSS. Mount a persistent volume at `/data` and set `DATA_DIR=/data`. The Android app needs the public WSS URL entered in its remote-control screen. The relay has not been deployed from this repository, and no public server URL is preconfigured.

## Important feature boundary
This commit is **not yet a complete AnyDesk-style remote control**. It currently implements device identity, pairing, approval notifications while the Android foreground signaling service is alive, signaling/reconnect foundations, and server-side session metadata restoration. The Android client now contains the initial WebRTC screen-capture, viewer, and touch-data-channel path. The Android build has passed for the WebRTC and ICE-restart implementation, but the latest touch-coordinate refinement is still being built. The flow still needs two-device runtime testing. ICE restart is attempted only while the host RTC service remains alive; it cannot restore a killed process or a revoked MediaProjection session without the owner reopening the app and granting capture again.

For reliable notifications while Android has stopped the app process or the device is offline, Firebase Cloud Messaging (FCM) must be configured with an actual Firebase project and credentials; none are available in this repository. The app must also be exempted from aggressive battery restrictions on some Android devices. A notification opens the approval page; the app does not silently approve or capture the screen.

Cross-network video requires a configured STUN/TURN service. The signaling server alone does not relay media. TURN credentials must be temporary and provisioned server-side; do not embed permanent TURN secrets in the APK. Android MediaProjection requires the phone owner to grant screen-capture permission through Android's system dialog. If Android revokes that permission or stops the capture service, the owner must grant it again.

## Security
- Device ID is an address, not a secret. Protect the device token as a credential.
- Never log device tokens, push tokens, screen frames, or control payloads.
- Deploy only behind TLS/WSS, use a private persistent volume, and add production monitoring, device revocation, and abuse controls before public use.
