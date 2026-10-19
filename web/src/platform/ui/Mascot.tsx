export type MascotPose = "idle" | "listen" | "think" | "happy" | "present" | "rest" | "oops" | "avatar" | "avatar_think";

export function Mascot({ pose, size, label }: { pose: MascotPose; size: number; label?: string }) {
  // eslint-disable-next-line @next/next/no-img-element -- static export, no image optimisation
  return <img src={`/mascot/${pose}.webp`} width={size} height={size} alt={label ?? ""} draggable={false} />;
}
