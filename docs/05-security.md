# NEXUS — Security Model

Threat model: a home LAN with trusted-but-not-all-equal users (adults, kids, guests on Wi-Fi), possibly untrusted IoT devices on the same network. The server must not become a way to read arbitrary files from the host PC.

## 1. Authentication

| Mechanism | Detail |
|---|---|
| First-run setup | `POST /system/setup` works only while the `users` table is empty (afterwards `409`) **and only from loopback**, so nobody else on the LAN can claim a freshly installed server before its owner. |
| Passwords | Argon2id (Spring Security `Argon2PasswordEncoder`, m=19 MiB, t=2, p=1 — OWASP baseline). Minimum length 8. Unknown usernames are checked against a dummy hash so response timing does not reveal which accounts exist. |
| Profile PIN | Optional 4–6 digit PIN, Argon2id-hashed. A PIN only works through `/auth/switch-profile` on a device that already holds a valid token, never as a standalone login. Admin profiles without a PIN cannot be quick-switched to. |
| Access tokens | `nxs_` + 256-bit random, base64url; only the SHA-256 hash is stored. Bound to (user, device). Sliding expiry: 90 days idle (usage recorded at most every 5 min). Revoked on logout, profile switch, password change (other devices), user disable, device block. User role/disabled state is re-read on every request. |
| Web sessions | Same token only in an HttpOnly, SameSite=Strict cookie (never in the response body); cookie-authenticated state-changing requests also require `X-Requested-With: nexus`, else `403 CSRF_HEADER_MISSING`. |
| Brute force | Per account and per PIN: after 5 failures each attempt waits 1, 2, 4… s; at 10 failures locked 15 min (`429` + `Retry-After`). Per client IP the same with 3× thresholds; loopback exempt. In memory, logged. |

## 2. Authorization

- Roles: `ADMIN` (all `/admin/**`, settings, libraries, users) and `USER`.
- Content-rating limits per user filter every catalog query at the repository level (not just in the UI), including search, home rows and direct item/stream access.
- Optional per-library access lists per user (e.g. guests see only "Movies").
- Optional "admin endpoints from localhost only" switch (default **on**): `/admin/**` is rejected unless the request comes from `127.0.0.1`/`::1` — the desktop app is the admin console; turning it off allows admin from other devices.

## 3. Filesystem protection

1. **Clients never send paths** except admins in library folder management.
2. All media access goes through `MediaPathResolver.resolve(mediaFileId)`: loads `(library_folder.path, relative_path)`, builds the path, calls `toRealPath()` (resolves `..`, symlinks, junctions), and verifies the result still starts with the canonical library root. Anything else → `404` + security log entry.
3. Library folder validation rejects: non-existent paths, files, drive roots of the system drive, `C:\Windows`, `C:\Program Files*`, `C:\Users\*\AppData`, the Nexus data directory, and folders nested in another library folder.
4. The admin folder browser lists directories only, never file contents.
5. Image and subtitle endpoints address content by opaque keys/ids, never by path.
6. The backend runs as a dedicated low-privilege service account (`NT SERVICE\NexusServer`); the installer grants it read-only access to chosen media folders (the desktop app offers to add the ACL when a folder is added) and write access only to the data directory.

## 4. Stream URL signing

Players (`<video>`, hls.js segment loaders, AVPlayer) cannot reliably attach auth headers to every request, so stream, segment, subtitle and image URLs carry `?exp=&sig=` where `sig = HMAC-SHA256(serverSecret, scope|exp)`. Scope is the playback session (or image key), expiry is short (session lifetime, max 24 h), and a session's signature unlocks only that session's file. The server secret is generated at first start and stored in the data dir with service-account-only ACLs.

## 5. Transport

- Default is **HTTP on the LAN**: browsers and mobile platforms cannot trust a self-signed certificate without friction, and LAN traffic is not exposed to the internet.
- **Optional HTTPS** (port 8421) with a self-signed certificate generated at install; native clients pin its SHA-256 fingerprint (advertised in mDNS TXT and shown in the desktop app for comparison). Android: `network_security_config` allows cleartext only for private address ranges.
- Remote access is out of scope for v1; when added it will require HTTPS with a real certificate or a user-managed VPN.

## 6. Hardening checklist

- Spring Security default-deny: every endpoint requires auth unless explicitly listed as public.
- Strict CORS: only the server's own origin (the web app is same-origin).
- Security headers on the web app: CSP (`default-src 'self'; img-src 'self' data: blob:; media-src 'self' blob:`), `X-Content-Type-Options`, `Referrer-Policy: no-referrer`, `frame-ancestors 'none'`.
- Request size limits; upload endpoints (artwork) validate type by magic bytes and re-encode via FFmpeg.
- FFmpeg is invoked with an argument list (`ProcessBuilder`), never a shell string — filenames cannot inject commands.
- TMDB API key is stored in settings and never returned to non-admin clients.
- Audit log (admin actions, logins, device changes) in structured logs.
- Dependency scanning (OWASP Dependency-Check / GitHub Dependabot) in CI.
