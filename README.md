# NEXUS — your own Netflix at home

Watch the movies, series, anime and cartoons that are already on your PC, from **any phone, laptop, tablet or TV
in your house** — in a Netflix-style app.

- 🏠 **Everything stays at home.** Your videos never leave your PC. No cloud, no account, no subscription.
- 📁 **It shows your folders the way they are.** A folder called *Naruto* with episodes and a *Naruto Movies*
  folder inside shows up exactly like that, with episodes in the right order (2 before 10).
- 📺 **Every device.** A web page that works in any browser, a Windows app, and an Android app.
- ▶️ **It just plays.** Resume where you stopped, next episode starts by itself, subtitles and audio tracks,
  and **speed 1.25x / 1.5x / 2x** in every player.

> **The idea in one picture**
>
> ```
>   Your PC (has the videos)  ──►  your router / Wi-Fi  ──►  phone, TV, laptop, tablet
>        runs the NEXUS server                             open http://<PC address>:8420
> ```
>
> One PC is the **server** (it has the videos). Every other device is a **viewer**.

**Arabic speakers:** there is a short guide in Arabic at the bottom → [بالعربي](#بالعربي-دليل-سريع).

---

## Table of contents

1. [What you need](#1-what-you-need)
2. [Download NEXUS](#2-download-nexus)
3. [Install the helper programs (one time)](#3-install-the-helper-programs-one-time)
4. [Build NEXUS (one time)](#4-build-nexus-one-time)
5. [Start the server](#5-start-the-server)
6. [Add your videos](#6-add-your-videos)
7. [Watch on your phone, TV or another computer](#7-watch-on-your-phone-tv-or-another-computer)
8. [The Windows app (optional)](#8-the-windows-app-optional)
9. [The Android app (optional)](#9-the-android-app-optional)
10. [Start NEXUS automatically with Windows (optional)](#10-start-nexus-automatically-with-windows-optional)
11. [Something is not working?](#11-something-is-not-working)
12. [Is it safe?](#12-is-it-safe)
13. [For developers](#13-for-developers)

---

## 1. What you need

| | |
|---|---|
| 💻 **A Windows 10 or 11 PC** | This is the server. It is the PC that has your videos (any drive: `C:`, `D:`, an external disk…). |
| 📶 **A home router / Wi-Fi** | The PC and your other devices must be connected to the **same** router (by cable or Wi-Fi). |
| ⏱️ **About 20 minutes** | Only the first time. |

You do **not** need the internet to watch. You only need it once, to download things in steps 2–4.

---

## 2. Download NEXUS

**The easy way (no tools needed):**

1. Go to **https://github.com/aboudmahmoud/HomeNetflix**
2. Click the green **`<> Code`** button → **Download ZIP**.
3. Open your *Downloads* folder, right-click the ZIP → **Extract All…** → choose a simple place, for example
   `C:\NEXUS`.

You now have a folder like `C:\NEXUS\HomeNetflix-main` with these folders inside:
`backend`, `web`, `desktop`, `mobile`, `shared`, `docs`.

**The developer way (if you have Git):**

```powershell
git clone https://github.com/aboudmahmoud/HomeNetflix.git C:\NEXUS\HomeNetflix
```

> In the rest of this guide, **"the NEXUS folder"** means the folder that contains `backend`, `web`, `desktop`…

---

## 3. Install the helper programs (one time)

NEXUS needs three free programs. Windows can install them for you with one command each.

1. Click **Start**, type **PowerShell**, and open **Windows PowerShell**.
2. Copy each line below, paste it into PowerShell (right-click pastes), and press **Enter**.
   Wait until each one says it finished. If Windows asks *"Do you want to allow…?"*, click **Yes**.

```powershell
winget install --id EclipseAdoptium.Temurin.21.JDK -e
```

```powershell
winget install --id OpenJS.NodeJS.LTS -e
```

```powershell
winget install --id Gyan.FFmpeg -e
```

| Program | What it is for |
|---|---|
| **Java 21** | Runs the NEXUS server. |
| **Node.js** | Builds the NEXUS web page (only needed when building). |
| **FFmpeg** | Reads your video files: length, quality, languages, picture previews, and converting videos a device cannot play. |

3. **Close PowerShell and open it again** (so it notices the new programs). Check that they work:

```powershell
java -version
```

```powershell
node --version
```

Each should print a version number. If you see *"not recognized"*, restart the PC and try again.

> Want the **Windows app** too (step 8)? Also install the .NET SDK:
> `winget install --id Microsoft.DotNet.SDK.10 -e`

---

## 4. Build NEXUS (one time)

"Building" turns the code into a program you can run. You do this once (and again after you download an update).

In PowerShell, go into the NEXUS folder (change the path if you put it somewhere else):

```powershell
cd C:\NEXUS\HomeNetflix-main
```

**a) Prepare the web page** (downloads its parts, takes 1–2 minutes):

```powershell
cd web; npm ci; cd ..
```

**b) Build the server** (takes 2–5 minutes the first time; it downloads what it needs):

```powershell
cd backend; .\gradlew.bat bootJar; cd ..
```

When it says **BUILD SUCCESSFUL**, the server is ready at `backend\build\libs\nexus-backend.jar`.
The web page is built into it, so you don't need anything else.

> **Tip:** you will see a yellow warning about *"chunks larger than 500 kB"*. That is normal, ignore it.

---

## 5. Start the server

In PowerShell, from the NEXUS folder:

```powershell
cd backend; java -jar build\libs\nexus-backend.jar
```

Wait about 10 seconds until you see a line with **`Started NexusApplication`**.

- **Keep this window open.** Closing it stops NEXUS. (Step 10 shows how to make it start by itself.)
- **The first time**, Windows may show *"Windows Defender Firewall has blocked some features of Java"*.
  Tick **both** boxes (Private **and** Public networks) and click **Allow access**.
  This is what lets your phone and TV reach the PC. If you clicked *Cancel* by mistake, see
  [Phone can't connect](#my-phone--tv-cant-open-it).

Now open a browser **on this PC** and go to:

### 👉 http://localhost:8420

You should see the NEXUS home page (empty for now).

> NEXUS keeps its own data (the list of your videos, what you watched, logs) in `backend\data`.
> Your video files are **only read**, never moved, renamed or changed.

---

## 6. Add your videos

This is done **on the server PC** (for safety, other devices can watch but cannot change anything).

1. In the browser at http://localhost:8420, click **Libraries** (top right).
2. Click **+ Add library**.
3. Give it a name (for example *Movies*) and choose what it contains:

   | Choose… | …for a folder that has |
   |---|---|
   | **Movies** | films |
   | **TV Shows** | series (folders of seasons / episodes) |
   | **Anime** | anime (and cartoons, if you like them in the Anime tab) |
   | **Mixed** | a bit of everything |

4. Under **Folders**, pick your drive, then click your way into the folder that holds the videos (for example
   `G:\Videos\Movies`) and click **Use this folder**. (More folders for the same library: **+ Add another folder**.)
5. Click **Create and scan**. You can watch the progress. Big folders take a while the first time
   (it looks inside every file); after that, scans are quick.
6. Repeat for your other folders (one library for movies, one for series, one for anime…).
   Added new videos later? Click **Scan now** on that library.

When the scan is done, open **Home**, **Movies**, **TV Shows** or **Anime**. Each tab shows your folders exactly as
they are on disk — click a folder to go inside, click a video to play it.

> **How should my folders look?** Any way you like — NEXUS shows them as they are. Names like
> `Breaking.Bad.S01E02.mkv`, `Naruto - 012.mkv` or a `Season 2` folder are understood automatically, so
> **Continue Watching** and **next episode** work.

---

## 7. Watch on your phone, TV or another computer

**First, find your PC's address.** On the server PC, in PowerShell:

```powershell
ipconfig
```

Look for **IPv4 Address** under the adapter that is connected (Ethernet or Wi-Fi). It looks like
`192.168.1.20` or `192.168.0.12`. (The Windows app shows it too: **Server** tab → *Watch on other devices*.)

**Then, on the phone / TV / laptop:**

1. Connect it to the **same Wi-Fi / router** as the PC.
2. Open its web browser (Chrome, Safari, Samsung Internet, the TV's browser…).
3. Type the address with **`http://`** at the start and **`:8420`** at the end, for example:

### 👉 http://192.168.1.20:8420

That's it — browse and watch. 💡 Add it to your phone's home screen (browser menu → *Add to Home screen*) so it
opens like an app.

> ⚠️ **`localhost` only works on the server PC itself.** On a phone, `localhost` means *"this phone"*, so it will
> never find NEXUS. Always use the PC's address on other devices.

> 📍 The address can change after the router restarts. To keep it the same forever, open your router's settings
> and **reserve** (DHCP reservation) that address for your PC.

### Subtitles

- Subtitle files **next to a video with the same name** (`Movie.srt`, `Movie.ar.srt`, `Movie.en.forced.srt`) are
  added automatically.
- **Add any other subtitles from the player**, on every device: open the player's subtitle menu (web: *Audio &
  Subtitles*, Windows app: the subtitles button, Android: **Subtitles** at the top) → **Add subtitles**:
  - **Files near the video** are listed right away; **type to search all your folders** (e.g. `naruto 12 arabic`).
  - **From this device**: pick a `.srt`, `.ass`, `.ssa` or `.vtt` file (up to 5 MB) from the phone or PC you're
    watching on. On the server PC that means any file on it.
  - Added subtitles can be **removed** from the same menu.
- Your video folders are never changed: uploaded subtitles are kept in NEXUS's own data folder.
- Arabic subtitles saved in the old Windows encoding (not UTF-8) are detected and shown correctly.

### Something is in the wrong section?

An anime folder showing under **TV Shows**, or a movie under **TV Shows**? Move it, on any device:

- Click the **⋯** button on the folder (or on a single video) → **Move to** → **Movies**, **TV Shows** or **Anime**.
  In the Windows app you can also right-click it.
- A folder moves **with everything inside it**. Your watch progress stays.
- Changed your mind? Open **⋯** again → **Undo move** puts it back where its library puts it.
- Only NEXUS's view changes: no files are moved on your disk, and the move is remembered after rescans.

---

## 8. The Windows app (optional)

A native Windows app with a powerful player that plays almost every file as-is (MKV, HEVC, 10-bit, DTS…). On the
server PC it also has a **Server** dashboard: who is watching, CPU / disk use, start / restart / stop.

Needs the .NET SDK (see the tip at the end of step 3). From the NEXUS folder:

```powershell
dotnet build desktop\Nexus.Desktop.slnx
```

```powershell
.\desktop\src\Nexus.Desktop\bin\Debug\net10.0-windows\Nexus.exe
```

On the server PC it connects to `localhost` by itself. On another Windows PC, type the server PC's address
(for example `192.168.1.20`). If the server isn't running, the app offers a **Start the server on this PC** button.

---

## 9. The Android app (optional)

Needs **Android Studio** (free, from https://developer.android.com/studio).

1. Open Android Studio → **Open** → choose the **`mobile`** folder inside the NEXUS folder. Wait until it finishes
   loading (the first time can take several minutes).
2. Connect your phone with a USB cable, with **USB debugging** turned on
   (*Settings → About phone → tap **Build number** 7 times → back → **Developer options** → **USB debugging***).
   Accept the *"Allow USB debugging?"* message on the phone.
3. Choose **androidApp** at the top and press the green **▶ Run** button. The app installs on the phone.
4. On the phone: connect to the **same Wi-Fi** as the PC, open NEXUS, and tap **Allow** when it asks to find
   devices on your local network. It finds your server by itself (or type the PC's address).

> Don't want to install anything on the phone? The web page from step 7 works on every phone too.

---

## 10. Start NEXUS automatically with Windows (optional)

So you never have to open PowerShell again: install NEXUS as a **Windows service**. It starts when the PC turns on
(even before anyone signs in) and restarts itself if it ever stops.

1. Build the Windows app first (step 8).
2. Click **Start**, type **PowerShell**, right-click it → **Run as administrator**.
3. Go to the NEXUS folder and run:

```powershell
.\desktop\src\Nexus.ServiceHost\bin\Debug\net10.0-windows\Nexus.ServiceHost.exe install
```

This also adds a firewall rule so devices **on your home network only** can connect, and hands the service the
Java, FFmpeg and data folders it found for you (the service runs as Windows' system account, which can't see
programs installed only for your user). Windows asks *"Do you want to allow this app to make changes?"* — click **Yes**.
To remove it later: the same command with `uninstall` instead of `install`.

> Running as a service, NEXUS cannot see *mapped* network drives (like `Z:`). Use the full network path
> (`\\other-pc\share`) for folders on another computer.

---

## 11. Something is not working?

### My phone / TV can't open it

Go through this list — it's almost always one of these:

1. ✅ **Is the server running?** On the PC, http://localhost:8420 must open.
2. ✅ **Did you use the PC's address, not `localhost`?** e.g. `http://192.168.1.20:8420` (with `http://` and `:8420`).
3. ✅ **Same network?** The phone must be on the same router's Wi-Fi — **not mobile data**, **not a "Guest" Wi-Fi**.
4. ✅ **Router isolation?** Some routers stop Wi-Fi devices from talking to each other. In the router settings
   (usually http://192.168.1.1 or http://192.168.0.1) turn **off** *AP isolation* / *Client isolation* /
   *Wireless isolation*.
5. ✅ **Firewall.** If you clicked *Cancel* on the firewall message, run this once in an **administrator**
   PowerShell (it only allows devices in your home network):

```powershell
netsh advfirewall firewall add rule name="Nexus Media Server" dir=in action=allow protocol=TCP localport=8420 remoteip=localsubnet profile=any
```

6. ✅ **A USB cable is not a network.** A phone plugged into the PC by USB still needs the Wi-Fi to reach NEXUS.

### Other problems

| What you see | What to do |
|---|---|
| **No pictures / no length** on videos | FFmpeg is missing. Install it (step 3), then restart the server and click **Scan now** on the library. |
| **"Administration is only allowed from the server PC"** | Correct! Adding folders only works on the PC that runs the server, at http://localhost:8420. |
| **`Port 8420 was already in use`** when starting | NEXUS is already running (maybe as a service, or another window). Use that one, or close it first. |
| **`'java' is not recognized`** | Close and reopen PowerShell, or restart the PC, after installing Java (step 3). |
| **`'npm' is not recognized`** | Same, for Node.js. |
| **A file won't play on one device** | NEXUS converts it for that device automatically; this needs FFmpeg and a bit of CPU. Very old phones may not keep up with 4K. |
| **Everything is empty after scanning** | Check the scan result in **Libraries** (it lists files it could not read) and that you picked the right folder. |

Logs (for the curious): `backend\data\logs\nexus.log`.

---

## 12. Is it safe?

- **Nothing leaves your home.** NEXUS never uploads anything and needs no account. Your router keeps the internet
  out — **don't** set up "port forwarding" for 8420 on your router.
- **Anyone on your home Wi-Fi can watch** (that's the point, there's no login). Protect your Wi-Fi with a
  password, as usual.
- **Only the server PC can change things.** Adding / removing folders, browsing your drives, scanning and stopping
  the server are refused from every other device — and that can't be faked from another device.
- **Your files are read-only to NEXUS.** It never deletes, moves or renames your videos.
- **Only your video folders are shared**, nothing else on the PC.

Details: [docs/05-security.md](docs/05-security.md).

---

## 13. For developers

| Folder | Stack | What it is |
|---|---|---|
| [`backend`](backend/README.md) | Java 21, Spring Boot 4, SQLite, FFmpeg | The server: scanning, catalog, folders, streaming, progress. Serves the web app. |
| [`web`](web/README.md) | React, TypeScript, Vite, TanStack Query, Tailwind | The web app (built into the server jar). |
| [`desktop`](desktop/README.md) | C# .NET 10, WPF, LibVLCSharp | Windows app, server dashboard, Windows service host. |
| [`mobile`](mobile/README.md) | Kotlin Multiplatform, Compose | Android app (iOS needs a Mac). |
| `shared` | OpenAPI | The API contract (`shared/api/openapi.json`) and test-media scripts. |

| Doc | Contents |
|---|---|
| [01 Architecture](docs/01-architecture.md) | Decisions, modules, desktop/service design |
| [02 Database](docs/02-database.md) | SQLite schema |
| [03 API contracts](docs/03-api-contracts.md) | REST endpoints, playback decisions |
| [04 Streaming & network](docs/04-streaming-and-network.md) | Direct play / transcode, HLS, subtitles |
| [05 Security](docs/05-security.md) | What is open, what is protected |
| [06 Media identification](docs/06-media-identification.md) | How file names become titles |
| [07 Roadmap](docs/07-roadmap.md) | What's done and what's next |

Develop the web app with hot reload: start the server, then `cd web; npm run dev` and open
http://localhost:5173 (that address is for development on the server PC only — other devices use port 8420).

---

## بالعربي (دليل سريع)

**NEXUS** هو "نتفليكس" خاص بيك في البيت: بيعرض الأفلام والمسلسلات والأنمي اللي على جهازك على أي موبايل أو تلفزيون أو
لابتوب متوصل على **نفس الراوتر**. مفيش حساب، مفيش إنترنت مطلوب للمشاهدة، وملفاتك ما بتخرجش من البيت.

1. **التحميل:** افتح https://github.com/aboudmahmoud/HomeNetflix ← زرار **Code** الأخضر ← **Download ZIP** ←
   فك الضغط في `C:\NEXUS`.
2. **البرامج المساعدة (مرة واحدة):** افتح **PowerShell** وانسخ الأوامر دي واحد واحد:
   `winget install --id EclipseAdoptium.Temurin.21.JDK -e` ثم `winget install --id OpenJS.NodeJS.LTS -e` ثم
   `winget install --id Gyan.FFmpeg -e` — وبعدها اقفل PowerShell وافتحه تاني.
3. **التجهيز (مرة واحدة):** ادخل فولدر NEXUS واكتب:
   `cd web; npm ci; cd ..` ثم `cd backend; .\gradlew.bat bootJar; cd ..` واستنى لحد ما يكتب **BUILD SUCCESSFUL**.
4. **التشغيل:** `cd backend; java -jar build\libs\nexus-backend.jar` وسيب الشباك مفتوح.
   لو الويندوز سألك عن الـ Firewall علّم على **الاتنين** (Private و Public) ودوس **Allow access**.
5. **إضافة الفيديوهات:** على نفس الكمبيوتر افتح http://localhost:8420 ← **Libraries** ← **+ Add library** ← اختار
   النوع (**Movies** أفلام / **TV Shows** مسلسلات / **Anime** أنمي) ← اختار الفولدر ← **Use this folder** ←
   **Create and scan**. ولو زودت فيديوهات بعدين دوس **Scan now**.
6. **المشاهدة من الموبايل أو التلفزيون:** اعرف عنوان الكمبيوتر بأمر `ipconfig` (سطر **IPv4 Address**، مثلاً
   `192.168.1.20`)، وبعدين من الموبايل المتوصل على **نفس الواي فاي** افتح المتصفح واكتب:
   **`http://192.168.1.20:8420`**

⚠️ **ما تكتبش `localhost` على الموبايل** — `localhost` معناها "الجهاز نفسه"، فالموبايل هيدور على نفسه. استخدم دايماً
عنوان الكمبيوتر.

**لو الموبايل مش بيفتح:** اتأكد إن السيرفر شغال، وإن الموبايل على نفس الواي فاي (مش داتا ومش واي فاي **Guest**)، وإن
خاصية *AP isolation* مقفولة في إعدادات الراوتر. كابل الـ USB لوحده مش بيوصّل الموبايل بالسيرفر.

**الأمان:** أي حد على الواي فاي بتاعك يقدر **يتفرج بس**. إضافة الفولدرات وإيقاف السيرفر مسموحين **من الكمبيوتر
نفسه بس**. ما تعملش *Port forwarding* للبورت 8420 في الراوتر.
