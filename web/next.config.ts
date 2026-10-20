import type { NextConfig } from "next";
import pkg from "./package.json";

// Static export: Vercel serves files only; the browser talks to the API directly (spec §1).
const nextConfig: NextConfig = {
  output: "export",
  images: { unoptimized: true },
  reactStrictMode: true,
  // Profile's footer: the version and which deploy it is (the commit Vercel built, "dev" locally).
  env: {
    NEXT_PUBLIC_APP_VERSION: pkg.version,
    NEXT_PUBLIC_BUILD: process.env.VERCEL_GIT_COMMIT_SHA?.slice(0, 7) || "dev",
  },
};

export default nextConfig;
