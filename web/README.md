# NEXUS web app

Netflix-style browser client: React 19 + TypeScript, Vite, Tailwind CSS 4, TanStack Query, React Router 7.
All data comes from the Nexus server's API; types are generated from the committed contract
[`shared/api/openapi.json`](../shared/api/openapi.json).

## Run (development)

Start the server first (see [backend/README.md](../backend/README.md)); it must listen on port 8420.

```powershell
cd web; npm install; npm run dev
```

Then open http://localhost:5173. Vite forwards `/api` to the server, so the browser sees one origin and the
same-origin requests work. The dev server only listens on localhost (see the comment in `vite.config.ts`).

There is no login or setup: the app opens straight to Home. Use the **Libraries** link in the top bar (`/libraries`, from the server PC) to add your media folders with the
folder browser. A scan starts automatically; titles appear on Home when it finishes.

## Scripts

| Command | Does |
|---|---|
| `npm run dev` | Dev server with hot reload |
| `npm run api` | Regenerate `src/api/schema.d.ts` after the API contract changed |
| `npm run build` | Regenerate API types, typecheck, production build into `dist/` |
| `npm run typecheck` | TypeScript only |

## Structure

```
src/api/        client.ts (typed fetch + problem errors), queries.ts (TanStack Query hooks), types.ts
src/components/ Layout (nav, search, Libraries link), ui (cards, rows, hero, form controls)
src/pages/      BrowsePages (home, catalogs, search), TitlePage, PlayerPage (`/watch/:id`), LibrariesPage
src/lib/        device playback profile, formatting, WebVTT
```

Not yet here (waiting on the server): playback (milestones 2.7/2.8), artwork/synopsis/cast (TMDB, 2.5), live events (SSE, 2.9).
