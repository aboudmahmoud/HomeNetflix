# NEXUS — Security Model

Threat model: a home LAN, possibly with guests on Wi-Fi and untrusted IoT devices. By the owner's decision there are **no accounts or sign-in**: anyone who can reach the server on the network can browse and watch. That is an accepted trade-off; the server must still not become a way to read arbitrary files from the host PC or to change the server's libraries from another device. The server must not become a way to read arbitrary files from the host PC.

## 1. Access model

| Aspect | Detail |
|---|---|
| Identity | None. No users, passwords, PINs, roles, devices, access tokens, cookies or CSRF header. Every request is the household profile (`Viewer.HOUSEHOLD`). |
| Browsing and watching | Open to any device that can reach port 8420: the server also serves the web app, so `http://<server-pc>:8420` works in any browser on the network (`permitAll` on `/api/**` and `/error`, GET/HEAD only for the web app elsewhere; other requests are denied). Keep the server on a trusted LAN; `Nexus.ServiceHost.exe install` adds a firewall rule for the port that only admits the local subnet (every profile, since Windows often files a home router as Public). |
| Library and folder management | `/api/v1/admin/**` is rejected with `403 ADMIN_LOCALHOST_ONLY` unless the request comes from `127.0.0.1`/`::1` (`AdminNetworkFilter`, setting `security.adminLocalhostOnly`, default **on**). The server PC is the admin console; other devices can watch but cannot add folders, browse the disk or start scans. Turning the setting off allows this from other devices. |
| Stream URLs | HMAC-signed per playback session (see §4). |

## 2. Authorization

There are no roles or per-user limits. The only restriction is the localhost-only rule for `/admin/**` above. Per-profile content-rating limits and library access lists are not implemented; progress and history are keyed by profile id so profiles could be added later.

## 3. Filesystem protection

1. **Clients never send paths** except in library folder management (server PC only by default).
2. All media access goes through `MediaPathResolver.resolve(mediaFileId)`: loads `(library_folder.path, relative_path)`, builds the path, calls `toRealPath()` (resolves `..`, symlinks, junctions), and verifies the result still starts with the canonical library root. Anything else → `404` + security log entry.
3. Library folder validation rejects: non-existent paths, files, drive roots of the system drive, `C:\Windows`, `C:\Program Files*`, `C:\Users\*\AppData`, the Nexus data directory, and folders nested in another library folder.
4. The admin folder browser lists directories only, never file contents.
5. Image and subtitle endpoints address content by opaque keys/ids, never by path.
6. The backend runs as a dedicated low-privilege service account (`NT SERVICE\NexusServer`); the installer grants it read-only access to chosen media folders (the desktop app offers to add the ACL when a folder is added) and write access only to the data directory.

## 4. Stream URL signing

Players (`<video>`, hls.js segment loaders, AVPlayer) cannot reliably attach headers to every request, so stream, segment, subtitle and image URLs carry `?exp=&sig=` where `sig = HMAC-SHA256(serverSecret, scope|exp)`. Scope is the playback session (or image key), expiry is short (session lifetime, max 24 h), and a session's signature unlocks only that session's file. The server secret is generated at first start and stored in the data dir with service-account-only ACLs.

## 5. Transport

- Default is **HTTP on the LAN**: browsers and mobile platforms cannot trust a self-signed certificate without friction, and LAN traffic is not exposed to the internet.
- **Optional HTTPS** (port 8421) with a self-signed certificate generated at install; native clients pin its SHA-256 fingerprint (advertised in mDNS TXT and shown in the desktop app for comparison). Android: `network_security_config` allows cleartext only for private address ranges.
- Remote access is out of scope for v1; when added it will require HTTPS with a real certificate or a user-managed VPN.

## 6. Hardening checklist

- Spring Security `SecurityConfig`: `permitAll` on `/api/**` and `/error`, GET/HEAD for the web app (`WebAppConfig` serves the built app from the jar, with page routes falling back to index.html), deny everything else.
- No CORS (the web app is same-origin).
- Security headers on the web app: CSP (`default-src 'self'; img-src 'self' data: blob:; media-src 'self' blob:`), `X-Content-Type-Options`, `Referrer-Policy: no-referrer`, `frame-ancestors 'none'`.
- Request size limits; upload endpoints (artwork) validate type by magic bytes and re-encode via FFmpeg.
- FFmpeg is invoked with an argument list (`ProcessBuilder`), never a shell string — filenames cannot inject commands.
- TMDB API key is stored in settings and never returned by any non-admin endpoint.
- Audit log of admin actions (library and folder changes) in structured logs.
- Dependency scanning (OWASP Dependency-Check / GitHub Dependabot) in CI.
