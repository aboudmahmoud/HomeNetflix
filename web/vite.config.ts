import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";
import tailwindcss from "@tailwindcss/vite";

// In development the web app runs on Vite (port 5173) and forwards /api to the Nexus server, so the browser sees a
// single origin and the HttpOnly session cookie works. Vite listens on localhost only: through the proxy every
// request reaches the server from 127.0.0.1, so exposing the dev server to the LAN would bypass the server's
// "setup/admin only from this PC" rules. In production the server serves the built app itself (no proxy).
export default defineConfig({
  plugins: [react(), tailwindcss()],
  server: {
    host: "localhost",
    port: 5173,
    strictPort: true,
    proxy: {
      "/api": { target: "http://127.0.0.1:8420", changeOrigin: false },
    },
  },
});
