# ClickNoor Android

Prototype for Android auto-tapping with multiple coordinates and optional accessibility-text matching.

## Build
The **Build ClickNoor APK** workflow runs on pushes to the default branch. It builds a debug APK and publishes it as an Actions artifact named `ClickNoor-debug-apk`.

## Limitations
This prototype does not record every raw touch or swipe. Android Accessibility only exposes events made available by the operating system and target app. The APK is a debug build, not a Play Store release. Enable Accessibility and overlay permissions manually and only if you trust the app.

## Free remote-control relay
A Cloudflare Workers Free signaling relay is available in `cloudflare-relay/`. Follow `cloudflare-relay/README.md` to deploy it with a SQLite-backed Durable Object. The previous Render deployment remains optional; no paid Render service is required for the Cloudflare route.
