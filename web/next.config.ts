import type { NextConfig } from "next";
import pkg from "./package.json";

// Static export: Cloudflare Pages serves files only; the browser talks to the API directly (spec §1).
const nextConfig: NextConfig = {
  output: "export",
  images: { unoptimized: true },
  reactStrictMode: true,
  // Profile's footer: the version and which deploy it is (the commit deploy-web.sh built, "dev" locally).
  env: {
    NEXT_PUBLIC_APP_VERSION: pkg.version,
    NEXT_PUBLIC_BUILD: process.env.BUILD_SHA?.slice(0, 7) || "dev",
  },
};

export default nextConfig;
