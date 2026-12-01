# Nexus Desktop (Windows)

WPF app on .NET 10 for watching your Nexus library on a Windows PC and managing the library folders on the
server PC. No sign-in: it connects to the server and opens Home.

```
desktop/
  Nexus.Desktop.slnx
  src/Nexus.Desktop.Core/     API client, models, settings, desktop device profile (no UI)
  src/Nexus.Desktop/          WPF app: views, view models (CommunityToolkit.Mvvm), LibVLCSharp player, dashboard
  src/Nexus.ServiceHost/      keeps the server running (console or Windows service)
  tests/Nexus.Desktop.Core.Tests/
```

## Build and run

Needs the .NET 10 SDK and a running Nexus server.

```powershell
dotnet build desktop/Nexus.Desktop.slnx
dotnet test desktop/Nexus.Desktop.slnx
desktop/src/Nexus.Desktop/bin/Debug/net10.0-windows/Nexus.exe
```

On first start it tries `localhost:8420`. If the server runs on another PC, enter that PC's name or IP address;
the choice is saved in `%APPDATA%\Nexus\desktop.json`.

## What it does

- Home (hero, Continue Watching and category rows); Movies, TV Shows and Anime show the library folders as they are
  on disk (sub-folders as tiles, episodes in folder order), search, title pages with seasons and episodes, mark watched.
- **Libraries**: add folders from this PC through the server's folder browser, scan, watch scan progress, remove
  folders or libraries (your files are never touched). The server only allows this from the server PC itself.
- **Player** (libVLC): asks the server for a playback session with a profile that decodes nearly everything, so the
  original file is played directly (MKV, HEVC, 10-bit H.264, DTS/TrueHD, PGS subtitles). Audio and subtitle
  tracks are switched in the player; subtitle files next to the video are added automatically. Position is sent
  every 10 s and on close (resume, Continue Watching), with a next-episode countdown at the end.
- Keys: Space/K play-pause, ←/→ 10 s, ↑/↓ volume, M mute, F/F11 full screen, N next episode, < / > speed
  (1x, 1.25x, 1.5x, 2x, also in the speed button), Esc back.
  In the main window: Ctrl+F search, Alt+← back.

## Server dashboard (Server tab)

On the server PC the **Server** tab shows whether the server is running and for how long, the addresses other devices
connect to (with Copy), CPU and memory for the whole PC and for the server, free space per drive, who is watching
what (device, position, whether the file is played as-is or converted) and recent scans. It refreshes every 2 s.
Buttons: **Start server** (when it is not running), **Restart**, **Stop**; **Start the server when I sign in to
Windows** (a per-user startup entry, no administrator rights). Connected to a server on another PC, the tab says so:
these controls only work on the server PC.

## Service host (`Nexus.ServiceHost`)

Keeps the server running: starts Java with the server jar, checks `/api/v1/system/health` every 5 s, restarts it after
a crash or 30 s without an answer (back-off 2 s → 60 s, reset after 5 minutes up), and stops it gracefully
(`POST /api/v1/admin/system/shutdown`). Java and every FFmpeg it starts run inside a Windows Job Object, so nothing is
left running if the host itself is ended. If a server already answers on the port it is only watched. Log:
`<data folder>\logs\servicehost.log`.

It finds the server files itself: installed layout `server\nexus-backend.jar` + `server\jre` next to the exe, or the
repository's `backend\build\libs\nexus-backend.jar` (data in `backend\data`). `NEXUS_JAVA`, `NEXUS_JAR`,
`NEXUS_DATA_DIR` and `NEXUS_PORT` override this.

```powershell
desktop\src\Nexus.ServiceHost\bin\Debug\net10.0-windows\Nexus.ServiceHost.exe            # run now (the app's Start server does this)
desktop\src\Nexus.ServiceHost\bin\Debug\net10.0-windows\Nexus.ServiceHost.exe install    # as a Windows service, from an administrator terminal
desktop\src\Nexus.ServiceHost\bin\Debug\net10.0-windows\Nexus.ServiceHost.exe uninstall
```

`install` also adds the Windows Firewall rule "Nexus Media Server" (TCP 8420, local subnet only) so phones, TVs and
other PCs on the same router can open `http://<this-pc>:8420`; `uninstall` removes it.

As a Windows service it runs as Local System and starts with Windows before anyone signs in. Local System cannot see
mapped network drives (use `\server\share` paths for network folders).

## Not built yet

An installer (MSI with a bundled Java runtime, FFmpeg and firewall rules) and a settings page (transcoding limits,
metadata providers).
