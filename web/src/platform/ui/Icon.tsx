import { ICONS, type IconName } from "@/generated/icons";

export function Icon({ name, size = 24, className, label }: { name: IconName; size?: number; className?: string; label?: string }) {
  const { d, mirror } = ICONS[name];
  return (
    <svg
      viewBox="0 -960 960 960"
      width={size}
      height={size}
      className={`${mirror ? "rtl:-scale-x-100" : ""} ${className ?? ""}`}
      fill="currentColor"
      role={label ? "img" : undefined}
      aria-label={label}
      aria-hidden={label ? undefined : true}
    >
      <path d={d} />
    </svg>
  );
}
