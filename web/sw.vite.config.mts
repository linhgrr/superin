import { fileURLToPath } from "node:url";
import { defineConfig } from "vite";

// The service worker as one classic script at public/sw.js (scope "/"), bundled from src/shell/push/sw.ts with the
// same plugin builders and generated strings the app uses. `npm run build` and `npm run dev` run this first.
export default defineConfig({
  resolve: { alias: { "@": fileURLToPath(new URL("./src", import.meta.url)) } },
  publicDir: false,
  build: {
    outDir: "public",
    emptyOutDir: false,
    target: "safari16.4",
    lib: {
      entry: fileURLToPath(new URL("./src/shell/push/sw.ts", import.meta.url)),
      formats: ["iife"],
      name: "superinSw",
      fileName: () => "sw.js",
    },
  },
});
