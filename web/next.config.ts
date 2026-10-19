import type { NextConfig } from "next";

// Static export: Vercel serves files only; the browser talks to the API directly (spec §1).
const nextConfig: NextConfig = {
  output: "export",
  images: { unoptimized: true },
  reactStrictMode: true,
};

export default nextConfig;
