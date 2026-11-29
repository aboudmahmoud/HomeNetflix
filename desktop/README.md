# Nexus Desktop (Windows)

WPF app on .NET 10 for watching your Nexus library on a Windows PC and managing the library folders on the
server PC. No sign-in: it connects to the server and opens Home.

```
desktop/
  Nexus.Desktop.slnx
  src/Nexus.Desktop.Core/     API client, models, settings, desktop device profile (no UI)
  src/Nexus.Desktop/          WPF app: views, view models (CommunityToolkit.Mvvm), LibVLCSharp player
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

- Home (hero, Continue Watching and category rows), Movies, TV Shows and Anime grids with sorting and infinite
  scroll, search, title pages with seasons and episodes, mark watched.
- **Libraries**: add folders from this PC through the server's folder browser, scan, watch scan progress, remove
  folders or libraries (your files are never touched). The server only allows this from the server PC itself.
- **Player** (libVLC): asks the server for a playback session with a profile that decodes nearly everything, so the
  original file is played directly (MKV, HEVC, 10-bit H.264, DTS/TrueHD, PGS subtitles). Audio and subtitle
  tracks are switched in the player; subtitle files next to the video are added automatically. Position is sent
  every 10 s and on close (resume, Continue Watching), with a next-episode countdown at the end.
- Keys: Space/K play-pause, ←/→ 10 s, ↑/↓ volume, M mute, F/F11 full screen, N next episode, Esc back.
  In the main window: Ctrl+F search, Alt+← back.

## Not built yet

The Windows service host and the server dashboard (roadmap 4.1, 4.2), and an installer.
