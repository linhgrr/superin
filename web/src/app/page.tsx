"use client";
import dynamic from "next/dynamic";

// The shell reads location, IndexedDB and matchMedia: client-only, never prerendered with data.
const Shell = dynamic(() => import("@/shell/Shell"), { ssr: false });

export default function Page() {
  return <Shell />;
}
