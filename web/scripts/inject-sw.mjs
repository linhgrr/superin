// After `next build`: writes this build's file list into the service worker, so a cold open offline boots from the
// cache (Plan 5). out/sw.js is public/sw.js as `npm run sw` built it and Next copied it; Serwist's injectManifest
// replaces its `self.__SW_MANIFEST` in place.
import { injectManifest } from "@serwist/build";

const { count, size, warnings } = await injectManifest({
  swSrc: "out/sw.js",
  swDest: "out/sw.js",
  globDirectory: "out",
  // The shell and all it may load, lazy chunks included (the Shell itself is one): Vercel serves only the current
  // deployment's files, so a chunk left out is one an offline page, or an older one, can never get. The RSC .txt
  // payloads, which a hash-routed export never fetches, stay out.
  globPatterns: ["**/*.{html,js,css,woff2,ttf,webp,png,ico,webmanifest}"],
  // Never the worker itself, nor what nothing requests: the not-found pages (hash routing has no 404) and the hashed
  // favicon copy (the page's `/favicon.ico?favicon.<hash>.ico` is answered by `favicon.ico`, see sw.ts).
  // /mascot is an Android codegen mirror. The PWA uses /owl in every view.
  globIgnores: ["mascot/**", "sw.js", "404.html", "_not-found.html", "_next/static/media/favicon*.ico"],
});
// A file skipped (over the 2 MiB cap) would break the offline boot without a sound: fail the build instead.
if (warnings.length > 0) throw new Error(`sw precache: ${warnings.join("; ")}`);
console.log(`sw: precached ${count} files, ${Math.round(size / 1024)} KiB`);
