import type { NextConfig } from "next";
import pkg from "./package.json";

// Static export: Vercel serves files only; the browser talks to the API directly (spec §1).
const nextConfig: NextConfig = {
  output: "export",
  images: { unoptimized: true },
  reactStrictMode: true,
  // Profile's footer.
  env: { NEXT_PUBLIC_APP_VERSION: pkg.version },
};

export default nextConfig;
